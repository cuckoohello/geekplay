package com.geekplay.protocol.carplay

import android.Manifest
import android.content.Context
import android.media.AudioManager
import android.media.MediaRecorder
import com.geekplay.media.MicrophoneConfig
import com.geekplay.media.openMicrophoneRecorder
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class CarPlayMicrophoneCaptureTest {
    private fun config() = MicrophoneConfig("speechRecognition", 48_000, 1, 100, 10,
        InetAddress.getByName("127.0.0.1"), 9, ByteArray(32))

    @Test
    fun readsExactlyOneCaptureFrameAtNativeAndFallbackRates() {
        val config = config()
        assertEquals(960, microphoneCaptureFrameBytes(config, 48_000))
        assertEquals(320, microphoneCaptureFrameBytes(config, 16_000))
        assertEquals(342, microphoneCaptureFrameBytes(config.copy(framesPerPacket = 512), 16_000))
    }

    @Test
    fun supportedNegotiatedRateIsOpenedDirectly() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val rates = mutableListOf<Int>()
        val uplink = CarPlayMicrophoneUplink(context, config(), 100) { rate, bytes ->
            rates += rate
            openMicrophoneRecorder(context, bytes, rate).also { assertEquals(rate, it.sampleRate) }
        }
        try {
            assertTrue(uplink.start())
            assertEquals(listOf(48_000), rates)
        } finally { uplink.close() }
    }

    @Test
    fun uplinkUsesPlainMicWithoutChangingSystemAudioMode() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.mode = AudioManager.MODE_NORMAL
        val modesAtOpen = mutableListOf<Int>()
        val uplink = CarPlayMicrophoneUplink(context, config(), 100) { rate, bytes ->
            modesAtOpen += audio.mode
            openMicrophoneRecorder(context, bytes, rate).also {
                assertEquals(MediaRecorder.AudioSource.MIC, it.audioSource)
            }
        }
        try {
            assertTrue(uplink.start())
            assertEquals(listOf(AudioManager.MODE_NORMAL), modesAtOpen)
            assertEquals(AudioManager.MODE_NORMAL, audio.mode)
        } finally {
            uplink.close()
        }
        assertEquals(AudioManager.MODE_NORMAL, audio.mode)
    }

    @Test
    fun unavailableRateUsesTheExistingSixteenKhzPathButPermissionFailureDoesNotRetry() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val rates = mutableListOf<Int>()
        val fallback = CarPlayMicrophoneUplink(context, config(), 100) { rate, bytes ->
            rates += rate
            if (rate == 48_000) throw IllegalStateException("rate unavailable")
            openMicrophoneRecorder(context, bytes, rate)
        }
        try {
            assertTrue(fallback.start())
            assertEquals(listOf(48_000, 16_000), rates)
        } finally { fallback.close() }
        rates.clear()
        val refused = CarPlayMicrophoneUplink(context, config(), 100) { rate, _ ->
            rates += rate
            throw SecurityException("permission denied")
        }
        assertFalse(refused.start())
        assertEquals(listOf(48_000), rates)
        refused.close()
    }
}
