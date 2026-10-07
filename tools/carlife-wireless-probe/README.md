# carlife-wireless-probe

Minimal macOS/Linux head-unit mock for Baidu CarLife v4.0 wireless (hotspot)
mode. Lets a Baidu-based phone client - verified against Honor "智慧车联"
(``com.hihonor.auto`` 8.0.0.335) driving Baidu CarLife+ on Honor NTH-AN00 -
reach the "已连接车载系统" state end-to-end without a real head-unit.

## Why this exists

QEMU USB passthrough stalls the first AOA bulk-OUT frame on emulator 37.2.12
(see ``refactor(carlife): drive AOA bulk through UsbRequest async API``), so
the wired CarLife regression we had was blocked. The wireless hotspot path
avoids USB entirely and is implementable with pure sockets on the same Wi-Fi
segment as the phone.

## Protocol summary (hotspot mode)

1. Phone broadcasts ASCII ``CarlifeHost`` (11 bytes) to UDP
   ``255.255.255.255:7999`` every ~2 s while
   ``com.hihonor.auto/.carlifeplus.connect.hotspot.HotspotGuideActivity`` is
   on screen.
2. The head-unit takes the broadcast's source IP and opens seven TCP
   sockets to it. ``com.baidu.carlife.core.connect.ConnectManager``
   ``TOTAL_SOCKET = 6`` must be reached (non-DATA sockets) before the phone
   flips ``ConnectClient.setIsConnected(true)`` and shows "已连接".

   | Port | Role            | Counts toward 6-socket gate |
   | ---- | --------------- | --------------------------- |
   | 7240 | COMMAND         | yes                         |
   | 8240 | VIDEO           | yes                         |
   | 9240 | AUDIO           | yes                         |
   | 9241 | AUDIO_TTS       | yes                         |
   | 9242 | AUDIO_VR        | yes                         |
   | 9340 | TOUCH           | yes                         |
   | 9440 | DATA            | no                          |

3. On the command port (7240) frames use an 8-byte header::

       bytes[0..1] = payload length (u16 big-endian)
       bytes[2..3] = reserved
       bytes[4..7] = service type (u32 big-endian)
       bytes[8..]  = protobuf payload

   Service identifiers are the same v4.0 constants the repository already
   uses in ``CarLifeHandshake.CarLifeService``:

   | TX / RX     | Service                            | Value         |
   | ----------- | ---------------------------------- | ------------- |
   | HU -> phone | ``HU_PROTOCOL_VERSION``            | ``0x00018001``|
   | phone -> HU | ``PROTOCOL_VERSION_MATCH_STATUS``  | ``0x00010002``|
   | HU -> phone | ``HU_STATISTICS``                  | ``0x00018027``|
   | HU -> phone | ``HU_DEVICE_INFO``                 | ``0x00018003``|
   | phone -> HU | ``MOBILE_DEVICE_INFO``             | ``0x00010004``|
   | phone -> HU | ``MOBILE_AUTHENTICATION_RESULT``   | ``0x0001004b``|
   | HU -> phone | ``VIDEO_ENCODER_INIT``             | ``0x00018007``|
   | phone -> HU | ``VIDEO_ENCODER_INIT_DONE``        | ``0x00010008``|
   | HU -> phone | ``VIDEO_ENCODER_START``            | ``0x00018009``|
   | phone -> HU | ``SCREEN_ON``                      | ``0x00010018``|
   | phone -> HU | ``SRV_0x1b`` (lifecycle)           | ``0x0001001b``|

4. Once ``VIDEO_ENCODER_START`` lands and all six non-DATA sockets are
   connected, the phone streams H.264 Annex-B NAL units on port 8240 (NAL
   start code ``00 00 00 01`` with ``nal_unit_type`` 1/5/7/8).

## Running

Requires Python 3.11 or newer. UDP binding on :7999 and TCP connects to a
LAN peer may require either sudo or the system's "Local Network" entitlement
on macOS (System Settings -> Privacy & Security -> Local Network must list
your terminal). The simplest way is to run under sudo:

```
sudo python3 -u tools/carlife-wireless-probe/carlife-wireless-probe.py
```

Optional flags:

```
--brand            Advertised head-unit brand         (default ShilAPI)
--model            Advertised head-unit model         (default wireless-probe)
--channel          CarLife vehicle channel            (default 20312173, Geometry)
--video-width      HU video width in pixels           (default 1280)
--video-height     HU video height in pixels          (default 720)
--video-fps        HU video frame rate                (default 30)
--session-duration Seconds to keep each TCP session   (default 600)
```

With the phone in HotspotGuideActivity ("正在连接") on the same Wi-Fi, the
probe prints the full handshake and the first video frames arriving on port
8240. A successful run finishes with the phone displaying "已连接车载系统".

## Known-good trace excerpt

```
[tcp] -> 192.168.50.196:7240 TX HU_PROTOCOL_VERSION (98305) payload=4B
[tcp] <- 192.168.50.196:7240 RX PROTOCOL_VERSION_MATCH_STATUS (65538) payload=2B hex=08 01
[tcp] -> 192.168.50.196:7240 TX HU_STATISTICS (98343) payload=63B
[tcp] -> 192.168.50.196:7240 TX HU_DEVICE_INFO (98307) payload=65B
[tcp] -> 192.168.50.196:7240 TX VIDEO_ENCODER_INIT (98311) payload=8B
[tcp] <- 192.168.50.196:7240 RX MOBILE_DEVICE_INFO (65540) payload=346B
[tcp] <- 192.168.50.196:7240 RX MOBILE_AUTHENTICATION_RESULT (65611) payload=2B hex=08 01
[tcp] <- 192.168.50.196:7240 RX VIDEO_ENCODER_INIT_DONE (65544) payload=8B hex=08 80 0a 10 d0 05 18 1e
[hs] all capabilities received -> sending VIDEO_ENCODER_START
[tcp-VIDEO] <- 192.168.50.196:8240 1804B 00 00 07 00 14 1e e0 ... 00 00 00 01 41 ...
```

The ``00 00 00 01 41 ...`` tail is a H.264 Annex-B NAL unit (non-IDR
coded slice).
