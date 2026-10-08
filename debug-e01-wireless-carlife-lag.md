# Debug Session: e01-wireless-carlife-lag
- **Status**: [LOCAL VERIFIED - DEVICE RE-VERIFICATION PENDING]
- **Issue**: Wireless CarLife is connected on the GKUI E01 but video and interaction are visibly sluggish.
- **Debug Server**: http://127.0.0.1:7779/event
- **Log File**: `.dbg/trae-debug-log-e01-wireless-carlife-lag.ndjson`
- **Baseline Build**: GeekPlay `0.2.89` / versionCode `99`
- **Target**: E01, Android 5.1 / API 22

## Reproduction Steps
1. Preserve the user's currently connected wireless CarLife session.
2. Record the active wireless mode, interface, route, Wi-Fi state, socket state, and phone endpoint.
3. Capture a representative dynamic scene without changing app or system behavior.
4. Correlate network counters, process/system CPU, thread state, codec FPS, SurfaceFlinger presentation cadence, GC, and thermal/frequency state.
5. Repeat only after the first capture identifies the layer requiring narrower instrumentation.

## Hypotheses & Verification
| ID | Hypothesis | Status | Evidence |
|----|------------|--------|----------|
| A | Head-unit hotspot throughput, jitter, or packet loss starves video | CONFIRMED | Video TCP delivered 9,992,792 bytes in 14.799 s (5.402 Mbps), with 76 gaps >=50 ms, a 797.422 ms maximum gap, 247 SACK-bearing head-unit ACKs, and `RetransSegs +45`. |
| B | CarLife socket/protocol receive or frame assembly delivers video in bursts | CONFIRMED UPSTREAM | Video receive queue stayed at 0/72 bytes while presentation gaps reached 259.838 ms. The app drained the socket promptly; bursts originated on the wireless link rather than in an application backlog. |
| C | Decode is steady but presentation drops frames | CONTRIBUTING | MTK decode remained about 9-18 ms/frame, while `ACodec` reported 19.44-19.59 fps and Surface presentation averaged 58.576 ms (about 17.1 fps), with 66 intervals over 50 ms. |
| D | CPU contention, GC, or thermal throttling delays media workers | REJECTED | CPU frequency remained 1.508 GHz and temperature remained 42-53 C, without a matching thermal or saturation signal. |
| E | Concurrent audio/control traffic is the primary cause | REJECTED | VR uplink was about 0.510 Mbps with an approximately 660 KB queue while voice capture was intentionally active. It was not disabled because doing so would remove expected functionality and did not explain video-link SACK/retransmission evidence. |

## Operation Checklist
1. Verify branch, commit, installed version, ADB target, and current projection state.
2. Start a dedicated Debug Server and clear only this session's log.
3. Capture the unmodified live session before adding instrumentation.
4. Quantify network, codec, rendering, CPU, memory, and thermal signals over the same window.
5. Mark every hypothesis CONFIRMED, REJECTED, or INCONCLUSIVE with file/log references.
6. Propose a minimal patch only after runtime evidence identifies the bottleneck.

## Cautions
- Do not interrupt the current wireless session during the first capture.
- Do not change hotspot, Wi-Fi Direct, resolution, FPS, codec, or audio settings before the baseline.
- Keep the wired CarLife debug session and its artifacts separate and open.
- A command failure must not be hidden; retain partial read-only evidence and report the blocked signal.

## Rollback
- Baseline phase is read-only and requires no rollback.
- Any later instrumentation must be wrapped in `debug-point` regions and removed after confirmation.
- Revert `c997203a`, then `4e75de68`, to remove both the corrected and interim
  Wi-Fi Direct device-name changes.
- Revert `680f9b1f` to restore the prior hotspot video request.
- These wireless reverts do not alter the wired USB fix commits.

## Acceptance Criteria
- Identify the active wireless transport and endpoint from device evidence.
- Measure at least one complete steady-state lag window.
- Distinguish network starvation, protocol delivery, decode, presentation, and system-load causes.
- Tie the conclusion to exact logs, counters, screenshots, or code locations.
- Define a repeatable pre-fix/post-fix comparison using the same scene and duration.

