package com.geekplay.protocol.carplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class CarPlayWirelessDeviceStoreTest {
    private val context: android.content.Context
        get() = RuntimeEnvironment.getApplication()

    @Before
    fun clear() {
        context.getSharedPreferences(
            "geekplay_v1_carplay_wireless_device",
            0,
        ).edit().clear().commit()
    }

    @Test
    fun selectedAddressIsNormalizedAndRestoredAsCandidateId() {
        val store = CarPlayWirelessDeviceStore(context)
        assertNull(store.selectedAddress())

        store.select("carplay:aa-bb-cc-dd-ee-ff")

        assertEquals("AA:BB:CC:DD:EE:FF", store.selectedAddress())
        assertEquals("carplay:AA:BB:CC:DD:EE:FF", store.selectedCandidateId())
    }

    @Test
    fun invalidCandidateFailsWithoutReplacingSelection() {
        val store = CarPlayWirelessDeviceStore(context)
        store.select("carplay:00:11:22:33:44:55")
        assertThrows(IllegalArgumentException::class.java) {
            store.select("not-a-device")
        }

        assertEquals("00:11:22:33:44:55", store.selectedAddress())
    }
}
