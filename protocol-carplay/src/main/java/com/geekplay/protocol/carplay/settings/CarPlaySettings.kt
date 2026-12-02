package com.geekplay.protocol.carplay.settings

import com.geekplay.protocol.carplay.CARPLAY_PROTOCOL_ID
import com.geekplay.projection.ProtocolSettingsKey
import com.geekplay.projection.ProtocolSettingsValue
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize

enum class PhysicalSizeBasis {
    WIDTH,
    HEIGHT,
}

enum class CarPlayDock {
    AUTOMATIC,
    DRIVER_SIDE,
    BOTTOM,
}

data class CarPlaySettings(
    val displayScaleTenths: Int = DEFAULT_DISPLAY_SCALE_TENTHS,
    val hevcEnabled: Boolean = true,
    val hevcSoftwareDecoderEnabled: Boolean = false,
    val advancedAudioChannelMapping: Boolean = false,
    val carBluetoothAudioEnabled: Boolean = false,
    val audioPacketCaptureEnabled: Boolean = false,
    val microphoneGainPercent: Int = DEFAULT_MICROPHONE_GAIN_PERCENT,
    val manufacturer: String = DEFAULT_MANUFACTURER,
    val model: String = DEFAULT_MODEL,
    val oemLabel: String = DEFAULT_OEM_LABEL,
    val widthPhysicalMm: Int = DEFAULT_PHYSICAL_SIZE_MM,
    val physicalSizeBasis: PhysicalSizeBasis = PhysicalSizeBasis.WIDTH,
    val dock: CarPlayDock = CarPlayDock.AUTOMATIC,
    val rightHandDrive: Boolean = false,
    val safeAreaDrawOutside: Boolean = true,
    val safeAreas: Map<DisplaySize, DisplayArea> = emptyMap(),
) : ProtocolSettingsValue {
    fun normalized(): CarPlaySettings = copy(
        displayScaleTenths =
            displayScaleTenths.coerceIn(MIN_DISPLAY_SCALE_TENTHS, MAX_DISPLAY_SCALE_TENTHS),
        microphoneGainPercent =
            microphoneGainPercent.coerceIn(
                MIN_MICROPHONE_GAIN_PERCENT,
                MAX_MICROPHONE_GAIN_PERCENT,
            ),
        manufacturer = manufacturer.trim().ifBlank { DEFAULT_MANUFACTURER },
        model = model.trim().ifBlank { DEFAULT_MODEL },
        widthPhysicalMm =
            snapToStep(
                widthPhysicalMm,
                MIN_PHYSICAL_SIZE_MM,
                MAX_PHYSICAL_SIZE_MM,
                PHYSICAL_SIZE_STEP_MM,
            ),
    )

    companion object {
        val KEY = ProtocolSettingsKey(CARPLAY_PROTOCOL_ID, CarPlaySettings::class.java)
        const val DEFAULT_MANUFACTURER = "Android"
        const val DEFAULT_MODEL = "Head Unit"
        const val DEFAULT_OEM_LABEL = "Head Unit"
        const val MIN_DISPLAY_SCALE_TENTHS = 3
        const val MAX_DISPLAY_SCALE_TENTHS = 10
        const val DEFAULT_DISPLAY_SCALE_TENTHS = MAX_DISPLAY_SCALE_TENTHS
        const val MIN_MICROPHONE_GAIN_PERCENT = 80
        const val MAX_MICROPHONE_GAIN_PERCENT = 200
        const val DEFAULT_MICROPHONE_GAIN_PERCENT = 100
        const val MIN_PHYSICAL_SIZE_MM = 100
        const val MAX_PHYSICAL_SIZE_MM = 400
        const val PHYSICAL_SIZE_STEP_MM = 50
        const val DEFAULT_PHYSICAL_SIZE_MM = 200

        private fun snapToStep(value: Int, minimum: Int, maximum: Int, step: Int): Int {
            val clamped = value.coerceIn(minimum, maximum)
            return (((clamped - minimum) + step / 2) / step) * step + minimum
        }
    }
}
