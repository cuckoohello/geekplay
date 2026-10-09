package com.shilapi.xcertplay.network

import com.shilapi.xcertplay.airplay.AudioTransportMode

data class BluetoothAudioProfileSnapshot(
    val backend: WirelessBluetoothBackendType,
    val mediaAddresses: Set<String> = emptySet(),
    val phoneAddresses: Set<String> = emptySet(),
)

enum class BluetoothAudioTargetSelection {
    NOT_REQUIRED,
    PREFERRED,
    PREFERRED_FALLBACK_SINGLE_CONNECTED,
    PREFERRED_UNAVAILABLE,
    SINGLE_CONNECTED,
    NONE_CONNECTED,
    AMBIGUOUS,
}

data class BluetoothAudioTransportResolution(
    val requestedMedia: AudioTransportMode,
    val requestedPhone: AudioTransportMode,
    val effectiveMedia: AudioTransportMode,
    val effectivePhone: AudioTransportMode,
    val backend: WirelessBluetoothBackendType,
    val targetAddress: String?,
    val targetSelection: BluetoothAudioTargetSelection,
    val mediaProfileConnected: Boolean,
    val phoneProfileConnected: Boolean,
) {
    val mediaFellBack: Boolean
        get() = requestedMedia == AudioTransportMode.BLUETOOTH &&
            effectiveMedia == AudioTransportMode.CARPLAY

    val phoneFellBack: Boolean
        get() = requestedPhone == AudioTransportMode.BLUETOOTH &&
            effectivePhone == AudioTransportMode.CARPLAY
}

object BluetoothAudioTransportPolicy {
    fun resolve(
        requestedMedia: AudioTransportMode,
        requestedPhone: AudioTransportMode,
        preferredAddress: String?,
        snapshot: BluetoothAudioProfileSnapshot,
    ): BluetoothAudioTransportResolution {
        val needsMedia = requestedMedia == AudioTransportMode.BLUETOOTH
        val needsPhone = requestedPhone == AudioTransportMode.BLUETOOTH
        if (!needsMedia && !needsPhone) {
            return BluetoothAudioTransportResolution(
                requestedMedia = requestedMedia,
                requestedPhone = requestedPhone,
                effectiveMedia = requestedMedia,
                effectivePhone = requestedPhone,
                backend = snapshot.backend,
                targetAddress = null,
                targetSelection = BluetoothAudioTargetSelection.NOT_REQUIRED,
                mediaProfileConnected = false,
                phoneProfileConnected = false,
            )
        }

        val mediaAddresses = normalizeAddresses(snapshot.mediaAddresses)
        val phoneAddresses = normalizeAddresses(snapshot.phoneAddresses)
        val hasPreferred = !preferredAddress.isNullOrBlank()
        val normalizedPreferred = preferredAddress?.let(::normalizeWirelessBluetoothAddress)
        val candidates = when {
            needsMedia && needsPhone -> mediaAddresses.intersect(phoneAddresses)
            needsMedia -> mediaAddresses
            else -> phoneAddresses
        }
        val preferredConnected = normalizedPreferred != null &&
            (
                needsMedia && normalizedPreferred in mediaAddresses ||
                    needsPhone && normalizedPreferred in phoneAddresses
            )
        val targetSelection: BluetoothAudioTargetSelection
        val targetAddress = when {
            preferredConnected -> {
                targetSelection = BluetoothAudioTargetSelection.PREFERRED
                normalizedPreferred
            }
            candidates.size == 1 -> {
                targetSelection = if (hasPreferred) {
                    BluetoothAudioTargetSelection.PREFERRED_FALLBACK_SINGLE_CONNECTED
                } else {
                    BluetoothAudioTargetSelection.SINGLE_CONNECTED
                }
                candidates.single()
            }
            hasPreferred -> {
                targetSelection = BluetoothAudioTargetSelection.PREFERRED_UNAVAILABLE
                null
            }
            candidates.isEmpty() -> {
                targetSelection = BluetoothAudioTargetSelection.NONE_CONNECTED
                null
            }
            else -> {
                targetSelection = BluetoothAudioTargetSelection.AMBIGUOUS
                null
            }
        }
        val mediaConnected = targetAddress != null && targetAddress in mediaAddresses
        val phoneConnected = targetAddress != null && targetAddress in phoneAddresses

        return BluetoothAudioTransportResolution(
            requestedMedia = requestedMedia,
            requestedPhone = requestedPhone,
            effectiveMedia = if (needsMedia && mediaConnected) {
                AudioTransportMode.BLUETOOTH
            } else {
                AudioTransportMode.CARPLAY
            },
            effectivePhone = if (needsPhone && phoneConnected) {
                AudioTransportMode.BLUETOOTH
            } else {
                AudioTransportMode.CARPLAY
            },
            backend = snapshot.backend,
            targetAddress = targetAddress,
            targetSelection = targetSelection,
            mediaProfileConnected = mediaConnected,
            phoneProfileConnected = phoneConnected,
        )
    }

    private fun normalizeAddresses(addresses: Set<String>): Set<String> =
        addresses.mapNotNullTo(linkedSetOf(), ::normalizeWirelessBluetoothAddress)
}
