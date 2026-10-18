package com.geekplay

import com.geekplay.airplay.AirPlayDisplaySettings
import com.geekplay.configuration.ProjectionPerformanceSettings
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
    fun sharedFrameRateRangeMatchesTheAirPlayDisplayRuntime() {
        assertEquals(
            AirPlayDisplaySettings.MIN_FPS,
            ProjectionPerformanceSettings.MIN_TARGET_VIDEO_FRAME_RATE,
        )
        assertEquals(
            AirPlayDisplaySettings.MAX_FPS,
            ProjectionPerformanceSettings.MAX_TARGET_VIDEO_FRAME_RATE,
        )
        assertEquals(
            AirPlayDisplaySettings.FPS_STEP,
            ProjectionPerformanceSettings.TARGET_VIDEO_FRAME_RATE_STEP,
        )
        assertEquals(
            AirPlayDisplaySettings.DEFAULT_FPS,
            ProjectionPerformanceSettings.DEFAULT_TARGET_VIDEO_FRAME_RATE,
        )
    }
}
