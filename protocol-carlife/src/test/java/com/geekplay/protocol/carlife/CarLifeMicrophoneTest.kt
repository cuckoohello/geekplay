package com.geekplay.protocol.carlife

import android.Manifest
import android.content.Context
import android.media.AudioManager
import android.media.MediaRecorder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
@Config(sdk = [28])
class CarLifeMicrophoneTest {
    @Test
    fun defaultRecorderUsesPlainMicWithoutChangingSystemAudioMode() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.mode = AudioManager.MODE_NORMAL
        val captured = CountDownLatch(1)
        val source = AtomicReference<Int>()
        val mode = AtomicReference<Int>()
        ShadowAudioRecord.setSourceProvider { recorder ->
            source.set(recorder.audioSource)
            mode.set(audio.mode)
            captured.countDown()
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInByteArray(buffer: ByteArray, offset: Int, size: Int, blocking: Boolean): Int = -1
            }
        }
        val microphone = AndroidCarLifeMicrophone(
            context,
            CarLifeFrameSender { true },
        )
        try {
            microphone.start()
            assertTrue(captured.await(2, TimeUnit.SECONDS))
            assertEquals(MediaRecorder.AudioSource.MIC, source.get())
            assertEquals(AudioManager.MODE_NORMAL, mode.get())
        } finally {
            microphone.close()
            ShadowAudioRecord.clearSource()
        }
        assertEquals(AudioManager.MODE_NORMAL, audio.mode)
    }

    @Test
    fun sharedGainIsAppliedToCarLifePcmBeforeItLeavesTheMicrophone() {
        val received = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
        val recorder = object : CarLifeAudioRecorder {
            override var recording = false
            private var readOnce = false
            override fun start() { recording = true }
            override fun read(buffer: ByteArray): Int {
                if (readOnce) return -1
                readOnce = true
                byteArrayOf(0x10, 0x27, 0xe0.toByte(), 0xb1.toByte()).copyInto(buffer)
                return 4
            }
            override fun stop() { recording = false }
            override fun release() = Unit
        }
        val microphone = AndroidCarLifeMicrophone(RuntimeEnvironment.getApplication(),
            CarLifeFrameSender { received.offer(it.payload); true },
            recorderFactory = CarLifeAudioRecorderFactory { recorder }, permissionChecker = { true },
            microphoneGainPercent = 200)
        try {
            microphone.start()
            assertArrayEquals(byteArrayOf(0x20, 0x4e, 0, 0x80.toByte()), received.poll(2, TimeUnit.SECONDS))
        } finally { microphone.close() }
    }

    @Test
    fun pcmUsesOfficialVrMicrophoneServiceAndTimestamp() {
        val pcm = byteArrayOf(1, 2, 3, 4)

        val frame = carLifeMicrophoneFrame(pcm, timestamp = 0x12345678)

        assertEquals(CarLifeChannel.VOICE_RECOGNITION, frame.channel)
        assertEquals(CarLifeService.VR_MIC_DATA, frame.serviceType)
        assertEquals(0x12345678, frame.timestamp)
        assertArrayEquals(pcm, frame.payload)
    }

    @Test
    fun staleCaptureGenerationCannotStopReplacement() {
        val generations = CarLifeMicrophoneGeneration()
        val first = generations.begin()
        generations.stop()
        val second = generations.begin()

        assertFalse(generations.finish(first))
        assertTrue(generations.isActive(second))
    }

    @Test
    fun stopWaitsForCaptureThreadBeforeRestartingRecorder() {
        val recorder = BlockingRecorder()
        val microphone = AndroidCarLifeMicrophone(
            context = RuntimeEnvironment.getApplication(),
            sender = CarLifeFrameSender { true },
            recorderFactory = CarLifeAudioRecorderFactory { recorder },
            permissionChecker = { true },
            captureJoinMillis = 1_000,
        )
        val executor = Executors.newFixedThreadPool(2)
        try {
            microphone.start()
            assertTrue(recorder.firstReadStarted.await(1, TimeUnit.SECONDS))

            val stopResult = executor.submit { microphone.stop() }
            assertTrue(recorder.firstStopCalled.await(1, TimeUnit.SECONDS))
            val startAttempted = CountDownLatch(1)
            val restartResult = executor.submit {
                startAttempted.countDown()
                microphone.start()
            }
            assertTrue(startAttempted.await(1, TimeUnit.SECONDS))
            assertThrows(TimeoutException::class.java) {
                restartResult.get(100, TimeUnit.MILLISECONDS)
            }

            recorder.allowFirstReadExit.countDown()
            stopResult.get(1, TimeUnit.SECONDS)
            restartResult.get(1, TimeUnit.SECONDS)
            assertTrue(recorder.secondReadStarted.await(1, TimeUnit.SECONDS))
            assertEquals(2, recorder.startCount.get())
            assertTrue(recorder.recording)

            microphone.close()
            assertFalse(recorder.recording)
            assertEquals(1, recorder.releaseCount.get())
        } finally {
            recorder.allowFirstReadExit.countDown()
            recorder.allowSecondReadExit.countDown()
            runCatching { microphone.close() }
            executor.shutdownNow()
        }
    }

    private class BlockingRecorder : CarLifeAudioRecorder {
        val firstReadStarted = CountDownLatch(1)
        val firstStopCalled = CountDownLatch(1)
        val allowFirstReadExit = CountDownLatch(1)
        val secondReadStarted = CountDownLatch(1)
        val allowSecondReadExit = CountDownLatch(1)
        val startCount = AtomicInteger()
        val releaseCount = AtomicInteger()

        @Volatile
        override var recording = false
            private set

        override fun start() {
            recording = true
            startCount.incrementAndGet()
        }

        override fun read(buffer: ByteArray): Int {
            if (startCount.get() == 1) {
                firstReadStarted.countDown()
                allowFirstReadExit.await()
            } else {
                secondReadStarted.countDown()
                allowSecondReadExit.await()
            }
            return -1
        }

        override fun stop() {
            recording = false
            firstStopCalled.countDown()
            if (startCount.get() > 1) allowSecondReadExit.countDown()
        }

        override fun release() {
            releaseCount.incrementAndGet()
        }
    }
}
