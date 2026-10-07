#!/usr/bin/env python3
"""Mock head-unit for Baidu CarLife v4.0 wireless (hotspot) mode.

Discovered by observing the Honor "智慧车联" (com.hihonor.auto 8.0.0.335)
HotspotGuideActivity against Honor NTH-AN00 running Baidu CarLife+ on the
same Wi-Fi segment. The flow is:

  1. Phone broadcasts the ASCII string "CarlifeHost" (11 bytes) to UDP
     ``255.255.255.255:7999`` every ~2 s while HotspotGuideActivity is on
     screen.
  2. The head-unit treats the broadcast source IP as the phone, then opens
     seven TCP sockets to it:
        * 7240  COMMAND          (CarLife v4.0 protocol handshake)
        * 8240  VIDEO
        * 9240  AUDIO
        * 9241  AUDIO_TTS
        * 9242  AUDIO_VR
        * 9340  TOUCH
        * 9440  DATA  (does not count toward numOfSocket)
  3. On port 7240 the head-unit sends frames with an 8-byte header::
        bytes[0..1] = payload length (u16 big-endian)
        bytes[2..3] = reserved
        bytes[4..7] = service type (u32 big-endian)
     followed by a protobuf payload. Services match
     ``com.shilapi.xcertplay.carlife.CarLifeHandshake.CarLifeService`` in
     the repository.
  4. Phone replies with ``PROTOCOL_VERSION_MATCH_STATUS`` (65538),
     ``MOBILE_DEVICE_INFO`` (65540), ``MOBILE_AUTHENTICATION_RESULT``
     (65611), ``VIDEO_ENCODER_INIT_DONE`` (65544), plus a few lifecycle
     notifications (SCREEN_ON, SRV_0x1b, 0x00010031, 0x00010051).
  5. Head-unit sends ``VIDEO_ENCODER_START`` (98313). Once at least six
     non-DATA sockets are connected, Baidu CarLife flips
     ``ConnectClient.setIsConnected(true)`` and the phone screen shows
     "已连接车载系统". The phone then streams H.264 Annex-B NAL units on
     port 8240.

This probe acts as the head-unit: it listens for the phone's discovery
broadcasts, connects back to all seven ports, runs the handshake on 7240,
and logs every byte received on the media ports.
"""
import argparse
import datetime
import socket
import struct
import sys
import threading
import time


UDP_DISCOVERY_PORT = 7999
COMMAND_TCP_PORT = 7240
SECONDARY_PORTS = [
    ("VIDEO", 8240),
    ("AUDIO", 9240),
    ("AUDIO_TTS", 9241),
    ("AUDIO_VR", 9242),
    ("TOUCH", 9340),
    ("DATA", 9440),
]

# Service type constants mirroring CarLifeHandshake.CarLifeService in Kotlin.
HU_PROTOCOL_VERSION = 0x00018001
PROTOCOL_VERSION_MATCH_STATUS = 0x00010002
HU_DEVICE_INFO = 0x00018003
MOBILE_DEVICE_INFO = 0x00010004
VIDEO_ENCODER_INIT = 0x00018007
VIDEO_ENCODER_INIT_DONE = 0x00010008
VIDEO_ENCODER_START = 0x00018009
HU_STATISTICS = 0x00018027
MOBILE_AUTHENTICATION_RESULT = 0x0001004b
SCREEN_ON = 0x00010018
MYSTERY_1B = 0x0001001b


SERVICE_NAMES = {
    HU_PROTOCOL_VERSION: "HU_PROTOCOL_VERSION",
    PROTOCOL_VERSION_MATCH_STATUS: "PROTOCOL_VERSION_MATCH_STATUS",
    HU_DEVICE_INFO: "HU_DEVICE_INFO",
    MOBILE_DEVICE_INFO: "MOBILE_DEVICE_INFO",
    VIDEO_ENCODER_INIT: "VIDEO_ENCODER_INIT",
    VIDEO_ENCODER_INIT_DONE: "VIDEO_ENCODER_INIT_DONE",
    VIDEO_ENCODER_START: "VIDEO_ENCODER_START",
    HU_STATISTICS: "HU_STATISTICS",
    MOBILE_AUTHENTICATION_RESULT: "MOBILE_AUTHENTICATION_RESULT",
    SCREEN_ON: "SCREEN_ON",
    MYSTERY_1B: "SRV_0x1b",
}


