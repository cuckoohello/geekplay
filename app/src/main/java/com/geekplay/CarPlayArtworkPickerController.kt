package com.geekplay

import android.app.Activity
import android.content.Intent
import androidx.activity.result.contract.ActivityResultContracts
import com.geekplay.protocol.carplay.ui.CarPlayImageCropActivity
import java.io.Closeable
import java.io.File

/**
 * Owns CarPlay's external image-selection and square-crop result flow.
 *
 * The crop Activity owns bitmap interaction; this controller owns launcher lifetime and consumes
 * only a temporary draft produced inside this application's cache directory.
 */
internal class CarPlayArtworkPickerController(
    private val activity: ProjectionHostActivity,
    private val onArtworkSelected: (ByteArray) -> Unit,
    private val onFailure: (Throwable) -> Unit,
) : Closeable {
    private val cropLauncher = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val path = result.data?.getStringExtra(
            CarPlayImageCropActivity.EXTRA_DRAFT_ICON_PATH,
        )
        runCatching {
            consumeCarPlayArtworkDraft(activity.cacheDir, path)
        }.onSuccess { bytes ->
            if (bytes != null) onArtworkSelected(bytes)
        }.onFailure(onFailure)
    }
    private val pickerLauncher = activity.registerForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        cropLauncher.launch(
            Intent(activity, CarPlayImageCropActivity::class.java)
                .setData(uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }

    fun chooseArtwork() {
        pickerLauncher.launch(IMAGE_MIME_TYPE)
    }

    override fun close() {
        pickerLauncher.unregister()
        cropLauncher.unregister()
    }

    private companion object {
        const val IMAGE_MIME_TYPE = "image/*"
    }
}

internal fun consumeCarPlayArtworkDraft(
    cacheDirectory: File,
    path: String?,
): ByteArray? {
    if (path == null) return null
    val cacheRoot = cacheDirectory.canonicalFile
    val draft = File(path).canonicalFile
    require(draft.parentFile == cacheRoot) {
        "CarPlay artwork draft must belong to the application cache directory"
    }
    return try {
        require(draft.isFile) { "CarPlay artwork draft is missing" }
        draft.readBytes().also {
            require(it.isNotEmpty()) { "CarPlay artwork draft is empty" }
        }
    } finally {
        draft.delete()
    }
}
