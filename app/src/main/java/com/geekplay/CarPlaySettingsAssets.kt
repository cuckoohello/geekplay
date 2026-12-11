package com.geekplay

import android.content.Context
import android.util.Log
import com.geekplay.protocol.carplay.CarPlayAssetPersistence

private data class CarPlaySettingsBaseline(
    val customIconBytes: ByteArray?,
)

/** One transactional owner for the CarPlay artwork sidecar. */
internal class CarPlaySettingsAssets(
    private val context: Context,
) {
    private var customIconBytes: ByteArray? = null
    private var baseline: CarPlaySettingsBaseline? = null

    val isEditing: Boolean
        get() = baseline != null

    fun begin() {
        check(baseline == null) {
            "CarPlay settings assets transaction is already open"
        }
        val current = CarPlaySettingsBaseline(customIconBytes = persistedArtwork())
        baseline = current.copy(
            customIconBytes = current.customIconBytes?.copyOf(),
        )
        customIconBytes = current.customIconBytes?.copyOf()
    }

    fun changeArtwork(bytes: ByteArray?) {
        requireEditing()
        customIconBytes = bytes?.copyOf()
    }

    fun artwork(useDraft: Boolean): ByteArray? {
        val value =
            if (useDraft) {
                requireEditing()
                customIconBytes
            } else {
                persistedArtwork()
            }
        return value?.copyOf()
    }

    fun hasChanges(): Boolean {
        val baseline = requireNotNull(baseline) {
            "CarPlay settings assets transaction is not open"
        }
        return when {
            baseline.customIconBytes == null -> customIconBytes != null
            customIconBytes == null -> true
            else -> !baseline.customIconBytes.contentEquals(customIconBytes)
        }
    }

    fun commit() {
        persist()
        closeTransaction()
    }

    fun persistDraft() {
        requireEditing()
        persist()
    }

    private fun persist() {
        customIconBytes?.let { bytes ->
            CarPlayAssetPersistence.saveCustomIcon(context, bytes)
        } ?: CarPlayAssetPersistence.clearCustomIcon(context)
    }

    fun discard() {
        requireEditing()
        closeTransaction()
    }

    private fun closeTransaction() {
        customIconBytes = null
        baseline = null
    }

    private fun requireEditing() {
        check(baseline != null) {
            "CarPlay settings assets transaction is not open"
        }
    }

    private fun persistedArtwork(): ByteArray? = try {
        CarPlayAssetPersistence.loadCustomIconFile(context)?.readBytes()
    } catch (error: Exception) {
        Log.w(TAG, "Could not read the current AirPlay icon", error)
        null
    }

    private companion object {
        const val TAG = "CarPlaySettingsAssets"
    }
}
