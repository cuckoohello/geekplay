package com.geekplay

import com.geekplay.configuration.HostSettings
import com.geekplay.configuration.HostUiId
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.projection.ConnectionMethodDescriptor
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ConnectionInitiation
import com.geekplay.projection.ProtocolCatalog
import com.geekplay.projection.ProtocolDescriptor
import com.geekplay.projection.ProtocolId
import com.geekplay.ui.xcertplay.XcertPlayHostUiProvider
import com.geekplay.ui.geekplay.GeekPlayHostUiProvider
import com.geekplay.ui.host.HostUiCatalog
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostProductSettingsValidationTest {
    private val carPlay = ProtocolId("carplay")
    private val carLife = ProtocolId("carlife")
    private val carPlayWireless = ConnectionMethodKey(
        carPlay,
        ConnectionMethodId("bluetooth-bootstrap"),
    )
    private val carLifeWireless = ConnectionMethodKey(
        carLife,
        ConnectionMethodId("wifi-direct"),
    )
    private val protocols = ProtocolCatalog(
        listOf(
            descriptor(carPlayWireless),
            descriptor(carLifeWireless),
        ),
    )
    private val hostUis = HostUiCatalog(
        listOf(GeekPlayHostUiProvider, XcertPlayHostUiProvider),
    )

    @Test
    fun exactCatalogIdentitySetIsAccepted() {
        assertTrue(
            isRegisteredProductSettings(
                settings = testProductSettings(),
                protocols = protocols,
                hostUis = hostUis,
            ),
        )
    }

    @Test
    fun missingUnknownOrStaleIdentityIsRejected() {
        val baseline = testProductSettings()
        val unknown = ConnectionMethodKey(
            ProtocolId("hicar"),
            ConnectionMethodId("wireless"),
        )
        val missing = baseline.copy(
            projection = ProjectionSettings(
                selectedProtocol = carPlay,
                selectedMethodByProtocol = mapOf(carPlay to carPlayWireless.method),
            ),
        )
        val extra = baseline.copy(
            projection = ProjectionSettings(
                selectedProtocol = carPlay,
                selectedMethodByProtocol =
                    baseline.projection.selectedMethodByProtocol +
                        (unknown.protocol to unknown.method),
            ),
        )
        val unknownUi = baseline.copy(
            host = HostSettings(uiMode = HostUiId("future-dashboard")),
        )
        val staleNetwork = baseline.withNetwork(
            ConnectionMethodKey(carLife, ConnectionMethodId("hotspot")),
            ProjectionNetworkSettings(),
        )
        val staleProtocolOverride = baseline.copy(
            projection = baseline.projection.copy(
                protocolEnabledOverrides = mapOf(unknown.protocol to false),
            ),
        )

        listOf(missing, extra, unknownUi, staleNetwork, staleProtocolOverride).forEach { settings ->
            assertFalse(isRegisteredProductSettings(settings, protocols, hostUis))
        }
    }

    private fun descriptor(method: ConnectionMethodKey): ProtocolDescriptor =
        ProtocolDescriptor(
            method.protocol,
            listOf(
                ConnectionMethodDescriptor(
                    id = method.method,
                    kind = ConnectionMethodKind.WIRELESS,
                    initiation = ConnectionInitiation.SELECT_DEVICE,
                ),
            ),
        )
}
