package com.shilapi.xcertplay

import android.content.Context
import android.os.SystemClock
import androidx.annotation.StringRes
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.vehicle.E01BatteryCurrentPolarity
import com.shilapi.xcertplay.vehicle.E01CarDataSnapshot
import com.shilapi.xcertplay.vehicle.E01ChargeState
import com.shilapi.xcertplay.vehicle.E01EqualizerPreset
import com.shilapi.xcertplay.vehicle.E01Gear
import com.shilapi.xcertplay.vehicle.E01NavigationMixMode
import com.shilapi.xcertplay.vehicle.E01OpeningState
import com.shilapi.xcertplay.vehicle.E01PmSensorState
import com.shilapi.xcertplay.vehicle.E01PowerState
import com.shilapi.xcertplay.vehicle.E01RadioBand
import com.shilapi.xcertplay.vehicle.E01RadioPlaybackState
import com.shilapi.xcertplay.vehicle.E01RadioStation
import com.shilapi.xcertplay.vehicle.E01SpeedCompensationLevel
import com.shilapi.xcertplay.vehicle.E01TirePressureWarning
import com.shilapi.xcertplay.vehicle.E01TireReading
import com.shilapi.xcertplay.vehicle.E01VehicleWarnings
import com.shilapi.xcertplay.vehicle.E01WarningLevel
import com.shilapi.xcertplay.vehicle.E01WirelessChargerMode
import com.shilapi.xcertplay.vehicle.E01WirelessChargingState
import java.util.Locale

internal enum class E01VehicleDataTone {
    NORMAL,
    GOOD,
    WARNING,
    MUTED,
}

internal data class E01VehicleDataValue(
    val text: String,
    val tone: E01VehicleDataTone,
)

internal data class E01VehicleDataMetric(
    @param:StringRes val label: Int,
    val value: E01VehicleDataValue,
)

internal data class E01VehicleDataSection(
    @param:StringRes val title: Int,
    val metrics: List<E01VehicleDataMetric>,
)

internal data class E01VehicleDataPresentation(
    val sections: List<E01VehicleDataSection>,
)

