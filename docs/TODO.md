# Project TODO

Baseline: `feat/android-5.1-wired-carplay` at `9c2c244`

## 1. Verify navigation volume control without music ducking

- Status: Pending E01 vehicle test.
- Current behavior to verify: with navigation stream 10 selected and music
  ducking disabled, a Type-101 prompt should retain the Alfus routing focus
  without reducing media volume.
- Evidence to collect:
  - `NAVI_MIX_SWITCH=0`
  - focus request granted with `MAY_DUCK`
  - `alfusActiveStream=10` during the prompt
  - media and navigation volume values before and after a physical key press
- Acceptance:
  - Music level does not drop during the prompt.
  - Physical volume keys change stream 10 while the prompt is active.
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