## Log Evidence
- Active mode was `HEAD_UNIT_HOTSPOT`; `ap0` was `192.168.43.1`, 2.4 GHz channel 11 at 20 MHz, with three associated stations. The phone was `192.168.43.222`.
- CarLife video used TCP port 8240. Microphone/VR uplink used TCP port 9242.
- `.dbg/e01-wireless-carlife-lag-steady-tcpdump.txt`: 14.799-second root capture; video payload 9,992,792 bytes (5.402 Mbps), 76 inter-packet gaps >=50 ms, maximum 797.422 ms, and 247 SACK-bearing video ACKs.
- `.dbg/e01-wireless-carlife-lag-steady-start-system.txt` and `.dbg/e01-wireless-carlife-lag-steady-end-system.txt`: global TCP `RetransSegs` increased by 45.
- `.dbg/e01-wireless-carlife-lag-steady-start-sockets.txt` and `.dbg/e01-wireless-carlife-lag-steady-end-sockets.txt`: video receive queue was 0/72 bytes, excluding a persistent application receive backlog.
- `.dbg/e01-wireless-carlife-lag-steady-logcat.txt`: source and decoder were 1920x720; MTK decode was about 9-18 ms/frame; `ACodec` remained around 19.44-19.59 fps.
- `.dbg/e01-wireless-carlife-lag-steady-surface.txt`: presentation interval averaged 58.576 ms, reached 259.838 ms, and exceeded 50 ms 66 times.
- `.dbg/e01-wireless-carlife-lag-steady-start-system.txt` and `.dbg/e01-wireless-carlife-lag-steady-end-system.txt`: CPU frequency stayed at 1.508 GHz and temperature stayed in the 42-53 C range.
- A single multi-channel `ECONNRESET` occurred exactly when the diagnostic tcpdump process stopped. It is capture-contaminated evidence and is excluded from the behavioral fix.
- Xiaomi CarLife 8.8.4 (`/Users/bytedance/Downloads/mi-carlife.apk`,
  SHA-256 `00df4aaacbbc5837f3a0ef17fc55dfabf038596dd27b652cfb23c9722770a994`)
  parses field 1 of message 1081349 as
  `wifiDeviceName`, rejects an empty value, and connects only when
  `WifiP2pDevice.deviceName == mTargetDeviceName`
  (`BluetoothWirlessHelper.java:148-177`, `WifiDirectDiscoverManager.java:311-359,680-695`
  in `/tmp/wdp-mi-carlife-884-jadx`).
- Honor CarLife 8.5.2 (`/Users/bytedance/Downloads/honor-carlife-8.5.2.apk`,
  SHA-256 `d81fa4848c7d07c96946517293c03b053efbd8a1ae82f39f7990f92a3c586702`)
  follows the same exact-name path
  (`BluetoothWirlessHelper.java:147-170`, `WifiDirectDiscoverManager.java:292-335,610-627`
  in the corresponding JADX output). Its bundled protocol does not expose the Xiaomi
  `p2pNetInfo` alternative, so field 1 cannot be replaced with an arbitrary label.
- GE13 `wifi-service.odex`
  (SHA-256 `9c6a347092b0e0a1c98fe8c51ec1479b36be05187f9d4909b42854405d29185d`)
  assigns the local advertised P2P name from Global setting
  `wifi_p2p_device_name`; only when that setting is absent does it derive
  `Android_` plus the first four characters of Secure `android_id`. The same value is
  assigned to `mThisDevice`, the supplicant device name, and the SSID postfix
  (`WifiP2pServiceImpl.java:3060-3067,3110-3121` in
  `/tmp/wdp-ge13-wifi-service-dex-jadx`). `THIS_DEVICE_CHANGED` is sticky
  (`WifiP2pServiceImpl.java:2674-2678`), but `WifiP2pGroup.owner.deviceName` may still
  be missing from the group callback observed by the app.

## Change Matrix
| Area / code node | Before | After | Reason | Impact / verification |
|------------------|--------|-------|--------|-----------------------|
| Hotspot video request / `NativeCarLifeSessionFactory.handshakeConfig` | Display-derived request up to 1920x1080; E01 requests 1920x720@30 | `WIFI_HOTSPOT` requests at most 1280 wide with proportional even height; E01 requests 1280x480@30 | Reduce the encoded video load on the lossy 2.4 GHz hotspot while preserving the native 8:3 aspect ratio | Hotspot only. Verify negotiated 1280x480, lower video bitrate/retransmissions, improved frame cadence, and intact touch/audio. |
| USB and Wi-Fi Direct video request / same node | Display-derived request up to 1920x1080@30 | Unchanged | Keep the hotspot mitigation isolated | Unit-test all three transports and confirm USB/Wi-Fi Direct remain 1920x720@30 on E01 metrics. |
| Wi-Fi Direct peer name / `WifiP2pGroupBackend` + `WirelessCarLifeController` | Use only `WifiP2pGroup.owner.deviceName`; an interim patch substituted `GeekPlay` when absent | Preserve a nonblank owner name exactly; otherwise read Global `wifi_p2p_device_name`; only when the setting is absent derive GE13's exact `Android_${androidId.take(4)}` value; fail CL-104 if no exact value can be established | Xiaomi/Honor discover the head unit by exact P2P `deviceName`, so an arbitrary fallback hides preparation failure and then times out | Read-only settings access. Unit-test owner/setting/Android ID/blank cases and controller fail-fast behavior. On E01, verify 1081349 field 1 exactly equals the local name in `dumpsys wifi p2p`. |

## Verification Conclusion
- Runtime evidence locates hotspot stutter upstream of application socket draining and below the decoder: the 1920x720 stream is too bursty for the observed 2.4 GHz link. The smallest reversible lever is a hotspot-only 1280x480@30 request.
- Wi-Fi Direct's `wifi direct did not report the head-unit device name` is a separate
  group-callback completeness defect. The name is a discovery key, not display-only identity:
  the controller may continue only after the backend recovers the exact framework-advertised
  value from the same GE13 sources used by `WifiP2pServiceImpl`.
- `WifiP2pRadioTransitionTest` and `WirelessCarLifeControllerTest` pass for the exact-name
  source priority and fail-fast behavior.
- `NativeCarLifeSessionTest` passes for 1280x480 hotspot output and unchanged
  1920x720 USB/Wi-Fi Direct output.
- Full build verification is recorded against the final release artifact. Post-fix E01
  results remain pending because the head unit is disconnected.
