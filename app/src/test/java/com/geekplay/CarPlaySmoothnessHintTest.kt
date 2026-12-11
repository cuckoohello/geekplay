package com.geekplay

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.geekplay.ui.geekplay.geekPlayHostPalette
import com.geekplay.ui.host.BaseHostUiShell
import com.geekplay.ui.host.HostCommandCallbacks
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.HostSettingsView
import com.geekplay.ui.host.HostUiCallbacks
import com.geekplay.ui.host.HostUiState
import com.geekplay.ui.host.HostVideoOutput
import com.geekplay.ui.host.HostWaitingUi
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import com.geekplay.ui.host.R as HostR

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23], qualifiers = "mdpi")
class CarPlaySmoothnessHintTest {
    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val palette = geekPlayHostPalette(dark = false)
    private val handler = Handler(Looper.getMainLooper())
    private val shell = object : BaseHostUiShell(
        context = activity,
        settingsUi = object : HostSettingsView {
            override val view = FrameLayout(activity)
            override fun render(state: HostSettingsUiState) = Unit
            override fun close() = Unit
        },
        callbacks = HostUiCallbacks({ _, _ -> false }, {}, {}, { _, _ -> }, HostCommandCallbacks({}, {}, {}, {}, {})),
        waitingUiFactory = {
            object : HostWaitingUi {
                override val view = FrameLayout(activity)
                override fun render(state: HostUiState) = Unit
                override fun close() = Unit
            }
        },
        palette = palette,
        videoOutput = HostVideoOutput.TEXTURE,
    ) {}.also { activity.setContentView(it.root) }

    @Test
    fun theTipIsCenteredAndExpiresWithoutOpeningTheTest() {
        clearSeenFlag()
        var confirmations = 0
        val tip = SmoothnessHint(activity, handler, "carplay_hint_shown", R.string.carplay_first_frame_hint)
        tip.show(shell, palette) { confirmations++ }
        try {
            val parent = tipLabel().parent as View
            for ((width, height) in listOf(1920 to 720, 320 to 640)) {
                shell.root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                shell.root.layout(0, 0, width, height)
                val bounds = Rect(0, 0, parent.width, parent.height)
                shell.root.offsetDescendantRectToMyCoords(parent, bounds)
                assertTrue(bounds.left >= 0 && bounds.right <= width)
                assertEquals(width / 2f, bounds.exactCenterX(), 1f)
                assertEquals(height / 2f, bounds.exactCenterY(), 1f)
            }
            shadowOf(handler.looper).idleFor(Duration.ofSeconds(5))
            assertEquals(0, confirmations)
            val next = SmoothnessHint(activity, handler, "carplay_hint_shown", R.string.carplay_first_frame_hint)
            next.show(shell, palette) { confirmations++ }
            assertFalse(shell.root.descendants().any { it === parent })
            assertFalse(shell.root.descendants().filterIsInstance<TextView>().any { it.text == activity.getString(R.string.carplay_first_frame_hint) })
        } finally {
            tip.hide()
            shell.close()
        }
    }

    @Test
    fun onlyTappingOptimizeRequestsTheConfirmation() {
        clearSeenFlag()
        var confirmations = 0
        val tip = SmoothnessHint(activity, handler, "carplay_hint_shown", R.string.carplay_first_frame_hint)
        try {
            tip.show(shell, palette) { confirmations++ }
            assertEquals(0, confirmations)
            val open = shell.root.descendants().filterIsInstance<TextView>()
                .single { it.text == activity.getString(HostR.string.host_optimize_video_smoothness) }
            assertTrue(open.performClick())
            assertEquals(1, confirmations)
            assertFalse(shell.root.descendants().any { it === open })
        } finally {
            tip.hide()
            shell.close()
        }
    }

    @Test
    fun carPlayAndCarLifeKeepIndependentOneTimeState() {
        clearSeenFlag()
        val carPlay = SmoothnessHint(
            activity,
            handler,
            "carplay_hint_shown",
            R.string.carplay_first_frame_hint,
        )
        val carLife = SmoothnessHint(
            activity,
            handler,
            "carlife_hint_shown",
            R.string.carlife_first_frame_hint,
        )
        try {
            carPlay.show(shell, palette) {}
            assertTrue(
                shell.root.descendants().filterIsInstance<TextView>().any {
                    it.text == activity.getString(R.string.carplay_first_frame_hint)
                },
            )
            carPlay.hide()

            carLife.show(shell, palette) {}
            assertTrue(
                shell.root.descendants().filterIsInstance<TextView>().any {
                    it.text == activity.getString(R.string.carlife_first_frame_hint)
                },
            )
            carLife.hide()

            carPlay.show(shell, palette) {}
            assertFalse(
                shell.root.descendants().filterIsInstance<TextView>().any {
                    it.text == activity.getString(R.string.carplay_first_frame_hint)
                },
            )
        } finally {
            carPlay.hide()
            carLife.hide()
            shell.close()
        }
    }

    private fun clearSeenFlag() {
        activity.getSharedPreferences("smoothness-ui-runtime", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun tipLabel() = shell.root.descendants().filterIsInstance<TextView>()
        .single { it.text == activity.getString(R.string.carplay_first_frame_hint) }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (index in 0 until childCount) yieldAll(getChildAt(index).descendants())
        }
    }
}
