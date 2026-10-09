package com.shilapi.xcertplay.network

import com.shilapi.xcertplay.airplay.AudioTransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothAudioTransportPolicyTest {
    @Test
    fun carPlayDefaultsDoNotRequireBluetoothProfiles() {
        val resolution = resolve(
            requestedMedia = AudioTransportMode.CARPLAY,
            requestedPhone = AudioTransportMode.CARPLAY,
        )

        assertEquals(AudioTransportMode.CARPLAY, resolution.effectiveMedia)
        assertEquals(AudioTransportMode.CARPLAY, resolution.effectivePhone)
        assertEquals(BluetoothAudioTargetSelection.NOT_REQUIRED, resolution.targetSelection)
        assertFalse(resolution.mediaFellBack)
        assertFalse(resolution.phoneFellBack)
    }

    @Test
    fun preferredPhoneCanUseEachConnectedProfileIndependently() {
        val mediaOnly = resolve(
            requestedMedia = AudioTransportMode.BLUETOOTH,
            requestedPhone = AudioTransportMode.BLUETOOTH,
            preferredAddress = DRIVER,
            mediaAddresses = setOf(DRIVER),
        )
        val phoneOnly = resolve(
            requestedMedia = AudioTransportMode.BLUETOOTH,
            requestedPhone = AudioTransportMode.BLUETOOTH,
            preferredAddress = DRIVER,
            phoneAddresses = setOf(DRIVER),
        )

        assertEquals(AudioTransportMode.BLUETOOTH, mediaOnly.effectiveMedia)
        assertEquals(AudioTransportMode.CARPLAY, mediaOnly.effectivePhone)
        assertFalse(mediaOnly.mediaFellBack)
        assertTrue(mediaOnly.phoneFellBack)
        assertEquals(AudioTransportMode.CARPLAY, phoneOnly.effectiveMedia)
        assertEquals(AudioTransportMode.BLUETOOTH, phoneOnly.effectivePhone)
        assertTrue(phoneOnly.mediaFellBack)
        assertFalse(phoneOnly.phoneFellBack)
    }

    @Test
    fun eachBluetoothChoiceCanAutoSelectItsSingleProfile() {
        val mediaOnly = resolve(
            requestedMedia = AudioTransportMode.BLUETOOTH,
            requestedPhone = AudioTransportMode.CARPLAY,
            mediaAddresses = setOf(DRIVER),
        )
        val phoneOnly = resolve(
            requestedMedia = AudioTransportMode.CARPLAY,
            requestedPhone = AudioTransportMode.BLUETOOTH,
            phoneAddresses = setOf(DRIVER),
        )

        assertEquals(AudioTransportMode.BLUETOOTH, mediaOnly.effectiveMedia)
        assertEquals(AudioTransportMode.CARPLAY, mediaOnly.effectivePhone)
        assertEquals(AudioTransportMode.CARPLAY, phoneOnly.effectiveMedia)
        assertEquals(AudioTransportMode.BLUETOOTH, phoneOnly.effectivePhone)
    }

    @Test
    fun bothBluetoothRoutesUseTheSameSelectedPhone() {
        val resolution = resolve(
            requestedMedia = AudioTransportMode.BLUETOOTH,
            requestedPhone = AudioTransportMode.BLUETOOTH,
            preferredAddress = "aa-bb-cc-dd-ee-01",
            mediaAddresses = setOf(DRIVER, PASSENGER),
            phoneAddresses = setOf(DRIVER),
        )

        assertEquals(DRIVER, resolution.targetAddress)
        assertEquals(BluetoothAudioTargetSelection.PREFERRED, resolution.targetSelection)
        assertEquals(AudioTransportMode.BLUETOOTH, resolution.effectiveMedia)
        assertEquals(AudioTransportMode.BLUETOOTH, resolution.effectivePhone)
    }

    @Test
    fun oneCommonConnectedPhoneIsSelectedWhenNoPreferenceExists() {
        val resolution = resolve(
            requestedMedia = AudioTransportMode.BLUETOOTH,
            requestedPhone = AudioTransportMode.BLUETOOTH,
            mediaAddresses = setOf(DRIVER, PASSENGER),
            phoneAddresses = setOf(DRIVER),
        )

        assertEquals(DRIVER, resolution.targetAddress)
        assertEquals(
            BluetoothAudioTargetSelection.SINGLE_CONNECTED,
            resolution.targetSelection,
        )
        assertEquals(AudioTransportMode.BLUETOOTH, resolution.effectiveMedia)
        assertEquals(AudioTransportMode.BLUETOOTH, resolution.effectivePhone)
    }

    @Test
    fun stalePreferredAddressUsesTheOnlyConnectedCandidate() {
        val resolution = resolve(
            requestedMedia = AudioTransportMode.BLUETOOTH,
            requestedPhone = AudioTransportMode.BLUETOOTH,
            preferredAddress = DRIVER,
            mediaAddresses = setOf(PASSENGER),
            phoneAddresses = setOf(PASSENGER),
        )

        assertEquals(PASSENGER, resolution.targetAddress)
        assertEquals(
            BluetoothAudioTargetSelection.PREFERRED_FALLBACK_SINGLE_CONNECTED,
            resolution.targetSelection,
        )
        assertEquals(AudioTransportMode.BLUETOOTH, resolution.effectiveMedia)
        assertEquals(AudioTransportMode.BLUETOOTH, resolution.effectivePhone)
    }

    @Test
    fun ambiguousOrUnavailableTargetsFallBackToCarPlay() {
        val ambiguous = resolve(
            requestedMedia = AudioTransportMode.BLUETOOTH,
            requestedPhone = AudioTransportMode.CARPLAY,
            mediaAddresses = setOf(DRIVER, PASSENGER),
        )
        val unavailable = resolve(
            requestedMedia = AudioTransportMode.BLUETOOTH,
            requestedPhone = AudioTransportMode.BLUETOOTH,
            preferredAddress = DRIVER,
            mediaAddresses = setOf(PASSENGER, REAR_SEAT),
            phoneAddresses = setOf(PASSENGER, REAR_SEAT),
        )

        assertEquals(BluetoothAudioTargetSelection.AMBIGUOUS, ambiguous.targetSelection)
        assertTrue(ambiguous.mediaFellBack)
        assertEquals(
            BluetoothAudioTargetSelection.PREFERRED_UNAVAILABLE,
            unavailable.targetSelection,
        )
        assertTrue(unavailable.mediaFellBack)
        assertTrue(unavailable.phoneFellBack)
    }

    @Test
    fun missingBluetoothProfilesFallBackToCarPlay() {
        val resolution = resolve(
            requestedMedia = AudioTransportMode.CARPLAY,
            requestedPhone = AudioTransportMode.BLUETOOTH,
        )

        assertEquals(BluetoothAudioTargetSelection.NONE_CONNECTED, resolution.targetSelection)
        assertEquals(AudioTransportMode.CARPLAY, resolution.effectiveMedia)
        assertEquals(AudioTransportMode.CARPLAY, resolution.effectivePhone)
        assertTrue(resolution.phoneFellBack)
    }

    private fun resolve(
        requestedMedia: AudioTransportMode,
        requestedPhone: AudioTransportMode,
        preferredAddress: String? = null,
        mediaAddresses: Set<String> = emptySet(),
        phoneAddresses: Set<String> = emptySet(),
    ): BluetoothAudioTransportResolution = BluetoothAudioTransportPolicy.resolve(
        requestedMedia = requestedMedia,
        requestedPhone = requestedPhone,
        preferredAddress = preferredAddress,
        snapshot = BluetoothAudioProfileSnapshot(
            backend = WirelessBluetoothBackendType.ANDROID_RFCOMM,
            mediaAddresses = mediaAddresses,
            phoneAddresses = phoneAddresses,
        ),
    )

    private companion object {
        const val DRIVER = "AA:BB:CC:DD:EE:01"
        const val PASSENGER = "AA:BB:CC:DD:EE:02"
        const val REAR_SEAT = "AA:BB:CC:DD:EE:03"
    }
}
