package com.shilapi.xcertplay.androidlink

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AndroidLinkProtocolChannelsTest {
    @Test
    fun voiceWakeCapabilityIsDisabledByDefault() {
        val config = AndroidLinkHeadUnitConfig(
            carId = ByteArray(6),
            display = AndroidLinkDisplayConfig(1920, 720, 160),
            microphoneSupported = false,
        )

        assertFalse(config.microphoneSupported)
        assertFalse(config.voiceWakeSupported)
    }

    @Test
    fun closeBeforeStartIsFinalAndClearsSessionKey() {
        val sessionKey = ByteArray(16) { (it + 1).toByte() }
        val channels = AndroidLinkProtocolChannels(
            sessionKey = sessionKey,
            certificate = AndroidLinkCertificate(
                encoded = "certificate",
                modelId = "model",
                shortName = "car",
                productName = "product",
            ),
            config = AndroidLinkHeadUnitConfig(
                carId = ByteArray(6),
                display = AndroidLinkDisplayConfig(1920, 720, 160),
                microphoneSupported = false,
            ),
            onCertificateSent = {},
            onControlReady = {},
            onFailure = { _, _, error -> throw AssertionError(error) },
        )

        channels.close()
        channels.start()

        assertArrayEquals(ByteArray(16), sessionKey)
    }
}
