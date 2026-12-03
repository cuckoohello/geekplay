package com.geekplay.media

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.Surface
import java.util.concurrent.ConcurrentHashMap

/** An explicit configure/start test, not a claim about codec declarations or sustained playback. */
object HardwareHevcProbe {
    private val results = ConcurrentHashMap<Pair<Int, Int>, Boolean>()

    fun result(width: Int, height: Int): Boolean? = results[width to height]

    fun test(width: Int, height: Int): Boolean {
        require(width > 0 && height > 0)
        val passed = runCatching { probe(width, height) }
            .onFailure { Log.w("HevcHardwareTest", "Could not run the hardware decoder test", it) }
            .getOrDefault(false)
        results[width to height] = passed
        return passed
    }

    private fun probe(width: Int, height: Int): Boolean {
        val candidates = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
            !info.isEncoder && info.supportedTypes.any { it.equals("video/hevc", true) } &&
                if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated else {
                    val name = info.name.lowercase(java.util.Locale.ROOT)
                    !name.startsWith("omx.google.") && !name.startsWith("omx.ffmpeg.") &&
                        !name.startsWith("omx.pv.") && !name.startsWith("c2.android.") &&
                        !name.contains(".sw.") && !name.contains("software")
                }
        }
        for (candidate in candidates) {
            var codec: MediaCodec? = null
            var texture: SurfaceTexture? = null
            var surface: Surface? = null
            try {
                texture = SurfaceTexture(0)
                surface = Surface(texture)
                codec = MediaCodec.createByCodecName(candidate.name)
                codec.configure(MediaFormat.createVideoFormat("video/hevc", width, height), surface, null, 0)
                codec.start()
                return true
            } catch (error: Exception) {
                Log.w("HevcHardwareTest", "Hardware decoder ${candidate.name} failed configure/start", error)
            } finally {
                try {
                    codec?.release()
                } finally {
                    try { surface?.release() } finally { texture?.release() }
                }
            }
        }
        return false
    }
}
