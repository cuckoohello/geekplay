package com.geekplay.transport

import com.geekplay.iap2.body.Iap2BodyReader
import com.geekplay.iap2.wire.Iap2Frame

/**
 * Per-control-link LocationInformation authorization.
 *
 * The phone chooses both sentence classes and their minimum intervals. A malformed request revokes
 * the prior authorization instead of silently continuing to transmit broader location data.
 */
class Iap2LocationSubscription(
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    var components: Set<Int> = emptySet()
        private set
    private var intervals = emptyMap<Int, Long>()
    private val lastSentMillis = mutableMapOf<Int, Long>()

    fun request(
        frame: Iap2Frame,
        supported: Set<Int> = POSITION_COMPONENTS,
    ): Boolean {
        stop()
        return try {
            val fields = Iap2BodyReader.of(frame).list()
            require(fields.none { it.id in 1..7 && it.payload.isNotEmpty() })
            require(fields.none { it.id in 0x8000..0x8007 && it.payload.size != 4 })
            components = fields
                .filter { it.id in 1..7 }
                .map { it.id }
                .toSet()
                .intersect(supported)
            intervals = fields
                .filter { it.id in 0x8001..0x8007 }
                .groupBy { it.id - 0x8000 }
                .mapValues { (_, values) ->
                    values.maxOf { field ->
                        field.payload.fold(0L) { value, byte ->
                            (value shl 8) or (byte.toLong() and 0xff)
                        }
                    }
                }
            components.isNotEmpty()
        } catch (_: Exception) {
            stop()
            false
        }
    }

    fun filter(nmea: String): String? {
        val now = nowMillis()
        val selected = nmea.split("\r\n").filter { sentence ->
            val component = when {
                sentence.startsWith("\$GPGGA,") -> 1
                sentence.startsWith("\$GPRMC,") -> 2
                sentence.startsWith("\$PASCD,") -> 4
                else -> return@filter false
            }
            if (component !in components) return@filter false
            val previous = lastSentMillis[component]
            if (previous != null &&
                now - previous < maxOf(DEFAULT_MINIMUM_INTERVAL_MILLIS, intervals[component] ?: 0)
            ) {
                return@filter false
            }
            lastSentMillis[component] = now
            true
        }
        return selected.takeIf(List<String>::isNotEmpty)
            ?.joinToString(separator = "\r\n", postfix = "\r\n")
    }

    fun stop() {
        components = emptySet()
        intervals = emptyMap()
        lastSentMillis.clear()
    }

    companion object {
        val POSITION_COMPONENTS = setOf(1, 2)
        private const val DEFAULT_MINIMUM_INTERVAL_MILLIS = 1_000L
    }
}
