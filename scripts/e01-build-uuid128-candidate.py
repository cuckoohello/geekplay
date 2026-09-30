#!/usr/bin/env python3
"""Build a new local ELF copy. Never uploads or starts a vehicle process."""
import hashlib
import json
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "artifacts/wireless-carplay/uuid128-builder-validation"
TOOLS = Path.home() / "Library/Android/sdk/ndk/28.2.13676358/toolchains/llvm/prebuilt/darwin-x86_64/bin"
STOCK_HASH = "10e594dff333a9b49b939439db6ac7992c23d1df1a4486894b63967dd003f952"


def main():
    stock = (ROOT / "gocsdk-original").read_bytes()
    assert hashlib.sha256(stock).hexdigest() == STOCK_HASH, "Stock identity mismatch"
    OUT.mkdir(parents=True, exist_ok=True)
    subprocess.run([
        str(TOOLS / "clang"), "--target=armv7a-linux-androideabi22", "-c",
        str(ROOT / "scripts/gocsdk-uuid128-builder.S"), "-o", str(OUT / "builder.o"),
    ], check=True)
    subprocess.run([
        str(TOOLS / "ld.lld"), "-m", "armelf_linux_eabi", "-Ttext=0x49650",
        "--entry=gocsdk_uuid128_builder", "--defsym=CsrPmemAlloc=0x19429",
        "--defsym=CsrBtPortParDefault=0x6d8fd", "--defsym=CsrMemCpy=0x6d73d",
        str(OUT / "builder.o"), "-o", str(OUT / "builder.elf"),
    ], check=True)
    subprocess.run([
        str(TOOLS / "llvm-objcopy"), "--only-section=.text", "-O", "binary",
        str(OUT / "builder.elf"), str(OUT / "builder.bin"),
    ], check=True)
    payload = (OUT / "builder.bin").read_bytes()
    assert len(payload) <= 0x58 and len(payload) % 2 == 0, "Payload exceeds approved region"
    assert stock[0xBDB54:0xBDB58] == bytes.fromhex("00 20 70 47")
    patched = bytearray(stock)
    patched[0x49650:0x496A8] = payload + bytes.fromhex("00 bf") * ((0x58 - len(payload)) // 2)
    patched[0xBDB54] = 1
    changed = [i for i, (a, b) in enumerate(zip(stock, patched)) if a != b]
    assert len(stock) == len(patched)
    assert all(0x49650 <= i < 0x496A8 or i == 0xBDB54 for i in changed)
    assert patched[0x496A8:0x496B0] == stock[0x496A8:0x496B0]
    path = ROOT / "gocsdk-spp-uuid128-v2"
    if path.exists():
        assert path.read_bytes() == patched, "Refusing to replace a different candidate"
    else:
        with path.open("xb") as output:
            output.write(patched)
        path.chmod(0o755)
    manifest = {
        "source_sha256": STOCK_HASH, "candidate": path.name,
        "candidate_sha256": hashlib.sha256(patched).hexdigest(),
        "size": len(patched), "payload_size": len(payload), "changed_bytes": len(changed),
        "primitive": "0x000f", "uuid": "00000000-deca-fade-deca-deafdecacafe",
        "uuid_order": "canonical; exact ELF SDP copy does not reverse",
        "copy": "CsrMemCpy@0x6d73c (ldrb/strb)",
    }
    (OUT / "candidate.json").write_text(json.dumps(manifest, indent=2) + "\n")
    print(json.dumps(manifest, indent=2))


if __name__ == "__main__":
    main()
