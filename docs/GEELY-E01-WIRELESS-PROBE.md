# Geely E01 wireless CarPlay probe

## Purpose and boundary

`wirelessprobe` is a side-by-side diagnostic APK for the E01. Its default capture observes platform
state. A separate, explicit action can send the GOC 12-byte address handshake, negotiate the iAP2
link, answer `StartIdentification` once, and stop immediately when `AA00` requests MFi.

| Item | Main DiPlay app | Wireless probe |
|---|---|---|
| Application ID | `com.shihab.diplay` | `com.shihab.diplay.wirelessprobe` |
| Data directory | Main app private data | Separate private data |
| USB and VPN components | Present | Absent |
| Microphone and location permissions | Present | Absent |
| Permissions | Existing CarPlay stack | Read-only network-state, Wi-Fi-state, and Bluetooth permissions |
| Active protocol messages | Wired CarPlay | Explicit AA00 probe only |
| Output | DiPlay session diagnostics | `files/captures/latest.txt` and `files/captures/goc-aa00.txt` |

The probe records:

- Android build and uptime;
- the installed versions of both APKs;
- ECARX paired devices and current HFP/A2DP device lists through exported read-only Binder calls;
- active network type;
- interface state, MTU, and assigned addresses, including `ap0`;
- visible TCP/UDP listeners on ports 5353 and 7000;
- `/dev/socket/goc_spp` metadata and any visible `goc_spp` UNIX socket;
- PID, parent PID, and thread count for `gocsdk`, `ecarx.bluetooth.service`, DiPlay, and the probe.

It records Bluetooth device names and addresses because the GOC SPP bootstrap requires the exact
connected-device address. The report stays in the probe's private data directory until explicitly
exported through ADB. It does not read Wi-Fi configuration, SSID, passwords, pairing keys, protocol
payloads, contacts, call history, or unrelated process command lines.

The AA00 probe reads the hotspot SSID but never reads its passphrase. Before stopping it can send
only the GOC address handshake, iAP2 marker/link synchronization and acknowledgements, and one
`0x1D01` IdentificationInformation response. It never sends `0xAA01`, `0xAA03`, `0x5703`,
`0x4301`, a Wi-Fi passphrase, certificate, or authentication signature.

## Diagnostic output

The enhanced local build distinguishes these observations; none implies that the iPhone accepted
bytes merely because a local operation succeeded:

| Report field/event | Meaning | Does not prove |
|---|---|---|
| `tx=goc-address-handshake bytes=12` | Local socket opened; the address write/flush returned | Native RFCOMM connection |
| `iap2-link-worker=started` | Asynchronous link worker started | Marker write completion |
| `stream-tx-attempt sequence=N bytes=B` | Worker is about to call the underlying send | Successful local write |
| `stream-tx-complete sequence=N bytes=B` | Underlying send returned successfully | Bluetooth delivery or peer acknowledgement |
| `stream-tx-failed` / `stream-rx-failed` | Exact failing stream operation | Native/phone root cause without matching native evidence |
| `stream-rx sequence=N bytes=B` | Underlying read returned bytes | Valid iAP2 negotiation |
| `stream-rx-eof` | Underlying stream returned its end-of-stream sentinel | Which side initiated closure |
| `iap2-link=ready` | iAP2 negotiated a writable control session | MFi success |
| `rx=0xaa00` and `stop=0xaa00-before-mfi` | Authentication request received; probe closes | Certificate or signature exchange |

Read timeouts returning `null` do not create per-poll events. Failures record
`stage`, exception class, normalized `category`, and a `chain` of at most four exception
classes/categories. No exception message or payload is printed. Unknown errors remain `other`.
`stage` identifies the outer probe operation, for example `link-await-ready`; the stream event
identifies whether the worker failed reading or writing. Classification is diagnostic, not a
decision to retry.

## Bluetooth source order

