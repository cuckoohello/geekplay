package com.geekplay.platform.gkui

import com.geekplay.vehicle.HeadUnitIdentity
import com.geekplay.vehicle.HeadUnitManufacturerId
import com.geekplay.vehicle.HeadUnitModelId
import com.geekplay.vehicle.HeadUnitPlatformArchitectureId
import com.geekplay.vehicle.HeadUnitProfile
import com.geekplay.vehicle.HeadUnitSystemFamilyId

object GkuiHeadUnitProfiles {
    private val geelyManufacturer = HeadUnitManufacturerId("geely")
    private val gkuiSystem = HeadUnitSystemFamilyId("gkui")
    private val ge13Architecture = HeadUnitPlatformArchitectureId("ge13")
    private val e01Model = HeadUnitModelId("e01")

    private val e01Identity = HeadUnitIdentity(
        manufacturer = geelyManufacturer,
        platformArchitecture = ge13Architecture,
        model = e01Model,
        systemFamily = gkuiSystem,
    )

    val GEELY_E01: HeadUnitProfile
        get() = requireNotNull(
            GeneratedGkuiHeadUnitProfileIndex.catalog.resolve(e01Identity),
        )

    fun owns(profile: HeadUnitProfile): Boolean =
        profile.identity.manufacturer == geelyManufacturer &&
            profile.identity.systemFamily == gkuiSystem

    fun supportsSharedGkuiAdapters(profile: HeadUnitProfile): Boolean = owns(profile)

    fun supportsGe13Adapters(profile: HeadUnitProfile): Boolean =
        owns(profile) && profile.identity.platformArchitecture == ge13Architecture
}
