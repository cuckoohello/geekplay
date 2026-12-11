package com.geekplay.protocol.carplay.settings

import com.geekplay.configuration.VideoResolutionScale
import com.geekplay.configuration.VideoFrameRate
import com.geekplay.protocol.carplay.CARPLAY_PROTOCOL_ID
import com.geekplay.projection.ProtocolSettingsKey
import com.geekplay.projection.ProtocolSettingsValue

enum class CarPlayDock {
    AUTOMATIC,
    DRIVER_SIDE,
    BOTTOM,
}

data class CarPlaySettings(
    val displayScaleTenths: Int = DEFAULT_DISPLAY_SCALE_TENTHS,
    val targetVideoFrameRate: Int = DEFAULT_TARGET_VIDEO_FRAME_RATE,
    val hevcEnabled: Boolean = true,
    val hevcSoftwareDecoderEnabled: Boolean = false,
    val advancedAudioChannelMapping: Boolean = false,
    val carBluetoothAudioEnabled: Boolean = false,
    val audioPacketCaptureEnabled: Boolean = false,
    val oemLabel: String = DEFAULT_OEM_LABEL,
    val dock: CarPlayDock = CarPlayDock.AUTOMATIC,
    val rightHandDrive: Boolean = false,
) : ProtocolSettingsValue {
    fun normalized(): CarPlaySettings = copy(
        displayScaleTenths = VideoResolutionScale.snap(displayScaleTenths),
        targetVideoFrameRate = VideoFrameRate.sanitize(targetVideoFrameRate),
    )

    companion object {
        val KEY = ProtocolSettingsKey(CARPLAY_PROTOCOL_ID, CarPlaySettings::class.java)
        const val DEFAULT_OEM_LABEL = "Head Unit"
        const val MIN_DISPLAY_SCALE_TENTHS = VideoResolutionScale.MIN_TENTHS
        const val MAX_DISPLAY_SCALE_TENTHS = VideoResolutionScale.MAX_TENTHS
        const val DEFAULT_DISPLAY_SCALE_TENTHS = VideoResolutionScale.DEFAULT_TENTHS
        val DISPLAY_SCALE_STEPS_TENTHS: List<Int> = VideoResolutionScale.STEPS_TENTHS
        const val MIN_TARGET_VIDEO_FRAME_RATE = VideoFrameRate.MIN
        const val MAX_TARGET_VIDEO_FRAME_RATE = VideoFrameRate.MAX
        const val TARGET_VIDEO_FRAME_RATE_STEP = VideoFrameRate.STEP
        const val DEFAULT_TARGET_VIDEO_FRAME_RATE = VideoFrameRate.DEFAULT
        val TARGET_VIDEO_FRAME_RATE_STEPS: List<Int> =
            (MIN_TARGET_VIDEO_FRAME_RATE..MAX_TARGET_VIDEO_FRAME_RATE step TARGET_VIDEO_FRAME_RATE_STEP).toList()
    }
}
