# Adding a head unit to GeekPlay

A profile describes **what this head unit can do**. A platform registration supplies **how to do it**. CarPlay and CarLife consume the resulting ports and network requests; neither protocol nor the UI should branch on a model name. Start with public Android behavior, and only declare OEM capabilities supported by evidence for that vehicle.

## Add a model on an existing platform

1. Open [`vehicle-profiles/head-unit-profiles.json`](../vehicle-profiles/head-unit-profiles.json). Reuse the existing manufacturer and platform entries. Add a model entry and an exact variant with a stable `profileId` and `androidBuild` match. Use observed `Build` fields, not marketing names or a broad brand match. Include a negative match for a neighboring model or firmware.
2. Put facts at the narrowest verified level. Inheritance is manufacturer -> platform -> model -> variant. Move a fact up only when it really applies to all descendants; a missing capability in a child does not cancel an inherited one. Audio is a whole group: if a variant overrides `facts.audio`, restate the audio fields it needs. Omitted audio channels use ordinary Android routing, and do not inherit from the replaced audio group.
3. Declare only the available features. For example, E01 uses `audio.assistant = { "channel": 9, "requestFocus": true }`, `audio.phone = { "channel": 6, "requestFocus": true }`, and `audio.navigation = { "channel": 10, "requestFocus": true }`. It declares `OEM_NAVIGATION_MIXING`, `OEM_PRIVATE_SOFT_AP_CONTROL`, and `HUD_NAVIGATION`. A GE13 sibling does not receive these model facts by default. Leave unsupported capabilities out rather than copying the E01 entry as-is.
4. Run `./gradlew :vehicle-profiles:testDebugUnitTest`. `GenerateHeadUnitProfilesTask` validates the complete product catalog, including overlaps between platforms, then generates the typed Kotlin index. Do not edit or commit generated code. When the existing registration supports all declared capabilities and matches the trusted system, no platform implementation, protocol, host, or UI changes are needed.

In the catalog, use `geely.e01.ge13.gkui` as the audio/HUD/hotspot example and `byd.tang-2024.dilink-5` as the display-only example.

## Video defaults

The profile catalog supports the optional `facts.video` group. When present,
`hevcEnabledByDefault` must be a boolean. E01 declares
`"video": { "hevcEnabledByDefault": true }` at model scope because HEVC is supported
on this head unit. This is an initial preference, not a hardware-capability
gate. The group follows manufacturer -> platform -> model -> variant inheritance.
Omitting it preserves the protocol's existing default.

The host preserves the exact matched profile independently of OEM Adapter
availability. Standard Android fallback does not erase model identity or defaults.
It disables private capabilities when there is no matching implementation.

Fresh E01 settings start with HEVC enabled. The normal enable switch remains
available to turn it off; saved user choices are preserved and the AirPlay/media
plan follows them. Software HEVC retains its existing Android-version requirement.
H.264 and CarLife video behavior are unchanged.

## Microphone defaults

Catalog schema 5 adds the optional `facts.microphone` group. When present,
`wirelessPcmOnlyByDefault` must be a boolean. E01 declares
`"microphone": { "wirelessPcmOnlyByDefault": true }` at model scope. The group
follows manufacturer -> platform -> model -> variant inheritance; omitting it
keeps the protocol default, and `false` selects automatic negotiation.

CarPlay maps this preference to its existing wireless microphone encoding setting:
fresh E01 settings use `PCM_ONLY`, while other shipped profiles keep `AUTOMATIC`.
Saved user choices remain authoritative, including an explicit `AUTOMATIC` choice.
In PCM-only mode, CarPlay advertises only PCM microphone input and skips an Opus
microphone request without rejecting the playback stream. Wired CarPlay,
music/navigation output formats and CarLife behavior are unchanged.
This build-time catalog change does not change the persisted settings schema or
add a migration.

## Shared audio defaults and user choices

The catalog uses the same role model as the public `audio_outputs` settings:

```json
"audio": {
  "navigation": { "channel": 10, "requestFocus": true },
  "assistant": { "channel": 9, "requestFocus": true },
  "phone": { "channel": 6, "requestFocus": true }
}
```

Channels are optional integers from 0 through 19. The optional `media` route has
only `channel`; it does not expose a speech-focus switch. Navigation focus defaults
to enabled, allowing the common ducking strategy to work. Assistant and phone focus
default to disabled. E01 explicitly enables all three. These are initial defaults,
not capabilities or restrictions on users' experiments.

The host materializes profile defaults into `ProductSettings.audio.outputs`.
The settings codec stores the current `audio_outputs` role objects; a present route
without `channel` selects ordinary Android routing. Saved choices override defaults.
Both protocols receive the same typed model through their launch plans and media
outputs. CarPlay has separate assistant and phone streams; CarLife currently exposes
media, navigation TTS, and voice recognition, so it uses the assistant configuration
for voice recognition and has no separate phone-output stream.

