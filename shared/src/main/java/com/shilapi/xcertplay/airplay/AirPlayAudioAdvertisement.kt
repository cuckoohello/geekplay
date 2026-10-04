package com.shilapi.xcertplay.airplay

/** Exact audio capability shape served to the phone by the latest `/info` response. */
data class AirPlayAudioAdvertisement(
    val formatCount: Int,
    val latencyCount: Int,
    val outputAudioTypes: List<String>,
    val inputAudioTypes: List<String>,
)

object AirPlayAudioAdvertisementReader {
    fun fromInfo(info: Map<String, Any?>): AirPlayAudioAdvertisement {
        val formats = (info["audioFormats"] as? List<*>).orEmpty()
            .mapNotNull { it as? Map<*, *> }
        val latencies = (info["audioLatencies"] as? List<*>).orEmpty()
        return AirPlayAudioAdvertisement(
            formatCount = formats.size,
            latencyCount = latencies.size,
            outputAudioTypes = formats.map(::audioTypeLabel).distinct(),
            inputAudioTypes = formats
                .filter { it.containsKey("audioInputFormats") }
                .map(::audioTypeLabel)
                .distinct(),
        )
    }

    private fun audioTypeLabel(format: Map<*, *>): String =
        format["audioType"]?.toString()?.ifBlank { null }
            ?: "type-${(format["type"] as? Number)?.toInt() ?: -1}"
}
