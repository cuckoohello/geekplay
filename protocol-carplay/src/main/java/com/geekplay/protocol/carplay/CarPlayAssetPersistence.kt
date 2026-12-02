package com.geekplay.protocol.carplay

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** CarPlay-owned detected display cache and user artwork. */
object CarPlayAssetPersistence {
    private const val PREFERENCES_NAME = "geekplay_v1_carplay_assets"
    private const val KEY_MAX_DETECTED_WIDTH = "display_max_detected_width"
    private const val KEY_MAX_DETECTED_HEIGHT = "display_max_detected_height"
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
            .putInt(KEY_MAX_DETECTED_WIDTH, widthPixels.coerceAtLeast(0))
            .putInt(KEY_MAX_DETECTED_HEIGHT, heightPixels.coerceAtLeast(0))
            .apply()
    }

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