internal object E01VehicleDataPresenter {
    fun present(
        context: Context,
        snapshot: E01CarDataSnapshot?,
        nowElapsedRealtimeMillis: Long = SystemClock.elapsedRealtime(),
        sourceActive: Boolean = false,
    ): E01VehicleDataPresentation {
        val instrument = snapshot?.instrument
        val vehicle = snapshot?.vehicle
        val tires = snapshot?.tires
        val body = snapshot?.body
        val climate = snapshot?.climate
        val environment = snapshot?.environment
        val parking = snapshot?.parking
        val radio = snapshot?.radio
        val audio = snapshot?.audio
        val energy = snapshot?.energy

        return E01VehicleDataPresentation(
            sections = listOf(
                section(
                    R.string.vehicle_data_overview,
                    metric(
                        R.string.vehicle_data_source,
                        if (snapshot == null && sourceActive) {
                            value(
                                context.getString(R.string.vehicle_data_collecting),
                                E01VehicleDataTone.NORMAL,
                            )
                        } else if (snapshot == null) {
                            unavailable(context)
                        } else {
                            value(context.getString(R.string.vehicle_data_live), E01VehicleDataTone.GOOD)
                        },
                    ),
                    metric(
                        R.string.vehicle_data_updated,
                        snapshot?.capturedElapsedRealtimeMillis?.let {
                            age(context, nowElapsedRealtimeMillis, it)
                        } ?: unavailable(context),
                    ),
                    metric(
                        R.string.vehicle_data_coverage,
                        value(
                            context.getString(
                                R.string.vehicle_data_groups_format,
                                availableGroupCount(snapshot),
                                TOTAL_GROUPS,
                            ),
                            if (snapshot == null) E01VehicleDataTone.MUTED else E01VehicleDataTone.NORMAL,
                        ),
                    ),
                    metric(
                        R.string.vehicle_data_active_warnings,
                        warnings(context, instrument?.warnings, tires),
                    ),
                    metric(
                        R.string.vehicle_data_openings,
                        openingSummary(context, body),
                    ),
                ),
                section(
                    R.string.vehicle_data_energy_range,
                    metric(R.string.vehicle_data_battery, decimalPercent(context, vehicle?.batteryPercent)),
                    metric(R.string.vehicle_data_range, integerUnit(context, vehicle?.estimatedRangeKm, R.string.vehicle_unit_km)),
                    metric(R.string.vehicle_data_charge_state, chargeState(context, vehicle?.chargeState)),
                    metric(R.string.vehicle_data_connector, connected(context, vehicle?.chargingConnectorConnected)),
                    metric(R.string.vehicle_data_odometer, decimalUnit(context, vehicle?.odometerKm, R.string.vehicle_unit_km)),
                    metric(R.string.vehicle_data_average_consumption, decimalRaw(context, vehicle?.averageFuelConsumption)),
                    metric(R.string.vehicle_data_fuel_level, decimalRaw(context, vehicle?.fuelLevel)),
                ),
                section(
                    R.string.vehicle_data_driving,
                    metric(R.string.vehicle_data_speed, decimalUnit(context, vehicle?.speedKmh, R.string.vehicle_unit_kmh)),
                    metric(R.string.vehicle_data_gear, gear(context, instrument?.gear)),
                    metric(R.string.vehicle_data_power_state, powerState(context, instrument?.powerState)),
                    metric(
                        R.string.vehicle_data_drive_mode,
                        text(context, instrument?.drivingMode?.name?.replace("_PLUS", "+")),
                    ),
                    metric(R.string.vehicle_data_position_light, onOff(context, body?.positionLightOn)),
                ),
                section(
                    R.string.vehicle_data_warnings,
                    metric(
                        R.string.vehicle_data_warning_inputs,
                        warningCoverage(context, instrument?.warnings, tires),
                    ),
                    metric(R.string.vehicle_data_active_warnings, warnings(context, instrument?.warnings, tires)),
                ),
                section(
                    R.string.vehicle_data_tires,
                    metric(R.string.vehicle_data_tire_front_left, tire(context, tires?.frontLeft)),
                    metric(R.string.vehicle_data_tire_front_right, tire(context, tires?.frontRight)),
                    metric(R.string.vehicle_data_tire_rear_left, tire(context, tires?.rearLeft)),
                    metric(R.string.vehicle_data_tire_rear_right, tire(context, tires?.rearRight)),
                ),
                section(
                    R.string.vehicle_data_body,
                    metric(
                        R.string.vehicle_data_doors,
                        joined(
                            context,
                            namedBoolean(context, R.string.vehicle_position_front_left, body?.frontLeftDoorOpen, R.string.vehicle_state_open, R.string.vehicle_state_closed),
                            namedBoolean(context, R.string.vehicle_position_front_right, body?.frontRightDoorOpen, R.string.vehicle_state_open, R.string.vehicle_state_closed),
                            namedBoolean(context, R.string.vehicle_position_rear_left, body?.rearLeftDoorOpen, R.string.vehicle_state_open, R.string.vehicle_state_closed),
                            namedBoolean(context, R.string.vehicle_position_rear_right, body?.rearRightDoorOpen, R.string.vehicle_state_open, R.string.vehicle_state_closed),
                        ),
                    ),
                    metric(R.string.vehicle_data_tailgate, openClosed(context, body?.tailgateOpen)),
                    metric(
                        R.string.vehicle_data_windows,
                        joined(
                            context,
                            namedOpening(context, R.string.vehicle_position_front_left, body?.frontLeftWindow),
                            namedOpening(context, R.string.vehicle_position_front_right, body?.frontRightWindow),
                            namedOpening(context, R.string.vehicle_position_rear_left, body?.rearLeftWindow),
                            namedOpening(context, R.string.vehicle_position_rear_right, body?.rearRightWindow),
                        ),
                    ),
                    metric(R.string.vehicle_data_sunroof, opening(context, body?.sunroof)),
                ),
                section(
                    R.string.vehicle_data_climate,
                    metric(
                        R.string.vehicle_data_hvac_modes,
                        joined(
                            context,
                            namedOnOff(context, "HVAC", climate?.hvacOn),
                            namedOnOff(context, "A/C", climate?.airConditioningOn),
                            namedOnOff(context, "AUTO", climate?.automaticModeOn),
                            namedOnOff(context, "MAX", climate?.maximumCoolingOn),
                        ),
                    ),
                    metric(
                        R.string.vehicle_data_airflow,
                        joined(
                            context,
                            namedOnOff(context, context.getString(R.string.vehicle_data_recirculation), climate?.recirculationOn),
                            namedInteger(context, context.getString(R.string.vehicle_data_blower_level), climate?.blowerLevel),
                            namedInteger(context, context.getString(R.string.vehicle_data_blower_mode), climate?.blowerMode),
                            namedOnOff(context, context.getString(R.string.vehicle_data_dual_zone), climate?.dualZoneOn),
                        ),
                    ),
                    metric(
                        R.string.vehicle_data_temperatures,
                        joined(
                            context,
                            namedText(context, R.string.vehicle_position_left, temperature(context, climate?.leftTemperature)),
                            namedText(context, R.string.vehicle_position_right, temperature(context, climate?.rightTemperature)),
                        ),
                    ),
                    metric(
                        R.string.vehicle_data_defrost,
                        joined(
                            context,
                            namedBoolean(context, R.string.vehicle_position_front, climate?.frontDefrostOn),
                            namedBoolean(context, R.string.vehicle_position_rear, climate?.rearDefrostOn),
                        ),
                    ),
                    metric(
                        R.string.vehicle_data_seat_heating,
                        joined(
                            context,
                            namedInteger(context, context.getString(R.string.vehicle_position_left), climate?.driverSeatHeatingLevel),
                            namedInteger(context, context.getString(R.string.vehicle_position_right), climate?.passengerSeatHeatingLevel),
                        ),
                    ),
                    metric(
                        R.string.vehicle_data_seat_ventilation,
                        joined(
                            context,
                            namedInteger(context, context.getString(R.string.vehicle_position_left), climate?.driverSeatVentilationLevel),
                            namedInteger(context, context.getString(R.string.vehicle_position_right), climate?.passengerSeatVentilationLevel),
                        ),
                    ),
                    metric(R.string.vehicle_data_seat_massage, level(context, climate?.driverSeatMassageLevel)),
                    metric(
                        R.string.vehicle_data_climate_auxiliary,
                        joined(
                            context,
                            namedOnOff(context, context.getString(R.string.vehicle_data_rear_controls), climate?.rearControlsLocked),
                            namedInteger(context, context.getString(R.string.vehicle_data_ionizer_raw), climate?.ionizerModeRaw),
                            namedOnOff(context, context.getString(R.string.vehicle_data_parking_preconditioning), climate?.parkingPreconditioningOn),
                            namedOnOff(context, "PTC", climate?.ptcHeatingOn),
                            namedOnOff(context, "ECO", climate?.ecoClimateOn),
                            namedOnOff(context, context.getString(R.string.vehicle_data_seat_display), climate?.seatDisplayRequested),
                        ),
                    ),
                ),
                section(
                    R.string.vehicle_data_air_quality,
                    metric(
                        R.string.vehicle_data_pm25,
                        joined(
                            context,
                            namedInteger(context, context.getString(R.string.vehicle_position_inside), environment?.insidePm25),
                            namedInteger(context, context.getString(R.string.vehicle_position_outside), environment?.outsidePm25),
                            namedInteger(context, context.getString(R.string.vehicle_data_inside_level), environment?.insidePm25Level),
                            namedInteger(context, context.getString(R.string.vehicle_data_outside_level), environment?.outsidePm25Level),
                        ),
                    ),
                    metric(
                        R.string.vehicle_data_pm_sensor,
                        joined(
                            context,
                            text(context, environment?.pmSensorState?.let { pmSensorState(context, it) }),
                            namedOnOff(context, "AQS", environment?.aqsOn),
                        ),
                    ),
                    metric(
                        R.string.vehicle_data_co2,
                        joined(
                            context,
                            environment?.co2Ppm?.let { value("$it ppm", E01VehicleDataTone.NORMAL) }
                                ?: unavailable(context),
                            namedInteger(context, context.getString(R.string.vehicle_data_level), environment?.co2Level),
                        ),
                    ),
                    metric(R.string.vehicle_data_air_purifier, onOff(context, environment?.airPurifierOn)),
                    metric(R.string.vehicle_data_outside_temperature_raw, raw(context, environment?.outsideTemperatureRaw)),
                    metric(
                        R.string.vehicle_data_fragrance,
                        joined(
                            context,
                            onOff(context, environment?.fragranceOn),
                            namedInteger(context, context.getString(R.string.vehicle_data_type), environment?.fragranceType),
                            namedInteger(context, context.getString(R.string.vehicle_data_level), environment?.fragranceLevel),
                        ),
                    ),
                ),
                section(
                    R.string.vehicle_data_parking,
                    metric(R.string.vehicle_data_parking_state, onOff(context, parking?.active)),
                    metric(R.string.vehicle_data_parking_mode_raw, raw(context, parking?.rawWorkMode)),
                    metric(
                        R.string.vehicle_data_parking_front,
                        joined(
                            context,
                            namedLevel(
                                context,
                                context.getString(R.string.vehicle_position_front_left),
                                parking?.proximity?.frontLeft,
                            ),
                            namedLevel(
                                context,
                                context.getString(R.string.vehicle_position_front_middle_left),
                                parking?.proximity?.frontMiddleLeft,
                            ),
                            namedLevel(
                                context,
                                context.getString(R.string.vehicle_position_front_middle_right),
                                parking?.proximity?.frontMiddleRight,
                            ),
                            namedLevel(
                                context,
                                context.getString(R.string.vehicle_position_front_right),
                                parking?.proximity?.frontRight,
                            ),
                        ),
                    ),
                    metric(
                        R.string.vehicle_data_parking_rear,
                        joined(
                            context,
                            namedLevel(
                                context,
                                context.getString(R.string.vehicle_position_rear_left),
                                parking?.proximity?.rearLeft,
                            ),
                            namedLevel(
                                context,
                                context.getString(R.string.vehicle_position_rear_middle_left),
                                parking?.proximity?.rearMiddleLeft,
                            ),
                            namedLevel(
                                context,
                                context.getString(R.string.vehicle_position_rear_middle_right),
                                parking?.proximity?.rearMiddleRight,
                            ),
                            namedLevel(
                                context,
                                context.getString(R.string.vehicle_position_rear_right),
                                parking?.proximity?.rearRight,
                            ),
                        ),
                    ),
                ),
                section(
                    R.string.vehicle_data_media,
                    metric(R.string.vehicle_data_radio, radio(context, snapshot)),
                    metric(R.string.vehicle_data_radio_state, radioState(context, radio?.playbackState)),
                    metric(R.string.vehicle_data_scanned_stations, stations(context, radio?.scannedStations)),
                    metric(R.string.vehicle_data_favorite_stations, stations(context, radio?.favoriteStations)),
                    metric(R.string.vehicle_data_equalizer, equalizer(context, audio?.equalizerPreset)),
                    metric(R.string.vehicle_data_equalizer_bands, equalizerBands(context, audio?.customEqualizerBandLevelsDb)),
                    metric(
                        R.string.vehicle_data_fader_balance,
                        joined(
                            context,
                            namedInteger(
                                context,
                                context.getString(R.string.vehicle_audio_fader),
                                audio?.faderLevel,
                            ),
                            namedInteger(
                                context,
                                context.getString(R.string.vehicle_audio_balance),
                                audio?.balanceLevel,
                            ),
                        ),
                    ),
                    metric(
                        R.string.vehicle_data_speed_compensation,
                        joined(
                            context,
                            onOff(context, audio?.speedCompensationEnabled),
                            text(context, audio?.speedCompensationLevel?.let { speedCompensation(context, it) }),
                        ),
                    ),
                    metric(
                        R.string.vehicle_data_navigation_mix,
                        navigationMix(context, audio?.navigationMixMode),
                    ),
                ),
                section(
                    R.string.vehicle_data_energy_system,
                    metric(R.string.vehicle_data_ept_ready, onOff(context, energy?.eptReady)),
                    metric(R.string.vehicle_data_bms_mode, raw(context, energy?.batteryControllerModeRaw)),
                    metric(
                        R.string.vehicle_data_bms_current,
                        joined(
                            context,
                            raw(context, energy?.batteryCurrentRaw),
                            polarity(context, energy?.batteryCurrentPolarity),
                        ),
                    ),
                    metric(
                        R.string.vehicle_data_discharge_threshold,
                        integerUnit(context, energy?.dischargeSocThresholdPercent, R.string.vehicle_unit_percent),
                    ),
                    metric(R.string.vehicle_data_infrequent_charging, onOff(context, energy?.infrequentChargingModeOn)),
                    metric(
                        R.string.vehicle_data_wireless_charging,
                        joined(
                            context,
                            wirelessMode(context, energy?.wirelessCharging?.mode),
                            wirelessState(context, energy?.wirelessCharging?.state),
                            raw(context, energy?.wirelessCharging?.rawState),
                        ),
                    ),
                ),
            ),
        )
    }

