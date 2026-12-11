package com.geekplay.ui.host

import android.content.Context
import com.geekplay.configuration.VideoResolutionScale

/** Shared tier labels for protocol-owned video resolution settings. */
object VideoResolutionLabels {
    fun option(context: Context, step: Int): String =
        context.getString(nameRes(VideoResolutionScale.snap(step)))

    fun description(context: Context, step: Int): String =
        context.getString(descriptionRes(VideoResolutionScale.snap(step)))

    private fun nameRes(step: Int): Int = when (step) {
        10 -> R.string.host_settings_video_resolution_native
        8 -> R.string.host_settings_video_resolution_clear
        7 -> R.string.host_settings_video_resolution_balanced
        5 -> R.string.host_settings_video_resolution_smooth
        else -> R.string.host_settings_video_resolution_fast
    }

    private fun descriptionRes(step: Int): Int = when (step) {
        10 -> R.string.host_settings_video_resolution_native_description
        8 -> R.string.host_settings_video_resolution_clear_description
        7 -> R.string.host_settings_video_resolution_balanced_description
        5 -> R.string.host_settings_video_resolution_smooth_description
        else -> R.string.host_settings_video_resolution_fast_description
    }
}
