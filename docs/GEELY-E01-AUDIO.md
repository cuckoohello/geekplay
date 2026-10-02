# Geely E01 CarPlay audio routing

Status: 2026-09-28

The firmware-level navigation focus and DSP findings in
`GE13-NAVIGATION-AUDIO-20261002.zh-CN.md` supersede this document's historical
implementation and build-status sections.

## Scope

This note records the wired CarPlay audio-routing investigation on a Geely E01
head unit running Android 5.1 / API 22. It covers main audio, alternate
navigation audio, Android stream selection, and the remaining app-specific
limitation.

No MFi certificate or private-key material is included.

## Data flow

1. `AirPlayInfoPlist` advertises supported CarPlay audio stream formats.
2. The iPhone selects stream type 100 for main audio and type 101 for
   alternate audio.
3. `CarPlayMediaEngine` parses the RTSP `SETUP` metadata.
4. `AndroidMediaSink` creates a legacy `AudioTrack` on API 22.
5. `navigation_audio_stream_type` selects the legacy navigation stream on any
   head unit. The default is 10; the settings page also exposes 16, 4, and 3
   for device-specific testing.
6. AudioFlinger and the head-unit audio policy route stream 3 as media and the
   selected navigation stream independently.
7. On E01, `navigation_audio_ducking_enabled` is synchronized to the OEM
   `NAVI_MIX_SWITCH` setting. Type 101 on stream 10 requests
   `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` in both modes so Alfus classifies it as
   a mix owner and selects the navigation stream for physical volume keys. With
   ducking disabled, `NAVI_MIX_SWITCH=0` prevents the OEM
   `SetHintMessage=1` DSP-reduction path. If the disabled state cannot be
   verified, GeekPlay does not request routing focus.

## Verified evidence

| Observation | Evidence | Conclusion |
| --- | --- | --- |
| E01 vendor streams | Framework `AudioPolicy` maps `NAVIGATION_GUIDE` to 10 and `NAVIGATION_TURN_HINT` to 4; `AudioManager` separately defines `STREAM_NAVI_ALERT` as 16 | Stream 10 is the main navigation TTS channel; stream 4 and stream 16 are distinct |
| Amap navigation | RTSP repeatedly negotiated `type=100`, `audioType=media`; prepared route was 3 | Amap mixes its navigation into main audio in the tested flow |
| Apple Maps navigation | RTSP negotiated `type=101`, `audioType=default`; prepared route was 10 | Apple Maps uses CarPlay alternateAudio |
| Android routing | AudioFlinger simultaneously showed active GeekPlay tracks with Type 3 and Type 10 | Stream 10 was not remapped to media |
| Volume-key selection | During active Type 3 and Type 10 playback, media volume changed 15 -> 16 -> 18 while navigation stayed 18 | The Activity still directed hardware volume keys to media |
| Stability | No fatal exception or audio-renderer failure during either navigation run | The concurrent streams are stable |

The supporting temporary captures were:

- `/tmp/e01-audio-route-postfix.txt`
- `/tmp/e01-audio-route-apple-maps.txt`
- `/tmp/e01-audioflinger-apple-maps.txt`

They are not repository artifacts; the durable findings are recorded here.

## Change matrix

| Area | Before | After | Reason | Impact |
| --- | --- | --- | --- | --- |
| Type 101 capability | Only labeled `compatibility` and `default` entries | Adds one unqualified type 101 entry and retains labeled entries | Match the observed wired receiver capability shape | Apple Maps can negotiate alternateAudio |
| API 22 AudioTrack | Non-phone audio used stream 3 | Navigation uses the user-selected stream on every model, defaulting to vendor stream 10; media remains stream 3 | Preserve separate media/navigation mixer channels without overriding explicit settings by model | AudioFlinger receives independent tracks |
| Volume keys | Activity-level routing alone does not affect E01's PopView hard-key path | Type 101 on stream 10 registers a `MAY_DUCK` focus owner so Alfus reports stream 10; `Activity.setVolumeControlStream` remains only as the standard Android fallback | PopView chooses its target from Alfus focus state and directly calls `setStreamVolume` | Hidden `AudioManager.forceVolumeControlStream` is no longer called |
| Activity recreation | No audio stream state handoff | Active audio types are replayed to a newly attached Activity listener | Preserve the volume target across Activity recreation | Avoids falling back to media during an active prompt |
| Navigation stream setting | E01 navigation was hardcoded to stream 10 and other models fell back to stream 3 | `navigation_audio_stream_type` persists 10, 16, 4, or 3; unsupported values sanitize to 10 and explicit choices apply on every model | Allow direct comparison with each head unit's routing choices | Applies to the next CarPlay connection |
| Music ducking setting | App focus policy and E01 DSP reduction were treated as the same control | On Alfus systems the switch writes `NAVI_MIX_SWITCH`: `0` disables OEM reduction and `1` enables it | Separate volume-key routing from audible media reduction using the head unit's native policy | This is a system-wide E01 navigation-mix setting; write/readback status is logged |
| Settings test | Required a CarPlay Type 101 source | Disconnected settings can play a short tone on the selected stream; it requests `MAY_DUCK` when ducking is enabled or when verified E01 mix-off routing is required | Isolate Android routing and focus behavior from iPhone/app behavior | Refuses to run while a CarPlay session exists, preventing focus interference |
| AudioFocus | Disabled ducking skipped focus, causing Alfus to default physical keys to media stream 3 | Stream 10 requests `MAY_DUCK` when ducking is enabled or when E01 mix-off was verified; teardown abandons it | Keep Alfus active stream at 10 without enabling E01 DSP reduction | A failed mix-off write safely falls back to no focus |

