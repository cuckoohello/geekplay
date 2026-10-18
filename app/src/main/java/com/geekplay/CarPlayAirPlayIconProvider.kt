package com.geekplay

import android.content.Context
import com.geekplay.airplay.AirPlayIcon
import com.geekplay.protocol.carplay.CarPlayAssetPersistence
import com.geekplay.protocol.carplay.CarPlayArtwork

/**
 * Supplies the one validated AirPlay icon used by a CarPlay launch plan.
 *
 * Persistence repair and packaged-default fallback belong together here. Image decoding and the
 * AirPlay size limit remain in the CarPlay protocol vertical; this host sidecar only supplies
 * bytes and owns the persisted custom choice.
 */
internal class CarPlayAirPlayIconProvider(
    context: Context,
    private val packagedBytes: () -> ByteArray,
    private val onOptimizationFailure: (Throwable) -> Unit = {},
) {
    private val appContext = context.applicationContext

    fun load(): AirPlayIcon {
        val customBytes = runCatching {
            CarPlayAssetPersistence.loadCustomIconFile(appContext)?.readBytes()
        }.getOrNull()
        if (customBytes != null) {
            CarPlayArtwork.decode(customBytes)?.let { icon ->
                if (!icon.data.contentEquals(customBytes)) {
                    runCatching {
                        CarPlayAssetPersistence.saveCustomIcon(appContext, icon.data)
                    }.onFailure(onOptimizationFailure)
                }
                return icon
            }
            CarPlayAssetPersistence.clearCustomIcon(appContext)
        }
        return CarPlayArtwork.decode(packagedBytes())
            ?: throw IllegalStateException("Packaged AirPlay icon is invalid")
    }
}