`requestFocus` permits the role's strategy to request focus while active. It does
not request focus unconditionally. Standard Android navigation requests MAY_DUCK
only for DUCK; MIX never requests it. GKUI navigation supplies a MAY_DUCK hint for
both modes because its audio policy uses focus to identify navigation. The common
switch filters that hint. `NAVI_MIX_SWITCH` write/readback stays inside the GKUI
Adapter and controls mixing versus ducking; focus alone does not prove the system
switch took effect. Disabling navigation focus can prevent OEM ducking from working.
Phone and assistant request transient focus only while their streams are active.

Channel edits require a new renderer/session and are locked during connection.
Focus-only edits apply live, releasing or restoring active focus without rebuilding
audio outputs. Unrelated audio edits do not rewrite the navigation mixing switch.
Do not add old-key dual reads, pre-release migrations, or special channel-20 fallback.

## Display registration and UI regression

`facts.display.widthPixels` and `heightPixels` are an optional pair of UI regression-test dimensions.
For example, E01 registers `1920 x 720`; these values never size the real window, cap projection
resolution, or enter physical-size calibration. Omit both when no representative size is known.
The host and both protocols always use the actual measured window.

`facts.display.orientation` is separate: the common host applies `FIXED_LANDSCAPE` or
`FIXED_PORTRAIT` before starting either protocol; `ADAPTIVE` follows the user's orientation.
Omitting the display group keeps the adaptive default.

`ShippedHeadUnitProfiles.catalog` exposes the same immutable catalog used by exact build matching.
The UI contract test enumerates its optional reference sizes, exercises the home screen and every
settings category at two test densities, and also rotates adaptive profiles. Adding a registered
size therefore extends UI regression without duplicating a screen-size list in tests. Profiles
without a reference size still resolve and run normally; they do not add a size-specific UI case.

Run `./gradlew :ui-host:testDebugUnitTest` for this matrix. Test densities are regression samples,
not claims about the vehicle's actual density; device screenshots remain necessary for final
visual acceptance.

## Compatible firmware variants

An E01 firmware variant with compatible GKUI/GE13 interfaces can reuse the existing E01 adapters.
Add its exact, non-overlapping build match and a distinct variant identity to the product catalog;
no platform code should change just because the variant name differs. The host still requires
the exact shipped profile and the existing live service evidence. Do not register unverified
firmware as compatible; a real interface difference needs an explicit platform implementation.

Keep inherited capabilities at the narrowest verified scope. E01's OEM voice-key input is a model
capability, not a declaration for every Geely vehicle. A sibling model receives only the shared
platform capabilities unless its own facts explicitly declare additional implemented features.

## Vehicle type and live status

`facts.vehicle` contains the static vehicle type. Declare `type` as `ELECTRIC`, `COMBUSTION`,
or `HYBRID`; omit the whole group when unknown. E01 uses:

```json
"vehicle": {
  "type": "ELECTRIC"
}
```

`VEHICLE_STATUS` separately enables the live source. E01 currently supplies battery percentage,
estimated remaining range and charging state. The current CarPlay vehicle-status extension is
implemented for electric vehicles only; other types must not be advertised with the electric
engine code. The protocol declares GB/T DC and AC charging inlets for every supported electric
vehicle. This is the current China-market product policy, not a profile field or a user setting.
Combustion and hybrid vehicles do not receive this electric-vehicle declaration.

## Ordinary keys and platform input sources

Ordinary Android `KeyEvent` input always uses the public key adapter and shared learned mappings.
Do not declare an OEM capability just to enable ordinary media or voice keys.
`PLATFORM_VOICE_INPUT_SOURCE` and `PLATFORM_MEDIA_INPUT_SOURCE` mean that the platform must supply
an additional input source. E01 uses the ordered OEM voice broadcast and its center-key Binder
interpreter respectively. Both ordinary and private sources produce the same `VehicleInput` values.

The shared `voice_key_takeover_enabled` user setting defaults to true. When enabled, voice
activation is taken only while projection is in front and the current session owns input; when
disabled it is left to the vehicle. Settings are common to CarPlay and CarLife. A release from an
already accepted voice-key press is still delivered if focus or the switch changes, avoiding a
stuck press. Media keys keep their existing background-session behavior, except for CarPlay's
opt-in original-car Bluetooth audio mode: that session declines media keys before they are queued
so the car's AVRCP path retains control. Voice activation still follows the shared foreground rule.
No read-only OEM
diagnostics provider or diagnostics page is required for these features.