_stop = threading.Event()
_lock = threading.Lock()
_tcp_last_connect_time: dict = {}


def stamp() -> str:
    return datetime.datetime.now().strftime("%H:%M:%S.%f")[:-3]


def log(msg: str) -> None:
    with _lock:
        print(f"[{stamp()}] {msg}", flush=True)


def dump(prefix: str, data: bytes) -> None:
    hex_preview = data[:64].hex(" ")
    ascii_preview = "".join(
        chr(b) if 32 <= b < 127 else "." for b in data[:64]
    )
    service_hint = ""
    if len(data) >= 8:
        service = struct.unpack(">I", data[4:8])[0]
        payload_len = struct.unpack(">H", data[0:2])[0]
        service_hint = (
            f" header-service=0x{service:08x} ({service}) "
            f"header-payload-size={payload_len}"
        )
    log(f"{prefix} len={len(data)}{service_hint}\n"
        f"  hex: {hex_preview}\n  asc: {ascii_preview}")


def encode_wireless_frame(service_type: int, payload: bytes) -> bytes:
    assert 0 <= service_type <= 0xFFFFFFFF
    assert len(payload) <= 0xFFFF
    header = (
        len(payload).to_bytes(2, "big")
        + (0).to_bytes(2, "big")
        + service_type.to_bytes(4, "big")
    )
    return header + payload


def _varint(value: int) -> bytes:
    out = bytearray()
    v = value
    while True:
        byte = v & 0x7F
        v >>= 7
        if v != 0:
            byte |= 0x80
        out.append(byte)
        if v == 0:
            return bytes(out)


def _tag(field_number: int, wire_type: int) -> bytes:
    return _varint((field_number << 3) | wire_type)


def _pb_int32(field: int, value: int) -> bytes:
    return _tag(field, 0) + _varint(value)


def _pb_string(field: int, value: str) -> bytes:
    data = value.encode("utf-8")
    return _tag(field, 2) + _varint(len(data)) + data


def encode_protocol_version(major: int, minor: int) -> bytes:
    return _pb_int32(1, major) + _pb_int32(2, minor)


def encode_statistics(package: str, version: str, channel: str) -> bytes:
    return (
        _pb_string(1, package)
        + _pb_string(2, version)
        + _pb_int32(3, 1)
        + _pb_string(4, channel)
        + _pb_int32(5, 1)
        + _pb_int32(6, 1)
        + _pb_int32(7, 0)
    )


def encode_device_info_head_unit(brand: str, model: str) -> bytes:
    return (
        _pb_string(1, "linux")
        + _pb_string(4, brand)
        + _pb_string(13, brand)
        + _pb_string(14, model)
        + _pb_string(15, model)
        + _pb_string(19, "1.0.0")
    )


def encode_video_encoder_info(width: int, height: int, fps: int) -> bytes:
    return _pb_int32(1, width) + _pb_int32(2, height) + _pb_int32(3, fps)


def udp_listener(port: int, args: argparse.Namespace, self_ips: set) -> None:
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    try:
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEPORT, 1)
    except (AttributeError, OSError):
        pass
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
    sock.settimeout(1.0)
    try:
        sock.bind(("0.0.0.0", port))
    except OSError as e:
        log(f"[udp :{port}] bind failed: {e}")
        return
    log(f"[udp :{port}] listening")
    while not _stop.is_set():
        try:
            data, src = sock.recvfrom(65535)
        except socket.timeout:
            continue
        except OSError:
            return
        if not data:
            continue
        if src[0] in self_ips:
            continue
        dump(f"[udp :{port}] <- {src[0]}:{src[1]}", data)
        if port == UDP_DISCOVERY_PORT and data == b"CarlifeHost":
            schedule_tcp_handshake(src[0], args)


