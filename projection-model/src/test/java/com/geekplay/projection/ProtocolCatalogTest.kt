package com.geekplay.projection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ProtocolCatalogTest {
    private val usb = ConnectionMethodDescriptor(
        ConnectionMethodId("usb"),
        ConnectionMethodKind.USB,
        ConnectionInitiation.USB_ATTACH,
    )

    @Test
    fun onlyExplicitlyRegisteredMethodsExist() {
        val protocol = ProtocolId("third-protocol")
        val catalog = ProtocolCatalog(listOf(ProtocolDescriptor(protocol, listOf(usb))))
        assertEquals(usb, catalog.method(ConnectionMethodKey(protocol, usb.id)))
        assertNull(catalog.method(ConnectionMethodKey(protocol, ConnectionMethodId("wifi"))))
        assertThrows(IllegalArgumentException::class.java) {
            catalog.offer(
                ConnectionMethodKey(protocol, ConnectionMethodId("wifi")),
                ConnectionAvailability.Available,
            )
        }
    }

    @Test
    fun duplicateRegistrationsFailInsteadOfDependingOnOrder() {
        val descriptor = ProtocolDescriptor(ProtocolId("third-protocol"), listOf(usb))
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolCatalog(listOf(descriptor, descriptor))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolDescriptor(descriptor.id, listOf(usb, usb))
        }
    }

    @Test
    fun methodRoleAndAvailabilityAreIndependent() {
        val protocol = ProtocolId("third-protocol")
        val passive = ConnectionMethodDescriptor(
            ConnectionMethodId("phone-hotspot"),
            ConnectionMethodKind.WIRELESS,
            ConnectionInitiation.WAIT_FOR_PHONE,
        )
        val catalog = ProtocolCatalog(listOf(ProtocolDescriptor(protocol, listOf(usb, passive))))
        val offer = catalog.offer(
            ConnectionMethodKey(protocol, passive.id),
            ConnectionAvailability.Unavailable("permission-required"),
        )
        assertEquals(ConnectionInitiation.WAIT_FOR_PHONE, offer.initiation)
        assertEquals(
            ConnectionStartDecision.Rejected(ConnectionStartRejection.UNAVAILABLE),
            ConnectionStartPolicy.evaluate(offer, null, false),
        )
    }

    @Test
    fun methodKindAndInitiationCannotDescribeAnImpossibleCombination() {
        assertThrows(IllegalArgumentException::class.java) {
            ConnectionMethodDescriptor(
                ConnectionMethodId("invalid-usb"),
                ConnectionMethodKind.USB,
                ConnectionInitiation.SELECT_DEVICE,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ConnectionMethodDescriptor(
                ConnectionMethodId("invalid-wireless"),
                ConnectionMethodKind.WIRELESS,
                ConnectionInitiation.USB_ATTACH,
            )
        }
    }

    @Test
    fun inputCollectionsCannotChangeRegistrationAfterConstruction() {
        val methods = mutableListOf(usb)
        val descriptor = ProtocolDescriptor(ProtocolId("third-protocol"), methods)
        val protocols = mutableListOf(descriptor)
        val catalog = ProtocolCatalog(protocols)
        methods.clear()
        protocols.clear()
        assertEquals(listOf(usb), catalog.protocols.single().methods)
    }

    @Test
    fun protocolCatalogSupportsFiftyProtocolsWithoutCentralEnumBranches() {
        val descriptors = (1..50).map { index ->
            val id = ProtocolId("protocol-$index")
            ProtocolDescriptor(id, listOf(usb))
        }
        val catalog = ProtocolCatalog(descriptors)

        assertEquals(50, catalog.protocols.size)
        descriptors.forEach { descriptor ->
            assertEquals(
                usb,
                catalog.method(ConnectionMethodKey(descriptor.id, usb.id)),
            )
        }
    }

    @Test
    fun typedProtocolSettingsSnapshotRejectsAmbiguousOwnershipAndTracksChanges() {
        val protocol = ProtocolId("third-protocol")
        val firstKey = ProtocolSettingsKey(protocol, TestSettings::class.java)
        val secondKey = ProtocolSettingsKey(protocol, OtherTestSettings::class.java)
        val baseline = ProtocolSettingsSnapshot.EMPTY.with(
            firstKey,
            TestSettings(enabled = false),
        )
        val changed = baseline.applying(
            ProtocolSettingsChange(firstKey, TestSettings(enabled = true)),
        )

        assertEquals(TestSettings(enabled = true), changed.require(firstKey))
        assertEquals(setOf(protocol), baseline.changedProtocolIds(changed))
        assertThrows(IllegalArgumentException::class.java) {
            ProtocolSettingsSnapshot(
                mapOf(
                    firstKey to TestSettings(),
                    secondKey to OtherTestSettings(),
                ),
            )
        }
    }

    private data class TestSettings(
        val enabled: Boolean = false,
    ) : ProtocolSettingsValue

    private data class OtherTestSettings(
        val value: Int = 0,
    ) : ProtocolSettingsValue
}
