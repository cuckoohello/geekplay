package com.geekplay.protocol.carplay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.geekplay.airplay.AirPlayIcon
import java.io.ByteArrayOutputStream

/** Validates and bounds CarPlay artwork before it enters the AirPlay plan. */
object CarPlayArtwork {
    const val MAX_ICON_PIXELS = 180

    fun decode(
        encoded: ByteArray,
        maximumPixels: Int = MAX_ICON_PIXELS,
    ): AirPlayIcon? {
        require(maximumPixels > 0)
        if (!encoded.hasSupportedImageSignature()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(encoded, 0, encoded.size, bounds)
        if (
            bounds.outWidth <= 0 ||
            bounds.outHeight <= 0 ||
            bounds.outWidth != bounds.outHeight
        ) {
            return null
        }
        if (bounds.outWidth <= maximumPixels) {
            return AirPlayIcon(bounds.outWidth, bounds.outHeight, encoded)
        }

        var sampleSize = 1
        while (bounds.outWidth / (sampleSize * 2) >= maximumPixels) {
            sampleSize *= 2
        }
        val source = BitmapFactory.decodeByteArray(
            encoded,
            0,
            encoded.size,
            BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        ) ?: return null
        val scaled = Bitmap.createScaledBitmap(
            source,
            maximumPixels,
            maximumPixels,
            true,
        )
        return try {
            val normalized = ByteArrayOutputStream().use { output ->
                if (!scaled.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                    return null
                }
                output.toByteArray()
            }
            AirPlayIcon(maximumPixels, maximumPixels, normalized)
        } finally {
            if (scaled !== source) scaled.recycle()
            source.recycle()
        }
    }
}

private fun ByteArray.hasSupportedImageSignature(): Boolean =
    startsWith(PNG_SIGNATURE) ||
        startsWith(JPEG_SIGNATURE) ||
        startsWith(WEBP_RIFF_SIGNATURE) && matchesAt(WEBP_MARKER, WEBP_MARKER_OFFSET)

private fun ByteArray.startsWith(signature: ByteArray): Boolean = matchesAt(signature, 0)

private fun ByteArray.matchesAt(signature: ByteArray, offset: Int): Boolean =
    size >= offset + signature.size &&
        signature.indices.all { index -> this[offset + index] == signature[index] }

private val PNG_SIGNATURE = byteArrayOf(
    0x89.toByte(),
    0x50,
    0x4E,
    0x47,
    0x0D,
    0x0A,
    0x1A,
    0x0A,
)
private val JPEG_SIGNATURE = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
private val WEBP_RIFF_SIGNATURE = "RIFF".encodeToByteArray()
private val WEBP_MARKER = "WEBP".encodeToByteArray()
private const val WEBP_MARKER_OFFSET = 8
