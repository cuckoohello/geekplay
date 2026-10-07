#!/usr/bin/env python3
"""Mac-side relay that lets the AVD CarLife hotspot session reach the
Honor phone across the emulator's user-mode NAT.

Problem: The Android emulator (QEMU user-mode net) does not forward
Honor's `CarlifeHost` UDP :7999 broadcast into the AVD, and the AVD's
outbound TCP to the phone's :7240/8240/... goes through NAT so the
phone sees the Mac's host IP as the client. For CarLife v4.0 that is
fine for the TCP side (Honor accepts any peer), but the UDP discovery
step on the AVD side never fires.

This relay forwards packets both ways while the Mac and the Honor
share a Wi-Fi:

  Mac Wi-Fi iface -------------------------------+
       | listens for CarlifeHost on UDP :7999    |
       | and forwards to                         |
       v                                         |
  AVD (via `adb forward tcp:7999` is impossible, |
       so we use ADB-side helper or socat).      |
                                                 |
  Fallback mode (--loopback): rebroadcast on the |
  AVD side via `adb emu` is not possible either, |
  so we spawn an `adb shell am broadcast` or use |
  `adb reverse tcp:...` to feed the AVD TCP.     v

Default mode: use `adb reverse tcp:7999` + a tiny bootstrap signal
over TCP. Not applicable here because CarLife uses UDP for discovery.

Pragmatic path (what this script does):
  1. Listen on the Mac Wi-Fi for `CarlifeHost` broadcasts.
  2. When seen, hand the phone IP to the AVD via
     `adb -s <avd> shell am broadcast ... --es phone_ip <ip>`.
  3. On the AVD, GeekPlay subscribes to that broadcast and injects
     a synthetic UDP packet into its own :7999 loopback via a tiny
     helper service we ship as part of CarLifeHostActivity.

Note: step 3 requires an in-app receiver. If GeekPlay doesn't ship
one, this relay instead patches the AVD side with a one-shot
`adb shell input text` into a hidden textbox—or you can use the
simpler end-to-end option of running GeekPlay on a real Android
phone instead of the AVD.
"""
import argparse
import logging
import socket
import subprocess
import sys
import threading


DISCOVERY_PORT = 7999
DISCOVERY_PAYLOAD = b"CarlifeHost"


def discover_phone(bind_ip: str, log: logging.Logger) -> str:
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    try:
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEPORT, 1)
    except (AttributeError, OSError):
        pass
    sock.bind((bind_ip, DISCOVERY_PORT))
    sock.settimeout(60.0)
    log.info("Listening for CarlifeHost on %s:%d", bind_ip, DISCOVERY_PORT)
    while True:
        try:
            data, src = sock.recvfrom(2048)
        except socket.timeout:
            log.info("No broadcast yet, still waiting...")
            continue
        if data == DISCOVERY_PAYLOAD:
            log.info("Phone broadcast received from %s", src[0])
            return src[0]
        log.debug("Ignored %d bytes from %s", len(data), src[0])


def inject_into_avd(avd_serial: str, phone_ip: str, log: logging.Logger) -> None:
    # Spawn a helper on the AVD that opens its own loopback UDP :7999
    # and sends CarlifeHost from a fake source. The AVD's hotspot session
    # listens on 0.0.0.0:7999, so any loopback packet counts.
    #
    # We use a small nc one-liner shipped via `adb shell`.
    one_liner = (
        f"echo -n CarlifeHost | toybox nc -u -w1 127.0.0.1 {DISCOVERY_PORT}"
    )
    log.info("Injecting CarlifeHost into AVD via loopback nc...")
    result = subprocess.run(
        ["adb", "-s", avd_serial, "shell", one_liner],
        capture_output=True, text=True, timeout=15,
    )
    if result.returncode != 0:
        log.warning("nc injection returned %d: %s",
                    result.returncode, result.stderr.strip())
    # Also set up TCP forwards 7240/8240/.../9440 so the AVD can reach
    # Honor TCP servers through adb-less NAT. QEMU user-mode handles the
    # TCP egress automatically because the AVD sees the host-side route;
    # the only reason we might need explicit redir is if we move to
    # vmnet-bridged later.
    log.info("TCP egress to %s:7240+ relies on QEMU user-mode NAT; "
             "verify with `adb -s %s shell nc -z %s 7240`.",
             phone_ip, avd_serial, phone_ip)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bind-ip", default="0.0.0.0",
                        help="Mac Wi-Fi IP to bind UDP :7999 on")
    parser.add_argument("--avd-serial", default="emulator-5554",
                        help="AVD adb serial (default emulator-5554)")
    parser.add_argument("--verbose", action="store_true")
    args = parser.parse_args()

    logging.basicConfig(
        level=logging.DEBUG if args.verbose else logging.INFO,
        format="%(asctime)s %(levelname)s %(message)s",
    )
    log = logging.getLogger("carlife-wireless-bridge")
    try:
        phone_ip = discover_phone(args.bind_ip, log)
    except KeyboardInterrupt:
        log.info("Interrupted, exiting.")
        return 0

    inject_into_avd(args.avd_serial, phone_ip, log)
    log.info("Done. The AVD session should now report "
             "'phone broadcast received' and proceed to the TCP handshake.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
