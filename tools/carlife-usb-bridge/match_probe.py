#!/usr/bin/env python3
"""Verify the CarLife USB bridge by replaying a protocol-match request."""
import socket
import struct
import sys
import time

HOST = "127.0.0.1"
PORT = 16363

# channel=1, bodyLength=12, inner short header (payload=4 reserved=0),
# service=98305 (0x18001), protobuf field1=4, field2=0.
MATCH_FRAME = bytes.fromhex(
    "00000001"
    "0000000c"
    "00040000"
    "00018001"
    "08041000"
)


def recv_frames(sock, deadline):
    carry = bytearray()
    while time.monotonic() < deadline:
        sock.settimeout(max(0.1, deadline - time.monotonic()))
        try:
            data = sock.recv(16384)
        except socket.timeout:
            return
        if not data:
            return
        carry.extend(data)
        while len(carry) >= 8:
            channel, body_len = struct.unpack(">II", bytes(carry[:8]))
            if len(carry) < 8 + body_len:
                break
            frame = bytes(carry[: 8 + body_len])
            del carry[: 8 + body_len]
            service = (
                struct.unpack(">I", frame[8:12])[0] if body_len >= 4 else 0
            )
            print(
                f"[frame] channel={channel} bodyLength={body_len} "
                f"service=0x{service:08x} ({service})"
            )


def main():
    with socket.create_connection((HOST, PORT), timeout=5) as s:
        s.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        print(f"[+] connected to bridge {HOST}:{PORT}")
        # Send header 8 and body 12 as the AoaWriteTransport layout.
        s.sendall(MATCH_FRAME[:8])
        time.sleep(0.05)
        s.sendall(MATCH_FRAME[8:])
        print(f"[tx] sent {len(MATCH_FRAME)} bytes (service=0x18001)")
        recv_frames(s, deadline=time.monotonic() + 6)


if __name__ == "__main__":
    sys.exit(main())
