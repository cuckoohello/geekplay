# CarLife Wireless Bridge (AVD <-> Honor relay)

The Android emulator uses QEMU user-mode networking (SLiRP). Honor's
`CarlifeHost` UDP :7999 broadcast on the Mac Wi-Fi never reaches the
AVD because SLiRP does not forward LAN broadcasts into the guest.

This tool bridges the gap: it listens for the broadcast on the Mac
Wi-Fi, then injects a synthetic `CarlifeHost` into the AVD loopback
so GeekPlay's `WifiHotspotCarLifeSession` picks it up and continues
to the TCP handshake. TCP egress from the AVD to the Honor's :7240/
8240/... goes through QEMU's user-mode NAT (which Honor accepts).

## Usage

1. Make sure the AVD is running and GeekPlay is on the
   "正在等待无线 CarLife 手机…" screen (i.e. the hotspot session has
   bound UDP :7999).
2. Make sure the Honor phone and the Mac are on the same Wi-Fi.
3. From the Mac, with `sudo` (needed because macOS Sonoma blocks
   non-privileged UDP :7999 listeners under the Application Firewall):

   ```
   sudo python3 tools/carlife-wireless-bridge/carlife-wireless-bridge.py \
       --bind-ip 0.0.0.0 --avd-serial emulator-5554
   ```

4. On the Honor, open the Baidu CarLife app and pick the car entry
   that discovery mode (hotspot). Honor should display "正在连接".
5. When the Mac relay logs `Phone broadcast received from <ip>` and
   `Injecting CarlifeHost into AVD`, the AVD-side session will log
   `WifiHotspotCarLife: phone broadcast received from <ip>` and
   proceed to open the seven TCP sockets.

## Notes

- The injection uses `toybox nc` which ships with Android 11+. For
  API 22 (Android 5.1) AVDs, pre-install Busybox or use the simpler
  "run GeekPlay on a real phone" alternative.
- If TCP egress to Honor fails, verify Mac's Wi-Fi route is default
  and that no other application has grabbed Honor's :7240.
- Long-term, moving the AVD to QEMU `vmnet-bridged` would avoid the
  need for a relay, but requires launching QEMU manually with the
  AOSP ranchu images (bypassing Google's `emulator` CLI wrapper).
