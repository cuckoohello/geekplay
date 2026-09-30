package com.shilapi.xcertplay

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.system.E01GocFirmwareKind
import com.shilapi.xcertplay.system.E01GocFirmwareManager
import com.shilapi.xcertplay.system.E01GocFirmwareSnapshot
import com.shilapi.xcertplay.system.E01GocTestStage
import com.shilapi.xcertplay.system.E01GocTemporaryState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBuild
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GocFirmwareScreenTest {
    @Test
    fun originalFirmwareRequiresTemporaryTestAndKeepsRestoreDisabled() {
        val controller = activity()
        val activity = controller.get()
        awaitInspection(activity)
        renderSnapshot(
            activity,
            snapshot(
                systemKind = E01GocFirmwareKind.ORIGINAL,
                backupKind = E01GocFirmwareKind.UNREADABLE,
                testPassed = false,
            ),
        )

        assertVisibleSections(activity)
        assertFalse(findButton(activity, R.string.goc_install_button).isEnabled)
        assertFalse(findButton(activity, R.string.goc_restore_button).isEnabled)
        assertTrue(allText(activity).contains(activity.getString(R.string.goc_test_not_run)))
        saveScreenshots(activity, "goc-firmware-original")
        controller.pause().stop().destroy()
    }

    @Test
    fun successfulTestUnlocksInstallAndVerifiedBackupUnlocksRestore() {
        val controller = activity()
        val activity = controller.get()
        awaitInspection(activity)
        renderSnapshot(
            activity,
            snapshot(
                systemKind = E01GocFirmwareKind.ORIGINAL,
                backupKind = E01GocFirmwareKind.UNREADABLE,
                testPassed = true,
            ),
        )
        assertTrue(findButton(activity, R.string.goc_install_button).isEnabled)
        assertTrue(allText(activity).contains(activity.getString(R.string.goc_test_passed)))

        renderSnapshot(
            activity,
            snapshot(
                systemKind = E01GocFirmwareKind.GEEKPLAY,
                backupKind = E01GocFirmwareKind.ORIGINAL,
                testPassed = true,
            ),
        )
        assertFalse(findButton(activity, R.string.goc_install_installed).isEnabled)
        assertTrue(findButton(activity, R.string.goc_restore_button).isEnabled)
        saveScreenshots(activity, "goc-firmware-installed")
        controller.pause().stop().destroy()
    }

    @Test
    fun failedTemporaryTestShowsStageAndExactSppError() {
        val controller = activity()
        val activity = controller.get()
        awaitInspection(activity)
        val failure = "wireless spp-connect: UUID128 channel unavailable"
        renderSnapshot(
            activity,
            snapshot(
                systemKind = E01GocFirmwareKind.ORIGINAL,
                backupKind = E01GocFirmwareKind.UNREADABLE,
                testPassed = false,
                testStage = E01GocTestStage.FAILED,
                testDetail = "wireless spp-connect",
                testFailure = failure,
            ),
        )

        val text = allText(activity)
        assertTrue(text.any { it.contains(activity.getString(R.string.goc_stage_failed)) })
        assertTrue(text.any { it.contains(failure) })
        saveScreenshots(activity, "goc-firmware-spp-failure")
        controller.pause().stop().destroy()
    }

    private fun activity() = Robolectric.buildActivity(
        GeekPlayActivity::class.java,
        Intent().putExtra("page", "goc_firmware"),
    ).also {
        ShadowBuild.setProduct("GKUI")
        ShadowBuild.setModel("E01")
        ShadowBuild.setDevice("GE13QJ")
    }.setup()

    private fun awaitInspection(activity: GeekPlayActivity) {
        val deadline = System.nanoTime() + 5_000_000_000L
        do {
            shadowOf(Looper.getMainLooper()).idle()
            if (!ReflectionHelpers.getField<Boolean>(activity, "gocFirmwareLoading")) return
            Thread.sleep(10)
        } while (System.nanoTime() < deadline)
        error("GOC inspection did not complete")
    }

    private fun renderSnapshot(
        activity: GeekPlayActivity,
        snapshot: E01GocFirmwareSnapshot,
    ) {
        ReflectionHelpers.setField(activity, "gocFirmwareSnapshot", snapshot)
        ReflectionHelpers.setField(activity, "gocFirmwareLoading", false)
        ReflectionHelpers.callInstanceMethod<Void>(activity, "render")
        layout(activity)
    }

    private fun snapshot(
        systemKind: E01GocFirmwareKind,
        backupKind: E01GocFirmwareKind,
        testPassed: Boolean,
        testStage: E01GocTestStage = E01GocTestStage.NOT_STARTED,
        testDetail: String? = null,
        testFailure: String? = null,
    ) = E01GocFirmwareSnapshot(
        rootAvailable = true,
        systemMountSource = "/dev/block/platform/mtk-msdc.0/by-name/system",
        systemMountReadOnly = true,
        serviceState = "running",
        systemSha256 = when (systemKind) {
            E01GocFirmwareKind.ORIGINAL -> "d".repeat(64)
            E01GocFirmwareKind.GEEKPLAY -> E01GocFirmwareManager.GEEKPLAY_SHA256
            E01GocFirmwareKind.REPLACED -> "b".repeat(64)
            E01GocFirmwareKind.UNKNOWN -> "a".repeat(64)
            E01GocFirmwareKind.UNREADABLE -> null
        },
        systemKind = systemKind,
        backupExists = backupKind != E01GocFirmwareKind.UNREADABLE,
        backupSha256 = when (backupKind) {
            E01GocFirmwareKind.ORIGINAL -> "d".repeat(64)
            E01GocFirmwareKind.GEEKPLAY -> E01GocFirmwareManager.GEEKPLAY_SHA256
            E01GocFirmwareKind.REPLACED -> "b".repeat(64)
            E01GocFirmwareKind.UNKNOWN -> "a".repeat(64)
            E01GocFirmwareKind.UNREADABLE -> null
        },
        backupKind = backupKind,
        payloadReady = true,
        temporaryState = E01GocTemporaryState.IDLE,
        temporaryDetail = null,
        testStage = testStage,
        testDetail = testDetail,
        testFailure = testFailure,
        testPassed = testPassed,
    )

    private fun assertVisibleSections(activity: GeekPlayActivity) {
        val text = allText(activity)
        listOf(
            R.string.goc_firmware_title,
            R.string.goc_status_section,
            R.string.goc_test_section,
            R.string.goc_install_section,
            R.string.goc_restore_section,
        ).forEach { assertTrue("Missing ${activity.getString(it)}", text.contains(activity.getString(it))) }
        allViews(layout(activity)).filterIsInstance<TextView>().forEach { view ->
            assertTrue("Zero text width: ${view.text}", view.width > 0)
            view.layout?.let { textLayout ->
                for (line in 0 until textLayout.lineCount) {
                    assertEquals("Truncated: ${view.text}", 0, textLayout.getEllipsisCount(line))
                }
            }
        }
    }

    private fun findButton(activity: GeekPlayActivity, id: Int): Button =
        allViews(activity.findViewById(android.R.id.content))
            .filterIsInstance<Button>()
            .first { it.text.toString() == activity.getString(id) }

    private fun allText(activity: GeekPlayActivity): List<String> =
        allViews(activity.findViewById(android.R.id.content))
            .filterIsInstance<TextView>()
            .map { it.text.toString() }

    private fun allViews(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) repeat(view.childCount) { addAll(allViews(view.getChildAt(it))) }
    }

    private fun layout(activity: GeekPlayActivity): View =
        activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0).also {
            it.measure(
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
            )
            it.layout(0, 0, 1920, 720)
        }

    private fun saveScreenshots(activity: GeekPlayActivity, prefix: String) {
        val root = layout(activity)
        saveScreenshot(root, "$prefix-top")
        val scroll = allViews(root).filterIsInstance<ScrollView>().single()
        scroll.scrollTo(0, scroll.getChildAt(0).height)
        saveScreenshot(root, "$prefix-bottom")
    }

    private fun saveScreenshot(root: View, name: String) {
        val bitmap = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val file = File("build/reports/$name.png")
        requireNotNull(file.parentFile).mkdirs()
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
    }
}
