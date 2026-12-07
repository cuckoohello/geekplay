package com.geekplay

import com.geekplay.configuration.SettingsDocument
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.configuration.HostAppearance
import com.geekplay.configuration.ManualHotspotSettings
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsKey
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.projection.ProtocolSettingsValue
import com.geekplay.protocol.carplay.CarPlayStartupVideo
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HostSettingsControllerTest {
    @Test
    fun onlyVerifiedH264FallbackPersistsTheCodecWithoutChangingSharedSettings() {
        val base = testProductSettings()
        val product = base.copy(performance = base.performance.copy(targetVideoFrameRate = 45))
        val carPlay = CarPlaySettings(hevcEnabled = true)
        val protocol = ProtocolSettingsSnapshot.EMPTY.with(CarPlaySettings.KEY, carPlay)
        val persistence = FakePersistence(SettingsDocument(product, protocol))
        val controller = HostSettingsController(persistence)

        for (state in CarPlayStartupVideo.entries.filter { it != CarPlayStartupVideo.VERIFIED_H264 }) {
            assertFalse(controller.saveVerifiedCarPlayCodec(state))
        }
        assertEquals(0, persistence.writes)
        controller.beginEdit()
        assertTrue(controller.saveVerifiedCarPlayCodec(CarPlayStartupVideo.VERIFIED_H264))
        assertEquals(product, persistence.value.product)
        assertEquals(carPlay.copy(hevcEnabled = false), persistence.value.protocol.require(CarPlaySettings.KEY))
        assertFalse(controller.saveVerifiedCarPlayCodec(CarPlayStartupVideo.VERIFIED_H264))
        assertFalse(controller.saveDraft().impact.restartProjection)
        assertEquals(1, persistence.writes)
    }

    @Test
    fun oneControllerOwnsCurrentAndDraftSettings() {
        val product = testProductSettings(
            projection = testProjectionSettings(selectedProtocol = ProtocolId("carplay")),
        )
        val key = ProtocolSettingsKey(ProtocolId("carplay"), FakeProtocolSettings::class.java)
        val protocol = ProtocolSettingsSnapshot.EMPTY.with(key, FakeProtocolSettings())
        val persistence = FakePersistence(SettingsDocument(product, protocol))
        val controller = HostSettingsController(
            persistence = persistence,
        )
        val nextProduct = product.copy(
            projection = product.projection.copy(
                selectedProtocol = ProtocolId("carlife"),
                selectedMethodByProtocol =
                    product.projection.selectedMethodByProtocol +
                        (
                            ProtocolId("carlife") to
                                com.geekplay.projection.ConnectionMethodId("wifi-direct")
                            ),
            ),
        )
        val nextProtocol = protocol.with(key, FakeProtocolSettings(enabled = true))

        controller.beginEdit()
        val saved = controller.saveDraft(nextProduct, nextProtocol)

        assertEquals(nextProduct, saved.current)
        assertEquals(nextProtocol, controller.currentProtocol)
        assertEquals(nextProduct, controller.currentProduct)
        assertEquals(nextProtocol, controller.currentProtocol)
        assertEquals(nextProduct, persistence.value.product)
        assertEquals(nextProtocol, persistence.value.protocol)
    }

    @Test
    fun oneControllerOwnsTheWholeSaveAndCancelTransaction() {
        val product = testProductSettings()
        val key = ProtocolSettingsKey(ProtocolId("carplay"), FakeProtocolSettings::class.java)
        val protocol = ProtocolSettingsSnapshot.EMPTY.with(key, FakeProtocolSettings())
        val controller = HostSettingsController(
            persistence = FakePersistence(SettingsDocument(product, protocol)),
        )
        val changedProduct = product.copy(
            host = product.host.copy(appearance = HostAppearance.DARK),
        )
        val changedProtocol = protocol.with(key, FakeProtocolSettings(enabled = true))

        controller.beginEdit()
        controller.setDraft(changedProduct, changedProtocol)
        val cancelled = controller.cancelDraft()

        assertEquals(product, cancelled.product)
        assertEquals(protocol, cancelled.protocol)
        assertEquals(product, controller.draftProduct)
        assertEquals(protocol, controller.draftProtocol)
        assertFalse(controller.isEditing)

        controller.beginEdit()
        val saved = controller.saveDraft(changedProduct, changedProtocol)

        assertEquals(product, saved.previous)
        assertEquals(changedProduct, saved.current)
        assertEquals(changedProtocol, controller.currentProtocol)
        assertEquals(changedProduct.host.appearance, controller.currentProduct.host.appearance)
        assertTrue(saved.impact.restartProjection)
        assertFalse(controller.isEditing)
    }

    @Test
    fun immediatePersistenceKeepsEditingAndFinalImpactUsesOpeningBaseline() {
        val product = testProductSettings()
        val key = ProtocolSettingsKey(ProtocolId("carplay"), FakeProtocolSettings::class.java)
        val protocol = ProtocolSettingsSnapshot.EMPTY.with(key, FakeProtocolSettings())
        val persistence = FakePersistence(SettingsDocument(product, protocol))
        val controller = HostSettingsController(
            persistence = persistence,
        )
        val changedProduct = product.copy(
            host = product.host.copy(appearance = HostAppearance.DARK),
        )
        val changedProtocol = protocol.with(key, FakeProtocolSettings(enabled = true))

        controller.beginEdit()
        controller.setDraft(changedProduct, changedProtocol)
        controller.persistDraft()
        controller.persistDraft()

        assertTrue(controller.isEditing)
        assertEquals(changedProduct, controller.draftProduct)
        assertEquals(changedProtocol, controller.draftProtocol)
        assertEquals(changedProduct, persistence.value.product)
        assertEquals(changedProtocol, persistence.value.protocol)
        assertEquals(1, persistence.writes)

        val saved = controller.saveDraft()

        assertEquals(product, saved.previous)
        assertEquals(changedProduct, saved.current)
        assertEquals(changedProduct.host.appearance, controller.currentProduct.host.appearance)
        assertTrue(saved.impact.restartProjection)
        assertFalse(controller.isEditing)
        assertEquals(1, persistence.writes)
    }

    @Test
    fun closingAnUnchangedSettingsPageDoesNotWrite() {
        val persistence = FakePersistence(SettingsDocument(testProductSettings(), ProtocolSettingsSnapshot.EMPTY))
        val controller = HostSettingsController(persistence)

        controller.beginEdit()
        controller.saveDraft()

        assertEquals(0, persistence.writes)
        assertFalse(controller.isEditing)
    }

    @Test
    fun hotspotValidationChecksTheDraftBeforeNormalizingAndAcceptsACorrectionInPlace() {
        val product = testProductSettings().copy(manualHotspot = ManualHotspotSettings(ssid = "Previous", channel = 6))
        val persistence = FakePersistence(SettingsDocument(product, ProtocolSettingsSnapshot.EMPTY))
        val controller = HostSettingsController(persistence)
        controller.beginEdit()
        controller.editProduct {
            it.copy(
                host = it.host.copy(debugLogsEnabled = true),
                manualHotspot = it.manualHotspot.copy(ssid = "New hotspot", channel = -1),
            )
        }

        controller.persistDraft()
        assertTrue(persistence.value.product.host.debugLogsEnabled)
        assertEquals(product.manualHotspot, persistence.value.product.manualHotspot)
        assertEquals(-1, controller.draftProduct.manualHotspot.channel)

        controller.editProduct { it.copy(manualHotspot = it.manualHotspot.copy(channel = 0)) }
        controller.persistDraft()
        val saved = controller.saveDraft()
        assertEquals(ManualHotspotSettings(ssid = "New hotspot", channel = 0), saved.current.manualHotspot)
        assertEquals(saved.current, persistence.value.product)
        assertEquals(2, persistence.writes)
    }

    @Test
    fun cancellingAfterImmediatePersistenceKeepsThePersistedSnapshot() {
        val product = testProductSettings()
        val protocol = ProtocolSettingsSnapshot.EMPTY
        val controller = HostSettingsController(
            persistence = FakePersistence(SettingsDocument(product, protocol)),
        )
        val changed = product.copy(
            host = product.host.copy(debugLogsEnabled = true),
        )

        controller.beginEdit()
        controller.setDraft(product = changed)
        controller.persistDraft()
        val closed = controller.cancelDraft()

        assertEquals(changed, closed.product)
        assertEquals(changed, controller.currentProduct)
        assertEquals(changed, controller.draftProduct)
        assertFalse(controller.isEditing)
    }

    @Test
    fun protocolOnlyCorrectionDoesNotPersistAnUnrelatedInvalidProductDraft() {
        val product = testProductSettings()
        val key = ProtocolSettingsKey(ProtocolId("carplay"), FakeProtocolSettings::class.java)
        val protocol = ProtocolSettingsSnapshot.EMPTY.with(key, FakeProtocolSettings())
        val persistence = FakePersistence(SettingsDocument(product, protocol))
        val controller = HostSettingsController(
            persistence = persistence,
        )
        val productDraft = product.copy(
            host = product.host.copy(debugLogsEnabled = true),
        )
        val correctedProtocol = protocol.with(key, FakeProtocolSettings(enabled = true))

        controller.beginEdit()
        controller.setDraft(productDraft, correctedProtocol)
        controller.persistProtocolDraft()

        assertEquals(product, persistence.value.product)
        assertEquals(correctedProtocol, persistence.value.protocol)
        assertEquals(productDraft, controller.draftProduct)
        assertEquals(correctedProtocol, controller.draftProtocol)
        assertTrue(controller.isEditing)
    }

    @Test
    fun invalidTransactionLifecycleIsRejected() {
        val product = testProductSettings()
        val protocol = ProtocolSettingsSnapshot.EMPTY
        val controller = HostSettingsController(
            persistence = FakePersistence(SettingsDocument(product, protocol)),
        )

        assertThrows(IllegalStateException::class.java) { controller.cancelDraft() }
        controller.beginEdit()
        assertThrows(IllegalStateException::class.java) { controller.beginEdit() }
        assertThrows(IllegalStateException::class.java) {
            controller.commitProduct(product)
        }
    }

    @Test
    fun conditionalDiscardIsIdempotentAndRestoresTheOwnedBaseline() {
        val product = testProductSettings()
        val protocol = ProtocolSettingsSnapshot.EMPTY
        val controller = HostSettingsController(
            persistence = FakePersistence(SettingsDocument(product, protocol)),
        )

        assertFalse(controller.discardDraftIfEditing())
        controller.beginEdit()
        controller.editProduct {
            it.copy(host = it.host.copy(debugLogsEnabled = true))
        }

        assertTrue(controller.discardDraftIfEditing())
        assertEquals(product, controller.draftProduct)
        assertFalse(controller.discardDraftIfEditing())
    }

    private class FakePersistence(var value: SettingsDocument) : SettingsPersistence {
        var writes = 0
        override fun load() = value
        override fun save(value: SettingsDocument) {
            writes++
            this.value = value
        }
    }

    private data class FakeProtocolSettings(val enabled: Boolean = false) : ProtocolSettingsValue
}