    private fun section(
        @StringRes title: Int,
        vararg metrics: E01VehicleDataMetric,
    ) = E01VehicleDataSection(title, metrics.toList())

    private fun metric(
        @StringRes label: Int,
        value: E01VehicleDataValue,
    ) = E01VehicleDataMetric(label, value)

    private fun availableGroupCount(snapshot: E01CarDataSnapshot?): Int = snapshot?.let {
        listOf(
            it.vehicle,
            it.instrument,
            it.tires,
            it.body,
            it.climate,
            it.environment,
            it.parking,
            it.radio,
            it.audio,
            it.energy,
        ).count { group -> group != null }
    } ?: 0

    private fun age(context: Context, now: Long, capturedAt: Long): E01VehicleDataValue {
        val ageMillis = now - capturedAt
        if (ageMillis < 0) return unavailable(context)
        return if (ageMillis < 1_000) {
            value(context.getString(R.string.vehicle_data_just_now), E01VehicleDataTone.NORMAL)
        } else {
            value(
                context.getString(R.string.vehicle_data_seconds_ago, ageMillis / 1_000),
                E01VehicleDataTone.NORMAL,
            )
        }
    }

    private fun warnings(
        context: Context,
        warnings: E01VehicleWarnings?,
        tires: com.shilapi.xcertplay.vehicle.E01TireSnapshot?,
    ): E01VehicleDataValue {
        val active = buildList {
            warnings?.let {
                addIf(it.lowFuel, context.getString(R.string.vehicle_warning_low_fuel))
                addIf(it.engineOilPressure, context.getString(R.string.vehicle_warning_engine_oil))
                addIf(it.electricBrakeforceDistribution, context.getString(R.string.vehicle_warning_ebd))
                addIf(it.electronicStabilityControl, context.getString(R.string.vehicle_warning_esc))
                addIf(it.coolantTemperature, context.getString(R.string.vehicle_warning_coolant))
                addIf(it.airbag, context.getString(R.string.vehicle_warning_airbag))
                addIf(it.electricParkingBrake, context.getString(R.string.vehicle_warning_epb))
                addIf(it.adaptiveCruiseControl, context.getString(R.string.vehicle_warning_acc))
                addIf(it.laneDeparture, context.getString(R.string.vehicle_warning_ldw))
                addIf(it.hillAssist, context.getString(R.string.vehicle_warning_hill_assist))
                addIf(it.transmissionControlUnit, context.getString(R.string.vehicle_warning_tcu))
                if (it.transmissionOvertemperature in setOf(E01WarningLevel.LEVEL_1, E01WarningLevel.LEVEL_2)) {
                    add(context.getString(R.string.vehicle_warning_transmission_temperature))
                }
            }
            listOfNotNull(
                tires?.frontLeft,
                tires?.frontRight,
                tires?.rearLeft,
                tires?.rearRight,
            ).forEach { tire ->
                if (tire.quickLeaking == true || tire.pressureWarning in setOf(
                        E01TirePressureWarning.LOW,
                        E01TirePressureWarning.HIGH,
                    )
                ) {
                    add(context.getString(R.string.vehicle_warning_tire))
                }
            }
        }.distinct()
        if (active.isNotEmpty()) {
            return value(active.joinToString(SEPARATOR), E01VehicleDataTone.WARNING)
        }
        if (warnings == null && tires == null) return unavailable(context)
        val unavailableCount = (
            warningValues(warnings) +
                tireWarningValues(tires)
            ).count { it == null }
        return if (unavailableCount == 0) {
            value(context.getString(R.string.vehicle_data_no_active_warnings), E01VehicleDataTone.GOOD)
        } else {
            value(
                context.getString(R.string.vehicle_data_no_warnings_with_unavailable, unavailableCount),
                E01VehicleDataTone.NORMAL,
            )
        }
    }

