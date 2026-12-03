package com.geekplay.vehicle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeadUnitVideoInheritanceTest {
    @Test
    fun e01VideoDefaultStaysAtModelScopeAndVariantsCanOverrideItExplicitly() {
        val manufacturer = HeadUnitManufacturerId("geely")
        val platform = HeadUnitPlatformArchitectureId("ge13")
        val family = HeadUnitSystemFamilyId("gkui")
        val e01 = HeadUnitModelId("e01")
        val sibling = HeadUnitModelId("sibling")
        val inherited = HeadUnitVariantRegistration(HeadUnitProfileId("e01.default"), HeadUnitIdentity(manufacturer, platform, e01, family))
        val override = HeadUnitVariantRegistration(HeadUnitProfileId("e01.new-video"),
            inherited.identity.copy(variant = HeadUnitVariantId("new-video")),
            HeadUnitProfileFacts(video = HeadUnitFact.Override(HeadUnitVideoProfile(true))))
        val other = HeadUnitVariantRegistration(HeadUnitProfileId("sibling.default"), HeadUnitIdentity(manufacturer, platform, sibling, family))
        val catalog = ProductHeadUnitProfileCatalog(listOf(HeadUnitManufacturerRegistration(manufacturer)),
            listOf(HeadUnitPlatformProfileRegistration(manufacturer, platform, family)),
            listOf(HeadUnitModelProfileRegistration(manufacturer, platform, e01, HeadUnitProfileFacts(video = HeadUnitFact.Override(HeadUnitVideoProfile(false)))),
                HeadUnitModelProfileRegistration(manufacturer, platform, sibling)),
            listOf(inherited, override, other))
        assertEquals(false, catalog.byId(inherited.id)?.video?.hevcEnabledByDefault)
        assertEquals(true, catalog.byId(override.id)?.video?.hevcEnabledByDefault)
        assertNull(requireNotNull(catalog.byId(other.id)).video.hevcEnabledByDefault)
    }
}
