# Navigation and steering-wheel controls

## Scope

This document covers the compact navigation-stream selector and configurable
Android steering-wheel key mappings. The E01-specific ordered voice-button
broadcast remains handled by `GeelyVrKeyReceiver` and is not generalized into a
cross-vendor broadcast format.

## Data flow

### Navigation stream

1. The settings row reads `navigation_audio_stream_type`.
2. Activating the row opens a single-choice dialog containing every value from
   `NavigationAudioRoute.selectableStreamTypes`.
3. Saving writes the selected stream through `AirPlayPersistence`.
4. The navigation audio test and next CarPlay media sink use the saved value.

### Steering-wheel key

1. Android sends a `KeyEvent` to the foreground Activity or active
   `MediaSession`.
2. Both paths load the same `SteeringWheelKeyMappings` snapshot.
3. The first key-down event resolves to `PREVIOUS_TRACK`, `NEXT_TRACK`, or
   `SIRI`; release and repeat events are consumed without repeating commands.
4. Media commands go through `CarPlayController.sendMedia`; Siri goes through
   `CarPlayController.requestSiri`.
5. Unmapped keys and mapped keys received while CarPlay is inactive are passed
   back to Android/OEM handling.

Mappings use the `steering_wheel_key_mappings` SharedPreferences field. Its
value is versioned JSON rather than positional or delimiter-based text.

## Default mappings

| Android key | Key code | CarPlay command |
| --- | ---: | --- |
| `KEYCODE_MEDIA_PREVIOUS` | 88 | Previous track |
| `KEYCODE_MEDIA_REWIND` | 89 | Previous track |
| `KEYCODE_MEDIA_NEXT` | 87 | Next track |
| `KEYCODE_VOICE_ASSIST` | 231 | Siri |

## Change matrix

| Area | Before | After | Reason | Impact |
| --- | --- | --- | --- | --- |
| Navigation stream UI | Streams 0-18 were rendered as 19 persistent buttons | One summary button opens a single-choice dialog | Reduce vertical space and scanning cost | Stream values and persistence remain unchanged |
| Steering-wheel input | Media key codes were compiled into `CarPlayMediaKeyMapper` | Versioned `keyCode -> command` mappings are persisted | Adapt to head units with different Android key codes | Defaults preserve existing previous/rewind/next behavior |
| Siri key input | E01 OEM broadcast was the only steering-wheel Siri route | Standard `KEYCODE_VOICE_ASSIST` is configurable alongside media keys | Support head units that expose a normal Android key event | E01 OEM broadcast remains available |
| Conflicts | Not configurable | Assigning a key to one command removes it from another | Keep routing deterministic | The most recent user assignment wins |
| Disabled/unknown input | Not configurable | A command can be unassigned; unknown keys pass through | Avoid consuming OEM controls unintentionally | Reset restores the default preset |
| Diagnostics | Only fixed media-key failures were logged | Mapped, unmapped, passed-through, and failed commands include source and key code | Make remote vehicle feedback actionable | Session diagnostic export contains routing decisions |

## Operation

### Select a navigation stream

1. Open GeekPlay Settings.
2. Open Navigation audio.
3. Activate Navigation channel.
4. Select the stream and save.
5. Use Test selected channel while CarPlay is disconnected.

Cancelling the dialog leaves the saved stream unchanged.

### Configure steering-wheel keys

1. Open GeekPlay Settings.
2. Open Steering-wheel controls.
3. Activate Previous track, Next track, or Siri.
4. Select a common Android key code, choose Not assigned, or choose Custom key
   code and enter a value from 1 to 1000.
5. Repeat for each command that needs a different vehicle key.

Reset steering-wheel mappings restores the default table above. Assigning an
already-used key code moves that key to the newly selected command.

## Validation checklist

- Navigation audio shows one compact selector instead of 19 buttons.
- Cancel keeps the old stream; Save updates it and survives process restart.
- The local navigation test uses the selected stream.
- Default previous, rewind, next, and voice-assist keys produce their expected
  commands during an active CarPlay session.
- Each mapping can be changed, disabled, and reset.
- A custom key code persists across process restart and app upgrade.
- A key reassigned between commands triggers only its latest command.
- Release and repeated-down events do not repeat track or Siri commands.
- Unmapped keys and all keys received while CarPlay is inactive are not
  consumed.
- The diagnostic report records the source, key code, command, and queue
  result.

## Known limitation

Some head units consume steering-wheel inputs in an OEM service and never
deliver an Android `KeyEvent` to applications. Those inputs require a
vehicle-specific receiver such as the existing E01 voice-button integration.
The raw OEM action and extras must be captured before adding another preset.

## Rollback

Restore the expanded stream grid in `GeekPlayActivity`, remove the steering-wheel
settings section, and revert `CarPlayMediaKeyMapper` to its fixed key-code
switch. Removing the `steering_wheel_key_mappings` preference is optional;
older builds ignore it.
