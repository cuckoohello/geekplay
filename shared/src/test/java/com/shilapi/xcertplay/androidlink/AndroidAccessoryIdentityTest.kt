package com.shilapi.xcertplay.androidlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidAccessoryIdentityTest {
    @Test
    fun serialMatchesIccoaFieldOrderAndLimits() {
        val serial = AndroidAccessoryIdentity(
            carId = "001122334455-extra",
            modelId = "00010001-extra",
            carName = "几何汽车长名称",
            usbPin = "ABEiM0RV",
            protocolVersion = "1.2.99",
            vendorData = "0000-extra",
        ).serialNumber()
        val fields = serial.split(';')

        assertEquals(6, fields.size)
        assertEquals("001122334455", fields[0])
        assertEquals("00010001", fields[1])
        assertTrue(fields[2].toByteArray(Charsets.UTF_8).size <= 16)
        assertEquals("ABEiM0RV", fields[3])
        assertEquals("1.2", fields[4])
        assertEquals("0000", fields[5])
    }
}
