package com.shilapi.xcertplay

import com.shilapi.xcertplay.network.WirelessNetworkBlocker
import com.shilapi.xcertplay.network.WirelessNetworkObservation
import com.shilapi.xcertplay.orchestration.CarPlayStatus
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode

/** One process-local user request, including periods with no live protocol resources. */
internal class HostConnectionRequest(
    var targetAddress: String,
    var launchMode: CarPlayLaunchMode,
    var hotspotMode: WirelessHotspotMode,
) {
    val id: String = java.util.UUID.randomUUID().toString()
    var status: CarPlayStatus = CarPlayStatus.DiscoveringMfi
    var step = 0
    var blocker: WirelessNetworkBlocker? = null
    var generation = 0
    var retryAt = 0L
    var retryAttempts = 0
    var lastActiveAt = 0L
    var settingsOpen = false
    var settingsPaused = false
    var settingsUnavailable = false
    var permissionRequested = false
    var configRevision = 0
    var attemptedConfigRevision = 0
    var consumedEvidence: String? = null
    var lastObservation: WirelessNetworkObservation? = null
    var observedEvidence: String? = null
    var pendingManual = false
    var resumeAfterCleanup = false
    var observing = false
    var width = 0
    var height = 0
    var vpnReady = false
    var microphoneResolved = false

    /** Remember edges, including an intervening unavailable/unknown sample. */
    fun observe(observation: WirelessNetworkObservation, missingPermissions: List<String>) {
        val key = readinessKey(observation, missingPermissions)
        if (observedEvidence != null && observedEvidence != key) consumedEvidence = null
        observedEvidence = key
        lastObservation = observation
    }

    fun readinessKey(observation: WirelessNetworkObservation, missingPermissions: List<String>): String =
        "$configRevision:${observation.evidence}:${missingPermissions.joinToString(",")}"

    fun mayResume(
        observation: WirelessNetworkObservation,
        missingPermissions: List<String>,
        manual: Boolean,
    ): Boolean {
        if (settingsOpen || missingPermissions.isNotEmpty()) return false
        return when (blocker) {
            WirelessNetworkBlocker.WIFI_DISABLED ->
                observation.ready == true &&
                    (manual || consumedEvidence != readinessKey(observation, missingPermissions))
            WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE ->
                manual || (observation.ready == true &&
                    consumedEvidence != readinessKey(observation, missingPermissions))
            WirelessNetworkBlocker.PERMISSION ->
                consumedEvidence != readinessKey(observation, missingPermissions)
            WirelessNetworkBlocker.CONFIGURATION, WirelessNetworkBlocker.UNSUPPORTED ->
                configRevision != attemptedConfigRevision
            null -> true
        }
    }

    fun waitFor(reason: WirelessNetworkBlocker, evidence: String?) {
        blocker = reason
        retryAt = 0
        resumeAfterCleanup = false
        pendingManual = false
        consumedEvidence = evidence
        attemptedConfigRevision = configRevision
    }

    fun begin(observation: WirelessNetworkObservation, missingPermissions: List<String>) {
        if (blocker != null) retryAttempts = 0
        consumedEvidence = readinessKey(observation, missingPermissions)
        attemptedConfigRevision = configRevision
        blocker = null
        retryAt = 0
        pendingManual = false
        resumeAfterCleanup = false
        status = CarPlayStatus.DiscoveringMfi
        step = 0
        generation++
    }
}
