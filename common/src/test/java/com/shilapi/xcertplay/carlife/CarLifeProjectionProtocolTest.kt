package com.shilapi.xcertplay.carlife

import android.view.MotionEvent
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeProjectionProtocolTest {
    @Test
    fun configuresDecoderOnlyAfterSpsAndPpsThenSubmitsVideo() {
        val renderer = RecordingVideoRenderer()
        val protocol = protocol(renderer = renderer)
        val sps = hex("000000016742001f")
        val ppsAndIdr = hex("00000168ce06e2000000016501")

        protocol.accept(videoFrame(sps))
        assertEquals(0, renderer.configs.size)
        assertEquals(0, renderer.frames.size)

        protocol.accept(videoFrame(ppsAndIdr))

        assertEquals(1, renderer.configs.size)
        assertArrayEquals(sps + ppsAndIdr, renderer.configs.single())
        assertArrayEquals(ppsAndIdr, renderer.frames.single())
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

    private fun protocol(
        sender: CarLifeFrameSender = CarLifeFrameSender { true },
        renderer: RecordingVideoRenderer = RecordingVideoRenderer(),
    ) = CarLifeProjectionProtocol(
        videoInfo = CarLifeVideoEncoderInfo(1280, 720, 30),
        sender = sender,
        videoRenderer = renderer,
    )

    private fun videoFrame(payload: ByteArray) = CarLifeFrame(
        channel = CarLifeChannel.VIDEO,
        serviceType = CarLifeService.VIDEO_DATA,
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

    private companion object {
        fun hex(value: String): ByteArray =
            value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
