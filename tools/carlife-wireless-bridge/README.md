# CarLife Wireless Bridge (AVD <-> Honor relay)

The Android emulator uses QEMU user-mode networking. Two things it does
not do out of the box:

1. Forward Honor's `CarlifeHost` UDP :7999 broadcast into the AVD.
2. Give the AVD direct Layer 3 reachability to the Honor phone on the
   Mac's Wi-Fi.

This relay fixes both:

- Mac listens on UDP :7999 for Honor's broadcast, extracts phone IP.
- Mac starts 7 TCP proxies on `127.0.0.1:7240..9440` forwarding to
  the phone.
- Mac sends one UDP datagram to `127.0.0.1:7998`, which QEMU
  user-mode re-emits on the AVD as a packet from `10.0.2.2:*` to the
  AVD's :7999 (prerequisite: `adb emu redir add udp:7998:7999`).
- AVD session picks phone_ip = `10.0.2.2`, opens 7 TCP connections to
  `10.0.2.2:7240..9440`. QEMU routes these to the Mac host, where
  the proxies forward them to the real Honor.

## Usage

1. Launch AVD, install `geekplay-0.2.75-carlife-wireless-hotspot.apk`,
   seed shared_prefs so GeekPlay opens into the "车机固定热点" mode,
   tap "启动热点监听". UI must display "正在等待无线 CarLife 手机…"
   and `adb shell ss -lun` must show `*:7999` bound.
2. Create the QEMU redirect once per AVD lifetime:

   ```
   adb -s emulator-5554 emu redir add udp:7998:7999
   ```

3. From the Mac, with `sudo` (macOS Sonoma blocks non-privileged
   listeners on UDP :7999 behind the Application Firewall):

   ```
   sudo python3 tools/carlife-wireless-bridge/carlife-wireless-bridge.py \
       --bind-ip 0.0.0.0 \
       --avd-serial emulator-5554 \
       --redir-port 7998 \
       --verbose
   ```

4. On the Honor, open the Baidu CarLife app and start the hotspot
   connect. When the relay prints
   `Phone broadcast received from <ip>`, it will send one UDP
   datagram into the AVD and spin up the 7 TCP proxies.
5. In the AVD logcat you should now see
   `WifiHotspotCarLife: phone broadcast received from 10.0.2.2`
   followed by log lines for each secondary TCP connection and the
   CarLife v4.0 handshake frames.
6. When all seven non-DATA sockets land, Honor flips its UI to
   "已连接车载系统" and starts streaming H.264 Annex-B frames into
   `127.0.0.1:8240` through the proxy.

## Notes

- The TCP proxies are plain stream pumps; CarLife's framing stays
  intact because the relay never parses the bytes.
- If any TCP port on the Mac side is already in use (e.g. an earlier
  Python PoC is still running), either stop the previous process or
  rerun this script after it exits.
- API 22 (Android 5.1) AVDs lack a Wi-Fi stack entirely; the hotspot
  session code can still bind UDP, but the overall product flow
  (hotspot config dialog, Wi-Fi management) will not reach a stable
  state. API 30 is the recommended AVD for this path.
- Long-term, moving the AVD to QEMU `vmnet-bridged` avoids the relay
  entirely, at the cost of launching QEMU manually with AOSP ranchu
  images.
