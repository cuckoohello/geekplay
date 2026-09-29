package com.shilapi.xcertplay.network

import com.shilapi.xcertplay.orchestration.ManualHotspotBand
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import java.util.BitSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WifiApConfigurationLookupTest {
    @Test
    fun readsLegacyCredentialsBandAndChannel() {
        val snapshot = requireNotNull(
            readLegacyWifiApSnapshot(
                LegacyConfiguration(
                    SSID = "\"E01-CarPlay\"",
                    preSharedKey = "\"12345678\"",
                    apBand = 1,
                    apChannel = 149,
                    allowedKeyManagement = BitSet().apply { set(1) },
                ),
            ),
        )

        assertEquals("E01-CarPlay", snapshot.ssid)
        assertEquals("12345678", snapshot.passphrase)
        assertEquals(ManualHotspotBand.GHZ_5, snapshot.band)
        assertEquals(149, snapshot.channel)
        assertEquals(ManualHotspotSecurity.WPA2, snapshot.security)
    }

    @Test
    fun keepsUnavailableRadioFieldsUnknown() {
        val snapshot = requireNotNull(
            readLegacyWifiApSnapshot(
                CredentialsOnlyConfiguration(
                    SSID = "E01-Open",
                    preSharedKey = null,
                    allowedKeyManagement = BitSet().apply { set(0) },
                ),
            ),
        )

        assertEquals("E01-Open", snapshot.ssid)
        assertEquals("", snapshot.passphrase)
        assertNull(snapshot.band)
        assertNull(snapshot.channel)
        assertEquals(ManualHotspotSecurity.OPEN, snapshot.security)
    }

    class LegacyConfiguration(
        @JvmField val SSID: String?,
        @JvmField val preSharedKey: String?,
        @JvmField val apBand: Int,
        @JvmField val apChannel: Int,
        @JvmField val allowedKeyManagement: BitSet,
    )

    class CredentialsOnlyConfiguration(
        @JvmField val SSID: String?,
        @JvmField val preSharedKey: String?,
        @JvmField val allowedKeyManagement: BitSet,
    )
}