| Source | Meaning | Probe behavior |
|---|---|---|
| `AdapterService.getBondedDevices()` | Paired-device inventory | Records name, address, and bond state |
| `HeadsetService.getConnectedDevices()` | Current HFP devices | Records the live HFP list |
| `A2dpService.getConnectedDevices()` | Current A2DP devices | Records the live A2DP list |
| `/data/goc/bt_conf.ini` | Root-only persisted fallback | Manual cross-check only; never read by the APK |

On the tested E01 firmware, `AdapterService.getBondedDevices()` returns an empty Android-framework
list and connected devices report framework bond state `10` even while vendor HFP and A2DP are
connected. Treat the HFP/A2DP lists as live connection truth and `/data/goc/bt_conf.ini` as the
paired-name lookup. Do not interpret the framework bond value as the GOC pairing state.

## Build

Target source:

```text
Repository: /Users/bytedance/Projects/WirelessDiPlay
Branch: feat/e01-wireless-prep
Base commit: b8b6f8d686989a2c8cf239ddd1d1d45da34141b1
```

Build only the probe:

```sh
ANDROID_HOME="$HOME/Library/Android/sdk" \
ANDROID_SDK_ROOT="$HOME/Library/Android/sdk" \
./gradlew :wirelessprobe:testDebugUnitTest :wirelessprobe:lintDebug :wirelessprobe:assembleDebug
```

Expected APK:

```text
wirelessprobe/build/outputs/apk/debug/wirelessprobe-debug.apk
```

Local enhanced APK verified on 2026-09-28:
`8634fb1df57aa4f49bd973e3c43225a11aaa13f1074852951f63a2d76a2f2694`.
It has **not** been installed on the disconnected vehicle. The previous installed probe hash is
`56b22eb2b5b2c32f9280013f9aadb2d25782949e4c1cefa5ced971fd1bbc0873`.
Both builds use version `0.1.0`; identify them by SHA-256 rather than version text alone.

Validation: 14 JVM tests passed, APK build succeeded, lint reported 0 errors and 3 warnings
(one API-level attribute warning and two dependency trust-manager warnings). The merged manifest
contains only the three declared read-only permissions and no `INTERNET`.

## Vehicle operation

Prerequisites:

- Park the vehicle and keep the head unit powered.
- Confirm ADB lists `192.168.43.1:5555` as `device`.
- Do not enter an SSID, password, or pairing material into the probe.
- Keep the original DiPlay app installed so package coexistence can be verified.

Install and launch:

```sh
adb -s 192.168.43.1:5555 install -r \
  wirelessprobe/build/outputs/apk/debug/wirelessprobe-debug.apk
adb -s 192.168.43.1:5555 shell am start \
  -n com.shihab.diplay.wirelessprobe/com.shilapi.xcertplay.wirelessprobe.WirelessProbeActivity
```

Controlled capture:

1. Verify the screen says `mode=read-only` and shows the `ap0` baseline.
2. Tap **Capture 120 s**.
3. On the paired iPhone, attempt wireless CarPlay once.
4. Do not change the vehicle hotspot configuration during the capture.
5. Wait for **Capture complete**, or tap **Stop** immediately if HFP/A2DP changes or the head unit
   becomes unstable.

Controlled GOC/iAP2 probe:

1. Confirm the report shows exactly one common HFP/A2DP connected address.
2. Keep the iPhone Bluetooth connection active.
3. Confirm `/dev/socket/goc_spp` exists before tapping **Probe to AA00**.
4. Tap **Probe to AA00** once.
5. Stop immediately if HFP/A2DP audio or calling regresses.
6. Accept only `aa00-reached`; any timeout, unavailable socket, or unexpected message is a failed
   probe and must not be retried until its evidence is reviewed.

Observed on the tested E01 firmware:

- Stock `gocsdk` calls `goc_socket_start` unconditionally; the SPP gate at file offset/VMA
  `0x000bdb54` is `00 20 70 47` (`movs r0,#0; bx lr`). This is a constant in the ELF, not a
  configurable runtime switch.
- The active Java bridge uses `/dev/goc_serial`; its documented SPP command is `AT#SP\r\n`.
- Both `AT#SP\r\n` and `AT#SP<12-hex-address>\r\n` reached `ON_CONNECT_SPP`, but produced no `SPC`
  or `spp Connected` indication and did not create `goc_spp`.
