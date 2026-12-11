package com.geekplay.protocol.carlife

import android.view.MotionEvent
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeProjectionProtocolTest {
    @Test
    fun configuresDecoderThenNormalizesThreeByteCarLifeVideo() {
        val renderer = RecordingVideoRenderer()
        val protocol = protocol(renderer = renderer)
        val sps = hex("000000016742001f")
        val ppsAndIdr = hex("00000168ce06e2000000016501")
        val normalizedPpsAndIdr = hex("0000000168ce06e2000000016501")

        protocol.accept(videoFrame(sps))
        assertEquals(0, renderer.configs.size)
        assertEquals(0, renderer.frames.size)

        protocol.accept(videoFrame(ppsAndIdr))

        assertEquals(1, renderer.configs.size)
        assertArrayEquals(sps + ppsAndIdr, renderer.configs.single())
        assertArrayEquals(normalizedPpsAndIdr, renderer.frames.single())
    }

    @Test
    fun scalesTouchCoordinatesAndEncodesAction() {
        val sent = mutableListOf<CarLifeFrame>()
        val protocol = protocol(sender = CarLifeFrameSender { frame ->
            sent += frame
            true
        })

        assertTrue(
            protocol.sendTouch(
                action = MotionEvent.ACTION_MOVE,
                viewX = 500f,
                viewY = 250f,
                viewWidth = 1000,
                viewHeight = 500,
            ),
        )

        val frame = sent.single()
        assertEquals(CarLifeChannel.TOUCH, frame.channel)
        assertEquals(CarLifeService.TOUCH_ACTION, frame.serviceType)
        assertArrayEquals(hex("080210800518e802"), frame.payload)
    }

    @Test
    fun encodesTwoFingerTouchPointerFieldsAsLiteralProtobufBytes() {
        val sent = mutableListOf<CarLifeFrame>()
        val protocol = protocol(sender = CarLifeFrameSender { frame ->
            sent += frame
            true
        })

        assertTrue(
            protocol.sendTouch(
                action = 261,
                viewX = 100f,
                viewY = 200f,
                pointerX = 300f,
                pointerY = 400f,
                viewWidth = 1280,
                viewHeight = 720,
            ),
        )

        assertArrayEquals(hex("088502106418c80120ac02289003"), sent.single().payload)
    }

    @Test
    fun scalesBothFingerCoordinatesIntoNegotiatedVideoSpace() {
        val sent = mutableListOf<CarLifeFrame>()
        val protocol = protocol(sender = CarLifeFrameSender { frame ->
            sent += frame
            true
        })

        assertTrue(
            protocol.sendTouch(
                action = 261,
                viewX = 500f,
                viewY = 250f,
                pointerX = 750f,
                pointerY = 375f,
                viewWidth = 1000,
                viewHeight = 500,
            ),
        )

        assertArrayEquals(hex("08850210800518e80220c007289c04"), sent.single().payload)
    }

    @Test
    fun negotiatedVideoDimensionsReplaceRequestedTouchCoordinateSpace() {
        val sent = mutableListOf<CarLifeFrame>()
        val protocol = protocol(sender = CarLifeFrameSender { frame ->
            sent += frame
            true
        })
        protocol.updateVideoInfo(CarLifeVideoEncoderInfo(1280, 480, 30))

        assertTrue(
            protocol.sendTouch(
                action = MotionEvent.ACTION_MOVE,
                viewX = 500f,
                viewY = 250f,
                viewWidth = 1000,
                viewHeight = 500,
            ),
        )

        assertArrayEquals(hex("080210800518f001"), sent.single().payload)
    }

    @Test
    fun videoLifecycleStartsOnlyWhenInitializedAndSurfaceIsReady() {
        val initializedFirst = CarLifeVideoLifecycle()
        assertTrue(initializedFirst.onVideoInitialized().isEmpty())
        assertEquals(
            listOf(CarLifeService.VIDEO_ENCODER_START),
            initializedFirst.onSurfaceAvailable(),
        )
        assertEquals(
            listOf(
                CarLifeService.VIDEO_ENCODER_STOP,
                CarLifeService.VIDEO_ENCODER_START,
            ),
            initializedFirst.onRecoveryRequested(),
        )
        assertEquals(
            listOf(CarLifeService.VIDEO_ENCODER_STOP),
            initializedFirst.onSurfaceUnavailable(),
        )
        assertTrue(initializedFirst.onRecoveryRequested().isEmpty())

        val surfaceFirst = CarLifeVideoLifecycle()
        assertTrue(surfaceFirst.onSurfaceAvailable().isEmpty())
        assertEquals(
            listOf(CarLifeService.VIDEO_ENCODER_START),
            surfaceFirst.onVideoInitialized(),
        )
    }

    @Test
    fun rejectsTouchBeforeViewHasDimensions() {
        val protocol = protocol()

        assertFalse(protocol.sendTouch(MotionEvent.ACTION_DOWN, 1f, 1f, 0, 720))
    }

    @Test
    fun hardKeyUsesTouchChannel() {
        val sent = mutableListOf<CarLifeFrame>()
        val protocol = protocol(sender = CarLifeFrameSender { frame ->
            sent += frame
            true
        })

        assertTrue(protocol.sendHardKey(CarLifeHardKeyCode.NEXT_TRACK))

        assertEquals(CarLifeChannel.TOUCH, sent.single().channel)
        assertEquals(CarLifeService.TOUCH_HARD_KEY, sent.single().serviceType)
        assertArrayEquals(hex("0810"), sent.single().payload)
    }

    @Test
    fun routesMediaTtsAndVoicePcmLifecycleIndependently() {
        val audio = RecordingAudioRenderer()
        val protocol = protocol(audioRenderer = audio)
        val config = hex("0880f70210021810")

        protocol.accept(audioFrame(CarLifeChannel.MEDIA, CarLifeService.MEDIA_INIT, config))
        protocol.accept(audioFrame(CarLifeChannel.MEDIA, CarLifeService.MEDIA_DATA, hex("0102")))
        protocol.accept(audioFrame(CarLifeChannel.MEDIA, CarLifeService.MEDIA_PAUSE))
        protocol.accept(audioFrame(CarLifeChannel.MEDIA, CarLifeService.MEDIA_RESUME))
        protocol.accept(audioFrame(CarLifeChannel.MEDIA, CarLifeService.MEDIA_STOP))
        protocol.accept(audioFrame(CarLifeChannel.TTS, CarLifeService.TTS_INIT, config))
        protocol.accept(audioFrame(CarLifeChannel.TTS, CarLifeService.TTS_DATA, hex("0304")))
        protocol.accept(audioFrame(CarLifeChannel.TTS, CarLifeService.TTS_STOP))
        protocol.accept(audioFrame(CarLifeChannel.VOICE_RECOGNITION, CarLifeService.VR_INIT, config))
        protocol.accept(audioFrame(CarLifeChannel.VOICE_RECOGNITION, CarLifeService.VR_DATA, hex("0506")))
        protocol.accept(audioFrame(CarLifeChannel.VOICE_RECOGNITION, CarLifeService.VR_STOP))

        assertEquals(
            listOf(
                "configure:MEDIA:48000:2:16",
                "write:MEDIA:0102",
                "pause:MEDIA",
                "resume:MEDIA",
                "stop:MEDIA",
                "configure:TTS:48000:2:16",
                "write:TTS:0304",
                "stop:TTS",
                "configure:VOICE_RECOGNITION:48000:2:16",
                "write:VOICE_RECOGNITION:0506",
                "stop:VOICE_RECOGNITION",
            ),
            audio.events,
        )
    }

    @Test
    fun phoneStatusNotificationsAreIgnored() {
        val sent = mutableListOf<CarLifeFrame>()
        val audio = RecordingAudioRenderer()
        val microphone = RecordingMicrophone()
        val protocol = protocol(
            sender = CarLifeFrameSender { frame ->
                sent += frame
                true
            },
            audioRenderer = audio,
            microphone = microphone,
        )

        protocol.accept(commandFrame(CarLifeService.MOBILE_SCREEN_ON))
        protocol.accept(commandFrame(CarLifeService.MOBILE_FOREGROUND))

        assertTrue(sent.isEmpty())
        assertTrue(audio.events.isEmpty())
        assertTrue(microphone.events.isEmpty())
    }

    @Test
    fun microphoneCommandsPrepareStartAndStopCapture() {
        val sent = mutableListOf<CarLifeFrame>()
        val microphone = RecordingMicrophone()
        val protocol = protocol(
            sender = CarLifeFrameSender { frame ->
                sent += frame
                true
            },
            microphone = microphone,
        )

        protocol.accept(commandFrame(CarLifeService.MIC_RECORD_PREPARE_START))
        protocol.accept(commandFrame(CarLifeService.MIC_RECORD_WAKEUP_START))
        protocol.accept(commandFrame(CarLifeService.MIC_RECORD_END))
        protocol.accept(commandFrame(CarLifeService.MIC_RECORD_RECOGNITION_START))

        assertEquals(listOf("prepare", "start", "stop", "start"), microphone.events)
        assertEquals(CarLifeService.MIC_RECORD_PREPARE_DONE, sent.single().serviceType)
        assertEquals(CarLifeChannel.COMMAND, sent.single().channel)
    }

    private fun protocol(
        sender: CarLifeFrameSender = CarLifeFrameSender { true },
        renderer: RecordingVideoRenderer = RecordingVideoRenderer(),
        audioRenderer: CarLifeAudioRenderer = NoOpCarLifeAudioRenderer,
        microphone: CarLifeMicrophone = NoOpCarLifeMicrophone,
    ) = CarLifeProjectionProtocol(
        videoInfo = CarLifeVideoEncoderInfo(1280, 720, 30),
        sender = sender,
        videoRenderer = renderer,
        audioRenderer = audioRenderer,
        microphone = microphone,
    )

    private fun videoFrame(payload: ByteArray) = CarLifeFrame(
        channel = CarLifeChannel.VIDEO,
        serviceType = CarLifeService.VIDEO_DATA,
        payload = payload,
    )

    private fun commandFrame(serviceType: Int) = CarLifeFrame(
        channel = CarLifeChannel.COMMAND,
        serviceType = serviceType,
    )

    private fun audioFrame(
        channel: Int,
        serviceType: Int,
        payload: ByteArray = ByteArray(0),
    ) = CarLifeFrame(
        channel = channel,
        serviceType = serviceType,
        payload = payload,
    )

    private class RecordingVideoRenderer : CarLifeVideoRenderer {
        val configs = mutableListOf<ByteArray>()
        val frames = mutableListOf<ByteArray>()

        override fun configureH264(codecData: ByteArray) {
            configs += codecData.copyOf()
        }

        override fun submitH264(accessUnit: ByteArray) {
            frames += accessUnit.copyOf()
        }

        override fun close() = Unit
    }

    private class RecordingMicrophone : CarLifeMicrophone {
        val events = mutableListOf<String>()

        override fun prepare() {
            events += "prepare"
        }

        override fun start() {
            events += "start"
        }

        override fun stop() {
            events += "stop"
        }

        override fun close() = Unit
    }

    private class RecordingAudioRenderer : CarLifeAudioRenderer {
        val events = mutableListOf<String>()

        override fun configure(stream: CarLifeAudioStream, config: CarLifeAudioConfig) {
            events +=
                "configure:$stream:${config.sampleRate}:${config.channelConfig}:${config.sampleFormat}"
        }

        override fun write(stream: CarLifeAudioStream, pcm: ByteArray) {
            events += "write:$stream:${pcm.joinToString("") { "%02x".format(it) }}"
        }

        override fun pause(stream: CarLifeAudioStream) {
            events += "pause:$stream"
        }

        override fun resume(stream: CarLifeAudioStream) {
            events += "resume:$stream"
        }

        override fun stop(stream: CarLifeAudioStream) {
            events += "stop:$stream"
        }

        override fun close() = Unit
    }

    private companion object {
        fun hex(value: String): ByteArray =
            value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