## Known limitation

Amap used type 100/media for both music and navigation in the tested session.
Once iOS mixes those sources into one PCM stream, the receiver cannot separate
them into independent E01 channels. Apple Maps is the reference validation path
because it supplied type 101 alternateAudio.

The analyzed Amap Auto 9.1 configuration confirms that its local TTS engine
passes the selected Android stream type to both legacy `AudioTrack` and
`requestAudioFocus`. That validates the settings-test method, but it does not
change the CarPlay limitation above: a receiver-side stream choice only applies
after iOS supplies a separate Type 101 stream.

## Validation checklist

- Disconnect CarPlay, open GeekPlay Settings -> Navigation audio, and select
  stream 10.
- Tap `Test selected channel`; confirm a short tone is audible and
  `dumpsys audio` attributes it to `STREAM_NAVI_TTS`.
- Repeat the local test for streams 16, 4, and 3. Record audibility, mixer
  behavior, and the hardware volume category for every option.
- Re-select the preferred stream, close and reopen GeekPlay, and confirm the
  selection persists.
- Leave `Lower music during directions` disabled, play background audio from
  another app, and tap `Test selected channel`.
- Confirm the background audio remains at its previous level and the log shows
  `oemMix=APPLIED actual=0`, `focusGain=MAY_DUCK`, and `focus=granted`.
- Enable `Lower music during directions`, repeat the test, and confirm the
  background audio follows the head unit's ducking policy.
- Start wired CarPlay and keep music playing. Confirm main audio creates
  AudioFlinger Type 3.
- Start Apple Maps navigation and trigger at least one spoken instruction.
- Confirm Type 101 creates the selected AudioFlinger stream concurrently with
  Type 3.
- With ducking disabled, confirm the next Type 101 prompt logs
  `ducking=disabled oemMix=APPLIED actual=0 focusGain=MAY_DUCK focus=granted`,
  followed by `alfusActiveStream=10`, while music remains at full volume.
- With ducking enabled, confirm the session log contains
  `ducking=enabled oemMix=APPLIED actual=1 focus=granted` and that music follows
  the E01 reduction policy.
- Press a hardware volume key during the prompt and confirm only the selected
  navigation stream changes.
- After Type 101 teardown, confirm the volume key changes `STREAM_MUSIC` and
  the navigation focus owner is absent.
- Repeat after one Activity recreation and one CarPlay reconnect to confirm
  that focus is restored while active and never remains after teardown.
- Confirm CarPlay remains visible and no `AndroidRuntime`, `AudioTrack`, or
  audio-focus exception is logged.

## Build status and known lint debt

- Targeted audio lifecycle tests pass.
- All 148 shared/common unit tests pass.
- The credential-bearing debug APK builds successfully with
  `GEEKPLAY_AUTH_ASSETS_DIR`.
- Current debug APK: `geely-0.2.15-e01-alfus-volume-mfi-debug.apk`.
- Current debug APK SHA-256:
  `45add2dacbdfb1fa5fd063ce44071bf1a2fa3f07b0dc4d58b59d1c724ed8f75f`.
- Aggregated `:mobile:lintDebug` passes.
- Standalone library lint remains blocked by existing debt: one
  `MissingPermission` error in
  `shared/src/main/java/com/shilapi/xcertplay/media/MicrophoneUplink.kt:70`
  and 19 existing common-module resource/API/manifest errors. No lint error
  points to a line added by this change.

## Rollback

Reinstall the previous release APK to restore the prior behavior. For source
rollback, revert the navigation-audio implementation commit. No preference
migration or database rollback is required.
