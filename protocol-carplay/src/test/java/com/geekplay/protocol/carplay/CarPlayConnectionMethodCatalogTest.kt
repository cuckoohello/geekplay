package com.geekplay.protocol.carplay

import org.junit.Assert.assertEquals
import org.junit.Test

class CarPlayConnectionMethodCatalogTest {
    @Test
    fun descriptorAndRuntimeKeysShareTheCanonicalMethodIdentities() {
        assertEquals(
            listOf(
                CarPlayConnectionMethods.USB.method,
                CarPlayConnectionMethods.WIRELESS.method,
            ),
            CarPlayIntegrationDescriptor.descriptor.methods.map { it.id },
        )
    }
}
