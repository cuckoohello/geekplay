package com.geekplay

import com.geekplay.airplay.AirPlayDisplaySettings
import com.geekplay.configuration.ProjectionPerformanceSettings
import com.geekplay.configuration.VideoFrameRate
import com.geekplay.media.MainMediaAudioBuffer
import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectionPerformanceSettingsContractTest {
    @Test
    fun sharedAudioBufferRangeMatchesTheCarPlayRuntimePolicy() {
        assertEquals(
            MainMediaAudioBuffer.MIN_DURATION_MS,
            ProjectionPerformanceSettings.MIN_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS,
        )
        assertEquals(
            MainMediaAudioBuffer.MAX_DURATION_MS,
            ProjectionPerformanceSettings.MAX_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS,
        )
        assertEquals(
            MainMediaAudioBuffer.STEP_DURATION_MS,
            ProjectionPerformanceSettings.MAIN_MEDIA_AUDIO_BUFFER_DURATION_STEP_MS,
        )
        assertEquals(
            MainMediaAudioBuffer.DEFAULT_DURATION_MS,
            ProjectionPerformanceSettings.DEFAULT_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS,
        )
    }

    @Test
    fun frameRateRangeMatchesTheAirPlayDisplayRuntime() {
        assertEquals(
            AirPlayDisplaySettings.MIN_FPS,
            VideoFrameRate.MIN,
        )
        assertEquals(
            AirPlayDisplaySettings.MAX_FPS,
            VideoFrameRate.MAX,
        )
        assertEquals(
            AirPlayDisplaySettings.FPS_STEP,
            VideoFrameRate.STEP,
        )
        assertEquals(
            AirPlayDisplaySettings.DEFAULT_FPS,
            VideoFrameRate.DEFAULT,
        )
    }
}
