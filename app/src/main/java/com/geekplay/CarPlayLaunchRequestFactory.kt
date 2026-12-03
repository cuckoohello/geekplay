package com.geekplay

import android.os.Build
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.ProductSettings
import com.geekplay.network.normalizeWirelessBluetoothAddress
import com.geekplay.platform.android.network.HeadUnitNetworkMode
import com.geekplay.platform.android.network.HeadUnitNetworkRequest
import com.geekplay.projection.ConnectionMethodKey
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
    private val networkPolicy: HostNetworkPolicy = HostNetworkPolicy(apiLevel = apiLevel),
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
        val network = if (facts.connectionMethod == CarPlayConnectionMethods.WIRELESS) {
            networkPolicy.request(facts.productSettings.networkFor(facts.connectionMethod)) ?: return null
        } else {
            HeadUnitNetworkRequest(HeadUnitNetworkMode.WIFI_DIRECT)
        }
        return CarPlayLaunchRequest(
            productIdentity = facts.productIdentity,
            settings = facts.settings,
            network = network,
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
                safeArea = facts.settings.safeAreas[displaySize],
                icon = iconProvider.load(),
            ),
            navigationAudioPolicy = facts.productSettings.audio.navigationAudioPolicy,
            microphoneGainPercent = facts.productSettings.audio.microphoneGainPercent,
            audioOutputs = facts.productSettings.audio.outputs,
            hudEnabled = facts.productSettings.host.hudEnabled,
            mainMediaAudioBufferDurationMs =
                facts.productSettings.performance.mainMediaAudioBufferDurationMs,
            targetVideoFrameRate =
                facts.productSettings.performance.targetVideoFrameRate,
            locationReportingEnabled = facts.productSettings.location.reportingEnabled,
            diagnosticLoggingEnabled = facts.productSettings.host.debugLogsEnabled,
            preferredWirelessDeviceAddress = preferredWirelessAddress,
        )
    }
}
