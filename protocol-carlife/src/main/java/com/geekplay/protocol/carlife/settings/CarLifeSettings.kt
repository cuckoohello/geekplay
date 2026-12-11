package com.geekplay.protocol.carlife.settings

import com.geekplay.configuration.VideoResolutionScale
import com.geekplay.configuration.VideoFrameRate
import com.geekplay.projection.ProtocolSettingsKey
import com.geekplay.projection.ProtocolSettingsValue
import com.geekplay.protocol.carlife.CARLIFE_PROTOCOL_ID

/**
 * CarLife-owned audio routing settings.
 *
 * The value is deliberately independent from CarPlay's equivalent setting: each protocol
 * negotiates its own audio path with the phone.
 */
data class CarLifeSettings(
    val carBluetoothAudioEnabled: Boolean = false,
    val videoScaleTenths: Int = DEFAULT_VIDEO_SCALE_TENTHS,
    val targetVideoFrameRate: Int = DEFAULT_TARGET_VIDEO_FRAME_RATE,
) : ProtocolSettingsValue {
    fun normalized(): CarLifeSettings = copy(
        videoScaleTenths = VideoResolutionScale.snap(videoScaleTenths),
        targetVideoFrameRate = VideoFrameRate.sanitize(targetVideoFrameRate),
    )

    companion object {
        val KEY = ProtocolSettingsKey(CARLIFE_PROTOCOL_ID, CarLifeSettings::class.java)
        const val MIN_VIDEO_SCALE_TENTHS = VideoResolutionScale.MIN_TENTHS
        const val MAX_VIDEO_SCALE_TENTHS = VideoResolutionScale.MAX_TENTHS
        const val DEFAULT_VIDEO_SCALE_TENTHS = VideoResolutionScale.DEFAULT_TENTHS
        val VIDEO_SCALE_STEPS_TENTHS: List<Int> = VideoResolutionScale.STEPS_TENTHS
        const val MIN_TARGET_VIDEO_FRAME_RATE = VideoFrameRate.MIN
        const val MAX_TARGET_VIDEO_FRAME_RATE = VideoFrameRate.MAX
        const val TARGET_VIDEO_FRAME_RATE_STEP = VideoFrameRate.STEP
        const val DEFAULT_TARGET_VIDEO_FRAME_RATE = VideoFrameRate.DEFAULT
        val TARGET_VIDEO_FRAME_RATE_STEPS: List<Int> =
            (MIN_TARGET_VIDEO_FRAME_RATE..MAX_TARGET_VIDEO_FRAME_RATE step TARGET_VIDEO_FRAME_RATE_STEP).toList()
    }
}