- `AT#SY\r\n` returned `SR00` through `SR80`, indicating that all exposed SPP instances remained
  disconnected.
- `/system/app/Bluetooth-GocBtAPI/Bluetooth-GocBtAPI.apk` exposes `NfServiceSpp`, but its installed
  `CommandSppImp` returns `false` or no-ops for every SPP method.
- `AT#SH\r\n` was sent after the stock serial-command attempts. Vendor HFP/A2DP remained connected
  and the stock process IDs did not change during those tests.
- A later user-approved temporary copy with the gate byte changed from `00` to `01` ran from
  `/data/local/tmp/gocsdk-spp`, without overwriting or mounting over `/system`. It created
  `goc_spp` with mode `0666`; HFP/A2DP reconnected and remained present in seven samples.
- The single temporary-runtime handshake at 22:35:18 completed the address write, started the
  iAP2 worker, and failed while awaiting readiness with `IOException category=other`. No iAP2
  message was received. The old `tx=iap2-marker` label did not prove a completed marker write.
- The stock binary and init-managed process were restored and their hash/path verified.
  Post-rollback HFP/A2DP was not verified before the user disconnected the car.

The patch establishes a local endpoint, but a working native SPP/RFCOMM session is still unproven.
Do not write raw iAP2 bytes to `/dev/goc_serial`: that channel is line-delimited command transport
shared with the production Bluetooth service. See the [attempt evidence](../artifacts/wireless-carplay/aa00-temp-gocsdk-attempt/summary.txt)
and [debug record](../debug-wireless-carplay-capture.md) for hashes and limitations.

Export through ADB:

```sh
mkdir -p artifacts/wireless-carplay
adb -s 192.168.43.1:5555 exec-out \
  run-as com.shihab.diplay.wirelessprobe \
  cat files/captures/latest.txt \
  | sed -E 's/([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}/<BT_MAC>/g; s/(name=).*( address=)/\1<DEVICE_NAME>\2/' \
  > artifacts/wireless-carplay/wireless-probe.txt
```

Use the same redaction when exporting `files/captures/goc-aa00.txt`. Preserve any required original report only
in the APK's private directory; do not copy unredacted device names/addresses into the repository.

Correlate the report with a separately timestamped ADB logcat capture. The probe cannot and does
not request Android's privileged cross-application log permission.

## Next vehicle run checklist

This is the next connected test, not a test performed by the enhanced local build.
No TCC, Viking, Monad, system-partition edit, or persistent Bluetooth configuration change is needed.

The 2026-09-28 attempt below remains historical evidence for the gate-only binary. The
repository-root `gocsdk-spp` generated on 2026-09-29 was subsequently tested and must not be used
for another connection request: SHA `73363b33…13f4` writes primitive `0x0016`, while matching
Synergy headers define UUID128 connect as `0x000F` and `0x0016` as an audio-accept response.
Do not identify these binaries by filename alone.

Follow-up diagnosis: the 131 ms failure may be a normal 100 ms LocalSocket read timeout surfaced
as ordinary `IOException`. A related GE13 Android 5.1 native library demonstrates that path, but
has not been hash-matched to the vehicle. See [the exact evidence and proposed isolated test](../artifacts/wireless-carplay/localsocket-timeout-analysis.md).
Before repeating Bluetooth, add normalized EAGAIN/would-block reporting and verify the actual
device's behavior using an open, silent local socket peer. The enhanced APK hash above predates
this additional diagnostic change and still categorizes `Try again` as `other`.

