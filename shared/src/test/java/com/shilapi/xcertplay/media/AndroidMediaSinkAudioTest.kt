package com.shilapi.xcertplay.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioTrack
import com.shilapi.xcertplay.airplay.*
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class AndroidMediaSinkAudioTest {
    @Test fun mainMediaStartsOnlyAfterTheConfiguredPcmDuration() {
        withPcmOutput("media", 100, 300) { sink, id, format, output, written ->
            repeat(2) { sink.onAudioPayload(id, format, payload(3200), it) }
            await { written.get() == 6400 }
            assertEquals(AudioTrack.PLAYSTATE_STOPPED, output.get().playState)
            assertEquals(16_384, output.get().bufferSizeInFrames * 2) // 500ms plus the 16KiB minimum.
            sink.onAudioPayload(id, format, payload(3200), 2)
            await { output.get().playState == AudioTrack.PLAYSTATE_PLAYING }
            assertEquals(9600, written.get())
        }
    }

    @Test fun longMediaSettingDoesNotDelayCallsSiriNavigationOrAlternateAudio() {
        for ((purpose, type) in listOf("telephony" to 100, "speechrecognition" to 100,
            "default" to 101, "media" to 101)) {
            withPcmOutput(purpose, type, 1000) { sink, id, format, output, written ->
                repeat(2) { sink.onAudioPayload(id, format, payload(2048), it) }
                await { output.get()?.playState == AudioTrack.PLAYSTATE_PLAYING }
                assertEquals(4096, written.get())
            }
        }
    }

    @Test fun eachCarPlayAudioCategoryUsesItsConfiguredLegacyStream() {
        val expectedRoutes = mapOf(
            AudioChannel.MEDIA to 4,
            AudioChannel.PHONE to 5,
            AudioChannel.ASSISTANT to 6,
            AudioChannel.NAVIGATION to 7,
        )
        expectedRoutes.forEach { (channel, expectedStreamType) ->
            assertEquals(
                expectedStreamType,
                audioOutputStreamType(
                    channel,
                    mediaStreamType = 4,
                    phoneStreamType = 5,
                    assistantStreamType = 6,
                    navigationStreamType = 7,
                ),
            )
        }
    }

    @Test fun assistantAlwaysRequestsTransientFocus() {
        ShadowAudioTrack.setMinBufferSize(1280)
        val context = RuntimeEnvironment.getApplication()
        val manager = shadowOf(context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        val session = AirPlaySession(
            Socket(),
            AirPlayConfig(
                deviceName = "test",
                deviceId = "02:00:00:00:00:02",
                btMac = "02:00:00:00:00:01",
                sourceVersion = "1",
                main = AirPlayDisplayConfig(widthPixels = 800, heightPixels = 480),
            ),
            AirPlayIdentity.generate(),
            PairingStore(),
            null,
            object : AirPlaySessionListener {},
            object : AirPlayMediaHandler {},
        )
        val id = AudioStreamId(session, 100, "speechrecognition")
        val format = AudioFormat(AudioCodecKind.LPCM, 16_000, 1, 100, "speechrecognition")
        val sink = AndroidMediaSink(
            appContext = context,
            assistantAudioStreamType = 9,
        )
        try {
            sink.onAudioStarted(id, format, 0)
            await { manager.lastAudioFocusRequest != null }
            val request = requireNotNull(manager.lastAudioFocusRequest)
            assertEquals(9, request.streamType)
            assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, request.durationHint)
        } finally {
            val listener = manager.lastAudioFocusRequest?.listener
            sink.close()
            if (listener != null) {
                await { manager.lastAbandonedAudioFocusListener === listener }
            }
            session.close()
        }
    }

    @Test fun reportsAudioTrackRouteLifecycleWithoutEnablingPacketDiagnostics() {
        ShadowAudioTrack.setMinBufferSize(1280)
        val context = RuntimeEnvironment.getApplication()
        val session = AirPlaySession(
            Socket(),
            AirPlayConfig(
                deviceName = "test",
                deviceId = "02:00:00:00:00:02",
                btMac = "02:00:00:00:00:01",
                sourceVersion = "1",
                main = AirPlayDisplayConfig(widthPixels = 800, heightPixels = 480),
            ),
            AirPlayIdentity.generate(),
            PairingStore(),
            null,
            object : AirPlaySessionListener {},
            object : AirPlayMediaHandler {},
        )
        val id = AudioStreamId(session, 100, "telephony")
        val format = AudioFormat(AudioCodecKind.LPCM, 16_000, 1, 100, "telephony")
        val events = CopyOnWriteArrayList<AudioRouteDiagnosticEvent>()
        val audioDataListener = ShadowAudioTrack.OnAudioDataWrittenListener { _, _, _ -> }
        ShadowAudioTrack.addAudioDataListener(audioDataListener)
        val sink = AndroidMediaSink(
            appContext = context,
            phoneAudioStreamType = 6,
            audioRouteDiagnostic = events::add,
        )
        try {
            sink.onAudioStarted(id, format, 0)
            repeat(2) { sink.onAudioPayload(id, format, payload(2_048), it) }
            await { events.any { it.state == AudioRouteDiagnosticState.PLAYING } }
            val playing = events.last { it.state == AudioRouteDiagnosticState.PLAYING }
            assertEquals("telephony", playing.audioType)
            assertEquals("PHONE", playing.channel)
            assertEquals(6, playing.configuredStreamType)
            assertEquals(AudioAttributes.USAGE_VOICE_COMMUNICATION, playing.usage)
            assertFalse(playing.usageFallback)
        } finally {
            sink.close()
            await { events.any { it.state == AudioRouteDiagnosticState.STOPPED } }
            session.close()
            ShadowAudioTrack.removeAudioDataListener(audioDataListener)
        }
    }

    private fun withPcmOutput(purpose: String, type: Int, millis: Int,
        block: (AndroidMediaSink, AudioStreamId, AudioFormat,
            AtomicReference<AudioTrack>, AtomicInteger) -> Unit) {
        ShadowAudioTrack.setMinBufferSize(1280)
        val session = AirPlaySession(Socket(), AirPlayConfig(
            deviceName = "test", deviceId = "02:00:00:00:00:02", btMac = "02:00:00:00:00:01",
            sourceVersion = "1", main = AirPlayDisplayConfig(widthPixels = 800, heightPixels = 480)),
            AirPlayIdentity.generate(), PairingStore(), null,
            object : AirPlaySessionListener {}, object : AirPlayMediaHandler {})
        val id = AudioStreamId(session, type, purpose)
        val format = AudioFormat(AudioCodecKind.LPCM, 16_000, 1, type, purpose)
        val output = AtomicReference<AudioTrack>()
        val written = AtomicInteger()
        val listener = ShadowAudioTrack.OnAudioDataWrittenListener { track, bytes, _ ->
            output.set(track)
            written.addAndGet(bytes.size)
        }
        ShadowAudioTrack.addAudioDataListener(listener)
        val sink = AndroidMediaSink(
            mainMediaAudioBufferDurationMs = millis,
        )
        try {
            sink.onAudioStarted(id, format, 0)
            block(sink, id, format, output, written)
        } finally {
            sink.close()
            output.get()?.let { track -> await { track.state == AudioTrack.STATE_UNINITIALIZED } }
            session.close()
            ShadowAudioTrack.removeAudioDataListener(listener)
        }
    }

    private fun payload(pcmBytes: Int): ByteArray = ByteArray(pcmBytes) { 1 }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(10)
        assertTrue("Audio reached the expected state", condition())
    }
}
