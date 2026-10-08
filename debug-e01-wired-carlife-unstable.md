# Debug Session: e01-wired-carlife-unstable
- **Status**: [FIX IMPLEMENTED - DEVICE RE-VERIFICATION PENDING]
- **Issue**: Wired CarLife is connected to the GKUI E01 but works intermittently.
- **Debug Server**: http://127.0.0.1:7778/event
- **Log File**: `.dbg/trae-debug-log-e01-wired-carlife-unstable.ndjson`

## Reproduction Steps
1. Confirm the ADB target and installed GeekPlay build.
2. Observe the already-connected wired CarLife session without changing app or system behavior.
3. Capture app, kernel USB, activity, process, USB device, and decoder evidence through one failure.
4. Correlate the first failure timestamp across transport, handshake, projection, and codec layers.

## Hypotheses & Verification
| ID | Hypothesis | Likelihood | Effort | Evidence |
|----|------------|------------|--------|----------|
| A | USB bulk short read, timeout, or endpoint reset | High | Low | CONFIRMED: bulk-out completion wait hangs |
| B | CarLife handshake stalls or phone terminates it | High | Low | INCONCLUSIVE for initial trigger; retry routing bug confirmed |
| C | Video queue/decode recovery destabilizes the session | Medium | Low | REJECTED |
| D | Audio/control traffic blocks shared USB scheduling | Medium | Medium | CONFIRMED: microphone owns shared send lock |
| E | Physical disconnect or accessory-mode re-enumeration | Medium | Low | REJECTED for failure; re-enumeration remains present |

## Log Evidence
- At 23:55 after failure, HONOR remains enumerated as AOA accessory+ADB at
  `/dev/bus/usb/001/017` (VID `0x18d1`, PID `0x2d01`), with both bulk interfaces
  and GeekPlay USB permission intact.
- GeekPlay returned to its main Activity and displays "waiting for USB data cable".
- Wired routing is `AUTO`. The AOA descriptor is manufacturer `HONOR`, product
  `NTH-AN00`, not `Baidu`/`CarLife`.
- In AUTO mode, `UsbProjectionDeviceClassifier` classifies a generic AOA device
  only from a live transition marker or Baidu/CarLife descriptor. The controller
  clears that marker after attach/failure, so an already-connected HONOR AOA
  device is no longer discoverable for retry.
- Controlled retry in `CARLIFE_ONLY` entered `CarLifeHostActivity`, then showed a
  persistent black screen and triggered an ANR for foreground
  `GeekPlaySessionService`.
- ANR trace lines 157-190: the main thread is blocked in
  `NativeCarLifeSession.sendFrame()` while removing the projection TextureView.
- The shared `sendLock` is owned by `carlife-microphone` (trace lines 765-803),
  which is blocked in `UsbDeviceConnection.requestWait()` waiting for a bulk-out
  completion. The native USB worker and heartbeat worker wait for the same lock.
- On API 22, `requestWait()` has no timeout overload. The surrounding 5-second
  `CarLifeUsbCompletionRouter` deadline cannot run while its source call is
  blocked, so the configured write timeout is ineffective.

## Verification Conclusion
Primary root cause: one stalled CarLife microphone bulk-out request holds the
session-wide send lock indefinitely. Session failure cleanup removes the
TextureView before closing the USB stream, synchronously sends video-stop
commands on the main thread, and blocks behind that lock. Android reports a
foreground-service ANR and kills/restarts GeekPlay.

Secondary recovery defect: after restart the HONOR phone remains in generic AOA
mode, but AUTO routing cannot classify it after the temporary CarLife transition
marker is cleared, so the UI remains at "waiting for USB cable" until replug or
CARLIFE_ONLY routing.

## Fix Under Verification
- `fecc7bfa`: API 21-25 bulk OUT uses timed synchronous `bulkTransfer`; API 26+
  retains the asynchronous `UsbRequest` path. Session cleanup now closes the
  transport before removing the projection view.
- `49384efb`: AUTO routing treats HUAWEI/HONOR AOA descriptors as CarLife while
  leaving unknown generic AOA accessories unclassified.
- `75d31b6f`: API 21-25 bulk IN also uses timed synchronous `bulkTransfer`;
  API 26+ keeps the existing asynchronous request/completion path.