| Item | Before | Temporary target | Verification / rollback |
|---|---|---|---|
| Probe APK | Previously installed hash above | Enhanced local APK hash above | Read back installed APK and hash; rollback by reinstalling the saved old probe APK |
| Native binary | `/system/bin/gocsdk`, SHA `10e594df…03f952` | Tested invalid file `/data/local/tmp/gocsdk-carplay-uuid128`, SHA `73363b33…13f4` | Do not issue another connection request with this SHA; see the patch manifest |
| Native patch | Gate disabled; outgoing builder uses standard SPP `0x1101` | Old patch emits incorrect primitive `0x0016` and uses unaligned STM | Isolated execution reproduces SIGBUS at `0x4968A`; canonical UUID byte order is correct |
| Runtime socket | Absent in stock mode | `/dev/socket/goc_spp`, mode `0666`, live listener | Check both pathname and `/proc/net/unix`; remove stale inode only after proving no listener |
| Evidence capture | Late `logcat -d` lost failure window | Concurrent host SPP-event filter | Confirm collector start marker and current timestamps before clicking |

Full native hashes:

```text
Stock:                10e594dff333a9b49b939439db6ac7992c23d1df1a4486894b63967dd003f952
Gate-only historical: b3a41a34af1d127d10753c778899f0396b4d6c704ffb26a3f3042a049e66d9f7
UUID128 invalid test: 73363b33c6c4090144d80dec85d51df466d9f62175409ec82acdfe052ff113f4
```

The 2026-09-29 evidence is in
`artifacts/wireless-carplay/uuid128-run-20260929/summary.md`. Candidate v2 uses primitive `0x000F`
and byte-safe copy. Exact-ELF and isolated execution prove that this SPP/SDP path needs canonical
UUID bytes, with no reversal; the earlier LSB-first conclusion was incorrect. See
[v2 validation](GOCSDK-UUID128-V2-VALIDATION.md) for build identity and acceptance.

The numbered procedure below records the completed 2026-09-29 attempt. Do not rerun step 4 or
later with SHA `73363b33…13f4`. For the next corrected build, preserve the user's current
continuous-test policy: keep stock init stopped, do not arm an automatic restore, and use a
head-unit reboot as the stock recovery path.

1. Export the old private report with redaction. Confirm branch/base commit, local APK hash,
   ADB online, and SSH root using `ssh root@192.168.43.1 'id'`; do not rely on `adb root`.
2. Capture fresh stock HFP/A2DP lists, process paths, socket/listener state, and system ELF hash.
   Check `startedAt`/`endedAt` against this test, not just file existence or shell exit code.
3. Install the enhanced probe and verify its installed hash. A static screenshot alone cannot
   show its new stream diagnostics.
4. Historical step: stage and verify the then-current UUID128 target. Before starting the temporary copy,
   `stop gocsdk` and verify every stock process exited; before any restart, ensure there will be
   exactly one controller owner. A start failure triggers rollback.
5. Check temporary executable paths, init `stopped`, a live `goc_spp` listener, and a fresh report
   with exactly one common HFP/A2DP address after reconnection. Do not proceed with old samples.
6. Start the following host capture in a separate terminal immediately before the probe. It keeps
   only known native SPP state events and decimal result codes, with timestamps and PIDs.
   All payloads, addresses, unknown lines, and main-app wired traffic are discarded.

   ```sh
   set -o pipefail
   mkdir -p artifacts/wireless-carplay/next-run
   adb -s 192.168.43.1:5555 logcat -v time 'goc:E' 'gocsdkService:E' '*:S' |
     python3 -u scripts/e01-filter-logcat.py --duration 180 --max-events 10000 |
     tee artifacts/wireless-carplay/next-run/native-events.txt
   ```

   Confirm `capture=start`; accept only events in the new attempt's time interval. A finite
   collector can close its pipe at the deadline, causing the upstream logcat command to exit.
   Require the `capture=end` reason; a missing footer, early EOF, or zero native events means
   incomplete native evidence. Stop any remaining host collector after exporting the report.
   Archive each run separately rather than overwriting a previous attempt. This filter is not a
   full logcat archive; native errors outside its allowlist may still need targeted instrumentation.
7. Launch the exact component shown above. Check `dumpsys activity top` and a current screenshot
   immediately before clicking **Probe to AA00**. Main DiPlay previously regained focus.
   Do not infer a successful click from `input tap` returning zero.
8. Click once. Require a newly timestamped `files/captures/goc-aa00.txt`. If it is missing, check Activity/status
   first; never blindly repeat the click. Export the terminal report immediately with redaction.
