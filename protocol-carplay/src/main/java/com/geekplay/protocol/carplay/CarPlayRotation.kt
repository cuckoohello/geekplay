package com.geekplay.protocol.carplay

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import com.geekplay.airplay.AirPlayDisplayConfig
import com.geekplay.airplay.CarPlayDisplayScale
import com.geekplay.vehicle.DisplaySize
import java.util.concurrent.ConcurrentHashMap

data class CarPlayRotationLayout(
    val canvasSide: Int,
    val landscapeArea: DisplaySize,
    val portraitArea: DisplaySize,
    val initialViewArea: Int,
) {
    init {
        require(canvasSide > 0)
        require(landscapeArea.widthPixels <= canvasSide)
        require(landscapeArea.heightPixels <= canvasSide)
        require(portraitArea.widthPixels <= canvasSide)
        require(portraitArea.heightPixels <= canvasSide)
        require(initialViewArea in LANDSCAPE_INDEX..PORTRAIT_INDEX)
    }

    fun viewAreaIndex(window: DisplaySize): Int =
        if (window.widthPixels >= window.heightPixels) LANDSCAPE_INDEX else PORTRAIT_INDEX

    fun area(index: Int): DisplaySize =
        if (index == PORTRAIT_INDEX) portraitArea else landscapeArea

    fun supportsWindow(window: DisplaySize): Boolean {
        val target = area(viewAreaIndex(window))
        val left = window.widthPixels.toLong() * target.heightPixels
        val right = window.heightPixels.toLong() * target.widthPixels
        // Allow even-NAL-size rounding, not a different window aspect ratio.
        return kotlin.math.abs(left - right) * 100L <= maxOf(left, right)
    }

    companion object {
        const val LANDSCAPE_INDEX = 0
        const val PORTRAIT_INDEX = 1
    }
}

object CarPlayRotationPlanner {
    fun plan(
        window: DisplaySize,
        fullDisplay: DisplaySize,
        displayScaleTenths: Int,
    ): CarPlayRotationLayout {
        val (landscape, portrait) = turnedWindows(window, fullDisplay)
        val nativeCanvasSide = maxOf(landscape.widthPixels, portrait.heightPixels)
        val canvasSide = CarPlayDisplayScale.apply(
            AirPlayDisplayConfig(nativeCanvasSide, nativeCanvasSide),
            displayScaleTenths,
        ).widthPixels
        val landscapeArea = DisplaySize(
            canvasSide,
            even(canvasSide.toLong() * landscape.heightPixels / landscape.widthPixels),
        )
        val portraitArea = DisplaySize(
            even(canvasSide.toLong() * portrait.widthPixels / portrait.heightPixels),
            canvasSide,
        )
        return CarPlayRotationLayout(
            canvasSide = canvasSide,
            landscapeArea = landscapeArea,
            portraitArea = portraitArea,
            initialViewArea =
                if (window.widthPixels >= window.heightPixels) {
                    CarPlayRotationLayout.LANDSCAPE_INDEX
                } else {
                    CarPlayRotationLayout.PORTRAIT_INDEX
                },
        )
    }

    internal fun turnedWindows(
        window: DisplaySize,
        fullDisplay: DisplaySize,
    ): Pair<DisplaySize, DisplaySize> {
        val known =
            fullDisplay.widthPixels >= window.widthPixels &&
                fullDisplay.heightPixels >= window.heightPixels
        val barsWidth = if (known) fullDisplay.widthPixels - window.widthPixels else 0
        val barsHeight = if (known) fullDisplay.heightPixels - window.heightPixels else 0
        val turned = if (known) {
            DisplaySize(
                widthPixels = fullDisplay.heightPixels - barsWidth,
                heightPixels = fullDisplay.widthPixels - barsHeight,
            )
        } else {
            DisplaySize(window.heightPixels, window.widthPixels)
        }
        return if (window.widthPixels >= window.heightPixels) {
            window to turned
        } else {
            turned to window
        }
    }

    private fun even(value: Long): Int = value.toInt().coerceAtLeast(2) and 1.inv()
}

object AndroidCarPlayRotationCapability {
    private const val TAG = "geekplay-rotation"
    private val cache = ConcurrentHashMap<Probe, Boolean>()

