package com.geekplay.ui.host

import android.content.Context
import com.geekplay.configuration.VideoResolutionScale

/** Shared tier labels for protocol-owned video resolution settings. */
object VideoResolutionLabels {
    fun option(context: Context, tenths: Int): String {
        val value = VideoResolutionScale.snap(tenths)
        return context.getString(
            R.string.host_settings_video_resolution_option,
            context.getString(nameRes(value)),
            VideoResolutionScale.percent(value),
        )
    }

    fun description(context: Context, tenths: Int): String =
        context.getString(descriptionRes(VideoResolutionScale.snap(tenths)))

    private fun nameRes(tenths: Int): Int = when (tenths) {
        10 -> R.string.host_settings_video_resolution_native
        8 -> R.string.host_settings_video_resolution_clear
        6 -> R.string.host_settings_video_resolution_balanced
        4 -> R.string.host_settings_video_resolution_smooth
        else -> R.string.host_settings_video_resolution_fast
    }

    private fun descriptionRes(tenths: Int): Int = when (tenths) {
        10 -> R.string.host_settings_video_resolution_native_description
        8 -> R.string.host_settings_video_resolution_clear_description
        6 -> R.string.host_settings_video_resolution_balanced_description
        4 -> R.string.host_settings_video_resolution_smooth_description
        else -> R.string.host_settings_video_resolution_fast_description
    }
}
