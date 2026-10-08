# Project TODO

Baseline: `feat/android-5.1-wired-carplay` at `afc4df6`

## 1. Verify navigation volume control without music ducking

- Status: Pending E01 vehicle test.
- Current behavior to verify: with navigation stream 10 selected and music
  ducking disabled, a Type-101 prompt should play directly without requesting
  Android audio focus or reducing media volume.
- Evidence to collect:
  - GeekPlay log reports `mixingMode=1`
  - GeekPlay log reports `focusGain=NONE` and `focus=not requested`
  - `dumpsys audio` contains no GeekPlay navigation focus owner
  - media and navigation volume values before and after a physical key press
- Acceptance:
  - Music level does not drop during the prompt.
  - The selected stream still carries the navigation PCM.
  - Record the physical volume-key target; direct mode intentionally does not
    influence the OEM focus owner.
  - Physical volume keys return to media stream 3 after the prompt.

## 2. Fix GPS state remaining at locating when coordinates exist

- Status: Code fixed; pending E01 vehicle validation.
- Root cause: GE13 GPS wall time can differ from Android wall time, while the
  UI used `Location.time` as its freshness clock. The CarPlay path also allowed
  invalid `(0,0)` fixes to compete by timestamp and rebuilt active NMEA from
  possibly invalid Android locations.
- Fix:
  - Use monotonic callback receipt time for freshness.
  - Reject invalid coordinates and accuracy, and prefer live GPS over network.
  - Validate and forward the receiver's original GGA/RMC pair before using the
    generated NMEA fallback.
- Vehicle procedure: `docs/GEELY-E01-GPS.md`.
- Acceptance:
  - A valid, non-stale coordinate changes the UI from locating to located.
  - The displayed state and CarPlay location payload represent the same fix.
  - Stale or invalid fixes still remain in the locating/unavailable state.

## 3. Align steering-wheel Siri with voice-control Siri

- Status: Pending protocol comparison.
- Current behavior: Siri opened from the vehicle control is not the same
  version or mode as Siri opened from voice control.
- Evidence to collect:
  - Trigger source, action type, and AirPlay/iAP2 command sequence for both
    activation paths.
  - Siri UI/mode, microphone lifecycle, and session state produced by each
    path.
  - Differences between short press, long press, and voice-control activation.
- Acceptance:
  - The command or activation-mode difference is identified from logs or
    protocol traces.
  - Steering-wheel activation uses the same intended Siri mode as voice
    control.
  - OEM voice-assistant fallback still works when CarPlay is inactive.

## 4. Replace the expanded navigation-channel grid with an on-demand selector

- Status: Code complete; pending device UI validation.
- Current behavior: the settings page renders every stream from 0 through 18
  as a button grid in `GeekPlayActivity`, consuming substantial vertical space.
- Target interaction:
  - Show the currently selected navigation stream in one compact settings row.
  - Open a modal selector only when the row is activated.
  - Highlight the current value and persist the newly selected stream.
- Implementation: `GeekPlayActivity.navigationAudioControl()` now uses the
  existing single-choice dialog pattern and keeps
  `NavigationAudioRoute.selectableStreamTypes` as the source of truth.
- Vehicle procedure: `docs/CONTROLS.md`.
- Acceptance:
  - The settings page no longer displays all 19 stream buttons at once.
  - Opening and cancelling the selector does not change the saved stream.
  - Selecting a stream updates the summary immediately and survives restart.
  - The navigation-channel test uses the newly selected value.
  - All values exposed by `NavigationAudioRoute.selectableStreamTypes` remain
    available without clipping on the E01 display.

## 5. Make steering-wheel button mappings user-configurable

- Status: Code complete for Android `KeyEvent`; pending vehicle validation.
- Current behavior:
  - `CarPlayMediaKeyMapper` hardcodes Android rewind/previous/next key codes.
  - `GeelyVrKeyReceiver` hardcodes the E01 voice-assistant broadcast event and
    short/long-press action values.
- Target interaction:
  - Provide a compact mapping summary in settings and open an on-demand editor
    to select the incoming key or OEM event and its CarPlay command.
  - Support at least previous track, next track, and Siri while allowing future
    commands to be added without another vehicle-specific receiver.
- Implementation:
  - Versioned JSON persists `keyCode -> command` mappings.
  - Activity and MediaSession inputs use the same mapping decision.
  - E01 media behavior remains the default preset; its OEM voice-button
    broadcast remains a separate compatibility path.
- Vehicle procedure: `docs/CONTROLS.md`.
- Evidence to collect:
  - Raw Android key code, action, repeat count, input device, and source.
  - OEM broadcast action and extras for steering-wheel events not delivered as
    Android key events.
  - Duplicate or conflicting mappings across the two input paths.
- Acceptance:
  - Users can add, change, disable, and reset mappings without editing code.
  - Mappings persist across process restart and app upgrade.
  - Existing E01 media and VR behavior remains the default preset.
  - Unknown or disabled inputs pass through to the OEM instead of being
    consumed.
  - Conflicting mappings are rejected or explicitly resolved in the UI.
  - Mapping decisions and rejected inputs are visible in diagnostic logs.

## 6. Isolate SurfaceView output from sender-timestamp pacing

- Status: Pending implementation and E01 A/B validation.
- Current behavior: the experimental Smooth Video switch enables both direct
  `SurfaceView` output and adaptive sender-timestamp pacing, so their effects
  cannot be measured or tuned independently.
- E01 evidence:
  - The combined mode raised matched-scenario presentation efficiency from
    49.9% to 80.6%, reduced p90 frame interval from 198.7 ms to 122.3 ms, and
    reduced process CPU ticks per second by 25.6%.
  - Adaptive pacing saturated at its 200 ms delay ceiling while 36.2% of
    rendered frames were still late.
- Target:
  - Expose independent `TextureView/SurfaceView` and `Immediate/Paced` choices.
  - Keep immediate rendering as the default until pacing meets latency limits.
  - Run `TextureView + immediate`, `SurfaceView + immediate`, and
    `SurfaceView + paced` against the same phone screen and touch trajectory.
- Acceptance:
  - SurfaceView-only benefit is quantified separately from pacing.
  - Pacing does not exceed the agreed touch-latency budget or remain pinned at
    its maximum delay.
  - Startup, background/foreground recovery, touch overlays, and decoder
    Surface detach complete without black screens or timeouts.
