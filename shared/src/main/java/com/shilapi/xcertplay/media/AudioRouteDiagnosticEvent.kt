package com.shilapi.xcertplay.media

import com.shilapi.xcertplay.airplay.AudioCodecKind

enum class AudioRouteDiagnosticState {
    READY,
    PLAYING,
    STOPPED,
    FAILED,
}

/** One privacy-safe observation of an Android AudioTrack used by a CarPlay stream. */
data class AudioRouteDiagnosticEvent(
    val state: AudioRouteDiagnosticState,
    val payloadType: Int,
    val audioType: String,
    val codec: AudioCodecKind,
    val sampleRate: Int,
    val channels: Int,
    val channel: String,
    val usage: Int,
    val contentType: Int,
    val configuredStreamType: Int,
    val focusStreamType: Int,
    val usageFallback: Boolean,
    val audioTrackState: Int?,
    val playState: Int?,
    val routedDeviceType: Int?,
    val failure: String? = null,
)
