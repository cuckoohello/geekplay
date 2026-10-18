package com.geekplay

import android.os.Build
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.ProductSettings
import com.geekplay.network.normalizeWirelessBluetoothAddress
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.protocol.carplay.CarPlayAssetPersistence
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.protocol.carplay.CarPlayDisplayFacts
import com.geekplay.protocol.carplay.CarPlayLaunchRequest
import com.geekplay.protocol.carplay.CarPlayPlatformCapabilities
import com.geekplay.protocol.carplay.CarPlayWirelessDeviceStore
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.vehicle.DisplaySize

internal data class CarPlayLaunchRequestFacts(
    val productIdentity: ProductIdentity,
    val productSettings: ProductSettings,
    val settings: CarPlaySettings,
    val connectionMethod: ConnectionMethodKey,
    val selectedCandidateId: String?,
    val microphoneAvailable: Boolean,
    val advancedAudioChannelMappingSupported: Boolean,
    val maximumDisplaySize: DisplaySize?,
)

/**
 * Compiles host-owned facts into one typed CarPlay launch request.
 *
 * This sidecar validates the method-specific selected device and assembles capabilities/display
 * facts. It does not choose when to start, own a session or render a failure.
 */
internal class CarPlayLaunchRequestFactory(
    private val context: android.content.Context,
    private val iconProvider: CarPlayAirPlayIconProvider,
    private val apiLevel: Int = Build.VERSION.SDK_INT,
) {
    fun create(
        displaySize: DisplaySize,
        facts: CarPlayLaunchRequestFacts,
    ): CarPlayLaunchRequest? {
        require(facts.connectionMethod.protocol == CarPlayConnectionMethods.WIRELESS.protocol)
        val preferredWirelessAddress =
            if (facts.connectionMethod == CarPlayConnectionMethods.WIRELESS) {
                facts.selectedCandidateId
                    ?.removePrefix(CarPlayWirelessDeviceStore.CANDIDATE_ID_PREFIX)
                    ?.let(::normalizeWirelessBluetoothAddress)
                    ?: return null
            } else {
                null
            }
        return CarPlayLaunchRequest(
            productIdentity = facts.productIdentity,
            settings = facts.settings,
            network = facts.productSettings.networkFor(facts.connectionMethod),
            connectionMethod = facts.connectionMethod,
            capabilities = CarPlayPlatformCapabilities(
                apiLevel = apiLevel,
                microphoneAvailable = facts.microphoneAvailable,
                advancedAudioChannelMappingSupported =
                    facts.advancedAudioChannelMappingSupported,
            ),
            display = CarPlayDisplayFacts(
                displaySize = displaySize,
                maximumWidthPixels = facts.maximumDisplaySize?.widthPixels ?: 0,
                maximumHeightPixels = facts.maximumDisplaySize?.heightPixels ?: 0,
                safeArea = CarPlayAssetPersistence.loadSafeArea(context, displaySize),
                icon = iconProvider.load(),
                rotationLayout = null,
            ),
            navigationAudioPolicy = facts.productSettings.audio.navigationAudioPolicy,
            mainMediaAudioBufferDurationMs =
                facts.productSettings.performance.mainMediaAudioBufferDurationMs,
            targetVideoFrameRate =
                facts.productSettings.performance.targetVideoFrameRate,
            diagnosticLoggingEnabled = facts.productSettings.host.debugLogsEnabled,
            preferredWirelessDeviceAddress = preferredWirelessAddress,
        )
    }
}
