# Adding a head unit to GeekPlay

Start with the target firmware, the closest build that must not match, and the capabilities you can exercise on that vehicle. The [integration specification](../specs/vehicle-integration.md) defines acceptance. The [model index](../specs/vehicles/README.md) records the shipped profiles and their evidence.

## Add a model on an existing platform

1. Add the model and a stable `profileId` for its firmware variant to the [catalog](../vehicle-profiles/head-unit-profiles.json). Reuse existing manufacturer and platform entries. Include only observed Android Build selectors. A firmware variant that shares working platform interfaces can reuse the platform registration.
2. Put each fact at its narrowest verified scope. Groups inherit in manufacturer → platform → model → variant order. An explicit `facts.audio` replaces the whole audio group. A capability has one declaring level per resolved variant. The generator rejects unknown fields, missing parents, duplicate identities and overlapping selectors.
3. Add a positive and a neighboring negative case to the [shipped profile tests](../vehicle-profiles/src/test/java/com/geekplay/vehicle/profiles/ShippedHeadUnitProfilesTest.kt). Build the catalog from JSON. Keep generated Kotlin under `build/`.

## Shared audio defaults and user choices

Use `facts.audio` for initial output routes and focus preferences. Populate the complete group when overriding it. The protocol maps phone media to semantic roles, and the platform compiles the effective route for the current session. Hardware mixing needs a platform implementation with verifiable readback. Test a rejected write and an unreadable or mismatched result. See the [shared settings and mixing specification](../specs/settings-media.md#导航时音乐) and the [E01 example](../specs/vehicles/geely-e01.md).

## Display registration and UI regression

Supply `facts.display.widthPixels` and `heightPixels` as a pair if a reference size is known. Set `orientation` independently to `FIXED_LANDSCAPE`, `FIXED_PORTRAIT` or `ADAPTIVE`. The host measures the actual window for layout and projection. `facts.video` can supply protocol-specific quality defaults and an initial HEVC preference. Verify decoder support with actual output on the target hardware.

### UI acceptance viewport matrix

A catalog reference size automatically participates in the home and settings regression. Adaptive profiles add the rotated size. Use the [UI acceptance matrix](../specs/ui-design.md#分辨率与-dpi-验收矩阵) to select densities and pages. Record the actual device density and usable window for the hardware run.

## Add a platform implementation

1. Add an isolated `platform-*` module, include it in `settings.gradle.kts`, and declare it as an application dependency. Register its unique build route (brand and fingerprint namespace) in the [application composition root](../app/src/main/java/com/geekplay/ProjectionHostApplication.kt).
2. Implement `HeadUnitPlatformRegistration`. `verifyRuntime()` receives an exact profile. Check evidence per capability and verify service authenticity and interface tokens at the private interface boundary. `supports()` describes implemented ports. `materialize()` supplies the selected ports and their owners. Keep package names, vendor commands and radio restoration in that module. [Platform contract](../platform-host/src/main/java/com/geekplay/platform/host/HeadUnitPlatform.kt)
3. Test absent evidence and partial failure alongside the working path. Once an adapter acquires a resource it retains responsibility for restoring it. Ordinary Android keys use the shared mapping. Platforms may provide an additional input source that emits the same `VehicleInput` values. Route a release for an accepted press even if focus changes before the button is released. [Input contract](../vehicle-domain/src/main/java/com/geekplay/vehicle/input/VehicleInput.kt) · [Voice and media acceptance](../specs/voice-and-media-controls.md)

| Capability | Adapter responsibility |
| --- | --- |
| Network | Provide the platform's network factory and head-unit hotspot mode. Publish actual credentials and interface addresses, validate reuse, and report restoration failures. |
| HUD | Supply a `NavigationGuidanceSink` when declared. Subscribe for an enabled consumer and clear guidance when the session ends. |
| Vehicle status | Declare static vehicle type in `facts.vehicle`. Gate the live status source separately. Validate reading age, range and availability in the adapter. CarPlay advertises EV and GB/T connector data for the supported electric-vehicle path. |
| Vehicle controls | Expose typed availability and outcomes. Before allowing a lighting change, verify power state. Read back the result before confirming it in the UI. |

## Verify before claiming support

Run the generator and affected modules. Exercise each declared capability with the actual firmware and supported phone/transport combination. Record firmware, API, connection method, observed result and installed APK hash in the evidence for that model. [Device evidence](../specs/vehicle-integration.md#交付与证据)

```sh
./gradlew -p buildSrc test --tests '*GenerateHeadUnitProfilesTaskTest'
./gradlew :vehicle-profiles:testDebugUnitTest :platform-host:testDebugUnitTest verifyArchitectureBoundaries
./gradlew :app:testDebugUnitTest --tests '*ShippedHeadUnitRoutingTest'
```

## Collecting information for a new vehicle

Open the head-unit check from Settings → System. Record the build fields used by the selector, actual display/window dimensions and the observed capability state. Pair this with a redacted session log when a phone connection is relevant. Keep raw traces, vehicle identifiers, credentials and location coordinates out of the public catalog. [Diagnostics and export](../specs/operations.md)