## Add a platform implementation

1. Add a `platform-*` Android module following an existing platform's Gradle setup, include it in `settings.gradle.kts`, and add it as an `implementation` dependency of `app`. Register its unique build route (brand and fingerprint namespace) through `HeadUnitPlatformRegistration`, then list the registration in `ProjectionHostApplication`. The route selects a candidate; it does not by itself grant OEM capabilities.
2. Declare supported models in the product catalog, not in the new platform module. The host matches an exact profile before calling the selected registration's `verifyRuntime()`. Verify that the profile is compatible with the implementation and supply live evidence where the capability actually needs it. Do not reject an entire matched profile because an unrelated OEM Bluetooth package is absent. Check service authenticity and Binder interface tokens at the private service boundary; report actual operation failures explicitly. `supports()` identifies the capabilities with implemented ports; `compileHeadUnitPlatformPlan` rejects unsupported declarations. Unknown vehicles use public Android behavior.
3. Materialize the existing narrow ports. Reuse Android adapters where they fit. Add new interfaces only for a real capability none of the existing ports can express. Keep vendor package names, Binder details, settings keys and radio transitions inside the platform module, not in JSON or in a protocol layer.

| Feature | Profile | Platform implementation and ownership |
| --- | --- | --- |
| Voice and call audio | `facts.audio` provides default channels and focus switches. | The common media outputs use user-configured routes and transient focus. The protocol maps traffic to assistant/phone roles; it does not assign vehicle stream numbers. |
| Existing head-unit hotspot | Declare `OEM_PRIVATE_SOFT_AP_CONTROL` only where the original hotspot can be managed. | Supply the network adapter and publish `SYSTEM_HOTSPOT`. The common host resolves `HEAD_UNIT_HOTSPOT` once for each connection. Without this adapter, the same choice uses the shared manual configuration. Protocols may supply their own Wi-Fi Direct credentials; they do not pick the hotspot backend. |
| Navigation mixing | Declare `OEM_NAVIGATION_MIXING`; `audio.navigation` supplies public channel/focus defaults. | Read/write the system choice in the adapter and verify changes by reading it back. Set `NavigationAudioAdapter.supportsPolicyReadback = true` when supported; `readPolicy()` initializes the mixing switch, and `null` means the active state is unknown. Supply the strategy's focus hint, filtered by the common user switch. GKUI's `NAVI_MIX_SWITCH` is not a schema field. |
| HUD | Declare `HUD_NAVIGATION` where the vehicle can display projection guidance. | Provide a `NavigationGuidanceSink`; GKUI uses AMap broadcast, but other platforms may deliver the same guidance differently. Without a vehicle sink, the app hides the HUD toggle. |

At session creation, the host enables route guidance only for an enabled HUD or a
bound desktop widget. Without either consumer, CarPlay does not advertise or
subscribe to route guidance, and CarLife does not request it. Adding a widget
during a session does not restart projection; navigation can appear from the
next session. Navigation voice playback is independent of this data feed.

`settings.json` is separate: it stores user choices, not vehicle capability declarations or live OEM credentials. Do not add import code for pre-release storage layouts.

## Verify before claiming support

- Test the exact match, a nearby unmatched build, and the same capability with and without its required live evidence. Use fixture profiles to test variant audio overrides or capabilities absent on another model.
- Run the platform and profile-generator tests, then `./gradlew test lint assembleDebug verifyArchitectureBoundaries`. The generator's suite can also be run with `./gradlew -p buildSrc test`.
- On the target head unit, exercise CarPlay and CarLife connection paths that the profile actually declares. Check system hotspot acquisition and restoration; call/assistant hardware volume, navigation mixing in both positions, and HUD output/clear when supported. When replacing an installed APK, compare its SHA-256 with the local file. Do not claim that an emulator or a full test pass proves an OEM audio route, controller, or display works on the vehicle.

See [the architecture overview](architecture.md) for module boundaries and the settings document contract.

## Collecting information for a new vehicle

Open **Settings -> System -> Head-unit information** and select **Copy information**.
The JSON includes the detected profile, the raw Android build fields used for matching,
and actual display/window dimensions, even when no vehicle profile matches.
It excludes device serials, network credentials
and location coordinates, and is never uploaded automatically. A copied report is
matching evidence, not a profile to import blindly or a way to enable private capabilities.

The H.265 result is an explicit hardware decoder `configure()/start()` test for the
current screen size, not an advertised capability or a sustained-playback benchmark.
Run it only while projection is disconnected. **Driving -> Location sharing** shows
location availability, coordinates, accuracy and fix age. Expired coordinates are labeled
as the previous position; the phone-sharing status is separate from
the enable switch and requires a real phone request and a successful location write.
