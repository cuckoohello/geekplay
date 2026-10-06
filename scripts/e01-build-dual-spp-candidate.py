#!/usr/bin/env python3
"""Build a local unified-service gocsdk copy. Never uploads or starts it."""

import argparse
import hashlib
import json
from pathlib import Path
import subprocess


ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "artifacts/wireless-carplay/unified-spp-service-validation"
TOOLS = (
    Path.home()
    / "Library/Android/sdk/ndk/28.2.13676358/toolchains/llvm/prebuilt/darwin-x86_64/bin"
)
STOCK_HASH = "10e594dff333a9b49b939439db6ac7992c23d1df1a4486894b63967dd003f952"
READER_REMAINING_START = 0x3559E
READER_REMAINING_END = 0x355A2
READER_THRESHOLD_START = 0x355B0
READER_THRESHOLD_END = 0x355B2
READER_TAIL_START = 0x355C8
READER_TAIL_END = 0x3560A
CALLER_START = 0x468A0
CALLER_END = 0x468B8
LOG_PATCH_START = 0x468D4
LOG_PATCH_END = 0x468D8
BUILDER_START = 0x49650
BUILDER_END = 0x496A8
FEATURE_GATE = 0xBDB54


def run(*arguments: str) -> None:
    subprocess.run([str(argument) for argument in arguments], check=True)


def text_payload(elf: Path, output: Path) -> bytes:
    run(
        TOOLS / "llvm-objcopy",
        "--only-section=.text",
        "-O",
        "binary",
        elf,
        output,
    )
    return output.read_bytes()


def symbol_address(elf: Path, name: str) -> int:
    result = subprocess.run(
        [str(TOOLS / "llvm-nm"), "--defined-only", "--numeric-sort", str(elf)],
        check=True,
        capture_output=True,
        text=True,
    )
    for line in result.stdout.splitlines():
        fields = line.split()
        if fields and fields[-1] == name:
            return int(fields[0], 16)
    raise AssertionError(f"Missing symbol {name} in {elf}")


