# Geely E01 steering VR to Siri

## Scope

This integration routes the GE13/E01 steering-wheel VR key to iPhone Siri only
while an authenticated CarPlay projection is in the foreground. At all other
times, the OEM voice assistant remains responsible for the key.

The firmware evidence is documented in
`/Users/bytedance/Projects/xcertplay/docs/evidence/steering-vr-key.md`:

- physical VR key `591` becomes
  `ecarx.intent.action.ECARX_KEY_RVOICEASSIST_EVENT`;
- XCInputService sends it as an ordered broadcast;
- the OEM voice receiver has default priority `0`.

No system package, root setting, phone-call key, or OEM receiver is modified.

## Data flow

```text
Steering VR key
  -> XCInputService ordered RVOICEASSIST broadcast
  -> GeelyVrKeyReceiver (priority 1000)
  -> foreground + active CarPlay session gate
  -> CarPlayController.requestSiri()
  -> AirPlaySession requestSiri event commands
  -> iPhone Siri
```

`AirPlaySession.invokeSiri()` already provides the AirPlay `requestSiri`
commands. This integration uses that existing event-command path rather than
adding an unverified Voice Command HID descriptor.

## Behavior matrix

| Condition | Receiver action | OEM voice assistant |
| --- | --- | --- |
| CarPlay projection foreground and session active | Queue Siri request, abort ordered broadcast | Suppressed |
| CarPlay Activity paused or stopped | Do not abort | Handles VR key |
| CarPlay connecting, ended, or event channel unavailable | Do not abort | Handles VR key |
| Unordered or unrelated broadcast | Do not abort | Unchanged |
| Missing or invalid key/action extra | Do not abort | Unchanged |

Short and long VR presses both request Siri. The OEM action-type extra is
validated and logged for runtime evidence, but no distinct Siri prewarm
behavior is claimed.

## Runtime validation

Use a root SSH shell on the E01:

```sh
logcat -c
logcat -v time | grep -iE 'xcertplay-vr|VoiceAssist|ECARX_KEY|XKMngReceiver|requestSiri'
```

Check these cases with a real steering-wheel press:

1. GeekPlay not running: small Ka opens.
2. GeekPlay open but CarPlay host backgrounded: small Ka opens.
3. CarPlay projection foreground and connected: iPhone Siri opens, small Ka
   stays silent, and logcat contains `VR key intercepted`.
4. CarPlay host foreground but iPhone disconnected: small Ka opens.
5. After stopping GeekPlay or disconnecting the phone: small Ka opens.

`am broadcast` is useful only to confirm receiver registration; it is not a
substitute for a real ordered steering-wheel broadcast.

## Rollback

Revert the commit that adds `GeelyVrKeyReceiver`, then rebuild and reinstall:

```sh
git revert <vr-siri-commit>
```
