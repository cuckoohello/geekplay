package com.geekplay.platform.gkui

import com.geekplay.platform.android.network.HeadUnitWifiSecurity
import java.util.BitSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GkuiPrivateSoftApControlTest {
    @Test
    fun legacyWpa2PskBitIsNotReportedAsWpa3() {
        val snapshot = requireNotNull(
            readGkuiSoftApCredentials(
                CredentialsOnlyConfiguration(
                    SSID = "E01-CarPlay",
                    preSharedKey = "12345678",
                    allowedKeyManagement = BitSet().apply { set(4) },
                ),
            ),
        )

        assertEquals(HeadUnitWifiSecurity.WPA2, snapshot.security)
    }

    @Test
    fun readsCredentialsEvenWhenHiddenBandAndChannelDisagree() {
        val snapshot = requireNotNull(
            readGkuiSoftApCredentials(
                PrivateConfiguration(
                    SSID = "\"E01-CarPlay\"",
                    preSharedKey = "\"12345678\"",
                    apBand = 1,
                    apChannel = 6,
                    allowedKeyManagement = BitSet().apply { set(1) },
                ),
            ),
        )

        assertEquals("E01-CarPlay", snapshot.ssid)
        assertEquals("12345678", snapshot.passphrase)
        assertEquals(HeadUnitWifiSecurity.WPA2, snapshot.security)
    }

    @Test
    fun openCredentialsDoNotRequireRadioFields() {
        val snapshot = requireNotNull(
            readGkuiSoftApCredentials(
                CredentialsOnlyConfiguration(
                    SSID = "E01-Open",
                    preSharedKey = null,
                    allowedKeyManagement = BitSet().apply { set(0) },
                ),
            ),
        )

        assertEquals(HeadUnitWifiSecurity.OPEN, snapshot.security)
    }

    @Test
    fun invalidSecuredConfigurationIsRejected() {
        assertNull(
            readGkuiSoftApCredentials(
                PrivateConfiguration(
                    SSID = "Broken",
                    preSharedKey = "short",
                    apBand = 1,
                    apChannel = 36,
                    allowedKeyManagement = BitSet().apply { set(1) },
                ),
            ),
        )
    }

    private class PrivateConfiguration(
        @JvmField val SSID: String?,
        @JvmField val preSharedKey: String?,
        @JvmField val apBand: Int,
        @JvmField val apChannel: Int,
        @JvmField val allowedKeyManagement: BitSet,
    )

    private class CredentialsOnlyConfiguration(
        @JvmField val SSID: String?,
        @JvmField val preSharedKey: String?,
        @JvmField val allowedKeyManagement: BitSet,
    )
}
