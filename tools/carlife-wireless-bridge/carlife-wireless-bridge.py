#!/usr/bin/env python3
"""Mac-side relay that lets the AVD CarLife hotspot session reach the
Honor phone across the emulator's user-mode NAT.

Two problems to solve:
  1. QEMU user-mode networking does NOT forward Honor's `CarlifeHost`
     UDP :7999 broadcast into the AVD.
  2. Even if the AVD saw the broadcast, Honor is on the Mac's LAN; the
     AVD routes outbound traffic to 10.0.2.2 (Mac host) only.

What this relay does:
  * Listen on the Mac Wi-Fi for Honor's `CarlifeHost` broadcast,
    extract the phone IP.
  * Start 7 TCP proxies on 127.0.0.1 that forward CarLife ports to
    the phone (7240, 8240, 9240, 9241, 9242, 9340, 9440). The AVD
    reaches these via its gateway 10.0.2.2.
  * Send a single UDP packet to 127.0.0.1:<redir_port>. The AVD-side
    QEMU redirection (set up ahead of time via
    `adb emu redir add udp:<redir_port>:7999`) delivers the packet
    to the AVD's :7999 with source IP 10.0.2.2.
  * The AVD's `WifiHotspotCarLifeSession` then uses phone_ip
    = 10.0.2.2 as the TCP target, which lands on the Mac-side
    proxies and gets forwarded to the real Honor phone.
"""
import argparse
import logging
import socket
import sys
import threading


DISCOVERY_PORT = 7999
DISCOVERY_PAYLOAD = b"CarlifeHost"
CARLIFE_TCP_PORTS = (7240, 8240, 9240, 9241, 9242, 9340, 9440)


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


def inject_into_avd(avd_serial: str, phone_ip: str,
                    redir_port: int, log: logging.Logger) -> None:
    """Send a loopback UDP CarlifeHost into the AVD.

    Prerequisite: the caller has set up a QEMU user-mode redirection
    with `adb -s <serial> emu redir add udp:<redir_port>:7999`, so a
    datagram to Mac's 127.0.0.1:<redir_port> emerges on the AVD side
    bound to :7999 with source IP 10.0.2.2.
    """
    log.info("Injecting CarlifeHost into AVD loopback 127.0.0.1:%d "
             "(redir -> AVD :7999)...", redir_port)
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
        sock.sendto(DISCOVERY_PAYLOAD, ("127.0.0.1", redir_port))
    log.info("Injection sent. The AVD session should now log "
             "'phone broadcast received from 10.0.2.2' and connect "
             "to 10.0.2.2:7240..9440 (served by the host-side TCP "
             "proxies forwarding to %s).", phone_ip)


def _tcp_pipe(src: socket.socket, dst: socket.socket,
              log: logging.Logger, label: str) -> None:
    try:
        while True:
            chunk = src.recv(65536)
            if not chunk:
                return
            dst.sendall(chunk)
    except OSError as e:
        log.debug("%s pipe closed: %s", label, e)
    finally:
        try:
            dst.shutdown(socket.SHUT_WR)
        except OSError:
            pass


def _handle_tcp_client(conn: socket.socket, src_addr, phone_ip: str,
                       port: int, log: logging.Logger) -> None:
    label = f"tcp-{port}"
    log.info("[%s] accepted %s:%d -> forwarding to %s:%d",
             label, src_addr[0], src_addr[1], phone_ip, port)
    try:
        upstream = socket.create_connection((phone_ip, port), timeout=5)
    except OSError as e:
        log.warning("[%s] upstream connect failed: %s", label, e)
        conn.close()
        return
    upstream.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
    conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
    t_up = threading.Thread(target=_tcp_pipe,
                            args=(conn, upstream, log, f"{label}-up"),
                            daemon=True)
    t_down = threading.Thread(target=_tcp_pipe,
                              args=(upstream, conn, log, f"{label}-down"),
                              daemon=True)
    t_up.start(); t_down.start()
    t_up.join(); t_down.join()
    for s in (conn, upstream):
        try: s.close()
        except OSError: pass
    log.info("[%s] closed", label)


def _tcp_proxy_server(port: int, phone_ip: str,
                      log: logging.Logger) -> None:
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("127.0.0.1", port))
    srv.listen(8)
    log.info("[tcp-%d] proxy ready, forwarding to %s:%d",
             port, phone_ip, port)
    while True:
        conn, src = srv.accept()
        threading.Thread(target=_handle_tcp_client,
                         args=(conn, src, phone_ip, port, log),
                         daemon=True).start()


def start_tcp_proxies(phone_ip: str, log: logging.Logger) -> None:
    for port in CARLIFE_TCP_PORTS:
        threading.Thread(target=_tcp_proxy_server,
                         args=(port, phone_ip, log),
                         daemon=True).start()


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bind-ip", default="0.0.0.0",
                        help="Mac Wi-Fi IP to bind UDP :7999 on")
    parser.add_argument("--avd-serial", default="emulator-5554",
                        help="AVD adb serial (default emulator-5554)")
    parser.add_argument("--redir-port", type=int, default=7998,
                        help="Mac loopback UDP port that is already "
                             "redirected into the AVD via "
                             "`adb emu redir add udp:<port>:7999` "
                             "(default 7998)")
    parser.add_argument("--phone-ip",
                        help="Skip UDP discovery and use this phone IP "
                             "directly (useful if Honor is already "
                             "known or the Mac firewall blocks UDP).")
    parser.add_argument("--verbose", action="store_true")
    args = parser.parse_args()

    logging.basicConfig(
        level=logging.DEBUG if args.verbose else logging.INFO,
        format="%(asctime)s %(levelname)s %(message)s",
    )
    log = logging.getLogger("carlife-wireless-bridge")
    if args.phone_ip:
        phone_ip = args.phone_ip
        log.info("Skipping UDP discovery, using phone_ip=%s", phone_ip)
    else:
        try:
            phone_ip = discover_phone(args.bind_ip, log)
        except KeyboardInterrupt:
            log.info("Interrupted, exiting.")
            return 0

    inject_into_avd(args.avd_serial, phone_ip, args.redir_port, log)
    start_tcp_proxies(phone_ip, log)
    log.info("Relay running. TCP proxies on 127.0.0.1:%s forward to %s. "
             "Press Ctrl-C to stop.",
             ",".join(str(p) for p in CARLIFE_TCP_PORTS), phone_ip)
    try:
        threading.Event().wait()
    except KeyboardInterrupt:
        log.info("Shutting down relay.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
