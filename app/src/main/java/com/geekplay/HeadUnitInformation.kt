package com.geekplay

import android.app.Activity
import android.util.DisplayMetrics
import android.view.ViewGroup
import com.geekplay.platform.host.HeadUnitBuildIdentity
import com.geekplay.vehicle.HeadUnitProfile
import com.geekplay.vehicle.HeadUnitProfiles

internal data class HeadUnitInformation(
    val build: HeadUnitBuildIdentity,
    val profile: HeadUnitProfile,
    val screenWidth: Int,
    val screenHeight: Int,
    val densityDpi: Int,
    val windowWidth: Int,
    val windowHeight: Int,
)

internal fun headUnitInformation(activity: Activity, build: HeadUnitBuildIdentity, profile: HeadUnitProfile?): HeadUnitInformation {
    val metrics = DisplayMetrics()
    @Suppress("DEPRECATION")
    activity.windowManager.defaultDisplay.getRealMetrics(metrics)
    val root = activity.window.decorView.findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0)
    return HeadUnitInformation(
        build = build,
        profile = profile ?: HeadUnitProfiles.STANDARD_ANDROID,
        screenWidth = metrics.widthPixels,
        screenHeight = metrics.heightPixels,
        densityDpi = metrics.densityDpi,
        windowWidth = root?.width ?: 0,
        windowHeight = root?.height ?: 0,
    )
}
