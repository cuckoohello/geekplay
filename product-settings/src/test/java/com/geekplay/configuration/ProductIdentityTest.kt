package com.geekplay.configuration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProductIdentityTest {
    @Test
    fun acceptsCompositionOwnedPresentationAndProtocolNames() {
        val identity = ProductIdentity(
            displayName = "Vehicle Projection",
            hostName = "vehicle-projection",
        )

        assertEquals("Vehicle Projection", identity.displayName)
        assertEquals("vehicle-projection", identity.hostName)
    }

    @Test
    fun rejectsAmbiguousOrInvalidIdentityValues() {
        listOf("", " Product", "Product ").forEach { displayName ->
            assertThrows(IllegalArgumentException::class.java) {
                ProductIdentity(displayName, "product")
            }
        }
        listOf("", "Product", "product_name", "1product").forEach { hostName ->
            assertThrows(IllegalArgumentException::class.java) {
                ProductIdentity("Product", hostName)
            }
        }
    }
}
