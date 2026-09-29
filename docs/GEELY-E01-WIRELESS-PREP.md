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
6. The AirPlay type-130 receiver decrypts the iAP DataStream and can expose an owned
   `BlockingDuplexByteStream` to a future, explicitly registered tunnel relay.
7. `AirPlayIapRelayController` can be enabled from the GeekPlay settings UI to register that relay,
   open `Iap2Session.openTunnel()`, and monitor the negotiated link without sending control data.

The relay setting defaults to disabled. Without explicit opt-in, an iPhone-proposed type-130 stream
is decoded only to the default no-op `MediaSink.onIapMessage()` callback. When enabled, the
controller negotiates and drains the tunnel session but deliberately sends no Identification, MFi,
Wi-Fi, or CarPlay control messages. Installing this preparation therefore preserves wired-only
runtime behavior by default.

## Change matrix

| Component | Before | After | Reason | Wired impact |
|---|---|---|---|---|
| `CarPlayVpnService` | Could only bind AirPlay through USB NCM/VPN | Adds `attachWireless(bindAddress, ...)` | Reuse the same AirPlay session server after Wi-Fi handoff | None until called |
| Bonjour | No service publication/discovery | Adds `CarPlayBonjour` with Android NSD or interface-bound JmDNS | Advertise the receiver and find iPhone control service on the hotspot | None until constructed |
| Hotspot address | No wireless address helper | Adds IPv6/IPv4 selection helper | Bind listener and mDNS to `ap0`, not the default network | None |
| GOC SPP | No E01 Bluetooth data transport | Adds `GocSppTransport` with 12-byte address handshake | Bypass unavailable Android Framework Bluetooth | None until explicitly connected |
| Wireless iAP2 | Wired control only | Adds wireless link entry points and control codecs | Encode the E01 Bluetooth-to-Wi-Fi handoff | None until explicitly opened |
| AirPlay type-130 | Unsupported data stream | Adds encrypted iAP DataStream receiver and optional relay callback | Provide the post-handoff iAP2 transport seam | No relay is registered while the setting remains off |
| Relay controller | No owner for the optional callback | Registers only when the saved UI setting is enabled; owns one tunnel session and unregisters before teardown | Make the AirPlay-to-iAP2 seam exercisable without the full wireless stack | Disabled by default; sends no application messages |
| Relay UI | No user control | Adds Settings > Wireless preparation > AirPlay iAP relay (experimental) | Require explicit human opt-in | Applies to the next connection |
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
  -> iPhone SETUP type 130 with the CarPlay iAP UUID
  -> encrypted APTransport `comm` records enter IapTunnel
  -> enabled CarPlayController registers the relay handler
  -> AirPlayIapRelayController opens Iap2Session.openTunnel()
  -> link reaches READY and incoming message IDs are drained without payload logging
  -> future E01 controller replaces the monitor with Iap2WirelessControlClient
  -> close Bluetooth bootstrap
```

The first three steps have isolated implementations but are not connected to the production
Activity/controller. The separate diagnostic APK can now exercise the bootstrap up to AA00;
only the local-socket/address-write stage has been demonstrated on the vehicle, as detailed below.
The upstream Android Framework Bluetooth and Wi-Fi P2P paths must not be enabled on E01.

The type-130 listener derives its read key from the verified AirPlay shared secret and the stream
`seed`; it retains at most one 4 MiB APTransport package plus one encrypted frame and rejects
invalid package lengths. Its outbound direction waits for both the iPhone data connection and the
encrypted AirPlay event channel before sending `iAPSendMessage`. No iAP payload bytes, hotspot
passwords, or pairing material are emitted by its diagnostics.

The current relay controller is transport-only. It does not make wireless CarPlay functional by
itself, and it must not be treated as proof that Bluetooth bootstrap, Wi-Fi handoff, or CarPlay
control is complete.

## Vehicle-side configuration

No TCC, Viking, Monad, cloud, or firmware configuration is required.

Relay setting:

| Field | Path | Normal value | Vehicle test value | Verification |
|---|---|---|---|---|
| AirPlay iAP relay | GeekPlay > Settings > Wireless preparation | Off | On only for the controlled type-130 test | Next connection logs `AirPlay iAP relay registered in transport-only mode` |
| Preference key | `xcertplay_airplay/airplay_iap_relay_enabled` | `false` | `true` | Diagnostic report shows `AirPlay iAP relay: enabled (transport only)` |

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

The shared test suite includes the type-130 checks: fragmented encrypted `comm` delivery, invalid
package-length termination, bounded bridge reads, event-channel outbound iAP delivery, default
sink behavior, delayed relay attachment after the RTSP `SETUP` response is written, single-session
relay ownership, duplicate rejection, and teardown. The common test suite verifies that the UI
setting defaults off, persists, and is present in both supported languages.

Runtime acceptance, after an explicit wireless test build exists:

1. Confirm the `gocsdk` process tree is stable with one controller owner and original HFP/A2DP work.
2. Confirm `ap0` is UP and has a non-loopback IPv4 or scoped IPv6 address.
3. Connect `GocSppTransport` with the paired iPhone MAC, confirm the handshake is separate, then
   close it and verify original Bluetooth remains healthy.
4. Open the wireless iAP2 session and stop after `AA00`; do not send Wi-Fi credentials or run MFi
   until the link and target channel are proven.
5. Start Bonjour with the `ap0` address and verify `_airplay._tcp` is visible from the iPhone.
6. Call `attachWireless()` with the same address and verify port 7000 listens only on that address.
7. Confirm an iPhone control-service discovery and probe event is redacted through
   `diagnosticSummary()`.
8. Turn on the relay setting, reconnect, and confirm
   `AirPlay iAP relay registered in transport-only mode`.
9. Confirm type-130 `SETUP` returns a nonzero `dataPort`, followed by
   `AirPlay iAP relay tunnel accepted` and `AirPlay iAP relay link ready`.
10. Confirm no Identification, MFi, Wi-Fi credential, or CarPlay start-session message is sent by
    the transport-only monitor.
11. Send a malformed type-130 package in the isolated test environment and verify that only the
   AirPlay session closes without process restart or unbounded memory growth.
12. Turn the relay setting off, reconnect, and confirm `AirPlay iAP relay disabled`.
13. Close Bonjour and detach the listener; confirm the AirPlay listener, type-130 listener, and
    multicast lock are gone.

Stock E01 finding (2026-09-28): this firmware runs the vendor Java bridge over
`/dev/goc_serial` and does not create `/dev/socket/goc_spp`. The source-confirmed vendor commands
`AT#SP\r\n` and `AT#SP<12-hex-address>\r\n` both reached `ON_CONNECT_SPP`, but no `SPC` success
indication or local data socket followed. `AT#SY\r\n` reported `SR00` through `SR80`, so all SPP
instances remained disconnected.

