package com.geekplay

import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.configuration.HostAppearance
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsKey
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.projection.ProtocolSettingsValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HostSettingsControllerTest {
    @Test
    fun oneControllerOwnsCurrentAndDraftSettings() {
        val product = testProductSettings(
            projection = testProjectionSettings(selectedProtocol = ProtocolId("carplay")),
        )
        val key = ProtocolSettingsKey(ProtocolId("carplay"), FakeProtocolSettings::class.java)
        val protocol = ProtocolSettingsSnapshot.EMPTY.with(key, FakeProtocolSettings())
        val productPersistence = FakePersistence(product)
        val protocolPersistence = FakeProtocolPersistence(protocol)
        val controller = HostSettingsController(
            productPersistence = productPersistence,
            protocolPersistence = protocolPersistence,
            protocolDefaults = protocol,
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
        assertEquals(nextProduct, productPersistence.value)
        assertEquals(nextProtocol, protocolPersistence.value)
    }

    @Test
    fun oneControllerOwnsTheWholeSaveAndCancelTransaction() {
        val product = testProductSettings()
        val key = ProtocolSettingsKey(ProtocolId("carplay"), FakeProtocolSettings::class.java)
        val protocol = ProtocolSettingsSnapshot.EMPTY.with(key, FakeProtocolSettings())
        val controller = HostSettingsController(
            productPersistence = FakePersistence(product),
            protocolPersistence = FakeProtocolPersistence(protocol),
            protocolDefaults = protocol,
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
        assertTrue(saved.impact.remountHostUi)
        assertTrue(saved.impact.restartProjection)
        assertFalse(controller.isEditing)
    }

    @Test
    fun immediatePersistenceKeepsEditingAndFinalImpactUsesOpeningBaseline() {
        val product = testProductSettings()
        val key = ProtocolSettingsKey(ProtocolId("carplay"), FakeProtocolSettings::class.java)
        val protocol = ProtocolSettingsSnapshot.EMPTY.with(key, FakeProtocolSettings())
        val productPersistence = FakePersistence(product)
        val protocolPersistence = FakeProtocolPersistence(protocol)
        val controller = HostSettingsController(
            productPersistence = productPersistence,
            protocolPersistence = protocolPersistence,
            protocolDefaults = protocol,
        )
        val changedProduct = product.copy(
            host = product.host.copy(appearance = HostAppearance.DARK),
        )
        val changedProtocol = protocol.with(key, FakeProtocolSettings(enabled = true))

        controller.beginEdit()
        controller.setDraft(changedProduct, changedProtocol)
        controller.persistDraft()

        assertTrue(controller.isEditing)
        assertEquals(changedProduct, controller.draftProduct)
        assertEquals(changedProtocol, controller.draftProtocol)
        assertEquals(changedProduct, productPersistence.value)
        assertEquals(changedProtocol, protocolPersistence.value)

        val saved = controller.saveDraft()

        assertEquals(product, saved.previous)
        assertEquals(changedProduct, saved.current)
        assertTrue(saved.impact.remountHostUi)
        assertTrue(saved.impact.restartProjection)
        assertFalse(controller.isEditing)
    }

    @Test
    fun cancellingAfterImmediatePersistenceKeepsThePersistedSnapshot() {
        val product = testProductSettings()
        val protocol = ProtocolSettingsSnapshot.EMPTY
        val controller = HostSettingsController(
            productPersistence = FakePersistence(product),
            protocolPersistence = FakeProtocolPersistence(protocol),
            protocolDefaults = protocol,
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
        val productPersistence = FakePersistence(product)
        val protocolPersistence = FakeProtocolPersistence(protocol)
        val controller = HostSettingsController(
            productPersistence = productPersistence,
            protocolPersistence = protocolPersistence,
            protocolDefaults = protocol,
        )
        val productDraft = product.copy(
            host = product.host.copy(debugLogsEnabled = true),
        )
        val correctedProtocol = protocol.with(key, FakeProtocolSettings(enabled = true))

        controller.beginEdit()
        controller.setDraft(productDraft, correctedProtocol)
        controller.persistProtocolDraft()

        assertEquals(product, productPersistence.value)
        assertEquals(correctedProtocol, protocolPersistence.value)
        assertEquals(productDraft, controller.draftProduct)
        assertEquals(correctedProtocol, controller.draftProtocol)
        assertTrue(controller.isEditing)
    }

    @Test
    fun invalidTransactionLifecycleIsRejected() {
        val product = testProductSettings()
        val protocol = ProtocolSettingsSnapshot.EMPTY
        val controller = HostSettingsController(
            productPersistence = FakePersistence(product),
            protocolPersistence = FakeProtocolPersistence(protocol),
            protocolDefaults = protocol,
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
            productPersistence = FakePersistence(product),
            protocolPersistence = FakeProtocolPersistence(protocol),
            protocolDefaults = protocol,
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

    private class FakePersistence(
        var value: ProductSettings,
    ) : ProductSettingsPersistence {
        override fun load(): ProductSettings = value
        override fun save(settings: ProductSettings) {
            value = settings
        }
    }

    private data class FakeProtocolSettings(
        val enabled: Boolean = false,
    ) : ProtocolSettingsValue

    private class FakeProtocolPersistence(
        var value: ProtocolSettingsSnapshot,
    ) : ProtocolSettingsPersistence {
        override fun load(defaults: ProtocolSettingsSnapshot): ProtocolSettingsSnapshot = value

        override fun save(settings: ProtocolSettingsSnapshot) {
            value = settings
        }
    }
}
