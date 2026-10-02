package com.shilapi.xcertplay.media

import com.shilapi.xcertplay.iap2.message.Iap2NowPlayingState

class CarPlayArtwork(
    val fileTransferId: Int,
    bytes: ByteArray,
) {
    private val encoded = bytes.copyOf()

    fun bytes(): ByteArray = encoded.copyOf()
}

data class CarPlayNowPlayingSnapshot(
    val state: Iap2NowPlayingState? = null,
    val artwork: CarPlayArtwork? = null,
)