def schedule_tcp_handshake(phone_ip: str, args: argparse.Namespace) -> None:
    now = time.monotonic()
    last = _tcp_last_connect_time.get(phone_ip, 0)
    if now - last < args.reconnect_cooldown:
        return
    _tcp_last_connect_time[phone_ip] = now
    log(f"[tcp] scheduling CarLife handshake to {phone_ip}:{COMMAND_TCP_PORT}")
    threading.Thread(
        target=tcp_handshake, args=(phone_ip, args), daemon=True
    ).start()


def tcp_handshake(phone_ip: str, args: argparse.Namespace) -> None:
    try:
        s = socket.create_connection((phone_ip, COMMAND_TCP_PORT), timeout=5)
    except OSError as e:
        log(f"[tcp] connect {phone_ip}:{COMMAND_TCP_PORT} failed: {e}")
        return
    log(f"[tcp] connected to {phone_ip}:{COMMAND_TCP_PORT}, "
        f"running CarLife v4.0 handshake")
    for name, port in SECONDARY_PORTS:
        threading.Thread(
            target=secondary_connect,
            args=(phone_ip, name, port, args.session_duration),
            daemon=True,
        ).start()
    try:
        run_handshake(s, phone_ip, args)
    finally:
        try:
            s.close()
        except OSError:
            pass
        log(f"[tcp] closed {phone_ip}:{COMMAND_TCP_PORT}")


def send_frame(s: socket.socket, phone_ip: str, service: int,
               payload: bytes) -> None:
    s.sendall(encode_wireless_frame(service, payload))
    name = SERVICE_NAMES.get(service, f"0x{service:08x}")
    log(f"[tcp] -> {phone_ip}:{COMMAND_TCP_PORT} TX {name} ({service}) "
        f"payload={len(payload)}B")


def run_handshake(s: socket.socket, phone_ip: str,
                  args: argparse.Namespace) -> None:
    sent_phase1 = False
    sent_video_start = False
    seen_version_match = False
    seen_device_info = False
    seen_auth = False
    seen_video_init_done = False

    s.settimeout(2.0)
    carry = bytearray()
    deadline = time.monotonic() + args.session_duration

    def maybe_complete_phase1() -> None:
        nonlocal sent_phase1
        if sent_phase1:
            return
        sent_phase1 = True
        send_frame(s, phone_ip, HU_STATISTICS,
                   encode_statistics(args.package, args.version, args.channel))
        send_frame(s, phone_ip, HU_DEVICE_INFO,
                   encode_device_info_head_unit(args.brand, args.model))
        send_frame(s, phone_ip, VIDEO_ENCODER_INIT,
                   encode_video_encoder_info(args.video_width,
                                             args.video_height, args.video_fps))

    def maybe_start_video() -> None:
        nonlocal sent_video_start
        if sent_video_start:
            return
        if not (seen_device_info and seen_auth and seen_video_init_done):
            return
        sent_video_start = True
        log(f"[hs] all capabilities received -> sending VIDEO_ENCODER_START")
        send_frame(s, phone_ip, VIDEO_ENCODER_START, b"")

    send_frame(s, phone_ip, HU_PROTOCOL_VERSION,
               encode_protocol_version(major=4, minor=0))

    while time.monotonic() < deadline and not _stop.is_set():
        try:
            buf = s.recv(65535)
        except socket.timeout:
            if seen_version_match and not sent_phase1:
                maybe_complete_phase1()
            continue
        if not buf:
            log(f"[tcp] peer closed {phone_ip}:{COMMAND_TCP_PORT}")
            return
        carry.extend(buf)
        while len(carry) >= 8:
            payload_len = struct.unpack(">H", bytes(carry[0:2]))[0]
            service = struct.unpack(">I", bytes(carry[4:8]))[0]
            if payload_len > 65535:
                log(f"[tcp] bad payload_len={payload_len}, drop byte")
                del carry[:1]
                continue
            if len(carry) < 8 + payload_len:
                break
            payload = bytes(carry[8 : 8 + payload_len])
            del carry[: 8 + payload_len]
            name = SERVICE_NAMES.get(service, f"0x{service:08x}")
            log(f"[tcp] <- {phone_ip}:{COMMAND_TCP_PORT} RX {name} "
                f"({service}) payload={payload_len}B hex={payload[:32].hex(' ')}")
            if service == PROTOCOL_VERSION_MATCH_STATUS:
                seen_version_match = True
                maybe_complete_phase1()
            elif service == MOBILE_DEVICE_INFO:
                seen_device_info = True
                maybe_start_video()
            elif service == MOBILE_AUTHENTICATION_RESULT:
                seen_auth = True
                maybe_start_video()
            elif service == VIDEO_ENCODER_INIT_DONE:
                seen_video_init_done = True
                maybe_start_video()
    log(f"[hs] loop finished for {phone_ip}: "
        f"version_match={seen_version_match} device_info={seen_device_info} "
        f"auth={seen_auth} video_init={seen_video_init_done} "
        f"video_start_sent={sent_video_start}")


