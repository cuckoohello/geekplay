package com.geekplay.platform.gkui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ApplicationInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.HeadUnitRuntimeEvidence
import com.geekplay.vehicle.HeadUnitProfile

internal data class GkuiHeadUnitEvidence(
    val softApReflectionAvailable: Boolean,
    val systemSettingsWritable: Boolean,
    val rpcServiceAvailable: Boolean,
    val extraUtilsServiceAvailable: Boolean = false,
)

object GkuiRuntimeVerifier {
    const val ECARX_BLUETOOTH_PACKAGE = "ecarx.bluetooth.service"

    fun verifyRuntime(
        context: Context,
        profile: HeadUnitProfile,
    ): HeadUnitRuntimeEvidence? {
        if (!GkuiAdapterSupport.owns(profile)) return null
        val systemEcarxBluetooth = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getApplicationInfo(ECARX_BLUETOOTH_PACKAGE, 0)
        }.getOrNull()?.let(::isSystemApplication) == true
        if (!systemEcarxBluetooth) return null

        val wifiManager =
            context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val softApReflectionAvailable =
            if (HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL in profile.declaredCapabilities) {
                wifiManager?.let {
                    runCatching { hasPrivateSoftApMethods(it.javaClass) }.getOrDefault(false)
                } == true
            } else {
                false
            }
        val e01 = GkuiAdapterSupport.supportsE01Adapters(profile)
        return runtimeEvidence(
            profile,
            GkuiHeadUnitEvidence(
                softApReflectionAvailable = softApReflectionAvailable,
                systemSettingsWritable =
                    HeadUnitCapability.OEM_NAVIGATION_MIXING in profile.declaredCapabilities &&
                        canWriteSystemSettings(context),
                rpcServiceAvailable =
                    e01 &&
                        E01RpcService.serviceAvailable(),
                extraUtilsServiceAvailable =
                    e01 &&
                        E01RootBridge.serviceAvailable(),
            ),
        )
    }

    internal fun runtimeEvidence(
        profile: HeadUnitProfile,
        evidence: GkuiHeadUnitEvidence,
    ): HeadUnitRuntimeEvidence {
        val availableCapabilities = buildSet {
            if (
                HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH in profile.declaredCapabilities
            ) {
                add(HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH)
            }
            if (
                evidence.softApReflectionAvailable &&
                HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL in profile.declaredCapabilities
            ) {
                add(HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL)
            }
            if (
                evidence.systemSettingsWritable &&
                HeadUnitCapability.OEM_NAVIGATION_MIXING in profile.declaredCapabilities
            ) {
                add(HeadUnitCapability.OEM_NAVIGATION_MIXING)
            }
            if (
                evidence.rpcServiceAvailable &&
                HeadUnitCapability.VEHICLE_STATUS in profile.declaredCapabilities
            ) {
                add(HeadUnitCapability.VEHICLE_STATUS)
            }
            if (
                evidence.rpcServiceAvailable &&
                HeadUnitCapability.DAYTIME_RUNNING_LIGHT_CONTROL in
                profile.declaredCapabilities
            ) {
                add(HeadUnitCapability.DAYTIME_RUNNING_LIGHT_CONTROL)
            }
            if (
                evidence.extraUtilsServiceAvailable &&
                HeadUnitCapability.EXTERNAL_PROJECTION_CONTROLLER_RECOVERY in
                profile.declaredCapabilities
            ) {
                add(HeadUnitCapability.EXTERNAL_PROJECTION_CONTROLLER_RECOVERY)
            }
        }
        return HeadUnitRuntimeEvidence(availableCapabilities)
    }

    internal fun isSystemApplication(info: ApplicationInfo): Boolean =
        info.flags and (
            ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            ) != 0

    internal fun hasPrivateSoftApMethods(type: Class<*>): Boolean {
        val methods = type.methods.asSequence() + type.declaredMethods.asSequence()
        val signatures = methods.map { method ->
            method.name to method.parameterTypes.toList()
        }.toSet()
        return ("getWifiApState" to emptyList<Class<*>>()) in signatures &&
            ("getWifiApConfiguration" to emptyList<Class<*>>()) in signatures &&
            signatures.any { (name, parameters) ->
                name == "setWifiApEnabled" &&
                    parameters.size == 2 &&
                    parameters[1] == Boolean::class.javaPrimitiveType
            }
    }

    internal fun canWriteSystemSettings(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.System.canWrite(context)
        } else {
            context.checkCallingOrSelfPermission(Manifest.permission.WRITE_SETTINGS) ==
                PackageManager.PERMISSION_GRANTED
        }
}
