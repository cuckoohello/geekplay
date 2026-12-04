package com.geekplay.media

import android.Manifest
import android.content.Context
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28])
class MicrophoneRecorderTest {
    @Test
    fun sharedRecorderUsesPlainMicWithoutChangingSystemAudioMode() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.mode = AudioManager.MODE_NORMAL

        val recorder = openMicrophoneRecorder(context, 6_400)
        try {
            assertEquals(MediaRecorder.AudioSource.MIC, recorder.audioSource)
            assertEquals(MICROPHONE_CAPTURE_RATE_HZ, recorder.sampleRate)
            assertEquals(1, recorder.channelCount)
            assertEquals(AudioManager.MODE_NORMAL, audio.mode)
        } finally {
            recorder.release()
        }
        assertEquals(AudioManager.MODE_NORMAL, audio.mode)
    }

    @Test
    fun sharedRecorderStillRequiresMicrophonePermission() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).denyPermissions(Manifest.permission.RECORD_AUDIO)
        assertThrows(SecurityException::class.java) {
            openMicrophoneRecorder(context, 6_400)
        }
    }

    @Test
    fun settingsMonitorCapturesPlainMicWithoutRequestingCommunicationMode() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.mode = AudioManager.MODE_NORMAL
        val captured = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val source = AtomicReference<Int>()
        val mode = AtomicReference<Int>()
        val failure = AtomicReference<Throwable?>()
        ShadowAudioRecord.setSourceProvider { recorder ->
            source.set(recorder.audioSource)
            mode.set(audio.mode)
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInByteArray(buffer: ByteArray, offset: Int, size: Int, blocking: Boolean): Int {
                    if (captured.count == 0L) {
                        Thread.sleep(5)
                        return 0
                    }
                    buffer[offset] = 0x10
                    buffer[offset + 1] = 0x27
                    return 2
                }
            }
        }
        val monitor = MicrophoneLevelMonitor(context, { 100 }, { captured.countDown() }, {
            failure.set(it)
            stopped.countDown()
        })
        try {
            assertTrue(monitor.start())
            assertTrue(captured.await(2, TimeUnit.SECONDS))
            assertEquals(MediaRecorder.AudioSource.MIC, source.get())
            assertEquals(AudioManager.MODE_NORMAL, mode.get())
        } finally {
            monitor.close()
            ShadowAudioRecord.clearSource()
        }
        assertTrue(stopped.await(1, TimeUnit.SECONDS))
        assertEquals(null, failure.get())
        assertEquals(AudioManager.MODE_NORMAL, audio.mode)
    }
}
