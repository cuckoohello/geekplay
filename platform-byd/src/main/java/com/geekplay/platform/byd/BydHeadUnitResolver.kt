package com.geekplay.platform.byd

import com.geekplay.platform.host.HeadUnitBuildIdentity
import com.geekplay.vehicle.ResolvedHeadUnitProfile

object BydHeadUnitResolver {
    fun resolve(evidence: HeadUnitBuildIdentity): ResolvedHeadUnitProfile? {
        val profile = GeneratedBydHeadUnitProfileIndex.profileFor(evidence) ?: return null
        return ResolvedHeadUnitProfile(profile)
    }
}
