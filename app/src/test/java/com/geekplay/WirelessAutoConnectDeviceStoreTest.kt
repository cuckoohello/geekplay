package com.geekplay

import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.SettingsDocument
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessAutoConnectDeviceStoreTest {
    private val carplay = ConnectionMethodKey(ProtocolId("carplay"), ConnectionMethodId("bluetooth-bootstrap"))
    private val carlife = ConnectionMethodKey(ProtocolId("carlife"), ConnectionMethodId("wifi-direct"))
    private val address = "AA:BB:CC:DD:EE:01"

    @Test fun repeatedSuccessDoesNotWriteAndLatestSuccessfulMethodReplacesTheSamePhone() {
        val persistence = FakePersistence()
        val store = WirelessAutoConnectDeviceStore(persistence)
        assertTrue(store.devices().isEmpty())
        store.rememberEstablishedSession(carplay, address.lowercase(), "My phone")
        store.rememberEstablishedSession(carplay, address, "My phone")
        assertEquals(1, persistence.writes)
        store.rememberEstablishedSession(carlife, address, "My phone")
        assertEquals(1, store.devices().size)
        assertEquals(carlife, store.devices().single().method)
        assertEquals(2, persistence.writes)
    }

    @Test fun forgettingIsProtocolScopedAndSuccessCanEnrollAgain() {
        val persistence = FakePersistence()
        val store = WirelessAutoConnectDeviceStore(persistence)
        store.rememberEstablishedSession(carplay, address, "My phone")
        store.forget(carlife.protocol, address)
        assertEquals(1, store.devices().size)
        assertEquals(1, persistence.writes)
        store.forget(carplay.protocol, address)
        assertTrue(store.devices().isEmpty())
        store.rememberEstablishedSession(carplay, address, "My phone")
        assertEquals(1, store.devices().size)
    }

    @Test fun savingAnOpenSettingsDraftCannotOverwriteSuccessOrUndoForgetting() {
        val persistence = FakePersistence()
        val controller = HostSettingsController(persistence)
        val store = WirelessAutoConnectDeviceStore(persistence)
        controller.beginEdit()
        store.rememberEstablishedSession(carplay, address, "My phone")
        controller.editProduct { it.copy(host = it.host.copy(hideTopBar = true)) }
        controller.persistDraft()
        assertEquals(1, persistence.value.wirelessAutoConnectDevices.size)
        store.forget(carplay.protocol, address)
        controller.editProduct { it.copy(host = it.host.copy(hideBottomBar = true)) }
        controller.saveDraft()
        assertTrue(persistence.value.wirelessAutoConnectDevices.isEmpty())
        assertTrue(persistence.value.product.host.hideTopBar)
        assertTrue(persistence.value.product.host.hideBottomBar)
    }

    @Test fun observersFireOnlyForChangedPersistentRecordsAndCanDetach() {
        val persistence = FakePersistence()
        val store = WirelessAutoConnectDeviceStore(persistence)
        var calls = 0
        val observation = store.observe { calls++ }
        store.rememberEstablishedSession(carplay, address, "My phone")
        store.rememberEstablishedSession(carplay, address, "My phone")
        store.forget(carplay.protocol, address)
        assertEquals(2, calls)
        observation.close()
        store.rememberEstablishedSession(carplay, address, "My phone")
        assertEquals(2, calls)
    }

    private class FakePersistence : SettingsPersistence {
        var value = SettingsDocument(testProductSettings(), ProtocolSettingsSnapshot.EMPTY)
        var writes = 0
        override fun load() = value
        override fun save(value: SettingsDocument) { this.value = value; writes++ }
    }
}
