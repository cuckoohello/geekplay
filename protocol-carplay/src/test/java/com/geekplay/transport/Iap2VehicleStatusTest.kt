package com.geekplay.transport

import com.geekplay.iap2.wire.Iap2Frame
import com.geekplay.iap2.wire.Iap2ParameterList
import com.geekplay.vehicle.VehicleProfile
import com.geekplay.vehicle.VehicleType
import com.geekplay.vehicle.status.VehicleStatusSnapshot
import com.geekplay.vehicle.status.VehicleStatusSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Iap2VehicleStatusTest {
    private val e01Reading = VehicleStatusSnapshot(
        rangeKm = 321,
        batteryPercent = 68.4,
        charging = true,
    )

    @Test
    fun electricVehicleIdentificationDeclaresChineseInletsAndLiveCapabilities() {
        val config = identification().copy(vehicleProfile = VehicleProfile(VehicleType.ELECTRIC))
            .withVehicleStatusFrom(source(e01Reading))
        val information = parameters(Iap2IdentificationClient.identificationInformation(config).payload)
        val vehicle = parameters(information.single { it.id == 20 }.payload)
        assertEquals(2, unsigned(vehicle.single { it.id == 2 }.payload.single()))
        assertEquals(setOf(0, 1, 2, 6, 8, 11), vehicle.map { it.id }.toSet())
        assertEquals(listOf(5, 6), vehicle.filter { it.id == 11 }.map { unsigned(it.payload.single()) })
        assertTrue(information.any { it.id == 21 })
    }

    @Test
    fun combustionAndHybridTypesAreNotMisreportedAsElectricVehicles() {
        for (type in listOf(VehicleType.COMBUSTION, VehicleType.HYBRID)) {
            val config = identification().copy(vehicleProfile = VehicleProfile(type))
            assertNull(config.withVehicleStatusFrom(source(e01Reading)).vehicleProfile)
            val information = parameters(Iap2IdentificationClient.identificationInformation(config).payload)
            assertTrue(information.none { it.id == 20 || it.id == 21 })
            assertFalse(Iap2VehicleStatus.VEHICLE_STATUS_UPDATE in u16Values(information.single { it.id == 6 }.payload))
        }
    }

    @Test
    fun vehicleIsNotDeclaredWithoutAUsableReading() {
        val enabled = identification().copy(vehicleProfile = vehicleProfile())

        assertNull(enabled.withVehicleStatusFrom(null).vehicleProfile)
        assertNull(enabled.withVehicleStatusFrom(source(null)).vehicleProfile)

        val parameters = parameters(
            Iap2IdentificationClient.identificationInformation(
                enabled.withVehicleStatusFrom(source(null)),
            ).payload,
        )
        assertNull(parameters.firstOrNull { it.id == 20 })
        assertNull(parameters.firstOrNull { it.id == 21 })
        assertFalse(
            Iap2VehicleStatus.VEHICLE_STATUS_UPDATE in
                u16Values(parameters.single { it.id == 6 }.payload),
        )
        assertFalse(
            Iap2VehicleStatus.START_VEHICLE_STATUS_UPDATES in
                u16Values(parameters.single { it.id == 7 }.payload),
        )
    }

    @Test
    fun e01IdentificationDeclaresOnlyAvailableVehicleCapabilities() {
        val config = identification()
            .copy(vehicleProfile = vehicleProfile())
            .withVehicleStatusFrom(source(e01Reading))
        val parameters = parameters(
            Iap2IdentificationClient.identificationInformation(config).payload,
        )
        val vehicle = parameters(parameters.single { it.id == 20 }.payload)
        val status = parameters(parameters.single { it.id == 21 }.payload)

        assertEquals(setOf(0, 1, 2, 6, 8, 11), vehicle.map { it.id }.toSet())
        assertEquals(setOf(0, 1, 3, 11, 21), status.map { it.id }.toSet())
        assertTrue(
            Iap2VehicleStatus.VEHICLE_STATUS_UPDATE in
                u16Values(parameters.single { it.id == 6 }.payload),
        )
        assertTrue(
            Iap2VehicleStatus.START_VEHICLE_STATUS_UPDATES in
                u16Values(parameters.single { it.id == 7 }.payload),
        )
        assertTrue(
            Iap2VehicleStatus.STOP_VEHICLE_STATUS_UPDATES in
                u16Values(parameters.single { it.id == 7 }.payload),
        )
    }

    @Test
    fun sparseUpdateDoesNotInventBatteryCapacityOrMaximumRange() {
        val parameters = parameters(Iap2VehicleStatus.update(e01Reading).payload)

        assertEquals(setOf(3, 11, 24, 25), parameters.map { it.id }.toSet())
        assertEquals(321, u16(parameters.single { it.id == 3 }.payload))
        assertEquals(321, u16(parameters.single { it.id == 11 }.payload))
        assertEquals(68_400L, u32(parameters.single { it.id == 24 }.payload))
        assertEquals(1, unsigned(parameters.single { it.id == 25 }.payload.single()))
        assertNull(parameters.firstOrNull { it.id in 21..23 })
        assertNull(parameters.firstOrNull { it.id == 30 })
    }

    @Test
    fun fullUpdateEncodesEveryProvidedFieldAndClampsWireBounds() {
        val frame = Iap2VehicleStatus.update(
            VehicleStatusSnapshot(
                rangeKm = 70_000,
                rangeWarning = true,
                batteryPercent = 100.0,
                minChargeWh = 0,
                currentChargeWh = 20_000,
                maxChargeWh = Long.MAX_VALUE,
                maxRangeKm = 80_000,
                charging = false,
            ),
        )
        val parameters = parameters(frame.payload)

        assertEquals(0xffff, u16(parameters.single { it.id == 3 }.payload))
        assertEquals(1, unsigned(parameters.single { it.id == 6 }.payload.single()))
        assertEquals(0L, u32(parameters.single { it.id == 21 }.payload))
        assertEquals(20_000L, u32(parameters.single { it.id == 22 }.payload))
        assertEquals(0xffff_ffffL, u32(parameters.single { it.id == 23 }.payload))
        assertEquals(100_000L, u32(parameters.single { it.id == 24 }.payload))
        assertEquals(0, unsigned(parameters.single { it.id == 25 }.payload.single()))
        assertEquals(0xffff, u16(parameters.single { it.id == 30 }.payload))
    }

    @Test
    fun reporterStartsImmediatelyTicksAndStops() {
        var now = 1_000L
        val sent = mutableListOf<Iap2Frame>()
        val reporter = Iap2VehicleStatusReporter(
            source = source(e01Reading),
            onProgress = {},
            nanoTime = { now },
        )

        assertTrue(
            reporter.handle(
                Iap2Frame(
                    Iap2VehicleStatus.START_VEHICLE_STATUS_UPDATES,
                    byteArrayOf(),
                ),
                sent::add,
            ),
        )
        assertEquals(listOf(Iap2VehicleStatus.VEHICLE_STATUS_UPDATE), sent.map { it.messageId })

        now += Iap2VehicleStatus.UPDATE_INTERVAL_MILLIS * 1_000_000L
        reporter.tick(sent::add)
        assertEquals(2, sent.size)

        assertTrue(
            reporter.handle(
                Iap2Frame(
                    Iap2VehicleStatus.STOP_VEHICLE_STATUS_UPDATES,
                    byteArrayOf(),
                ),
                sent::add,
            ),
        )
        now += Iap2VehicleStatus.UPDATE_INTERVAL_MILLIS * 1_000_000L
        reporter.tick(sent::add)
        assertEquals(2, sent.size)
        assertFalse(reporter.handle(Iap2Frame(0x4300, byteArrayOf()), sent::add))
    }

    private fun identification() = Iap2IdentificationConfig(
        name = "GeekPlay",
        modelIdentifier = "GE13",
        manufacturer = "GEELY",
        serialNumber = "1",
        firmwareVersion = "1.0",
        hardwareVersion = "1.0",
        carPlayUsbInterfaceNumber = 9,
    )

    private fun vehicleProfile() = VehicleProfile(
        type = VehicleType.ELECTRIC,
    )

    private fun source(snapshot: VehicleStatusSnapshot?) = object : VehicleStatusSource {
        override fun start() = Unit
        override fun snapshot(): VehicleStatusSnapshot? = snapshot
        override fun close() = Unit
    }

    private fun parameters(bytes: ByteArray) = Iap2ParameterList.parse(bytes).asList()

    private fun u16Values(bytes: ByteArray): List<Int> =
        List(bytes.size / 2) { index ->
            (unsigned(bytes[index * 2]) shl 8) or unsigned(bytes[index * 2 + 1])
        }

    private fun u16(bytes: ByteArray): Int =
        (unsigned(bytes[0]) shl 8) or unsigned(bytes[1])

    private fun u32(bytes: ByteArray): Long =
        (unsigned(bytes[0]).toLong() shl 24) or
            (unsigned(bytes[1]).toLong() shl 16) or
            (unsigned(bytes[2]).toLong() shl 8) or
            unsigned(bytes[3]).toLong()

    private fun unsigned(value: Byte): Int = value.toInt() and 0xff
}
