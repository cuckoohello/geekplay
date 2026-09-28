# Geely E01 wireless CarPlay preparation

## Scope

This preparation layer keeps the existing wired CarPlay flow unchanged. It provides components that
the later E01-specific wireless controller can call after the Bluetooth/iAP2 bootstrap has been
verified on the vehicle:

1. `CarPlayBonjour` publishes `_airplay._tcp` and discovers `_carplay-ctrl._tcp`.
2. `CarPlayVpnService.attachWireless()` starts the existing AirPlay receiver on a local Wi-Fi
   address without creating a VPN or USB NCM bridge.
3. `wirelessHostAddress()` prefers a scoped IPv6 link-local address and otherwise uses the usable
   IPv4 address exposed by the hotspot, including E01's observed `ap0` address.
4. `GocSppTransport` opens E01's RESERVED `goc_spp` LocalSocket, sends the separately flushed
   12-byte Bluetooth-address handshake, and exposes an owned `BlockingDuplexByteStream`.
5. `Iap2Session.openWireless()` and `Iap2WirelessControlClient` encode the Bluetooth bootstrap,
   wireless Identification, Wi-Fi configuration, and AirPlay handoff control messages.

No current activity, settings page, or `CarPlayController` calls these components. Installing this
commit therefore preserves wired-only runtime behavior.

## Change matrix

| Component | Before | After | Reason | Wired impact |
|---|---|---|---|---|
| `CarPlayVpnService` | Could only bind AirPlay through USB NCM/VPN | Adds `attachWireless(bindAddress, ...)` | Reuse the same AirPlay session server after Wi-Fi handoff | None until called |
| Bonjour | No service publication/discovery | Adds `CarPlayBonjour` with Android NSD or interface-bound JmDNS | Advertise the receiver and find iPhone control service on the hotspot | None until constructed |
| Hotspot address | No wireless address helper | Adds IPv6/IPv4 selection helper | Bind listener and mDNS to `ap0`, not the default network | None |
| GOC SPP | No E01 Bluetooth data transport | Adds `GocSppTransport` with 12-byte address handshake | Bypass unavailable Android Framework Bluetooth | None until explicitly connected |
| Wireless iAP2 | Wired control only | Adds wireless link entry points and control codecs | Encode the E01 Bluetooth-to-Wi-Fi handoff | None until explicitly opened |
| Manifest | No multicast permission | Adds `CHANGE_WIFI_MULTICAST_STATE` | Required to retain mDNS packets on Wi-Fi | No behavior change |
| Dependencies | No JmDNS | Adds `org.jmdns:jmdns:3.6.3` | Interface-bound mDNS on Android 5.1 | APK dependency only |

## Future data flow

```text
GOC SPP LocalSocket
  -> wireless iAP2 bootstrap
  -> receive AA00 / complete MFi
  -> provide existing ap0 SSID, password, channel, and host address
  -> CarPlayBonjour.start(useInterfaceMdns = true)
  -> CarPlayVpnService.attachWireless(ap0 address, ...)
  -> iPhone connects to AirPlay
  -> type-130 tunnel ready
  -> close Bluetooth bootstrap
```

The first three steps have isolated implementations but are not connected to an Activity or
controller, and none has been validated on the vehicle. The upstream Android Framework Bluetooth
and Wi-Fi P2P paths must not be enabled on E01.

## Vehicle-side configuration

No TCC, Viking, Monad, cloud, or firmware configuration is required.

Before the future wireless integration test, a human must configure the E01 system hotspot and
record these values from the vehicle UI:

| Field | Target value | Verification |
|---|---|---|
| Hotspot state | Enabled | `ap0` is UP |
| SSID | Stable, user-recorded value | iPhone can see the hotspot |
| Security | WPA2 or the actual vehicle setting | Matches iAP2 Wi-Fi configuration |
| Password | User-recorded value | iPhone can join manually |
| Channel | Observed value, otherwise `0`/auto | Verify with vehicle diagnostics if exposed |
| Host address | E01 observed `192.168.43.1` unless firmware differs | `ip addr show ap0` |

Do not put the password into source code, diagnostics, or issue reports. A later settings flow must
store it only in application-private storage.

## Verification

Local build verification:

```sh
ANDROID_HOME="$HOME/Library/Android/sdk" \
ANDROID_SDK_ROOT="$HOME/Library/Android/sdk" \
./gradlew \
  :common:testDebugUnitTest \
  :shared:testDebugUnitTest \
  :common:lintDebug \
  :shared:lintDebug \
  :mobile:lintDebug \
  :mobile:assembleDebug
```

Runtime acceptance, after an explicit wireless test build exists:

1. Confirm `gocsdk` has one stable PID and original HFP/A2DP work.
2. Confirm `ap0` is UP and has a non-loopback IPv4 or scoped IPv6 address.
3. Connect `GocSppTransport` with the paired iPhone MAC, confirm the handshake is separate, then
   close it and verify original Bluetooth remains healthy.
4. Open the wireless iAP2 session and stop after `AA00`; do not send Wi-Fi credentials or run MFi
   until the link and target channel are proven.
5. Start Bonjour with the `ap0` address and verify `_airplay._tcp` is visible from the iPhone.
6. Call `attachWireless()` with the same address and verify port 7000 listens only on that address.
7. Confirm an iPhone control-service discovery and probe event is redacted through
   `diagnosticSummary()`.
8. Close Bonjour and detach the listener; confirm the listener port and multicast lock are gone.

## Stop and rollback

Stop before MFi, Wi-Fi credential transmission, or AirPlay pairing when any of these occurs:

- `goc_spp` is unavailable, the target iPhone MAC is uncertain, or GOC restarts;
- `ap0` is absent, the hotspot password is unknown, or mDNS is blocked;
- original HFP/A2DP is interrupted.

Runtime rollback is `CarPlayBonjour.close()` followed by `CarPlayVpnService.detach()`. If original
Bluetooth does not recover, restart the original Bluetooth service or the head unit. Code rollback
is `git revert <wireless-prep-commit>` or deletion of the feature branch.
