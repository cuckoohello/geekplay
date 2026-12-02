package com.geekplay

import com.geekplay.configuration.ManualHotspotSecurity
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ManualHotspotErrorPresenterTest {
    private val context = RuntimeEnvironment.getApplication().applicationContext
    private val presenter = ManualHotspotErrorPresenter(context)

    @Test
    fun nonManualOrNonWirelessMethodsHaveNoManualHotspotError() {
        assertNull(
            presenter.present(
                method = CarPlayConnectionMethods.USB,
                product = testProductSettings().withNetwork(
                    CarPlayConnectionMethods.USB,
                    ProjectionNetworkSettings(
                        wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
                    ),
                ),
                catalog = HostProtocolCatalog.catalog,
            ),
        )
        assertNull(
            presenter.present(
                method = CarLifeConnectionMethods.WIFI_DIRECT,
                product = testProductSettings().withNetwork(
                    CarLifeConnectionMethods.WIFI_DIRECT,
                    ProjectionNetworkSettings(
                        wirelessHotspotMode = WirelessHotspotMode.WIFI_P2P,
                    ),
                ),
                catalog = HostProtocolCatalog.catalog,
            ),
        )
    }

    @Test
    fun manualNetworkUsesOneSharedTypedErrorMapping() {
        assertEquals(
            context.getString(R.string.projection_settings_error_ssid_required),
            presenter.present(
                method = CarLifeConnectionMethods.HOTSPOT,
                product = testProductSettings().withNetwork(
                    CarLifeConnectionMethods.HOTSPOT,
                    ProjectionNetworkSettings(
                        wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
                    ),
                ),
                catalog = HostProtocolCatalog.catalog,
            ),
        )
        assertEquals(
            context.getString(R.string.projection_settings_error_secure_password),
            presenter.present(
                method = CarLifeConnectionMethods.HOTSPOT,
                product = testProductSettings().withNetwork(
                    CarLifeConnectionMethods.HOTSPOT,
                    ProjectionNetworkSettings(
                        wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
                        manualHotspotSsid = "Head Unit",
                        manualHotspotSecurity = ManualHotspotSecurity.WPA2,
                        manualHotspotPassphrase = "short",
                    ),
                ),
                catalog = HostProtocolCatalog.catalog,
            ),
        )
    }

    @Test
    fun validationFindsAnInactiveProtocolsManualNetwork() {
        val settings = testProductSettings().withNetwork(
            CarLifeConnectionMethods.HOTSPOT,
            ProjectionNetworkSettings(
                wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            ),
        )

        assertEquals(
            context.getString(R.string.projection_settings_error_ssid_required),
            presenter.present(
                product = settings,
                catalog = HostProtocolCatalog.catalog,
            ),
        )
    }

    @Test
    fun disabledManualWirelessPathDoesNotShowAHotspotError() {
        val settings = testProductSettings(
            projection = testProjectionSettings().withMethodEnabled(
                CarLifeConnectionMethods.HOTSPOT,
                false,
            ),
        ).withNetwork(
            CarLifeConnectionMethods.HOTSPOT,
            ProjectionNetworkSettings(
                wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            ),
        )

        assertNull(
            presenter.present(
                product = settings,
                catalog = HostProtocolCatalog.catalog,
            ),
        )
    }
}
