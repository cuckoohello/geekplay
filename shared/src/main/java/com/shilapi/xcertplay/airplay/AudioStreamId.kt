package com.shilapi.xcertplay.airplay

/** Audio resources belong to one session and one negotiated use of a stream type. */
data class AudioStreamId(
    val session: AirPlaySession,
    val type: Int,
    val audioType: String,
)