def secondary_connect(phone_ip: str, name: str, port: int,
                      duration: float) -> None:
    time.sleep(0.2)
    try:
        sock = socket.create_connection((phone_ip, port), timeout=5)
    except OSError as e:
        log(f"[tcp-{name}] connect {phone_ip}:{port} failed: {e}")
        return
    log(f"[tcp-{name}] connected to {phone_ip}:{port}")
    sock.settimeout(5.0)
    deadline = time.monotonic() + duration
    total_rx = 0
    first_payload_logged = False
    try:
        while time.monotonic() < deadline and not _stop.is_set():
            try:
                buf = sock.recv(65535)
            except socket.timeout:
                continue
            if not buf:
                log(f"[tcp-{name}] peer closed {phone_ip}:{port}")
                return
            total_rx += len(buf)
            if not first_payload_logged or name == "VIDEO":
                log(f"[tcp-{name}] <- {phone_ip}:{port} {len(buf)}B "
                    f"{buf[:48].hex(' ')}")
                first_payload_logged = True
    finally:
        try:
            sock.close()
        except OSError:
            pass
        log(f"[tcp-{name}] closed {phone_ip}:{port} total_rx={total_rx}B")


def enumerate_self_ips() -> set:
    ips = {"127.0.0.1"}
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None):
            ip = info[4][0]
            if "." in ip:
                ips.add(ip)
    except OSError:
        pass
    return ips


def parse_args(argv: list) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Baidu CarLife v4.0 wireless (hotspot) mock head-unit"
    )
    parser.add_argument("--brand", default="ShilAPI",
                        help="Advertised head-unit brand (default ShilAPI)")
    parser.add_argument("--model", default="wireless-probe",
                        help="Advertised head-unit model name")
    parser.add_argument("--channel", default="20312173",
                        help="CarLife vehicle channel (Geometry = 20312173)")
    parser.add_argument("--package", default="com.shilapi.carlife-probe",
                        help="Advertised head-unit package (CUID)")
    parser.add_argument("--version", default="0.1-wireless-poc",
                        help="Advertised head-unit version label")
    parser.add_argument("--video-width", type=int, default=1280)
    parser.add_argument("--video-height", type=int, default=720)
    parser.add_argument("--video-fps", type=int, default=30)
    parser.add_argument("--session-duration", type=float, default=600.0,
                        help="Seconds to keep each TCP session alive")
    parser.add_argument("--reconnect-cooldown", type=float, default=45.0,
                        help="Seconds between successive handshake attempts "
                             "to the same phone")
    return parser.parse_args(argv)


def main(argv: list = None) -> int:
    args = parse_args(argv or sys.argv[1:])
    self_ips = enumerate_self_ips()
    log(f"[+] self IPs: {sorted(self_ips)}")
    log(f"[+] listening UDP :{UDP_DISCOVERY_PORT} for 'CarlifeHost'")
    log(f"[+] handshake brand={args.brand!r} model={args.model!r} "
        f"channel={args.channel!r}")
    threads = [
        threading.Thread(target=udp_listener,
                         args=(UDP_DISCOVERY_PORT, args, self_ips),
                         daemon=True)
    ]
    for t in threads:
        t.start()
    try:
        while not _stop.is_set():
            time.sleep(0.5)
    except KeyboardInterrupt:
        _stop.set()
        log("[+] stopping")
        time.sleep(1.0)
    return 0


if __name__ == "__main__":
    sys.exit(main())
