package com.geekplay.protocol.carlife

import org.junit.Assert.assertEquals
import org.junit.Test

class CarLifeConnectionMethodCatalogTest {
    @Test
    fun descriptorAndRuntimeKeysShareTheCanonicalMethodIdentities() {
        assertEquals(
            listOf(
                CarLifeConnectionMethods.USB.method,
                CarLifeConnectionMethods.WIFI_DIRECT.method,
                CarLifeConnectionMethods.HOTSPOT.method,
            ),
            CarLifeIntegrationDescriptor.descriptor.methods.map { it.id },
        )
    }
}