    private fun MutableList<String>.addIf(flag: Boolean?, label: String) {
        if (flag == true) add(label)
    }

    private fun warningCoverage(
        context: Context,
        warnings: E01VehicleWarnings?,
        tires: com.shilapi.xcertplay.vehicle.E01TireSnapshot?,
    ): E01VehicleDataValue {
        if (warnings == null && tires == null) return unavailable(context)
        val values = warningValues(warnings) + tireWarningValues(tires)
        return value(
            context.getString(
                R.string.vehicle_data_warning_coverage_format,
                values.count { it != null },
                values.size,
            ),
            E01VehicleDataTone.NORMAL,
        )
    }

    private fun warningValues(warnings: E01VehicleWarnings?): List<Any?> =
        if (warnings == null) {
            List(WARNING_SIGNAL_COUNT) { null }
        } else {
            listOf(
                warnings.lowFuel,
                warnings.engineOilPressure,
                warnings.electricBrakeforceDistribution,
                warnings.electronicStabilityControl,
                warnings.coolantTemperature,
                warnings.airbag,
                warnings.electricParkingBrake,
                warnings.adaptiveCruiseControl,
                warnings.laneDeparture,
                warnings.hillAssist,
                warnings.transmissionControlUnit,
                warnings.transmissionOvertemperature,
            )
        }

