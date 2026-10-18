package com.geekplay.platform.byd

import android.app.Application
import com.geekplay.platform.host.HeadUnitBuildIdentity
import com.geekplay.platform.host.HeadUnitPlatformComposition
import com.geekplay.platform.host.HeadUnitPlatformPlan
import com.geekplay.platform.host.HeadUnitPlatformRegistration
import com.geekplay.platform.host.HeadUnitPlatformRouteKey
import com.geekplay.platform.host.standardHeadUnitPlatformComposition
import com.geekplay.recovery.ProjectionRecoveryProtocolSupportCatalog
import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.HeadUnitProfile
import com.geekplay.vehicle.ResolvedHeadUnitProfile

object BydHeadUnitPlatformRegistration : HeadUnitPlatformRegistration {
    override val id: String = "byd"
    override val routeKeys: Set<HeadUnitPlatformRouteKey> = setOf(
        HeadUnitPlatformRouteKey.require(
            brand = "BYD",
            fingerprintNamespace = "BYD-AUTO",
        ),
    )

    override fun verifyAndResolve(
        application: Application,
        buildIdentity: HeadUnitBuildIdentity,
    ): ResolvedHeadUnitProfile? =
        BydHeadUnitResolver.resolve(buildIdentity)

    override fun supports(
        profile: HeadUnitProfile,
        capability: HeadUnitCapability,
    ): Boolean = false

    override fun materialize(
        application: Application,
        plan: HeadUnitPlatformPlan,
        recoverySupports: ProjectionRecoveryProtocolSupportCatalog,
    ): HeadUnitPlatformComposition =
        standardHeadUnitPlatformComposition(plan)
}
