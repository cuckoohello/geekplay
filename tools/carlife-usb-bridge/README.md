# carlife-usb-bridge

A tiny macOS libusb helper that bridges a Baidu CarLife AOA accessory to a
TCP socket. The bridge exists so that the GeekPlay Android app running inside
the Android emulator can speak the CarLife v4.0 protocol without going through
QEMU's USB passthrough path, which currently stalls the first bulk-OUT header
on the emulator 37.2.12 build.

## What it does

1. Opens the Honor AOA accessory (default `18d1:2d01`) via libusb.
2. Detaches any kernel driver and claims interface 0.
3. Listens on `127.0.0.1:16363` (one client at a time).
4. Forwards each TCP write to the AOA bulk OUT endpoint and each AOA bulk IN
   read back to the TCP client.

The bridge enforces two guard rails that mirror `AoaWriteTransport` on the
phone side:

- Writes are split into separate libusb transfers whenever the client's TCP
  write boundary matches a frame boundary. Any single TCP write larger than
  `BULK_CHUNK_BYTES` is split by the bridge.
- Reads are performed with a 500 ms timeout so the TCP peer sees a steady
  trickle of frames instead of a single huge chunk.

## Build

Requires Homebrew `libusb`:

```
brew install libusb
make
```

## Run

```
./carlife-usb-bridge               # 18d1:2d01, port 16363
./carlife-usb-bridge 0x18d1 0x2d01 16363
```

Expose the bridge to the emulator via adb:

```
adb -s emulator-5582 reverse tcp:16363 tcp:16363
```

Then set `BuildConfig.CARLIFE_BRIDGE=1` for the GeekPlay debug build.
