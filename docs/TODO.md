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

- Status: Pending diagnosis.
- Current behavior: valid GPS coordinates are already available, but the UI
  continues to display the locating state.
- Evidence to collect:
  - Raw location callback coordinates, provider, timestamp, accuracy, and fix
    age.
  - GPS state-machine input and output for the same callback.
  - The location payload forwarded to the active CarPlay session.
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