9. Compare `stream-tx-attempt/complete`, first RX/EOF/failure, `stop=error stage=…`, and native SPP
   result events. A native “connect request issued” event is not connection success. `0xAA00`
   receipt and immediate closure are the only success criterion; do not execute MFi or send Wi-Fi
   configuration. Any timeout/error/unexpected message ends the attempt without retry.
10. Execute the rollback checklist below, including a fresh final HFP/A2DP report. Preserve the
    evidence bundle and keep the debug record `[OPEN]` until the outstanding stage is verified.

## Acceptance checklist

- [ ] Probe and main DiPlay package are both installed.
- [ ] Launching the probe does not stop or clear the main DiPlay process/data.
- [ ] The report identifies the probe and main APK versions.
- [ ] The report distinguishes paired, HFP-connected, and A2DP-connected devices.
- [ ] The connected iPhone name/address agrees with the root-only GOC paired-device file.
- [ ] The report contains initial and final snapshots.
- [ ] `ap0`, port 5353, port 7000, `goc_spp`, `gocsdk`, and Bluetooth service are all represented.
- [ ] A 120-second run records at least 100 samples unless explicitly stopped.
- [ ] A `gocsdk` PID or listener change is visible in the first subsequent sample.
- [ ] No SSID, password, pairing key, contact, call history, or protocol payload appears.
- [ ] `run-as ... cat files/captures/latest.txt` succeeds.
- [ ] `files/captures/goc-aa00.txt` records the 12-byte handshake and only safe iAP2 message IDs.
- [ ] Worker startup is distinguished from a completed local stream write.
- [ ] Native SPP events span the failure window; wired traffic is not counted as wireless progress.
- [ ] SDP traffic contains the CarPlay service-search pattern
  `35 11 1C 00 00 00 00 DE CA FA DE DE CA DE AF DE CA CA FE`.
- [ ] The UUID128 search returns an RFCOMM server channel before iAP2 marker transmission.
- [ ] Any failure includes operation/stage, type/category, and a payload-free causal summary.
- [ ] A successful active probe ends with `stop=0xaa00-before-mfi`.
- [ ] No `0xaa01`, `0xaa03`, `0x5703`, or `0x4301` transmission is recorded.
- [ ] Original HFP/A2DP and wired DiPlay still work after the probe exits.

## Stop and rollback

Stop the capture from the probe before changing any vehicle service. If ADB disconnects, reconnect
ADB and export the existing private report before retrying.

After an active SPP attempt, send only the vendor's SPP disconnect command through the already
validated serial path:

```sh
printf 'AT#SH\r\n' | ssh root@192.168.43.1 'cat > /dev/goc_serial'
```

For a temporary native run:

1. Close the probe, preserve reports, and send the SPP disconnect command above.
2. Signal the guard that rollback is underway; retain recovery protection until stock start is
   verified. Identify temporary processes by `/proc/<pid>/exe`, not stale PIDs or name substring.
   Stop the temporary supervisor and children; after a bounded grace period kill survivors, then
   verify no temporary process remains before `start gocsdk`.
3. Require `getprop init.svc.gocsdk` = `running` and every native GOC executable path =
   `/system/bin/gocsdk`. Re-read the system ELF over SSH and compare its full SHA to stock.
4. Check `/proc/net/unix`. Remove `/dev/socket/goc_spp` only if no listener owns it. Verify the
   temporary binary and guard process are gone, then remove temporary binaries/guard state.
5. Capture a **fresh** final report showing HFP/A2DP restored, stable original Java services, and
   the stock socket state. If connectivity is lost first, leave these checks explicitly unverified.
   Binary hash restoration alone does not prove restored Bluetooth profiles.

Uninstall only the probe:

```sh
adb -s 192.168.43.1:5555 uninstall com.shihab.diplay.wirelessprobe
```

Verify rollback:

```sh
adb -s 192.168.43.1:5555 shell pm list packages com.shihab.diplay
```

The output must still contain `package:com.shihab.diplay` and must not contain the probe package.