def padded(payload: bytes, size: int) -> bytes:
    assert len(payload) <= size and len(payload) % 2 == 0
    return payload + bytes.fromhex("00 bf") * ((size - len(payload)) // 2)


def build(stock_path: Path) -> dict[str, object]:
    stock = stock_path.read_bytes()
    assert hashlib.sha256(stock).hexdigest() == STOCK_HASH, "Stock identity mismatch"
    OUT.mkdir(parents=True, exist_ok=True)

    immediates_object = OUT / "reader-immediates.o"
    run(
        TOOLS / "clang",
        "--target=armv7a-linux-androideabi22",
        "-c",
        ROOT / "scripts/gocsdk-spp-reader-immediates.S",
        "-o",
        immediates_object,
    )
    immediates_payload = text_payload(immediates_object, OUT / "reader-immediates.bin")
    remaining_size = READER_REMAINING_END - READER_REMAINING_START
    threshold_size = READER_THRESHOLD_END - READER_THRESHOLD_START
    assert len(immediates_payload) == remaining_size + threshold_size

    reader_object = OUT / "unified-reader.o"
    reader_elf = OUT / "unified-reader.elf"
    run(
        TOOLS / "clang",
        "--target=armv7a-linux-androideabi22",
        "-c",
        ROOT / "scripts/gocsdk-spp-unified-reader.S",
        "-o",
        reader_object,
    )
    run(
        TOOLS / "ld.lld",
        "-m",
        "armelf_linux_eabi",
        f"-Ttext=0x{READER_TAIL_START:x}",
        "--entry=gocsdk_unified_reader_tail",
        "--defsym=ParseBluetoothAddress=0x33961",
        "--defsym=CsrPmemAlloc=0x19429",
        "--defsym=CsrBtPortParDefault=0x6d8fd",
        reader_object,
        "-o",
        reader_elf,
    )
    reader_payload = text_payload(reader_elf, OUT / "unified-reader.bin")
    standard_builder = symbol_address(reader_elf, "gocsdk_standard_spp_builder")
    assert READER_TAIL_START < standard_builder < READER_TAIL_END
    assert len(reader_payload) == READER_TAIL_END - READER_TAIL_START

    builder_object = OUT / "dual-builder.o"
    builder_elf = OUT / "dual-builder.elf"
    run(
        TOOLS / "clang",
        "--target=armv7a-linux-androideabi22",
        "-c",
        ROOT / "scripts/gocsdk-spp-dual-builder.S",
        "-o",
        builder_object,
    )
    run(
        TOOLS / "ld.lld",
        "-m",
        "armelf_linux_eabi",
        f"-Ttext=0x{BUILDER_START:x}",
        "--entry=gocsdk_dual_profile_builder",
        f"--defsym=GocStandardSppBuilder=0x{standard_builder | 1:x}",
        "--defsym=CsrPmemAlloc=0x19429",
        "--defsym=CsrBtPortParDefault=0x6d8fd",
        "--defsym=CsrMemCpy=0x6d73d",
        builder_object,
        "-o",
        builder_elf,
    )
    builder_payload = text_payload(builder_elf, OUT / "dual-builder.bin")
    assert len(builder_payload) <= BUILDER_END - BUILDER_START

    caller_object = OUT / "profile-caller.o"
    caller_elf = OUT / "profile-caller.elf"
    run(
        TOOLS / "clang",
        "--target=armv7a-linux-androideabi22",
        "-c",
        ROOT / "scripts/gocsdk-spp-profile-caller.S",
        "-o",
        caller_object,
    )
    run(
        TOOLS / "ld.lld",
        "-m",
        "armelf_linux_eabi",
        f"-Ttext=0x{CALLER_START:x}",
        "--entry=gocsdk_profile_caller_patch",
        f"--defsym=GocDualProfileBuilder=0x{BUILDER_START | 1:x}",
        caller_object,
        "-o",
        caller_elf,
    )
    caller_payload = text_payload(caller_elf, OUT / "profile-caller.bin")
    log_offset = symbol_address(caller_elf, "gocsdk_profile_log_patch") - CALLER_START
    assert log_offset == CALLER_END - CALLER_START
    assert len(caller_payload) - log_offset == LOG_PATCH_END - LOG_PATCH_START

    assert stock[READER_THRESHOLD_START:READER_THRESHOLD_END] == bytes.fromhex("0b 28")
    assert stock[LOG_PATCH_START:LOG_PATCH_END] == bytes.fromhex("cd f8 00 90")
    assert stock[FEATURE_GATE:FEATURE_GATE + 4] == bytes.fromhex("00 20 70 47")
    patched = bytearray(stock)
    patched[READER_REMAINING_START:READER_REMAINING_END] = (
        immediates_payload[:remaining_size]
    )
    patched[READER_THRESHOLD_START:READER_THRESHOLD_END] = (
        immediates_payload[remaining_size:]
    )
    patched[READER_TAIL_START:READER_TAIL_END] = reader_payload
    patched[CALLER_START:CALLER_END] = caller_payload[:log_offset]
    patched[LOG_PATCH_START:LOG_PATCH_END] = caller_payload[log_offset:]
    patched[BUILDER_START:BUILDER_END] = padded(
        builder_payload,
        BUILDER_END - BUILDER_START,
    )
    patched[FEATURE_GATE] = 1

    allowed_ranges = (
        range(READER_REMAINING_START, READER_REMAINING_END),
        range(READER_THRESHOLD_START, READER_THRESHOLD_END),
        range(READER_TAIL_START, READER_TAIL_END),
        range(CALLER_START, CALLER_END),
        range(LOG_PATCH_START, LOG_PATCH_END),
        range(BUILDER_START, BUILDER_END),
    )
    changed = [index for index, pair in enumerate(zip(stock, patched)) if pair[0] != pair[1]]
    assert len(stock) == len(patched)
    assert all(
        any(index in allowed for allowed in allowed_ranges) or index == FEATURE_GATE
        for index in changed
    )
    assert (
        patched[READER_REMAINING_END:READER_THRESHOLD_START]
        == stock[READER_REMAINING_END:READER_THRESHOLD_START]
    )
    assert (
        patched[READER_THRESHOLD_END:READER_TAIL_START]
        == stock[READER_THRESHOLD_END:READER_TAIL_START]
    )
    assert patched[READER_TAIL_END:READER_TAIL_END + 8] == stock[
        READER_TAIL_END:READER_TAIL_END + 8
    ]
    assert patched[CALLER_END:CALLER_END + 8] == stock[CALLER_END:CALLER_END + 8]
    assert patched[BUILDER_END:BUILDER_END + 8] == stock[BUILDER_END:BUILDER_END + 8]

    candidate = OUT / "gocsdk-spp-unified-v3"
    candidate.write_bytes(patched)
    candidate.chmod(0o755)
    manifest = {
        "source": str(stock_path),
        "source_sha256": STOCK_HASH,
        "candidate": str(candidate),
        "candidate_sha256": hashlib.sha256(patched).hexdigest(),
        "size": len(patched),
        "changed_bytes": len(changed),
        "reader_immediates_size": len(immediates_payload),
        "reader_tail_size": len(reader_payload),
        "standard_builder_address": f"0x{standard_builder:x}",
        "caller_payload_size": log_offset,
        "log_payload_size": len(caller_payload) - log_offset,
        "dual_builder_payload_size": len(builder_payload),
        "handshake": "service(1) + uppercase ASCII Bluetooth address(12)",
        "services": {"1": "iAP2 UUID128", "2": "standard SPP UUID16 0x1101"},
        "service_storage": "CsrBtDeviceAddr padding +5; caller clears before later use",
        "legacy_compatibility": "none; APK and gocsdk must be upgraded together",
        "changed_ranges": [
            f"0x{READER_REMAINING_START:x}..0x{READER_REMAINING_END - 1:x}",
            f"0x{READER_THRESHOLD_START:x}..0x{READER_THRESHOLD_END - 1:x}",
            f"0x{READER_TAIL_START:x}..0x{READER_TAIL_END - 1:x}",
            f"0x{CALLER_START:x}..0x{CALLER_END - 1:x}",
            f"0x{LOG_PATCH_START:x}..0x{LOG_PATCH_END - 1:x}",
            f"0x{BUILDER_START:x}..0x{BUILDER_END - 1:x}",
            f"0x{FEATURE_GATE:x}",
        ],
    }
    (OUT / "candidate.json").write_text(json.dumps(manifest, indent=2) + "\n")
    return manifest


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--stock",
        type=Path,
        default=ROOT / "gocsdk-original",
        help="Exact stock gocsdk; SHA-256 is enforced",
    )
    arguments = parser.parse_args()
    print(json.dumps(build(arguments.stock.resolve()), indent=2))


if __name__ == "__main__":
    main()
