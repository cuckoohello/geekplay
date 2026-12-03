package com.geekplay

import android.app.Activity
import android.os.Build
import android.util.DisplayMetrics
import android.view.ViewGroup
import com.geekplay.platform.host.HeadUnitBuildIdentity
import com.geekplay.ui.host.HostHeadUnitInfo
import com.geekplay.ui.host.HostHevcTestStatus
import com.geekplay.vehicle.HeadUnitProfile
import com.geekplay.vehicle.HeadUnitProfiles
import org.json.JSONObject

internal fun headUnitInformation(activity: Activity, build: HeadUnitBuildIdentity, profile: HeadUnitProfile?): HostHeadUnitInfo {
    val metrics = DisplayMetrics()
    @Suppress("DEPRECATION")
    activity.windowManager.defaultDisplay.getRealMetrics(metrics)
    val root = activity.window.decorView.findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0)
    val resolved = profile ?: HeadUnitProfiles.STANDARD_ANDROID
    return HostHeadUnitInfo(resolved.id.value, resolved.identity.manufacturer.value,
        resolved.identity.platformArchitecture.value, resolved.identity.model.value, resolved.identity.systemFamily.value,
        build.manufacturer, build.brand, build.model, build.product, build.device, build.fingerprint, build.display,
        Build.VERSION.RELEASE.orEmpty(), build.apiLevel, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi,
        root?.width ?: 0, root?.height ?: 0)
}

/** Deliberately whitelisted: no device serial, network credentials or location coordinates. */
internal fun headUnitInformationJson(info: HostHeadUnitInfo, hevc: HostHevcTestStatus): String = JSONObject()
    .put("profileId", info.profileId)
    .put("vehicle", JSONObject().put("manufacturer", info.vehicleManufacturer).put("platform", info.platform)
        .put("model", info.vehicleModel).put("systemFamily", info.systemFamily))
    .put("androidBuild", JSONObject().put("manufacturer", info.buildManufacturer).put("brand", info.buildBrand)
        .put("model", info.buildModel).put("product", info.buildProduct).put("device", info.buildDevice)
        .put("fingerprint", info.buildFingerprint).put("display", info.buildDisplay)
        .put("version", info.androidVersion).put("apiLevel", info.apiLevel))
    .put("display", JSONObject().put("width", info.screenWidth).put("height", info.screenHeight)
        .put("densityDpi", info.densityDpi).put("windowWidth", info.windowWidth).put("windowHeight", info.windowHeight))
    .put("hardwareHevcTest", hevc.name).toString(2)
