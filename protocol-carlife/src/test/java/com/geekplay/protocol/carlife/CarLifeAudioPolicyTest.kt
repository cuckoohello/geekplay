package com.geekplay.protocol.carlife

import android.media.AudioManager
import com.geekplay.platform.android.audio.NavigationAudioFocusGain
import com.geekplay.platform.android.audio.NavigationAudioOutputPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarLifeAudioPolicyTest {
    @Test
    fun prebufferTargetsSixtyMillisecondsWithoutFillingTrack() {
        assertEquals(
            10_584,
            carLifeAudioPrebufferBytes(
                config = CarLifeAudioConfig(44_100, 2, 16),
                trackBufferBytes = 16 * 1_024,
            ),
        )
        assertEquals(
            7_680,
            carLifeAudioPrebufferBytes(
                config = CarLifeAudioConfig(48_000, 2, 16),
                trackBufferBytes = 10 * 1_024,
            ),
        )
    }

    @Test
    fun prebufferAccountsForMonoEightBitFrames() {
        assertEquals(
            960,
            carLifeAudioPrebufferBytes(
                config = CarLifeAudioConfig(16_000, 1, 8),
                trackBufferBytes = 4_096,
            ),
        )
    }

    @Test
    fun configuredDurationExpandsTrackCapacityAndPrebuffer() {
        val config = CarLifeAudioConfig(44_100, 2, 16)
        val shortTrack = carLifeAudioTrackBufferBytes(config, 4_096, 100)
        val longTrack = carLifeAudioTrackBufferBytes(config, 4_096, 400)

        assertEquals(23_520, shortTrack)
        assertEquals(94_080, longTrack)
        assertEquals(17_640, carLifeAudioPrebufferBytes(config, shortTrack, 100))
        assertEquals(70_560, carLifeAudioPrebufferBytes(config, longTrack, 400))
    }

    @Test
    fun prebufferWritesStopExactlyAtTheStartThreshold() {
        assertEquals(
            2_000,
            carLifeAudioWriteSize(
                remainingChunkBytes = 8_192,
                playbackReady = false,
                bufferedBytes = 8_000,
                prebufferBytes = 10_000,
            ),
        )
        assertEquals(
            8_192,
            carLifeAudioWriteSize(
                remainingChunkBytes = 8_192,
                playbackReady = true,
                bufferedBytes = 10_000,
                prebufferBytes = 10_000,
            ),
        )
    }

    @Test
    fun reliableUnderrunCounterIgnoresTemporaryQueueGaps() {
        val gate = CarLifeAudioRebufferGate(
            reliableUnderrunCount = true,
            initialUnderruns = 4,
        )

        repeat(10) {
            assertEquals(
                false,
                gate.observe(
                    pcmAvailable = false,
                    playbackReady = true,
                    underruns = 4,
                ),
            )
        }
        assertEquals(
            true,
            gate.observe(
                pcmAvailable = true,
                playbackReady = true,
                underruns = 5,
            ),
        )
    }

    @Test
    fun counterlessFallbackRequiresConsecutiveEmptyPolls() {
        val gate = CarLifeAudioRebufferGate(
            reliableUnderrunCount = false,
            initialUnderruns = 0,
            emptyPollLimit = 3,
        )

        assertEquals(false, gate.observe(false, true, 0))
        assertEquals(false, gate.observe(false, true, 0))
        assertEquals(false, gate.observe(true, true, 0))
        assertEquals(false, gate.observe(false, true, 0))
        assertEquals(false, gate.observe(false, true, 0))
        assertEquals(true, gate.observe(false, true, 0))
    }

    @Test
    fun pcmQueueBoundsBytesAndKeepsTheNewestAudio() {
        val queue = CarLifePcmQueue(
            maximumChunks = 4,
            maximumBytes = 10,
        )

        assertEquals(0, queue.submit(byteArrayOf(1, 1, 1, 1)))
        assertEquals(0, queue.submit(byteArrayOf(2, 2, 2, 2)))
        assertEquals(1, queue.submit(byteArrayOf(3, 3, 3, 3)))

        assertEquals(8, queue.queuedBytes())
        assertEquals(2.toByte(), queue.poll(0)?.first())
        assertEquals(3.toByte(), queue.poll(0)?.first())
        assertEquals(0, queue.queuedBytes())
        queue.close()
    }

    @Test
    fun pcmQueueRetainsOneOversizedLatestChunk() {
        val queue = CarLifePcmQueue(
            maximumChunks = 2,
            maximumBytes = 4,
        )

        assertEquals(0, queue.submit(ByteArray(8) { 7 }))

        assertEquals(8, queue.queuedBytes())
        assertEquals(8, queue.poll(0)?.size)
        queue.close()
    }

    @Test
    fun mediaNeverRequestsAudioFocus() {
        assertNull(
            carLifeAudioFocusGain(CarLifeAudioStream.MEDIA, duckPlan()),
        )
    }

    @Test
    fun ttsUsesStandardDuckableNavigationFocus() {
        assertEquals(
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
            carLifeAudioFocusGain(CarLifeAudioStream.TTS, duckPlan()),
        )
    }

    @Test
    fun ttsMixingDoesNotRequestAudioFocus() {
        assertNull(
            carLifeAudioFocusGain(
                CarLifeAudioStream.TTS,
                NavigationAudioOutputPlan(
                    streamType = AudioManager.STREAM_MUSIC,
                    focusGain = null,
                ),
            ),
        )
    }

    @Test
    fun voiceRecognitionRequestsTransientFocusOnlyWhenTheSharedSwitchIsEnabled() {
        assertEquals(
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
            carLifeAudioFocusGain(CarLifeAudioStream.VOICE_RECOGNITION, duckPlan(), assistantRequestsFocus = true),
        )
        assertNull(carLifeAudioFocusGain(CarLifeAudioStream.VOICE_RECOGNITION, duckPlan(), assistantRequestsFocus = false))
    }

    private fun duckPlan() = NavigationAudioOutputPlan(
        streamType = AudioManager.STREAM_MUSIC,
        focusGain = NavigationAudioFocusGain.MAY_DUCK,
    )
}