A later approved temporary `/data/local/tmp/gocsdk-spp` copy enabled the native SPP gate at
offset `0xBDB54` (`00` to `01`), created the socket, and allowed HFP/A2DP to reconnect. The probe
completed the 12-byte local address write, then failed with `IOException` during link readiness.
The old marker log meant asynchronous worker startup, so marker write completion and native
RFCOMM connection are unproven. AA00 was not received. Step 3 is partially demonstrated; step 4
has not passed. The stock ELF and init process were restored, with final Bluetooth-profile
verification incomplete when the car disconnected. See the
[updated probe runbook](GEELY-E01-WIRELESS-PROBE.md#next-vehicle-run-checklist) for the enhanced
local diagnostics, concurrent SPP-event capture, and exact rollback checks.

A second `gocsdk-spp` was generated and tested on 2026-09-29. It retains the gate change and
attempts to replace the outgoing request builder with primitive `0x0016` for
`00000000-deca-fade-deca-deafdecacafe`; its SHA-256 is
`73363b33c6c4090144d80dec85d51df466d9f62175409ec82acdfe052ff113f4`.
Runtime evidence and matching Synergy headers proved this patch invalid: UUID128 connect is
primitive `0x000F`, while `0x0016` is `CSR_BT_SPP_AUDIO_ACCEPT_CONNECT_RES`. A bounded attempt
completed the address and marker writes, then received `ECONNRESET` while the SPP worker was
replaced. Follow-up exact-ELF/isolated execution identifies unaligned STM at `0x4968A` as a
reproducible SIGBUS before the builder returns. The target's SPP/SDP path copies UUID bytes
unchanged, so the earlier advice to reverse them was incorrect. Candidate v2 uses byte-safe copy
and primitive `0x0F`; see [v2 validation](GOCSDK-UUID128-V2-VALIDATION.md).
Do not issue another connection request with the old SHA. See the
[patch manifest](GOCSDK-CARPLAY-UUID128-PATCH.md) and
[runtime evidence](../artifacts/wireless-carplay/uuid128-run-20260929/summary.md).

## Stop and rollback

Stop before MFi, Wi-Fi credential transmission, or AirPlay pairing when any of these occurs:

- `goc_spp` is unavailable, the target iPhone MAC is uncertain, or GOC restarts;
- `ap0` is absent, the hotspot password is unknown, or mDNS is blocked;
- the relay accepts more than one concurrent tunnel or emits any application-level control frame;
- original HFP/A2DP is interrupted.

Runtime rollback is `CarPlayBonjour.close()` followed by `CarPlayVpnService.detach()`. If original
Bluetooth does not recover, restart the original Bluetooth service or the head unit. Code rollback
is `git revert <relay-controller-ui-commit>`, then `git revert bd5297d` if the type-130 receiver
must also be removed. The UI-only rollback is to turn off Settings > Wireless preparation >
AirPlay iAP relay and reconnect.

For the isolated vendor SPP command test, rollback is the exact command `AT#SH\r\n` written to
`/dev/goc_serial`. Do not send raw iAP2 bytes over that shared, line-delimited command channel.