    private fun tireWarningValues(
        tires: com.shilapi.xcertplay.vehicle.E01TireSnapshot?,
    ): List<Any?> {
        val readings = tires?.let {
            listOf(it.frontLeft, it.frontRight, it.rearLeft, it.rearRight)
        } ?: return List(TIRE_WARNING_SIGNAL_COUNT) { null }
        return readings.flatMap { listOf(it.pressureWarning, it.quickLeaking) }
    }

    private fun openingSummary(
        context: Context,
        body: com.shilapi.xcertplay.vehicle.E01BodySnapshot?,
    ): E01VehicleDataValue {
        if (body == null) return unavailable(context)
        val states = listOf(
            body.frontLeftDoorOpen,
            body.frontRightDoorOpen,
            body.rearLeftDoorOpen,
            body.rearRightDoorOpen,
            body.tailgateOpen,
            body.frontLeftWindow?.open,
            body.frontRightWindow?.open,
            body.rearLeftWindow?.open,
            body.rearRightWindow?.open,
            body.sunroof?.open,
        )
        val open = buildList {
            addIf(
                body.frontLeftDoorOpen,
                openingName(context, R.string.vehicle_opening_door_format, R.string.vehicle_position_front_left),
            )
            addIf(
                body.frontRightDoorOpen,
                openingName(context, R.string.vehicle_opening_door_format, R.string.vehicle_position_front_right),
            )
            addIf(
                body.rearLeftDoorOpen,
                openingName(context, R.string.vehicle_opening_door_format, R.string.vehicle_position_rear_left),
            )
            addIf(
                body.rearRightDoorOpen,
                openingName(context, R.string.vehicle_opening_door_format, R.string.vehicle_position_rear_right),
            )
            addIf(body.tailgateOpen, context.getString(R.string.vehicle_data_tailgate))
            addIf(
                body.frontLeftWindow?.open,
                openingName(context, R.string.vehicle_opening_window_format, R.string.vehicle_position_front_left),
            )
            addIf(
                body.frontRightWindow?.open,
                openingName(context, R.string.vehicle_opening_window_format, R.string.vehicle_position_front_right),
            )
            addIf(
                body.rearLeftWindow?.open,
                openingName(context, R.string.vehicle_opening_window_format, R.string.vehicle_position_rear_left),
            )
            addIf(
                body.rearRightWindow?.open,
                openingName(context, R.string.vehicle_opening_window_format, R.string.vehicle_position_rear_right),
            )
            addIf(body.sunroof?.open, context.getString(R.string.vehicle_data_sunroof))
        }
        return if (open.isEmpty()) {
            val unavailableCount = states.count { it == null }
            when {
                unavailableCount == states.size -> unavailable(context)
                unavailableCount == 0 ->
                    value(context.getString(R.string.vehicle_data_all_closed), E01VehicleDataTone.GOOD)
                else ->
                    value(
                        context.getString(
                            R.string.vehicle_data_no_openings_with_unavailable,
                            unavailableCount,
                        ),
                        E01VehicleDataTone.NORMAL,
                    )
            }
        } else {
            value(open.joinToString(SEPARATOR), E01VehicleDataTone.WARNING)
        }
    }

    private fun openingName(
        context: Context,
        @StringRes format: Int,
        @StringRes position: Int,
    ): String = context.getString(format, context.getString(position))

    private fun chargeState(context: Context, state: E01ChargeState?): E01VehicleDataValue =
        when (state) {
            E01ChargeState.CHARGING -> value(context.getString(R.string.vehicle_charge_charging), E01VehicleDataTone.GOOD)
            E01ChargeState.COMPLETED -> value(context.getString(R.string.vehicle_charge_completed), E01VehicleDataTone.GOOD)
            E01ChargeState.ERROR -> value(context.getString(R.string.vehicle_charge_error), E01VehicleDataTone.WARNING)
            E01ChargeState.DISCHARGING -> value(context.getString(R.string.vehicle_charge_discharging), E01VehicleDataTone.NORMAL)
            null -> unavailable(context)
        }

