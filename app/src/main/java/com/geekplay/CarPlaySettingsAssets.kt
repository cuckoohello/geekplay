package com.geekplay

import android.content.Context
import android.util.Log
import com.geekplay.protocol.carplay.CarPlayAssetPersistence
import com.geekplay.ui.host.HostSafeAreaEditorPolicy
import com.geekplay.ui.host.HostSafeAreaEditorUiState
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize

private data class CarPlaySettingsBaseline(
    val safeAreaSize: DisplaySize?,
    val safeArea: DisplayArea?,
    val customIconBytes: ByteArray?,
)

/**
 * One transactional owner for CarPlay settings sidecar assets.
 *
 * This is intentionally not a generic asset abstraction: safe-area and artwork semantics belong
 * only to CarPlay, while the visual UI still owns editor navigation and rendering.
 */
internal class CarPlaySettingsAssets(
    private val context: Context,
) {
    private var safeAreaSize: DisplaySize? = null
    private var safeArea: DisplayArea? = null
    private var customIconBytes: ByteArray? = null
    private var editorSize: DisplaySize? = null
    private var baseline: CarPlaySettingsBaseline? = null

    val editorActive: Boolean
        get() = editorSize != null

    val isEditing: Boolean
        get() = baseline != null

    fun begin(
        displaySize: DisplaySize?,
    ) {
        check(baseline == null) {
            "CarPlay settings assets transaction is already open"
        }
        val current = CarPlaySettingsBaseline(
            safeAreaSize = displaySize,
            safeArea = displaySize?.let { CarPlayAssetPersistence.loadSafeArea(context, it) },
            customIconBytes = persistedArtwork(),
        )
        baseline = current.copy(
            customIconBytes = current.customIconBytes?.copyOf(),
        )
        safeAreaSize = current.safeAreaSize
        safeArea = current.safeArea
        customIconBytes = current.customIconBytes?.copyOf()
    }

    fun changeSafeArea(size: DisplaySize, area: DisplayArea?) {
        requireEditing()
        safeAreaSize = size
        safeArea = area
    }

    fun openEditor(size: DisplaySize) {
        requireEditing()
        editorSize = size
    }

    fun closeEditor(): Boolean {
        if (editorSize == null) return false
        editorSize = null
        return true
    }

    fun editorState(
        useDraft: Boolean,
        onChange: (DisplayArea) -> Unit,
        onSave: (DisplayArea) -> Unit,
        onCancel: () -> Unit,
        onClose: () -> Unit,
    ): HostSafeAreaEditorUiState? =
        editorSize?.let { size ->
            HostSafeAreaEditorUiState(
                sourceSize = size,
                area =
                    selectedSafeArea(size, useDraft)
                        ?: HostSafeAreaEditorPolicy.defaultArea(size),
                onChange = onChange,
                onSave = onSave,
                onCancel = onCancel,
                onClose = onClose,
            )
        }

    fun changeEditorArea(area: DisplayArea): DisplaySize? {
        val size = editorSize ?: return null
        changeSafeArea(size, area)
        return size
    }

    fun saveEditorArea(area: DisplayArea): DisplaySize? {
        val size = editorSize ?: return null
        changeSafeArea(size, area)
        return size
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

    fun selectedSafeArea(
        size: DisplaySize,
        useDraft: Boolean,
    ): DisplayArea? {
        if (useDraft) {
            requireEditing()
            if (safeAreaSize == size) return safeArea
        }
        return CarPlayAssetPersistence.loadSafeArea(context, size)
    }

    fun hasChanges(): Boolean {
        val baseline = requireNotNull(baseline) {
            "CarPlay settings assets transaction is not open"
        }
        val safeAreaChanged =
            safeAreaSize != baseline.safeAreaSize ||
                safeArea != baseline.safeArea
        val iconChanged = when {
            baseline.customIconBytes == null -> customIconBytes != null
            customIconBytes == null -> true
            else -> !baseline.customIconBytes.contentEquals(customIconBytes)
        }
        return safeAreaChanged || iconChanged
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
        safeAreaSize?.let { size ->
            safeArea?.let { area ->
                CarPlayAssetPersistence.saveSafeArea(
                    context,
                    size,
                    area,
                    commit = true,
                )
            } ?: CarPlayAssetPersistence.clearSafeArea(
                context,
                size,
                commit = true,
            )
        }
        customIconBytes?.let { bytes ->
            CarPlayAssetPersistence.saveCustomIcon(context, bytes)
        } ?: CarPlayAssetPersistence.clearCustomIcon(context)
    }

    fun discard() {
        requireEditing()
        closeTransaction()
    }

    private fun closeTransaction() {
        safeAreaSize = null
        safeArea = null
        customIconBytes = null
        editorSize = null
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
