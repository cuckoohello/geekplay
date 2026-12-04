package com.geekplay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlin.math.roundToInt

/** The encoded image reference is the cache key, not another copy of the phone's artwork. */
internal class ProjectionWidgetArtwork(val encoded: ByteArray, val bitmap: Bitmap)

internal fun decodeProjectionWidgetArtwork(encoded: ByteArray): ProjectionWidgetArtwork? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(encoded, 0, encoded.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_WIDGET_ARTWORK_SIZE * 2) {
        sample *= 2
    }
    val decoded = BitmapFactory.decodeByteArray(encoded, 0, encoded.size, BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }) ?: return null
    val scale = minOf(1f, MAX_WIDGET_ARTWORK_SIZE.toFloat() / maxOf(decoded.width, decoded.height))
    val bitmap = if (scale < 1f) Bitmap.createScaledBitmap(decoded,
        (decoded.width * scale).roundToInt().coerceAtLeast(1),
        (decoded.height * scale).roundToInt().coerceAtLeast(1), true) else decoded
    if (bitmap !== decoded) decoded.recycle()
    return ProjectionWidgetArtwork(encoded, bitmap)
}

private const val MAX_WIDGET_ARTWORK_SIZE = 192
