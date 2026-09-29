package com.shilapi.xcertplay.location

import kotlin.math.abs

internal data class RawNmeaFix(
    val nmea: String,
    val latitudeDegrees: Double,
    val longitudeDegrees: Double,
    val altitudeMeters: Double?,
    val bearingDegrees: Double?,
    val speedMetersPerSecond: Double?,
    val receivedElapsedRealtimeMillis: Long,
)

/**
 * Retains only checksum-valid, active GGA/RMC fixes and emits a recent sentence pair.
 *
 * Android's NMEA callback supplies one sentence at a time, so the pair is assembled across
 * adjacent callbacks. Both sentences must remain recent and close enough to belong to one fix.
 */
internal class NmeaFixCache {
    private var latestGga: ParsedNmeaSentence? = null
    private var latestRmc: ParsedNmeaSentence? = null
    private var latestRelevantInputElapsedRealtimeMillis: Long? = null

    fun add(
        value: String,
        receivedElapsedRealtimeMillis: Long,
    ): Boolean {
        val sentence = value.trim()
        val type = nmeaSentenceType(sentence) ?: return false
        latestRelevantInputElapsedRealtimeMillis = receivedElapsedRealtimeMillis
        val parsed = if (hasValidNmeaChecksum(sentence)) {
            parseNmeaSentence(sentence, type, receivedElapsedRealtimeMillis)
        } else {
            null
        }
        when (type) {
            NmeaSentenceType.GGA -> latestGga = parsed
            NmeaSentenceType.RMC -> latestRmc = parsed
        }
        return parsed != null
    }

    fun latestFix(
        nowElapsedRealtimeMillis: Long,
        maximumAgeMillis: Long,
    ): RawNmeaFix? {
        val gga = latestGga
            ?.takeIf { isRecent(it, nowElapsedRealtimeMillis, maximumAgeMillis) }
            ?: return null
        val rmc = latestRmc
            ?.takeIf { isRecent(it, nowElapsedRealtimeMillis, maximumAgeMillis) }
            ?: return null
        if (abs(gga.receivedElapsedRealtimeMillis - rmc.receivedElapsedRealtimeMillis) >
            MAX_PAIR_SKEW_MILLIS
        ) {
            return null
        }
        if (gga.utcSecond != rmc.utcSecond) return null
        if (abs(gga.latitudeDegrees - rmc.latitudeDegrees) > MAX_COORDINATE_DELTA_DEGREES ||
            abs(gga.longitudeDegrees - rmc.longitudeDegrees) > MAX_COORDINATE_DELTA_DEGREES
        ) {
            return null
        }

        val newestCoordinates = if (
            rmc.receivedElapsedRealtimeMillis >= gga.receivedElapsedRealtimeMillis
        ) {
            rmc
        } else {
            gga
        }
        return RawNmeaFix(
            nmea = "${gga.sentence}\r\n${rmc.sentence}\r\n",
            latitudeDegrees = newestCoordinates.latitudeDegrees,
            longitudeDegrees = newestCoordinates.longitudeDegrees,
            altitudeMeters = gga.altitudeMeters,
            bearingDegrees = rmc.bearingDegrees,
            speedMetersPerSecond = rmc.speedMetersPerSecond,
            receivedElapsedRealtimeMillis = maxOf(
                gga.receivedElapsedRealtimeMillis,
                rmc.receivedElapsedRealtimeMillis,
            ),
        )
    }

    fun hasRecentInput(
        nowElapsedRealtimeMillis: Long,
        maximumAgeMillis: Long,
    ): Boolean {
        val receivedElapsedRealtimeMillis =
            latestRelevantInputElapsedRealtimeMillis ?: return false
        return nowElapsedRealtimeMillis - receivedElapsedRealtimeMillis in 0..maximumAgeMillis
    }

    fun clear() {
        latestGga = null
        latestRmc = null
        latestRelevantInputElapsedRealtimeMillis = null
    }

    private fun isRecent(
        sentence: ParsedNmeaSentence,
        nowElapsedRealtimeMillis: Long,
        maximumAgeMillis: Long,
    ): Boolean =
        nowElapsedRealtimeMillis - sentence.receivedElapsedRealtimeMillis in 0..maximumAgeMillis

    private companion object {
        const val MAX_PAIR_SKEW_MILLIS = 2_000L
        const val MAX_COORDINATE_DELTA_DEGREES = 0.01
    }
}

private data class ParsedNmeaSentence(
    val type: NmeaSentenceType,
    val sentence: String,
    val utcSecond: String,
    val latitudeDegrees: Double,
    val longitudeDegrees: Double,
    val altitudeMeters: Double?,
    val bearingDegrees: Double?,
    val speedMetersPerSecond: Double?,
    val receivedElapsedRealtimeMillis: Long,
)

private enum class NmeaSentenceType {
    GGA,
    RMC,
}

private fun parseNmeaSentence(
    sentence: String,
    type: NmeaSentenceType,
    receivedElapsedRealtimeMillis: Long,
): ParsedNmeaSentence? {
    val body = sentence.substring(1, sentence.length - CHECKSUM_SUFFIX_LENGTH)
    val fields = body.split(',')
    return when (type) {
        NmeaSentenceType.GGA -> parseGga(fields, sentence, receivedElapsedRealtimeMillis)
        NmeaSentenceType.RMC -> parseRmc(fields, sentence, receivedElapsedRealtimeMillis)
    }
}

