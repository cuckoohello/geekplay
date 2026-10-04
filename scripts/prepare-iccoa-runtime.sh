#!/bin/sh
set -eu

if [ "$#" -ne 1 ]; then
    echo "Usage: $0 /path/to/ICCOA+Carlink_v2.0.6.apk" >&2
    exit 64
fi

apk=$1
repo_root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
auth_dir="$repo_root/.private/auth-assets"
runtime_dir="$repo_root/.private/iccoa-runtime/jniLibs/arm64-v8a"
temp_dir=$(mktemp -d "${TMPDIR:-/tmp}/geekplay-iccoa.XXXXXX")
trap 'rm -rf "$temp_dir"' EXIT HUP INT TERM

expected_apk_sha=5d42202d5ec60a305cc75b5d1c9c7b8d3f13e511749dad40c74d103e4417ba53
expected_cert_sha=90b0a1b0d4c7e471a86bf7c7098832071750673967efc650dbe6d5a381584665
expected_original_runtime_sha=d9315ceec6ff370531886250af2689e3b40074ee3ca94ea1c6b3378c6af8897e
expected_patched_runtime_sha=0f2ca8ca7201f08a1f36f89e30b54331343f8e7e7ac76dd7463944f82b28996a

sha256() {
    shasum -a 256 "$1" | awk '{print $1}'
}

verify_sha() {
    file=$1
    expected=$2
    actual=$(sha256 "$file")
    if [ "$actual" != "$expected" ]; then
        echo "Unexpected SHA-256 for $file: $actual" >&2
        exit 65
    fi
}

verify_sha "$apk" "$expected_apk_sha"
unzip -p "$apk" assets/ccd.data > "$temp_dir/ccd.data"
unzip -p "$apk" lib/arm64-v8a/libovmsink.so > "$temp_dir/libovmsink-original.so"
verify_sha "$temp_dir/ccd.data" "$expected_cert_sha"
verify_sha "$temp_dir/libovmsink-original.so" "$expected_original_runtime_sha"

symbol_count=$(LC_ALL=C grep -ao '__register_atfork' "$temp_dir/libovmsink-original.so" | wc -l | tr -d ' ')
if [ "$symbol_count" != "1" ]; then
    echo "Expected one __register_atfork symbol, found $symbol_count" >&2
    exit 65
fi

# GE13 Android 5.1 exports pthread_atfork but not API 23's __register_atfork.
# Both return int and accept the same first three callbacks; AArch64 ignores the extra DSO argument.
perl -0777 -pe 's/__register_atfork/pthread_atfork\x00\x00\x00/g' \
    "$temp_dir/libovmsink-original.so" > "$temp_dir/libovmsink.so"
verify_sha "$temp_dir/libovmsink.so" "$expected_patched_runtime_sha"

mkdir -p "$auth_dir" "$runtime_dir"
cp "$temp_dir/ccd.data" "$auth_dir/ccd.data"
cp "$temp_dir/libovmsink.so" "$runtime_dir/libovmsink.so"

echo "Prepared ICCOA certificate: $expected_cert_sha"
echo "Prepared ICCOA API 21 runtime: $expected_patched_runtime_sha"
