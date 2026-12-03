package com.geekplay.ui.host

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import com.geekplay.media.MediaMetricsMonitor
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HostMediaMetricsOverlayViewTest {
    @Test
    fun rendersUpdatedSnapshotsAndStopsPollingWhenDetached() {
        val lifecycle = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = lifecycle.get()
        var fps = 30f
        var reads = 0
        val view = HostMediaMetricsOverlayView(activity, {
            reads++
            MediaMetricsMonitor.Snapshot(1_000_000_000L, 20f, 30f, fps, 100f, 80f,
                MediaMetricsMonitor.DEFAULT_CHART_WINDOW_NS,
                listOf(MediaMetricsMonitor.Sample(1_000_000_000L, 20f, fps)))
        })
        activity.setContentView(view)
        fun drawHash(): Int {
            view.measure(View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, 640, 240)
            val bitmap = Bitmap.createBitmap(640, 240, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val pixels = IntArray(640 * 240)
            bitmap.getPixels(pixels, 0, 640, 0, 0, 640, 240)
            bitmap.recycle()
            return pixels.contentHashCode()
        }
        shadowOf(Looper.getMainLooper()).idle()
        val first = drawHash()
        fps = 15f
        shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)
        assertNotEquals(first, drawHash())
        assertTrue(reads >= 2)
        (view.parent as ViewGroup).removeView(view)
        val readsAtDetach = reads
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        assertEquals(readsAtDetach, reads)
        lifecycle.pause().stop().destroy()
    }
}