private fun nmeaSentenceType(sentence: String): NmeaSentenceType? {
    val messageType = sentence.substring(1, sentence.indexOf(',').takeIf { it > 1 } ?: return null)
    return when {
        messageType.endsWith("GGA") -> NmeaSentenceType.GGA
        messageType.endsWith("RMC") -> NmeaSentenceType.RMC
        else -> null
    }
}

private fun parseGga(
    fields: List<String>,
    sentence: String,
    receivedElapsedRealtimeMillis: Long,
): ParsedNmeaSentence? {
    if (fields.size < 10 || (fields[6].toIntOrNull() ?: 0) <= 0) return null
    val utcSecond = parseUtcSecond(fields[1]) ?: return null
    val coordinates = parseCoordinates(
        latitude = fields[2],
        latitudeHemisphere = fields[3],
        longitude = fields[4],
        longitudeHemisphere = fields[5],
    ) ?: return null
    return ParsedNmeaSentence(
        type = NmeaSentenceType.GGA,
        sentence = sentence,
        utcSecond = utcSecond,
        latitudeDegrees = coordinates.first,
        longitudeDegrees = coordinates.second,
        altitudeMeters = fields[9].toFiniteDoubleOrNull(),
        bearingDegrees = null,
        speedMetersPerSecond = null,
        receivedElapsedRealtimeMillis = receivedElapsedRealtimeMillis,
    )
}

private fun parseRmc(
    fields: List<String>,
    sentence: String,
    receivedElapsedRealtimeMillis: Long,
): ParsedNmeaSentence? {
    if (fields.size < 9 || fields[2] != "A") return null
    val utcSecond = parseUtcSecond(fields[1]) ?: return null
    val coordinates = parseCoordinates(
        latitude = fields[3],
        latitudeHemisphere = fields[4],
        longitude = fields[5],
        longitudeHemisphere = fields[6],
    ) ?: return null
    return ParsedNmeaSentence(
        type = NmeaSentenceType.RMC,
        sentence = sentence,
        utcSecond = utcSecond,
        latitudeDegrees = coordinates.first,
        longitudeDegrees = coordinates.second,
        altitudeMeters = null,
        bearingDegrees = fields[8].toFiniteDoubleOrNull(),
        speedMetersPerSecond = fields[7].toFiniteDoubleOrNull()
            ?.takeIf { it >= 0.0 }
            ?.div(KNOTS_PER_METER_PER_SECOND),
        receivedElapsedRealtimeMillis = receivedElapsedRealtimeMillis,
    )
}

private fun parseCoordinates(
    latitude: String,
    latitudeHemisphere: String,
    longitude: String,
    longitudeHemisphere: String,
): Pair<Double, Double>? {
    val latitudeDegrees = parseNmeaCoordinate(latitude, latitudeHemisphere, degreeDigits = 2)
        ?: return null
    val longitudeDegrees = parseNmeaCoordinate(longitude, longitudeHemisphere, degreeDigits = 3)
        ?: return null
    return (latitudeDegrees to longitudeDegrees).takeIf {
        areUsableLocationCoordinates(it.first, it.second)
    }
}

private fun parseUtcSecond(value: String): String? {
    val wholeSeconds = value.substringBefore('.')
    if (wholeSeconds.length != 6 || wholeSeconds.any { !it.isDigit() }) return null
    val hours = wholeSeconds.substring(0, 2).toInt()
    val minutes = wholeSeconds.substring(2, 4).toInt()
    val seconds = wholeSeconds.substring(4, 6).toInt()
    return wholeSeconds.takeIf {
        hours in 0..23 && minutes in 0..59 && seconds in 0..60
    }
}

private fun parseNmeaCoordinate(
    value: String,
    hemisphere: String,
    degreeDigits: Int,
): Double? {
    if (value.length <= degreeDigits) return null
    val degrees = value.substring(0, degreeDigits).toIntOrNull() ?: return null
    val minutes = value.substring(degreeDigits).toDoubleOrNull()
        ?.takeIf { it.isFinite() && it >= 0.0 && it < 60.0 }
        ?: return null
    val sign = when (hemisphere) {
        "N", "E" -> 1.0
        "S", "W" -> -1.0
        else -> return null
    }
    return sign * (degrees + minutes / MINUTES_PER_DEGREE)
}

private fun hasValidNmeaChecksum(sentence: String): Boolean {
    if (!sentence.startsWith('$') || sentence.length <= CHECKSUM_SUFFIX_LENGTH) return false
    val starIndex = sentence.length - CHECKSUM_SUFFIX_LENGTH
    if (sentence[starIndex] != '*') return false
    val expected = sentence.substring(starIndex + 1).toIntOrNull(16) ?: return false
    var actual = 0
    for (index in 1 until starIndex) actual = actual xor sentence[index].code
    return actual == expected
}

private fun String.toFiniteDoubleOrNull(): Double? =
    toDoubleOrNull()?.takeIf { it.isFinite() }

private const val CHECKSUM_SUFFIX_LENGTH = 3
private const val KNOTS_PER_METER_PER_SECOND = 1.94384449
private const val MINUTES_PER_DEGREE = 60.0