    private fun gear(context: Context, gear: E01Gear?): E01VehicleDataValue = text(
        context,
        when (gear) {
            E01Gear.PARK -> "P"
            E01Gear.REVERSE -> "R"
            E01Gear.NEUTRAL -> "N"
            E01Gear.DRIVE -> "D"
            E01Gear.FIRST -> "1"
            E01Gear.SECOND -> "2"
            E01Gear.THIRD -> "3"
            E01Gear.FOURTH -> "4"
            E01Gear.FIFTH -> "5"
            E01Gear.SIXTH -> "6"
            E01Gear.SEVENTH -> "7"
            null -> null
        },
    )

    private fun powerState(context: Context, state: E01PowerState?): E01VehicleDataValue = text(
        context,
        when (state) {
            E01PowerState.OFF -> "OFF"
            E01PowerState.ACC_LIMITED -> "ACC LIMITED"
            E01PowerState.ACCESSORY -> "ACC"
            E01PowerState.CRANK -> "CRANK"
            E01PowerState.READY -> "READY"
            null -> null
        },
    )

    private fun tire(context: Context, tire: E01TireReading?): E01VehicleDataValue {
        if (tire == null) return unavailable(context)
        val warning = when (tire.pressureWarning) {
            E01TirePressureWarning.NONE -> value(context.getString(R.string.vehicle_tire_normal), E01VehicleDataTone.GOOD)
            E01TirePressureWarning.LOW -> value(context.getString(R.string.vehicle_tire_low), E01VehicleDataTone.WARNING)
            E01TirePressureWarning.HIGH -> value(context.getString(R.string.vehicle_tire_high), E01VehicleDataTone.WARNING)
            null -> unavailable(context)
        }
        val leak = when (tire.quickLeaking) {
            true -> value(context.getString(R.string.vehicle_tire_leaking), E01VehicleDataTone.WARNING)
            false -> null
            null -> unavailable(context)
        }
        return joined(
            context,
            decimalUnit(context, tire.pressureKpa, R.string.vehicle_unit_kpa),
            decimalUnit(context, tire.temperatureCelsius, R.string.vehicle_unit_celsius),
            warning,
            leak,
        )
    }

    private fun opening(context: Context, opening: E01OpeningState?): E01VehicleDataValue {
        if (opening == null) return unavailable(context)
        return joined(
            context,
            openClosed(context, opening.open),
            integerUnit(context, opening.positionPercent, R.string.vehicle_unit_percent),
            raw(context, opening.rawOpenState),
        )
    }

    private fun namedOpening(
        context: Context,
        @StringRes name: Int,
        opening: E01OpeningState?,
    ): E01VehicleDataValue = namedText(context, name, opening(context, opening))

    private fun temperature(
        context: Context,
        setting: com.shilapi.xcertplay.vehicle.E01TemperatureSetting?,
    ): E01VehicleDataValue = when {
        setting == null -> unavailable(context)
        setting.isLow -> value("LOW", E01VehicleDataTone.NORMAL)
        else -> decimalUnit(context, setting.celsius, R.string.vehicle_unit_celsius)
    }

    private fun radio(
        context: Context,
        snapshot: E01CarDataSnapshot?,
    ): E01VehicleDataValue {
        val radio = snapshot?.radio ?: return unavailable(context)
        val band = when (radio.band) {
            E01RadioBand.FM -> "FM"
            E01RadioBand.AM -> "AM"
            null -> null
        }
        val frequency = radio.frequencyKhz?.let {
            if (radio.band == E01RadioBand.FM) {
                context.getString(R.string.vehicle_radio_fm_format, it / 1_000.0)
            } else {
                context.getString(R.string.vehicle_radio_am_format, it)
            }
        }
        return text(
            context,
            listOfNotNull(band, frequency, radio.stationName).joinToString(" ").ifBlank { null },
        )
    }

    private fun radioState(
        context: Context,
        state: E01RadioPlaybackState?,
    ): E01VehicleDataValue = text(
        context,
        state?.let {
            context.getString(
                when (it) {
                    E01RadioPlaybackState.IDLE -> R.string.vehicle_radio_idle
                    E01RadioPlaybackState.PLAYING -> R.string.vehicle_radio_playing
                    E01RadioPlaybackState.PAUSED -> R.string.vehicle_radio_paused
                    E01RadioPlaybackState.INTERRUPTED -> R.string.vehicle_radio_interrupted
                    E01RadioPlaybackState.SEEKING -> R.string.vehicle_radio_seeking
                    E01RadioPlaybackState.CAROUSELING -> R.string.vehicle_radio_carouseling
                    E01RadioPlaybackState.SCANNING -> R.string.vehicle_radio_scanning
                    E01RadioPlaybackState.MUTED -> R.string.vehicle_radio_muted
                    E01RadioPlaybackState.CLOSED -> R.string.vehicle_radio_closed
                    E01RadioPlaybackState.UNKNOWN -> R.string.vehicle_value_unknown
                },
            )
        },
    )

    private fun stations(
        context: Context,
        stations: List<E01RadioStation>?,
    ): E01VehicleDataValue {
        if (stations == null) return unavailable(context)
        if (stations.isEmpty()) {
            return value(context.getString(R.string.vehicle_data_none), E01VehicleDataTone.NORMAL)
        }
        val visible = stations.take(MAX_VISIBLE_STATIONS).map(::station)
        val remaining = stations.size - visible.size
        val text = if (remaining > 0) {
            visible.joinToString(SEPARATOR) +
                SEPARATOR +
                context.getString(R.string.vehicle_data_more_count, remaining)
        } else {
            visible.joinToString(SEPARATOR)
        }
        return value(text, E01VehicleDataTone.NORMAL)
    }

