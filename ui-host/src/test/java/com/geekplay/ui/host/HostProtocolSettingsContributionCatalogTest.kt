package com.geekplay.ui.host

import com.geekplay.projection.ProtocolId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class HostProtocolSettingsContributionCatalogTest {
    @Test
    fun resolvesFiftyIndependentProtocolContributionsByStableIdentity() {
        val contributions = (0 until 50).map { index ->
            FakeContribution(ProtocolId("protocol-$index"))
        }

        val catalog = HostProtocolSettingsContributionCatalog(contributions)

        assertEquals(50, catalog.contributions.size)
        contributions.forEach { contribution ->
            assertSame(contribution, catalog.find(contribution.protocolId))
        }
        assertEquals(null, catalog.find(ProtocolId("not-registered")))
    }

    @Test
    fun rejectsDuplicateProtocolContributions() {
        val protocolId = ProtocolId("duplicate")

        assertThrows(IllegalArgumentException::class.java) {
            HostProtocolSettingsContributionCatalog(
                listOf(
                    FakeContribution(protocolId),
                    FakeContribution(protocolId),
                ),
            )
        }
    }

    private class FakeContribution(
        override val protocolId: ProtocolId,
    ) : HostProtocolSettingsContribution {
        override fun build(
            section: HostProtocolSettingsSection,
            environment: HostProtocolSettingsEnvironment,
        ) = HostProtocolSettingsScreenModel.EMPTY
    }
}
