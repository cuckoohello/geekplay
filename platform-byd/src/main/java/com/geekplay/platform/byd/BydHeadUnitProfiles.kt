package com.geekplay.platform.byd

import com.geekplay.vehicle.HeadUnitIdentity
import com.geekplay.vehicle.HeadUnitManufacturerId
import com.geekplay.vehicle.HeadUnitModelId
import com.geekplay.vehicle.HeadUnitPlatformArchitectureId
import com.geekplay.vehicle.HeadUnitProfile
import com.geekplay.vehicle.HeadUnitSystemFamilyId
import com.geekplay.vehicle.HeadUnitVariantId

/**
 * One field-evidenced BYD centre-screen profile.
 *
 * DiPlay documents a 2024 Tang with DiLink 5.0 and a 2560×1440 centre screen. This profile
 * deliberately declares no HUD, instrument-cluster, ambient-light, Binder or ADB capability.
 */
object BydHeadUnitProfiles {
    private val manufacturer = HeadUnitManufacturerId("byd")
    private val system = HeadUnitSystemFamilyId("dilink-5")
    private val platform = HeadUnitPlatformArchitectureId("dilink-5-center")
    private val model = HeadUnitModelId("tang-2024")
    private val identity = HeadUnitIdentity(
        manufacturer = manufacturer,
        platformArchitecture = platform,
        model = model,
        systemFamily = system,
        variant = HeadUnitVariantId("dilink-5"),
    )

    val TANG_2024_DILINK_5: HeadUnitProfile
        get() = requireNotNull(
            GeneratedBydHeadUnitProfileIndex.catalog.resolve(identity),
        )
}
