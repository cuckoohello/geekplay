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
7. Standard Android uses `navigation_audio_ducking_enabled`: disabled requests
   no navigation focus, while enabled requests
   `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`. GKUI always requests the same
   duckable focus and uses the UI switch only to read or write the OEM
   `NAVI_MIX_SWITCH` value. The GKUI framework and DSP decide whether the
   accepted focus request reduces entertainment audio.
8. Media never requests audio focus. Phone and Siri always request
   `AUDIOFOCUS_GAIN_TRANSIENT` on their selected stream on both GKUI and
   standard Android. GeekPlay does not change AudioTrack gain in response to
   external duck events.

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
| Volume keys | Activity explicitly selected navigation stream and later forced stream 3 | No Activity override; Android/GKUI selects from active audio and focus | Stream selection belongs to the vehicle audio policy | No `setVolumeControlStream` or hidden `forceVolumeControlStream` call |
| Activity recreation | No audio stream state handoff | Active audio types are replayed to a newly attached Activity listener | Preserve the volume target across Activity recreation | Avoids falling back to media during an active prompt |
| Navigation stream setting | E01 navigation was hardcoded to stream 10 and other models fell back to stream 3 | `navigation_audio_stream_type` persists 10, 16, 4, or 3; unsupported values sanitize to 10 and explicit choices apply on every model | Allow direct comparison with each head unit's routing choices | Applies to the next CarPlay connection |
| Music ducking setting | All platforms used app preferences to control focus | GKUI controls `NAVI_MIX_SWITCH`; standard Android keeps the app preference | GKUI and standard Android implement reduction at different layers | One UI meaning with platform-specific storage |
| Settings test | Required a CarPlay Type 101 source | Disconnected settings can play a short tone on the selected stream using the selected mode 1/3 policy | Isolate Android routing and focus behavior from iPhone/app behavior | Refuses to run while a CarPlay session exists, preventing focus interference |
| AudioFocus | All platforms skipped focus when ducking was disabled | GKUI always uses `MAY_DUCK`; standard Android remains conditional | GKUI requires navigation focus events even when DSP reduction is disabled | GKUI focus lifecycle no longer depends on the switch |
| Non-navigation focus | User switch controlled media, phone and standard-Android Siri | Media never requests focus; phone and Siri always request gain 2 | Replace a broad compatibility switch with category policy | Same behavior on GKUI and standard Android |
| Local gain | External duck set active tracks to 20%; previews were fixed at 50% | No `AudioTrack.setVolume` calls | Keep output policy simple | System and source control audible level |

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
- On standard Android, leave `Lower music during directions` disabled and
  confirm the channel test does not request audio focus.
- On GKUI, leave the switch disabled and confirm the system value is `0` while
  the channel test still requests stream 10 / gain 3.
- Enable the switch on GKUI, confirm the system value becomes `1`, and verify
  that the same focus request now activates the head unit's reduction policy.
- Start wired CarPlay and keep music playing. Confirm main audio creates
  AudioFlinger Type 3.
- Start Apple Maps navigation and trigger at least one spoken instruction.
- Confirm Type 101 creates the selected AudioFlinger stream concurrently with
  Type 3.
- With ducking disabled on GKUI, confirm the next Type 101 prompt logs
  `mixingMode=3 mixControl=GKUI_SYSTEM focusGain=MAY_DUCK focus=granted`,
  while music remains at full volume.
- With ducking enabled, confirm the focus log is unchanged and that music
  follows the E01 reduction policy.
- Press a hardware volume key during each mode and record the stream selected
  by the vehicle; GeekPlay does not override the vehicle's volume target.
- After Type 101 teardown, confirm the navigation focus owner is absent and the
  vehicle selects the remaining active stream without an Activity override.
- Repeat after one Activity recreation and one CarPlay reconnect to confirm
  that focus is restored while active and never remains after teardown.
- Confirm CarPlay remains visible and no `AndroidRuntime`, `AudioTrack`, or
  audio-focus exception is logged.

## Historical build status

The original implementation was validated in its own release, but its focus
policy has since been replaced. Use
`GE13-NAVIGATION-AUDIO-20261002.zh-CN.md` for current build evidence and
acceptance criteria.

## Rollback

Reinstall the previous release APK to restore the prior behavior. For source
rollback, revert the navigation-audio implementation commit. No preference
migration or database rollback is required.