    private fun station(station: E01RadioStation): String {
        val frequency = if (station.band == E01RadioBand.FM) {
            String.format(Locale.US, "%.1f", station.frequencyKhz / 1_000.0)
        } else {
            station.frequencyKhz.toString()
        }
        return station.name?.let { "$it $frequency" } ?: frequency
    }

    private fun equalizer(
        context: Context,
        preset: E01EqualizerPreset?,
    ): E01VehicleDataValue = text(
        context,
        preset?.let {
            context.getString(
                when (it) {
                    E01EqualizerPreset.CUSTOM -> R.string.vehicle_eq_custom
                    E01EqualizerPreset.POP -> R.string.vehicle_eq_pop
                    E01EqualizerPreset.ROCK -> R.string.vehicle_eq_rock
                    E01EqualizerPreset.CLASSICAL -> R.string.vehicle_eq_classical
                    E01EqualizerPreset.JAZZ -> R.string.vehicle_eq_jazz
                    E01EqualizerPreset.VOCAL -> R.string.vehicle_eq_vocal
                    E01EqualizerPreset.STANDARD -> R.string.vehicle_eq_standard
                },
            )
        },
    )

    private fun equalizerBands(
        context: Context,
        levels: List<Int?>?,
    ): E01VehicleDataValue {
        if (levels == null) return unavailable(context)
        return joined(
            context,
            *levels.mapIndexed { index, level ->
                value(
                    "B${index + 1}: ${level?.let { if (it > 0) "+$it dB" else "$it dB" } ?: context.getString(R.string.vehicle_value_unavailable)}",
                    if (level == null) E01VehicleDataTone.MUTED else E01VehicleDataTone.NORMAL,
                )
            }.toTypedArray(),
        )
    }

    private fun speedCompensation(
        context: Context,
        level: E01SpeedCompensationLevel,
    ): String = context.getString(
        when (level) {
            E01SpeedCompensationLevel.LOW -> R.string.vehicle_level_low
            E01SpeedCompensationLevel.MEDIUM -> R.string.vehicle_level_medium
            E01SpeedCompensationLevel.HIGH -> R.string.vehicle_level_high
        },
    )

    private fun navigationMix(
        context: Context,
        mode: E01NavigationMixMode?,
    ): E01VehicleDataValue = text(
        context,
        mode?.let {
            context.getString(
                if (it == E01NavigationMixMode.AUTO) {
                    R.string.vehicle_navigation_mix_auto
                } else {
                    R.string.vehicle_navigation_mix_direct
                },
            )
        },
    )

    private fun pmSensorState(context: Context, state: E01PmSensorState): String =
        context.getString(
            when (state) {
                E01PmSensorState.INITIALIZING -> R.string.vehicle_pm_initializing
                E01PmSensorState.COLLECTING -> R.string.vehicle_pm_collecting
                E01PmSensorState.COMPLETED -> R.string.vehicle_pm_completed
                E01PmSensorState.OFF -> R.string.vehicle_pm_off
                E01PmSensorState.ERROR -> R.string.vehicle_pm_error
            },
        )

    private fun polarity(
        context: Context,
        polarity: E01BatteryCurrentPolarity?,
    ): E01VehicleDataValue = text(
        context,
        polarity?.let {
            context.getString(
                when (it) {
                    E01BatteryCurrentPolarity.BELOW_NEUTRAL -> R.string.vehicle_current_below_neutral
                    E01BatteryCurrentPolarity.AT_NEUTRAL -> R.string.vehicle_current_at_neutral
                    E01BatteryCurrentPolarity.ABOVE_NEUTRAL -> R.string.vehicle_current_above_neutral
                },
            )
        },
    )

    private fun wirelessMode(
        context: Context,
        mode: E01WirelessChargerMode?,
    ): E01VehicleDataValue = text(
        context,
        mode?.let {
            context.getString(
                if (it == E01WirelessChargerMode.AUTO) {
                    R.string.vehicle_wireless_mode_auto
                } else {
                    R.string.common_off
                },
            )
        },
    )

    private fun wirelessState(
        context: Context,
        state: E01WirelessChargingState?,
    ): E01VehicleDataValue = when (state) {
        E01WirelessChargingState.NO_DEVICE ->
            value(context.getString(R.string.vehicle_wireless_no_device), E01VehicleDataTone.NORMAL)
        E01WirelessChargingState.CHARGING ->
            value(context.getString(R.string.vehicle_charge_charging), E01VehicleDataTone.GOOD)
        E01WirelessChargingState.OVERHEAT_OR_FOREIGN_OBJECT ->
            value(context.getString(R.string.vehicle_wireless_fod), E01VehicleDataTone.WARNING)
        E01WirelessChargingState.ERROR ->
            value(context.getString(R.string.vehicle_charge_error), E01VehicleDataTone.WARNING)
        E01WirelessChargingState.TAKE_DEVICE ->
            value(context.getString(R.string.vehicle_wireless_take_device), E01VehicleDataTone.WARNING)
        null -> unavailable(context)
    }

