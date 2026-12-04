package com.geekplay.airplay

import com.geekplay.media.AudioCodecKind
import com.geekplay.media.AudioFormat
import com.geekplay.media.AudioPayload
import com.geekplay.media.AudioPayloadPool
import com.geekplay.media.MediaSink
import com.geekplay.media.MicrophoneConfig
import com.geekplay.media.MicrophoneCounters
import com.geekplay.media.VideoCodec

import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class CarPlayMediaEngineTest {
    @Test
    fun streamConnectionIdUsesUnsignedDecimalForHkdfSalt() {
        assertEquals("18446744073709551615", unsignedPlistDecimal(-1L))
        assertEquals(
            BigInteger("18446744073709551615"),
            unsignedPlistInteger(-1L),
        )
    }

    @Test
    fun screenStreamTeardownReportsInactive() {
        val events = mutableListOf<Pair<Int, Boolean>>()
        val clearedRecovery = mutableListOf<Int>()
        val sink = object : MediaSink {
            override fun onVideoRecoveryHandler(type: Int, requestKeyFrame: (() -> Boolean)?) {
                if (requestKeyFrame == null) clearedRecovery += type
            }
            override fun onScreenStreamActive(type: Int, active: Boolean) {
                events += type to active
            }
        }
        val session = testSession()

        try {
            val engine = CarPlayMediaEngine(sink)
            engine.onTeardown(session, 110)
            engine.onTeardown(session, 100)
        } finally {
            session.close()
        }

        assertEquals(listOf(110 to false), events)
        assertEquals(listOf(110), clearedRecovery)
    }

    @Test
    fun sessionCloseReportsAllScreenStreamsInactive() {
        val events = mutableListOf<Pair<Int, Boolean>>()
        val sink = object : MediaSink {
            override fun onScreenStreamActive(type: Int, active: Boolean) {
                events += type to active
            }
        }
        val session = testSession()
        val engine = CarPlayMediaEngine(sink)
        val streamsField = CarPlayMediaEngine::class.java.getDeclaredField("streams").apply {
            isAccessible = true
        }
        @Suppress("UNCHECKED_CAST")
        val streams = streamsField.get(engine) as
            MutableMap<CarPlayMediaEngine.StreamKey, Closeable>
        streams[CarPlayMediaEngine.StreamKey(session, 110)] = Closeable {}
        streams[CarPlayMediaEngine.StreamKey(session, 111)] = Closeable {}
        streams[CarPlayMediaEngine.StreamKey(session, 100)] = Closeable {}

        engine.onSessionClosed(session)
        session.close()

        assertEquals(setOf(110 to false, 111 to false), events.toSet())
        assertTrue(streams.isEmpty())
    }

    @Test
    fun microphoneFollowsThePhonesInputPortForAnyMainAudioCategory() {
        val requested = mapOf("audioType" to "default", "dataPort" to 12345)
        assertEquals(12345, requestedMicrophonePort(true, 100, requested))
        assertEquals(
            12345,
            requestedMicrophonePort(true, 100, mapOf("audioType" to "compatibility", "dataPort" to 12345)),
        )
        assertEquals(null, requestedMicrophonePort(false, 100, requested))
        assertEquals(null, requestedMicrophonePort(true, 101, requested))
        assertEquals(null, requestedMicrophonePort(true, 100, mapOf("dataPort" to 0)))
        assertEquals(null, requestedMicrophonePort(true, 100, mapOf("dataPort" to 65536)))
        assertEquals(null, requestedMicrophonePort(true, 100, emptyMap()))
    }

    @Test
    fun opusMicrophoneClockFollowsTheSelectedFormatBit() {
        assertEquals(16_000, AudioStreamCodec.opusClockRate(0x10000000L))
        assertEquals(24_000, AudioStreamCodec.opusClockRate(0x20000000L))
        assertEquals(48_000, AudioStreamCodec.opusClockRate(0x40000000L))
    }

    @Test
    fun microphoneStartsAfterSetupResponseWithoutWaitingForDownlinkAudio() {
        val events = mutableListOf<String>()
        val sink = object : MediaSink {
            override fun onMicrophoneStarted(type: Int, config: MicrophoneConfig) {
                events += "start:$type:${config.audioType}"
            }

            override fun onMicrophoneStopped(type: Int) {
                events += "stop:$type"
            }
        }
        val session = testSession()
        val engine = CarPlayMediaEngine(sink, microphoneEnabled = true)
        val pendingField = CarPlayMediaEngine::class.java.getDeclaredField("pendingMicrophone").apply {
            isAccessible = true
        }
        @Suppress("UNCHECKED_CAST")
        val pending = pendingField.get(engine) as MutableMap<CarPlayMediaEngine.StreamKey, MicrophoneConfig>
        pending[CarPlayMediaEngine.StreamKey(session, 100)] = MicrophoneConfig(
            audioType = "default",
            sampleRate = 16_000,
            channels = 1,
            payloadType = 100,
            frameMillis = 20,
            host = InetAddress.getLoopbackAddress(),
            port = 12345,
            key = ByteArray(32),
        )

        engine.onSetupResponseSent(session)
        engine.onSetupResponseSent(session)
        assertEquals(listOf("start:100:default"), events)

        engine.onTeardown(session, 100)
        session.close()
        assertEquals(listOf("start:100:default", "stop:100"), events)
    }

    @Test
    fun sessionCloseStopsAnActiveMicrophone() {
        val events = mutableListOf<String>()
        val sink = object : MediaSink {
            override fun onMicrophoneStarted(type: Int, config: MicrophoneConfig) {
                events += "start"
            }

            override fun onMicrophoneStopped(type: Int) {
                events += "stop"
            }
        }
        val session = testSession()
        val engine = CarPlayMediaEngine(sink, microphoneEnabled = true)
        val pendingField = CarPlayMediaEngine::class.java.getDeclaredField("pendingMicrophone").apply {
            isAccessible = true
        }
        @Suppress("UNCHECKED_CAST")
        val pending = pendingField.get(engine) as MutableMap<CarPlayMediaEngine.StreamKey, MicrophoneConfig>
        pending[CarPlayMediaEngine.StreamKey(session, 100)] = MicrophoneConfig(
            audioType = "default",
            sampleRate = 16_000,
            channels = 1,
            payloadType = 100,
            frameMillis = 20,
            host = InetAddress.getLoopbackAddress(),
            port = 12345,
            key = ByteArray(32),
        )

        engine.onSetupResponseSent(session)
        engine.onSessionClosed(session)
        session.close()

        assertEquals(listOf("start", "stop"), events)
        assertTrue(pending.isEmpty())
    }

    @Test
    fun duckCommandsReachTheSinkAndSessionCloseUnducks() {
        val events = mutableListOf<String>()
        val sink = object : MediaSink {
            override fun onAudioDuck(ducked: Boolean, params: Map<String, Any?>) {
                events += if (ducked) "duck:${params["volume"]}" else "unduck"
            }
        }
        val session = testSession()
        val engine = CarPlayMediaEngine(sink)

        engine.onAudioDuck(session, ducked = true, params = mapOf("volume" to -13.98))
        engine.onAudioDuck(session, ducked = false, params = emptyMap())
        engine.onAudioDuck(session, ducked = true, params = mapOf("volume" to -14.0))
        engine.onSessionClosed(session)
        session.close()

        assertEquals(listOf("duck:-13.98", "unduck", "duck:-14.0", "unduck"), events)
    }

    private fun testSession(): AirPlaySession = AirPlaySession(
        socket = Socket(),
        config = AirPlayConfig(
            deviceName = "test",
            deviceId = "02:00:00:00:00:02",
            btMac = "02:00:00:00:00:01",
            sourceVersion = "1.0",
            main = AirPlayDisplayConfig(widthPixels = 800, heightPixels = 480),
        ),
        identity = AirPlayIdentity.generate(),
        pairings = PairingStore(),
        mfi = null,
        listener = object : AirPlaySessionListener {},
        media = object : AirPlayMediaHandler {},
    )
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class CarPlayOpusMicrophoneConfigTest {
    @Test
    fun siriOpusMicrophoneCapturesAt48kButTimestampsOnTheNegotiated24kClock() {
        val started = mutableListOf<MicrophoneConfig>()
        val media = CarPlayMediaEngine(
            sink = object : MediaSink {
                override fun onMicrophoneStarted(type: Int, config: MicrophoneConfig) {
                    started += config
                }
            },
            microphoneEnabled = true,
        )
        val peer = object : Socket() {
            override fun getRemoteSocketAddress() =
                InetSocketAddress(InetAddress.getLoopbackAddress(), 7000)
        }
        AirPlaySession(
            socket = peer,
            config = AirPlayConfig(
                deviceName = "test",
                deviceId = "02:00:00:00:00:02",
                btMac = "02:00:00:00:00:01",
                sourceVersion = "1.0",
                main = AirPlayDisplayConfig(widthPixels = 800, heightPixels = 480),
                microphone = true,
                wirelessAudio = true,
            ),
            identity = AirPlayIdentity.generate(),
            pairings = PairingStore(),
            mfi = null,
            listener = object : AirPlaySessionListener {},
            media = media,
        ).use { session ->
            // Install a fixture key so the test exercises audio SETUP without pairing a phone.
            PairVerify::class.java.getDeclaredField("sharedSecret").apply { isAccessible = true }
                .set(session.pairVerify, ByteArray(32))
            val response = media.onAudio(session, 100, mapOf(
                "audioType" to "speechRecognition",
                "audioFormat" to 0x20000000L,
                "streamConnectionID" to 1L,
                "dataPort" to 12345,
            ))
            assertNotNull("Siri SETUP must return a data port", response?.get("dataPort"))
            media.onSetupResponseSent(session)
        }

        val config = started.single()
        assertEquals(AudioCodecKind.OPUS, config.codec)
        assertEquals(48_000, config.sampleRate)
        assertEquals(24_000, config.opusClockRate)
        assertEquals(960, config.samplesPerPacket)
        assertEquals(480, config.rtpSamplesPerPacket)
        assertEquals(64_000, config.bitrate)
    }
}
