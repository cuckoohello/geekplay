#!/bin/sh
set -eu

if [ "$#" -ne 1 ]; then
    echo "Usage: $0 /path/to/ICCOA+Carlink_v2.0.6.apk" >&2
    exit 64
fi

apk=$1
repo_root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
auth_dir="$repo_root/.private/auth-assets"
temp_dir=$(mktemp -d "${TMPDIR:-/tmp}/geekplay-iccoa.XXXXXX")
trap 'rm -rf "$temp_dir"' EXIT HUP INT TERM

expected_apk_sha=5d42202d5ec60a305cc75b5d1c9c7b8d3f13e511749dad40c74d103e4417ba53
expected_cert_sha=90b0a1b0d4c7e471a86bf7c7098832071750673967efc650dbe6d5a381584665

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
verify_sha "$temp_dir/ccd.data" "$expected_cert_sha"

mkdir -p "$auth_dir"
cp "$temp_dir/ccd.data" "$auth_dir/ccd.data"

echo "Prepared ICCOA certificate: $expected_cert_sha"