    fun supportsSquare(
        context: Context,
        side: Int,
        hevc: Boolean,
        preferSoftwareHevcDecoder: Boolean,
    ): Boolean {
        if (side < 2 || side and 1 != 0) return false
        val probe = Probe(side, hevc, preferSoftwareHevcDecoder)
        cache[probe]?.let { return it }
        val preferences = context.applicationContext.getSharedPreferences(
            PREFERENCES_NAME,
            Context.MODE_PRIVATE,
        )
        val key = cacheKey(probe)
        if (preferences.contains(key)) {
            return preferences.getBoolean(key, false).also { cache[probe] = it }
        }
        val supported = probe(probe)
        cache[probe] = supported
        preferences.edit().putBoolean(key, supported).apply()
        return supported
    }

    fun markUnsupported(
        context: Context,
        side: Int,
        hevc: Boolean,
        preferSoftwareHevcDecoder: Boolean,
    ) {
        val probe = Probe(side, hevc, preferSoftwareHevcDecoder)
        cache[probe] = false
        context.applicationContext.getSharedPreferences(
            PREFERENCES_NAME,
            Context.MODE_PRIVATE,
        ).edit().putBoolean(cacheKey(probe), false).apply()
    }

    private fun probe(probe: Probe): Boolean {
        val mime =
            if (probe.hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val decoders = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
                !info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
            }
        }.getOrDefault(emptyList())
        val software =
            if (probe.hevc && probe.preferSoftwareHevcDecoder && Build.VERSION.SDK_INT >= 29) {
                decoders.firstOrNull { it.isSoftwareOnly }
            } else {
                null
            }
        val decoder = software ?: decoders.firstOrNull(::isHardwareDecoder) ?: return false
        val video = runCatching {
            decoder.getCapabilitiesForType(mime).videoCapabilities
        }.getOrNull() ?: return false
        val declaredSupported =
            runCatching { video.isSizeSupported(probe.side, probe.side) }.getOrDefault(false)
        val declaredMaximum = runCatching {
            video.supportedWidths.upper to video.supportedHeights.upper
        }.getOrNull()
        val fitsPixelBudget = declaredMaximum?.let {
            fitsSquarePixelBudget(probe.side, it.first, it.second)
        } ?: false

        var codec: MediaCodec? = null
        var started = false
        val configured = try {
            codec = MediaCodec.createByCodecName(decoder.name)
            codec.configure(
                MediaFormat.createVideoFormat(mime, probe.side, probe.side),
                null,
                null,
                0,
            )
            codec.start()
            started = true
            true
        } catch (error: Exception) {
            Log.i(
                TAG,
                "decoder ${decoder.name} declined ${probe.side}x${probe.side}: ${error.message}",
            )
            false
        } finally {
            if (started) runCatching { codec?.stop() }
            runCatching { codec?.release() }
        }
        Log.i(
            TAG,
            "square=${probe.side} supported=$configured decoder=${decoder.name} mime=$mime " +
                "declared=$declaredSupported maximum=$declaredMaximum pixelBudget=$fitsPixelBudget",
        )
        return configured
    }

    private fun isHardwareDecoder(decoder: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= 29) {
            decoder.isHardwareAccelerated
        } else {
            !decoder.name.startsWith("OMX.google.") &&
                !decoder.name.startsWith("c2.android.")
        }

    private data class Probe(
        val side: Int,
        val hevc: Boolean,
        val preferSoftwareHevcDecoder: Boolean,
    )

    private fun cacheKey(probe: Probe): String =
        "$CACHE_VERSION:${Build.FINGERPRINT.hashCode()}:" +
            "${probe.side}:${probe.hevc}:${probe.preferSoftwareHevcDecoder}"

    private const val PREFERENCES_NAME = "geekplay_v1_carplay_rotation_capability"
    private const val CACHE_VERSION = 1
}

internal fun fitsSquarePixelBudget(side: Int, maximumWidth: Int, maximumHeight: Int): Boolean =
    side > 0 &&
        side <= maxOf(maximumWidth, maximumHeight) &&
        side.toLong() * side <= maximumWidth.toLong() * maximumHeight
