package com.shilapi.xcertplay

import android.content.Context
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.vehicle.E01BatteryCurrentPolarity
import com.shilapi.xcertplay.vehicle.E01BodySnapshot
import com.shilapi.xcertplay.vehicle.E01CarDataSnapshot
import com.shilapi.xcertplay.vehicle.E01EnergySnapshot
import com.shilapi.xcertplay.vehicle.E01InstrumentSnapshot
import com.shilapi.xcertplay.vehicle.E01OpeningState
import com.shilapi.xcertplay.vehicle.E01ParkingProximityLevels
import com.shilapi.xcertplay.vehicle.E01ParkingSnapshot
import com.shilapi.xcertplay.vehicle.E01TirePressureWarning
import com.shilapi.xcertplay.vehicle.E01TireReading
import com.shilapi.xcertplay.vehicle.E01TireSnapshot
import com.shilapi.xcertplay.vehicle.E01VehicleWarnings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class E01VehicleDataPresentationTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Test
    fun unavailableSourceKeepsStableInformationArchitecture() {
        val presentation = E01VehicleDataPresenter.present(
            context = context,
            snapshot = null,
            nowElapsedRealtimeMillis = 1_000L,
            sourceActive = true,
        )

        assertEquals(
            listOf(
                R.string.vehicle_data_overview,
                R.string.vehicle_data_energy_range,
                R.string.vehicle_data_driving,
                R.string.vehicle_data_warnings,
                R.string.vehicle_data_tires,
                R.string.vehicle_data_body,
                R.string.vehicle_data_climate,
                R.string.vehicle_data_air_quality,
                R.string.vehicle_data_parking,
                R.string.vehicle_data_media,
                R.string.vehicle_data_energy_system,
            ),
            presentation.sections.map { it.title },
        )
        assertEquals(
            context.getString(R.string.vehicle_data_collecting),
            presentation.metric(R.string.vehicle_data_source).text,
        )
        assertTrue(
            presentation.sections
                .flatMap { it.metrics }
                .all { it.value.text.isNotBlank() },
        )
    }

    @Test
    fun activeFaultsAndOpeningsArePrioritizedWithoutInventingPhysicalUnits() {
        val snapshot = sampleSnapshot()
        val presentation = E01VehicleDataPresenter.present(
            context = context,
            snapshot = snapshot,
            nowElapsedRealtimeMillis = 12_000L,
        )

        val warnings = presentation.metric(R.string.vehicle_data_active_warnings)
        assertEquals(E01VehicleDataTone.WARNING, warnings.tone)
        assertTrue(warnings.text.contains(context.getString(R.string.vehicle_warning_low_fuel)))
        assertTrue(warnings.text.contains(context.getString(R.string.vehicle_warning_tire)))

        val openings = presentation.metric(R.string.vehicle_data_openings)
        assertEquals(E01VehicleDataTone.WARNING, openings.tone)
        assertTrue(
            openings.text.contains(
                context.getString(
                    R.string.vehicle_opening_door_format,
                    context.getString(R.string.vehicle_position_front_left),
                ),
            ),
        )
        assertTrue(
            openings.text.contains(
                context.getString(
                    R.string.vehicle_opening_window_format,
                    context.getString(R.string.vehicle_position_rear_right),
                ),
            ),
        )

        val current = presentation.metric(R.string.vehicle_data_bms_current)
        assertTrue(current.text.contains("5001"))
        assertTrue(current.text.contains(context.getString(R.string.vehicle_current_above_neutral)))

        val parking = presentation.metric(R.string.vehicle_data_parking_front)
        assertTrue(parking.text.contains(context.getString(R.string.vehicle_position_front_left)))
        assertTrue(parking.text.contains(context.getString(R.string.vehicle_data_level_format, 1)))
    }

    @Test
    fun partialCoverageDoesNotClaimAllWarningsClearOrAllOpeningsClosed() {
        val snapshot = sampleSnapshot()
        val instrument = requireNotNull(snapshot.instrument)
        val body = requireNotNull(snapshot.body)
        val presentation = E01VehicleDataPresenter.present(
            context = context,
            snapshot = snapshot.copy(
                instrument = instrument.copy(
                    warnings = requireNotNull(instrument.warnings).copy(lowFuel = false),
                ),
                tires = null,
                body = body.copy(
                    frontLeftDoorOpen = false,
                    rearRightWindow = null,
                ),
            ),
            nowElapsedRealtimeMillis = 12_000L,
        )

        assertEquals(
            context.getString(R.string.vehicle_data_no_warnings_with_unavailable, 9),
            presentation.metric(R.string.vehicle_data_active_warnings).text,
        )
        assertEquals(
            context.getString(R.string.vehicle_data_no_openings_with_unavailable, 5),
            presentation.metric(R.string.vehicle_data_openings).text,
        )
    }

    private fun E01VehicleDataPresentation.metric(label: Int): E01VehicleDataValue =
        sections.flatMap { it.metrics }.first { it.label == label }.value

    private fun sampleSnapshot(): E01CarDataSnapshot {
        val clearWarnings = E01VehicleWarnings(
            lowFuel = true,
            engineOilPressure = false,
            electricBrakeforceDistribution = false,
            electronicStabilityControl = false,
            coolantTemperature = false,
            airbag = false,
            electricParkingBrake = false,
            adaptiveCruiseControl = false,
            laneDeparture = false,
            hillAssist = false,
            transmissionControlUnit = false,
            transmissionOvertemperature = null,
        )
        val normalTire = E01TireReading(
            pressureKpa = 240.0,
            temperatureCelsius = 26.0,
            pressureWarning = E01TirePressureWarning.NONE,
            quickLeaking = false,
        )
        return E01CarDataSnapshot(
            vehicle = null,
            instrument = E01InstrumentSnapshot(
                gear = null,
                drivingMode = null,
                powerState = null,
                warnings = clearWarnings,
                capturedElapsedRealtimeMillis = 10_000L,
            ),
            tires = E01TireSnapshot(
                frontLeft = normalTire.copy(pressureWarning = E01TirePressureWarning.LOW),
                frontRight = normalTire,
                rearLeft = normalTire,
                rearRight = normalTire,
                capturedElapsedRealtimeMillis = 10_000L,
            ),
            body = E01BodySnapshot(
                frontLeftDoorOpen = true,
                frontRightDoorOpen = false,
                rearLeftDoorOpen = false,
                rearRightDoorOpen = false,
                tailgateOpen = false,
                frontLeftWindow = null,
                frontRightWindow = null,
                rearLeftWindow = null,
                rearRightWindow = E01OpeningState(
                    open = true,
                    positionPercent = 20,
                    rawOpenState = 1,
                ),
                sunroof = null,
                positionLightOn = false,
                capturedElapsedRealtimeMillis = 10_000L,
            ),
            climate = null,
            environment = null,
            parking = E01ParkingSnapshot(
                active = true,
                rawWorkMode = 2,
                proximity = E01ParkingProximityLevels(
                    frontLeft = 1,
                    frontMiddleLeft = 2,
                    frontMiddleRight = 3,
                    frontRight = 4,
                    rearLeft = 4,
                    rearMiddleLeft = 3,
                    rearMiddleRight = 2,
                    rearRight = 1,
                ),
                capturedElapsedRealtimeMillis = 10_000L,
            ),
            radio = null,
            audio = null,
            energy = E01EnergySnapshot(
                eptReady = true,
                batteryControllerModeRaw = 8,
                batteryCurrentRaw = 5_001,
                batteryCurrentPolarity = E01BatteryCurrentPolarity.ABOVE_NEUTRAL,
                dischargeSocThresholdPercent = 40,
                infrequentChargingModeOn = false,
                wirelessCharging = null,
                capturedElapsedRealtimeMillis = 10_000L,
            ),
            capturedElapsedRealtimeMillis = 10_000L,
        )
    }
}
