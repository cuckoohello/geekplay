package com.geekplay.platform.gkui

import com.geekplay.platform.android.network.HeadUnitWifiBand
import com.geekplay.platform.android.network.HeadUnitWifiSecurity
import java.util.BitSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GkuiPrivateSoftApControlTest {
    @Test
    fun readsCredentialsBandAndObservedChannel() {
        val snapshot = requireNotNull(
            readGkuiSoftApConfiguration(
                PrivateConfiguration(
                    SSID = "\"E01-CarPlay\"",
                    preSharedKey = "\"12345678\"",
                    apBand = 0,
                    apChannel = 6,
                    allowedKeyManagement = BitSet().apply { set(1) },
                ),
            ),
        )

        assertEquals("E01-CarPlay", snapshot.credentials.ssid)
        assertEquals("12345678", snapshot.credentials.passphrase)
        assertEquals(HeadUnitWifiSecurity.WPA2, snapshot.credentials.security)
        assertEquals(HeadUnitWifiBand.GHZ_2_4, snapshot.band)
        assertEquals(6, snapshot.channel)
    }

    @Test
    fun absentRadioFieldsRemainAutoAndUnknown() {
        val snapshot = requireNotNull(
            readGkuiSoftApConfiguration(
                CredentialsOnlyConfiguration(
                    SSID = "E01-Open",
                    preSharedKey = null,
                    allowedKeyManagement = BitSet().apply { set(0) },
                ),
            ),
        )

        assertEquals(HeadUnitWifiSecurity.OPEN, snapshot.credentials.security)
        assertEquals(HeadUnitWifiBand.AUTO, snapshot.band)
        assertEquals(0, snapshot.channel)
    }

    @Test
    fun invalidSecuredConfigurationIsRejected() {
        assertNull(
            readGkuiSoftApConfiguration(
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
