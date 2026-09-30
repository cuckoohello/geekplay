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
import com.shilapi.xcertplay.network.EcarxConnectedDevice
import com.shilapi.xcertplay.system.E01GocFirmwareAction
import com.shilapi.xcertplay.system.E01GocFirmwareKind
import com.shilapi.xcertplay.system.E01GocFirmwareManager
import com.shilapi.xcertplay.system.E01GocFirmwareProgress
import com.shilapi.xcertplay.system.E01GocFirmwareSnapshot
import com.shilapi.xcertplay.system.E01GocFirmwareStage
import com.shilapi.xcertplay.system.E01GocTestStage
import com.shilapi.xcertplay.system.E01GocTemporaryProgress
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
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GocFirmwareScreenTest {
    @Test
    fun managementHomeOnlyShowsPhoneTestAndRestoreActions() {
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

        val text = allText(activity)
        assertTrue(text.contains(activity.getString(R.string.goc_firmware_title)))
        assertTrue(text.contains(activity.getString(R.string.goc_test_section)))
        assertTrue(text.contains(activity.getString(R.string.available_iphones)))
        val startButton = findButton(activity, R.string.goc_test_start)
        assertTrue(startButton.isShown)
        assertTrue(startButton.isEnabled)
        ShadowAlertDialog.reset()
        startButton.performClick()
        val blockedDialog = requireNotNull(ShadowAlertDialog.getLatestAlertDialog())
        assertEquals(
            activity.getString(R.string.goc_test_unavailable_title),
            shadowOf(blockedDialog).title,
        )
        assertEquals(
            activity.getString(R.string.goc_test_phone_required),
            shadowOf(blockedDialog).message,
        )
        blockedDialog.dismiss()
        assertFalse(findButton(activity, R.string.goc_restore_button).isEnabled)
        assertEquals(null, findButtonOrNull(activity, R.string.goc_install_button))
        listOf(
            R.string.goc_unavailable_diagnostics,
            R.string.goc_status_section,
            R.string.goc_root_status,
            R.string.goc_system_file,
            R.string.goc_system_mount,
            R.string.goc_payload_status,
        ).forEach {
            assertFalse("Unexpected technical status: ${activity.getString(it)}", text.contains(activity.getString(it)))
        }
        assertNoTruncatedText(activity)
        saveScreenshots(activity, "goc-firmware-home")
        controller.pause().stop().destroy()
    }

    @Test
    fun unavailableManagementShowsExactErrorAndDiagnosticsOnPage() {
        val controller = activity()
        val activity = controller.get()
        awaitInspection(activity)
        val failure =
            "inspect-rc-127: /system/bin/sh: inspect-goc.sh: not found"
        renderSnapshot(
            activity,
            snapshot(
                systemKind = E01GocFirmwareKind.UNREADABLE,
                backupKind = E01GocFirmwareKind.UNREADABLE,
                testPassed = false,
                rootAvailable = false,
                payloadReady = true,
                failure = failure,
            ),
        )

        val text = allText(activity)
        listOf(
            activity.getString(R.string.goc_unavailable_diagnostics),
            activity.getString(R.string.goc_operation_failure_reason),
            failure,
            activity.getString(R.string.goc_root_status),
            activity.getString(R.string.goc_root_unavailable),
            activity.getString(R.string.goc_system_file),
            activity.getString(R.string.goc_system_unreadable),
            activity.getString(R.string.goc_system_mount),
            activity.getString(R.string.goc_mount_unknown),
            activity.getString(R.string.goc_system_service),
            activity.getString(R.string.goc_backup_status),
            activity.getString(R.string.goc_backup_missing),
            activity.getString(R.string.goc_payload_status),
            activity.getString(R.string.goc_payload_ready),
            activity.getString(R.string.goc_supervisor_status),
            activity.getString(R.string.goc_wireless_test_status),
        ).forEach { expected ->
            assertTrue("Missing direct diagnostic: $expected", text.contains(expected))
        }
        assertTrue(text.contains(activity.getString(R.string.goc_management_unavailable)))
        assertNoTruncatedText(activity)
        saveScreenshots(activity, "goc-firmware-unavailable")
        controller.pause().stop().destroy()
    }

    @Test
    fun readyTemporaryTestButtonAlwaysShowsConfirmation() {
        val controller = activity()
        val activity = controller.get()
        awaitInspection(activity)
        val device = EcarxConnectedDevice(
            address = "AA:BB:CC:DD:EE:01",
            name = "Test iPhone",
        )
        ReflectionHelpers.setField(
            activity,
            "iphoneLookupState",
            privateEnum(activity, "AutomaticLookupState", "READY"),
        )
        ReflectionHelpers.setField(activity, "connectedIphoneCandidates", listOf(device))
        ReflectionHelpers.setField(activity, "selectedWirelessCandidateAddress", device.address)
        renderSnapshot(
            activity,
            snapshot(
                systemKind = E01GocFirmwareKind.ORIGINAL,
                backupKind = E01GocFirmwareKind.UNREADABLE,
                testPassed = false,
            ),
        )

        val startButton = findButton(activity, R.string.goc_test_start)
        assertTrue(startButton.isEnabled)
        ShadowAlertDialog.reset()
        startButton.performClick()
        val confirmation = requireNotNull(ShadowAlertDialog.getLatestAlertDialog())
        assertEquals(
            activity.getString(R.string.goc_test_confirm_title),
            shadowOf(confirmation).title,
        )
        assertEquals(
            activity.getString(R.string.goc_test_confirm_message),
            shadowOf(confirmation).message,
        )
        confirmation.dismiss()
        controller.pause().stop().destroy()
    }

    @Test
    fun verifiedBackupEnablesRestoreOnManagementHome() {
        val controller = activity(PAGE_GOC_FIRMWARE)
        val activity = controller.get()
        awaitInspection(activity)
        renderSnapshot(
            activity,
            snapshot(
                systemKind = E01GocFirmwareKind.GEEKPLAY,
                backupKind = E01GocFirmwareKind.ORIGINAL,
                testPassed = true,
            ),
        )

        assertTrue(findButton(activity, R.string.goc_restore_button).isEnabled)
        assertEquals(null, findButtonOrNull(activity, R.string.goc_install_button))
        assertNoTruncatedText(activity)
        saveScreenshots(activity, "goc-firmware-restore-ready")
        controller.pause().stop().destroy()
    }

    @Test
    fun successfulTemporaryTestShowsInstallOnlyOnStatusPage() {
        val controller = activity(PAGE_GOC_OPERATION)
        val activity = controller.get()
        awaitInspection(activity)
        renderSnapshot(
            activity,
            snapshot(
                systemKind = E01GocFirmwareKind.ORIGINAL,
                backupKind = E01GocFirmwareKind.UNREADABLE,
                testPassed = true,
                testStage = E01GocTestStage.RESTORED,
            ),
        )

        val text = allText(activity)
        assertTrue(text.contains(activity.getString(R.string.goc_test_result_passed)))
        assertTrue(text.any { it.contains(activity.getString(R.string.goc_step_spp)) })
        assertTrue(text.any { it.contains(activity.getString(R.string.goc_step_restore_service)) })
        assertFalse(text.any { it.contains("Start a Wireless CarPlay session") })
        assertTrue(findButton(activity, R.string.goc_install_button).isEnabled)
        assertEquals(null, findButtonOrNull(activity, R.string.goc_restore_button))
        assertNoTruncatedText(activity)
        saveScreenshots(activity, "goc-test-passed")
        controller.pause().stop().destroy()
    }

    @Test
    fun failedTemporaryTestShowsStageAndExactSppError() {
        val controller = activity(PAGE_GOC_OPERATION)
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
        assertTrue(text.contains(activity.getString(R.string.goc_test_result_failed)))
        assertTrue(text.any { it.contains(failure) })
        assertEquals(null, findButtonOrNull(activity, R.string.goc_install_button))
        assertNoTruncatedText(activity)
        saveScreenshots(activity, "goc-test-spp-failure")
        controller.pause().stop().destroy()
    }

    @Test
    fun installStatusShowsTheRealStepAndLocksNavigation() {
        val controller = activity(PAGE_GOC_OPERATION)
        val activity = controller.get()
        awaitInspection(activity)
        ReflectionHelpers.setField(
            activity,
            "gocFirmwareOperationKind",
            operationKind(activity, "INSTALL"),
        )
        ReflectionHelpers.setField(
            activity,
            "gocFirmwareProgress",
            E01GocFirmwareProgress(
                action = E01GocFirmwareAction.INSTALL,
                stage = E01GocFirmwareStage.VERIFYING_TARGET,
                detail = "installed-file",
                lastActiveStage = E01GocFirmwareStage.VERIFYING_TARGET,
            ),
        )
        ReflectionHelpers.setField(activity, "gocFirmwareOperationInProgress", true)
        ReflectionHelpers.callInstanceMethod<Void>(activity, "render")
        layout(activity)

        val text = allText(activity)
        assertTrue(text.contains(activity.getString(R.string.goc_install_section)))
        assertTrue(text.contains(activity.getString(R.string.goc_firmware_stage_verifying)))
        assertTrue(text.any { it.contains(activity.getString(R.string.goc_firmware_step_copy)) })
        assertFalse(findButton(activity, R.string.back).isEnabled)
        assertNoTruncatedText(activity)
        saveScreenshots(activity, "goc-install-verifying")
        controller.pause().stop().destroy()
    }

    private fun activity(page: String = PAGE_GOC_FIRMWARE) = Robolectric.buildActivity(
        GeekPlayActivity::class.java,
        Intent().putExtra("page", page),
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

    private fun operationKind(activity: GeekPlayActivity, name: String): Any =
        privateEnum(activity, "GocFirmwareOperationKind", name)

    private fun privateEnum(
        activity: GeekPlayActivity,
        className: String,
        name: String,
    ): Any =
        requireNotNull(
            activity.javaClass.declaredClasses
                .first { it.simpleName == className }
                .enumConstants
                ?.first { (it as Enum<*>).name == name },
        )

    private fun renderSnapshot(
        activity: GeekPlayActivity,
        snapshot: E01GocFirmwareSnapshot,
    ) {
        ReflectionHelpers.setField(activity, "gocFirmwareSnapshot", snapshot)
        ReflectionHelpers.setField(
            activity,
            "gocTemporaryProgress",
            E01GocTemporaryProgress(
                temporaryState = snapshot.temporaryState,
                temporaryDetail = snapshot.temporaryDetail,
                testStage = snapshot.testStage,
                testDetail = snapshot.testDetail,
                testFailure = snapshot.testFailure,
            ),
        )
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
        rootAvailable: Boolean = true,
        payloadReady: Boolean = true,
        failure: String? = null,
    ) = E01GocFirmwareSnapshot(
        rootAvailable = rootAvailable,
        systemMountSource = if (rootAvailable) {
            "/dev/block/platform/mtk-msdc.0/by-name/system"
        } else {
            null
        },
        systemMountReadOnly = if (rootAvailable) true else null,
        serviceState = if (rootAvailable) "running" else null,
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
        payloadReady = payloadReady,
        temporaryState = E01GocTemporaryState.IDLE,
        temporaryDetail = null,
        testStage = testStage,
        testDetail = testDetail,
        testFailure = testFailure,
        testPassed = testPassed,
        failure = failure,
    )

    private fun assertNoTruncatedText(activity: GeekPlayActivity) {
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
        requireNotNull(findButtonOrNull(activity, id)) {
            "Missing button: ${activity.getString(id)}"
        }

    private fun findButtonOrNull(activity: GeekPlayActivity, id: Int): Button? =
        allViews(activity.findViewById<View>(android.R.id.content))
            .filterIsInstance<Button>()
            .firstOrNull { it.text.toString() == activity.getString(id) }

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

    private companion object {
        const val PAGE_GOC_FIRMWARE = "goc_firmware"
        const val PAGE_GOC_OPERATION = "goc_operation"
    }
}
