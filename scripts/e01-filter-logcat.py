#!/usr/bin/env python3
"""Filter stdin from E01 `logcat -v time` into bounded, payload-free SPP events.

This host-only tool does not connect to a device or change its state. Unmatched lines
are discarded; only fixed event names, timestamps, PIDs, and decimal codes are emitted.
"""

import argparse
import os
import re
import select
import sys
import time


HEADER = re.compile(
    r"^(?P<time>\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3})\s+"
    r"[VDIWEF]/(?P<tag>\S+)\s*\(\s*(?P<pid>\d+)\):\s*(?P<message>.*)$"
)
NATIVE_EVENTS = (
    (r"^goc_socket_start$", "socket-start"),
    (r"^spp socket created$", "spp-socket-created"),
    (r"^create spp_socket thread error:", "spp-listener-thread-error"),
    (r"^create spp_socket error", "spp-socket-create-error"),
    (r"^spp_socket connect not inited, wait$", "spp-wait-init"),
    (r"^spp_socket connect .* error,not inited$", "spp-not-initialized"),
    (r"^spp_socket connect succeed,addr is:", "spp-connect-request-issued"),
    (r"^spp Connected ", "spp-existing-connection"),
    (r"^spp error addr:", "spp-address-error"),
    (r"^socket broken$", "socket-broken"),
    (r"^spp disconnected (?P<instance>\d+)", "spp-disconnected"),
    (r"^uninited spp disconnected (?P<instance>\d+)", "spp-uninitialized-disconnect"),
    (r"^spp connected with no socket$", "spp-no-client-socket"),
    (r"^spp_socket error:all clients are connected$", "spp-client-limit"),
    (r"^SPP_ACTIVATE_CFM$", "spp-activate-confirmation"),
    (r"^spp activate succeed (?P<instance>\d+)$", "spp-activated"),
    (r"^SPP instance (?P<instance>\d+) could not be activate$", "spp-activation-failed"),
    (r"^SPP_CONNECT_IND result (?P<result>\d+)$", "spp-connect-indication"),
    (r"^SPP_DISCONNECT_IND$", "spp-disconnect-indication"),
)
BRIDGE_EVENTS = (
    (r"^RCV -:SPC", "vendor-spp-connected"),
    (r"^RCV -:SPS", "vendor-spp-disconnected"),
    (r"^RCV -:SR(?P<instance>\d)(?P<state>\d)$", "vendor-spp-status"),
)
EVENTS = {
    "goc": [(re.compile(pattern), event) for pattern, event in NATIVE_EVENTS],
    "gocsdkService": [(re.compile(pattern), event) for pattern, event in BRIDGE_EVENTS],
}
MAX_LINE_BYTES = 4096


def filter_line(line):
    header = HEADER.fullmatch(line)
    if header is None:
        return None
    for pattern, event in EVENTS.get(header["tag"], ()):
        matched = pattern.search(header["message"])
        if matched is not None:
            fields = " ".join(f"{name}={value}" for name, value in matched.groupdict().items())
            return (
                f'{header["time"]} pid={header["pid"]} event={event}'
                + (f" {fields}" if fields else "")
            )
    return None


def capture(duration, max_events):
    deadline = time.monotonic() + duration
    fd = sys.stdin.fileno()
    pending = b""
    dropping = False
    count = 0
    reason = "duration"
    print(f"capture=start durationSeconds={duration} maxEvents={max_events}", flush=True)
    while count < max_events:
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            break
        if not select.select([fd], [], [], remaining)[0]:
            break
        chunk = os.read(fd, 65536)
        if not chunk:
            reason = "eof"
            break
        parts = (pending + chunk).split(b"\n")
        pending = parts.pop()
        for raw in parts:
            if dropping:
                dropping = False
                continue
            if len(raw) > MAX_LINE_BYTES:
                continue
            event = filter_line(raw.decode("utf-8", errors="replace").rstrip("\r"))
            if event is not None:
                print(event, flush=True)
                count += 1
                if count >= max_events:
                    reason = "event-limit"
                    break
        if dropping or len(pending) > MAX_LINE_BYTES:
            pending = b""
            dropping = True
    print(f"capture=end reason={reason} events={count}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--duration", type=float, default=180)
    parser.add_argument("--max-events", type=int, default=10000)
    args = parser.parse_args()
    if not 0 < args.duration <= 300 or not 0 < args.max_events <= 20000:
        parser.error("duration must be in (0, 300]; max-events must be in [1, 20000]")
    capture(args.duration, args.max_events)


if __name__ == "__main__":
    main()
