package com.geekplay.platform.gkui

import com.geekplay.platform.host.HeadUnitBuildIdentity
import com.geekplay.vehicle.profiles.ShippedHeadUnitProfiles

internal val e01Profile = requireNotNull(
    ShippedHeadUnitProfiles.profileFor(
        HeadUnitBuildIdentity(
            manufacturer = "alps",
            brand = "NEUSOFT",
            model = "E01",
            product = "ge13",
            device = "GE13QJ",
            fingerprint = "NEUSOFT/ge13/GE13QJ:5.1/build",
            display = "test-build",
            apiLevel = 22,
        ),
    ),
)
