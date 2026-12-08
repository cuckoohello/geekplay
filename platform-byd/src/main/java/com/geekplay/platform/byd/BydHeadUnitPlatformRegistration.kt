package com.geekplay.platform.byd

import android.app.Application
import com.geekplay.platform.host.HeadUnitPlatformComposition
import com.geekplay.platform.host.HeadUnitPlatformPlan
import com.geekplay.platform.host.HeadUnitPlatformRegistration
import com.geekplay.platform.host.HeadUnitPlatformRouteKey
import com.geekplay.platform.host.standardHeadUnitPlatformComposition
import com.geekplay.maintenance.ProjectionControllerProtocolSupportCatalog
import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.HeadUnitProfile
import com.geekplay.vehicle.HeadUnitRuntimeEvidence
import com.geekplay.vehicle.HeadUnitSystemFamilyId

object BydHeadUnitPlatformRegistration : HeadUnitPlatformRegistration {
    override val id: String = "byd"
    override val routeKeys: Set<HeadUnitPlatformRouteKey> = setOf(
        HeadUnitPlatformRouteKey.require(
            brand = "BYD",
            fingerprintNamespace = "BYD-AUTO",
        ),
    )

    override fun verifyRuntime(
        application: Application,
        profile: HeadUnitProfile,
    ): HeadUnitRuntimeEvidence? =
        HeadUnitRuntimeEvidence().takeIf {
            profile.identity.systemFamily == HeadUnitSystemFamilyId("dilink-5")
        }

    override fun supports(
        profile: HeadUnitProfile,
        capability: HeadUnitCapability,
    ): Boolean = false

    override fun materialize(
        application: Application,
        plan: HeadUnitPlatformPlan,
        maintenanceSupports: ProjectionControllerProtocolSupportCatalog,
    ): HeadUnitPlatformComposition =
        standardHeadUnitPlatformComposition(plan)
}
