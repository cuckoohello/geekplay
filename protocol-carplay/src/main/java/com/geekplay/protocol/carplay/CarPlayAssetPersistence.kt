package com.geekplay.protocol.carplay

import android.content.Context
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** CarPlay-owned persistence for display calibration and user artwork. */
object CarPlayAssetPersistence {
    private const val PREFERENCES_NAME = "geekplay_v1_carplay_assets"
    private const val KEY_SCHEMA_VERSION = "carplay_assets_schema_version"
    private const val CURRENT_SCHEMA_VERSION = 1
    private const val KEY_MAX_DETECTED_WIDTH = "display_max_detected_width"
    private const val KEY_MAX_DETECTED_HEIGHT = "display_max_detected_height"
    private const val SAFE_AREA_KEY_PREFIX = "safe_area_"
    private const val CUSTOM_ICON_FILE = "geekplay-v1-carplay-icon.png"

    fun loadMaximumDetectedDisplay(context: Context): Pair<Int, Int> {
        val preferences = currentPreferences(context)
        return preferences.getInt(KEY_MAX_DETECTED_WIDTH, 0) to
            preferences.getInt(KEY_MAX_DETECTED_HEIGHT, 0)
    }

    fun saveMaximumDetectedDisplay(
        context: Context,
        widthPixels: Int,
        heightPixels: Int,
    ) {
        currentPreferences(context).edit()
            .putInt(KEY_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION)
            .putInt(KEY_MAX_DETECTED_WIDTH, widthPixels.coerceAtLeast(0))
            .putInt(KEY_MAX_DETECTED_HEIGHT, heightPixels.coerceAtLeast(0))
            .apply()
    }

    /** Legacy user calibration is read without migrating or clearing its original file. */
    fun legacySafeAreas(context: Context): Map<DisplaySize, DisplayArea> =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .all.mapNotNull { (key, value) ->
                if (!key.startsWith(SAFE_AREA_KEY_PREFIX)) return@mapNotNull null
                val (width, height) = key.removePrefix(SAFE_AREA_KEY_PREFIX).split('x')
                    .takeIf { it.size == 2 } ?: return@mapNotNull null
                val size = runCatching { DisplaySize(width.toInt(), height.toInt()) }.getOrNull()
                    ?: return@mapNotNull null
                val area = SafeAreaPreferenceCodec.decode(value as? String) ?: return@mapNotNull null
                if (area.right > size.widthPixels || area.bottom > size.heightPixels) return@mapNotNull null
                size to area
            }.toMap()

    fun loadCustomIconFile(context: Context): File? =
        File(context.filesDir, CUSTOM_ICON_FILE).takeIf { it.isFile }

    fun saveCustomIcon(context: Context, encodedImage: ByteArray) {
        require(encodedImage.isNotEmpty()) { "CarPlay icon data must not be empty" }
        val destination = File(context.filesDir, CUSTOM_ICON_FILE)
        val temporary = File(context.filesDir, "$CUSTOM_ICON_FILE.tmp")
        FileOutputStream(temporary).use { output ->
            output.write(encodedImage)
            output.fd.sync()
        }
        if (!temporary.renameTo(destination)) {
            temporary.delete()
            throw IOException("Could not replace the custom CarPlay icon")
        }
    }

    fun clearCustomIcon(context: Context) {
        File(context.filesDir, CUSTOM_ICON_FILE).delete()
    }

    private fun currentPreferences(context: Context): android.content.SharedPreferences {
        val preferences = context.applicationContext.getSharedPreferences(
            PREFERENCES_NAME,
            Context.MODE_PRIVATE,
        )
        return preferences
    }


}

object SafeAreaPreferenceCodec {
    fun encode(area: DisplayArea): String =
        listOf(area.left, area.top, area.right, area.bottom).joinToString(",")

    fun decode(value: String?): DisplayArea? {
        val parts = value?.split(',') ?: return null
        if (parts.size != 4) return null
        return try {
            DisplayArea(
                left = parts[0].toInt(),
                top = parts[1].toInt(),
                right = parts[2].toInt(),
                bottom = parts[3].toInt(),
            )
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