## Change Matrix
| Surface | Before | After | Reason | Impact |
|---------|--------|-------|--------|--------|
| API 22 bulk OUT | `UsbRequest` completion can block indefinitely | `bulkTransfer(..., 5000)` enforces a kernel-level timeout | Prevent microphone writes from holding `sendLock` forever | A stalled write fails within about 5 seconds |
| API 22 bulk IN | `requestWait()` can block without a timeout and race connection close | Synchronous `bulkTransfer` uses the caller's frame-read timeout | Remove the remaining API 22 `usb_request_wait` path | A stalled read returns within about 1 second before retry or close |
| Session cleanup | Projection view removed before USB/session close | USB/session closes before projection view removal | Unblock or reject Surface teardown sends before the main thread can wait | Avoid foreground-service ANR during failure cleanup |
| AUTO AOA routing | HONOR/HUAWEI generic AOA descriptor returns `NONE` after marker cleanup | Branded AOA descriptor returns `CARLIFE` | Recover an already-enumerated phone after process restart | No cable replug or CARLIFE_ONLY workaround required |

## Cautions
- Do not interpret local unit tests as proof that the GE13 USB host driver no longer
  crashes; the final verdict requires repeated physical disconnect/reconnect cycles.
- Keep API 26+ on `UsbRequest` so the compatibility fix does not regress modern Android.
- Do not remove `/system/bin/gocsdk.original` or change GOC while validating this APK-only
  transport fix.

## Rollback
1. Revert `75d31b6f` to restore the previous bulk-IN path.
2. Revert `49384efb` to restore the previous AUTO AOA classifier.
3. Revert `fecc7bfa` to restore the previous API 22 write and cleanup behavior.
4. Reinstall the last verified `geekplay-0.2.88-smooth-video-ab.apk`.

## Post-Fix Acceptance Checklist
- [x] Install and confirm GeekPlay `0.2.89` / versionCode `99` on E01.
- [x] AUTO mode discovers the attached HONOR `0x18d1:0x2d01` without replugging.
- [x] CarLife reaches video output with heartbeat, video, and microphone traffic active.
- [ ] A stalled or failed bulk OUT returns within the 5-second write timeout.
- [ ] A stalled or failed bulk IN returns within the 1-second frame-read timeout.
- [x] No `GeekPlaySessionService` ANR or main-thread wait on `sendLock` during the tested retries.
- [x] Process restart rediscovers the still-attached HONOR AOA device in AUTO mode.
- [ ] Repeated disconnect/reconnect and foreground/background cycles do not leave a black screen.

## Post-Fix Evidence
- The `0.2.89` APK is installed with AUTO routing (`projection_protocol_mode=BOTH`).
- With HONOR enumerated as `/dev/bus/usb/001/025`, VID `0x18d1`, PID `0x2d01`,
  GeekPlay automatically entered `CarLifeHostActivity` and displayed live CarLife video.
- Runtime threads included `carlife-microphone`, native USB/heartbeat workers,
  `AudioRecord`, `AudioTrack`, and `MediaCodec_loop`; decoder logs reported about 19.4 fps.
- After force-stopping GeekPlay while leaving the phone in AOA, the restarted AUTO UI
  showed "CarLife phone detected" without a cable replug.
- The first reconnect attempt timed out as `CL-201` at `NegotiatingProtocol` because
  the phone-side CarLife session did not restart. Cleanup returned without an ANR and
  `/data/anr/traces.txt` remained unchanged at the pre-install `00:17` timestamp.
- A subsequent in-place retry attached the USB transport, then crashed at
  `2026-10-09 00:30:10`. Android events recorded `Native crash, Segmentation fault`.
- DropBox `data_app_native_crash` identifies thread `carlife-native-`, signal
  `SIGSEGV`, and frame `libusbhost.so (usb_request_wait+96)`.

## Post-Fix Conclusion
The write-side deadlock and AUTO recovery fixes pass their direct checks, but the
session is not yet release-safe. API 22 still uses the no-timeout `requestWait()`
path for bulk IN. Closing the USB connection after a protocol timeout can race that
blocked native wait and crash in `usb_request_wait`.

The bulk-IN fix is committed as `75d31b6f` with the API 26+ path unchanged.
`CarLifeUsbTransportTest`, `CarLifeControllerTest`,
`NativeCarLifeSessionTest`, and `UsbProjectionDeviceClassifierTest` pass with
`--rerun-tasks`. Timeout, retry, process-restart, and live-video checks remain
pending until the E01 is connected again.