    private fun namedBoolean(
        context: Context,
        @StringRes name: Int,
        state: Boolean?,
        @StringRes trueText: Int = R.string.common_on,
        @StringRes falseText: Int = R.string.common_off,
    ): E01VehicleDataValue = namedText(
        context,
        name,
        boolean(context, state, trueText, falseText),
    )

    private fun namedOnOff(
        context: Context,
        name: String,
        state: Boolean?,
    ): E01VehicleDataValue = named(context, name, onOff(context, state))

    private fun namedInteger(
        context: Context,
        name: String,
        number: Int?,
    ): E01VehicleDataValue = named(
        context,
        name,
        number?.let { value(it.toString(), E01VehicleDataTone.NORMAL) } ?: unavailable(context),
    )

    private fun namedLevel(
        context: Context,
        name: String,
        number: Int?,
    ): E01VehicleDataValue = named(
        context,
        name,
        number?.let {
            value(context.getString(R.string.vehicle_data_level_format, it), E01VehicleDataTone.NORMAL)
        } ?: unavailable(context),
    )

    private fun namedText(
        context: Context,
        @StringRes name: Int,
        value: E01VehicleDataValue,
    ): E01VehicleDataValue = named(context, context.getString(name), value)

    private fun named(
        context: Context,
        name: String,
        value: E01VehicleDataValue,
    ): E01VehicleDataValue = value.copy(
        text = context.getString(R.string.vehicle_data_named_value, name, value.text),
    )

    private fun onOff(context: Context, state: Boolean?): E01VehicleDataValue =
        boolean(context, state, R.string.common_on, R.string.common_off)

    private fun openClosed(context: Context, state: Boolean?): E01VehicleDataValue =
        boolean(context, state, R.string.vehicle_state_open, R.string.vehicle_state_closed)

    private fun connected(context: Context, state: Boolean?): E01VehicleDataValue =
        boolean(context, state, R.string.vehicle_state_connected, R.string.vehicle_state_disconnected)

    private fun boolean(
        context: Context,
        state: Boolean?,
        @StringRes trueText: Int,
        @StringRes falseText: Int,
    ): E01VehicleDataValue = when (state) {
        true -> value(context.getString(trueText), E01VehicleDataTone.NORMAL)
        false -> value(context.getString(falseText), E01VehicleDataTone.NORMAL)
        null -> unavailable(context)
    }

    private fun decimalPercent(context: Context, number: Double?): E01VehicleDataValue =
        number?.let {
            value(context.getString(R.string.vehicle_value_decimal_percent, it), E01VehicleDataTone.NORMAL)
        } ?: unavailable(context)

    private fun decimalRaw(context: Context, number: Double?): E01VehicleDataValue =
        number?.let {
            value(context.getString(R.string.vehicle_value_decimal_raw, it), E01VehicleDataTone.NORMAL)
        } ?: unavailable(context)

    private fun raw(context: Context, number: Int?): E01VehicleDataValue =
        number?.let {
            value(context.getString(R.string.vehicle_value_raw, it), E01VehicleDataTone.NORMAL)
        } ?: unavailable(context)

    private fun level(context: Context, number: Int?): E01VehicleDataValue =
        number?.let {
            value(context.getString(R.string.vehicle_data_level_format, it), E01VehicleDataTone.NORMAL)
        } ?: unavailable(context)

    private fun integerUnit(
        context: Context,
        number: Int?,
        @StringRes unit: Int,
    ): E01VehicleDataValue = number?.let {
        value("$it ${context.getString(unit)}", E01VehicleDataTone.NORMAL)
    } ?: unavailable(context)

    private fun decimalUnit(
        context: Context,
        number: Double?,
        @StringRes unit: Int,
    ): E01VehicleDataValue = number?.let {
        value(
            context.getString(R.string.vehicle_value_decimal_unit, it, context.getString(unit)),
            E01VehicleDataTone.NORMAL,
        )
    } ?: unavailable(context)

    private fun text(context: Context, text: String?): E01VehicleDataValue =
        text?.takeIf(String::isNotBlank)?.let { value(it, E01VehicleDataTone.NORMAL) }
            ?: unavailable(context)

    private fun joined(
        context: Context,
        vararg values: E01VehicleDataValue?,
    ): E01VehicleDataValue {
        val present = values.filterNotNull()
        if (present.isEmpty()) return unavailable(context)
        return value(
            present.joinToString(SEPARATOR) { it.text },
            when {
                present.any { it.tone == E01VehicleDataTone.WARNING } -> E01VehicleDataTone.WARNING
                present.all { it.tone == E01VehicleDataTone.MUTED } -> E01VehicleDataTone.MUTED
                present.any { it.tone == E01VehicleDataTone.GOOD } -> E01VehicleDataTone.GOOD
                else -> E01VehicleDataTone.NORMAL
            },
        )
    }

    private fun unavailable(context: Context) =
        value(context.getString(R.string.vehicle_value_unavailable), E01VehicleDataTone.MUTED)

    private fun value(text: String, tone: E01VehicleDataTone) =
        E01VehicleDataValue(text, tone)

    private const val TOTAL_GROUPS = 10
    private const val WARNING_SIGNAL_COUNT = 12
    private const val TIRE_WARNING_SIGNAL_COUNT = 8
    private const val MAX_VISIBLE_STATIONS = 4
    private const val SEPARATOR = "  |  "
}
