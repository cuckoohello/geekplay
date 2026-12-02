package com.geekplay.platform.gkui

import com.geekplay.vehicle.HeadUnitManufacturerId
import com.geekplay.vehicle.HeadUnitModelId
import com.geekplay.vehicle.HeadUnitPlatformArchitectureId
import com.geekplay.vehicle.HeadUnitProfile
import com.geekplay.vehicle.HeadUnitSystemFamilyId

internal object GkuiAdapterSupport {
    private val geelyManufacturer = HeadUnitManufacturerId("geely")
    private val gkuiSystem = HeadUnitSystemFamilyId("gkui")
    private val ge13Architecture = HeadUnitPlatformArchitectureId("ge13")
    private val e01Model = HeadUnitModelId("e01")

    fun owns(profile: HeadUnitProfile): Boolean =
        profile.identity.manufacturer == geelyManufacturer &&
            profile.identity.systemFamily == gkuiSystem

    fun supportsE01Adapters(profile: HeadUnitProfile): Boolean =
        supportsGe13Adapters(profile) && profile.identity.model == e01Model

    fun supportsGe13Adapters(profile: HeadUnitProfile): Boolean =
        owns(profile) && profile.identity.platformArchitecture == ge13Architecture
}
