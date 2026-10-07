package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.system.E01GocFirmwareKind
import com.shilapi.xcertplay.system.E01GocFirmwareManager
import com.shilapi.xcertplay.system.E01GocFirmwareSnapshot
import com.shilapi.xcertplay.system.E01GocRepairProgress
import com.shilapi.xcertplay.system.E01GocRepairProtocol
import com.shilapi.xcertplay.system.E01GocRepairStage
import com.shilapi.xcertplay.system.E01GocTestStage
import com.shilapi.xcertplay.system.E01GocTemporaryState
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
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
class GocRepairScreenTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = org.robolectric.RuntimeEnvironment.getApplication().applicationContext
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        installGkuiSystemApp(context)
        ShadowBuild.setProduct("GKUI")
        ShadowBuild.setModel("E01")
        ShadowBuild.setDevice("GE13QJ")
    }

    @After
    fun tearDown() {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        removeGkuiSystemApp(context)
    }

    @Test
    fun repairPageShowsTheFiveStepAutomaticFlowWithoutLegacyRestore() {
        setRepairProgress(E01GocRepairStage.MFI_READY)
        val controller = Robolectric.buildActivity(
            E01GocRepairActivity::class.java,
            Intent(context, E01GocRepairActivity::class.java),
        ).setup()
        val activity = controller.get()
        val text = allText(activity)

        listOf(
            R.string.goc_repair_title,
            R.string.goc_repair_step_prepare,
            R.string.goc_repair_step_mfi,
            R.string.goc_repair_step_spp,
            R.string.goc_repair_step_install,
            R.string.goc_repair_step_reconnect,
        ).forEach { expected ->
            assertTrue(text.any { it.contains(activity.getString(expected)) })
        }
        assertTrue(text.contains(activity.getString(R.string.goc_repair_device, "Test iPhone")))
        assertNull(findButtonOrNull(activity, R.string.goc_repair_confirm_return))
        assertNoTruncatedText(activity)
        saveScreenshot(layout(activity), "goc-one-click-repair-mfi")
        controller.pause().stop().destroy()
    }

    @Test
    fun failedRepairShowsExactReasonAndReturnsOnlyAfterConfirmation() {
        val failure = "wireless spp-connect: UUID128 channel unavailable"
        setRepairProgress(
            stage = E01GocRepairStage.FAILED,
            failure = failure,
            failedStage = E01GocRepairStage.SPP_CONNECTING,
        )
        val controller = Robolectric.buildActivity(
            E01GocRepairActivity::class.java,
            Intent(context, E01GocRepairActivity::class.java),
        ).setup()
        val activity = controller.get()
        val text = allText(activity)

        assertTrue(text.contains(activity.getString(R.string.goc_repair_status_failed)))
        assertTrue(text.contains(failure))
        assertNoTruncatedText(activity)
        saveScreenshot(layout(activity), "goc-one-click-repair-failed")
        val confirm = requireNotNull(findButtonOrNull(activity, R.string.goc_repair_confirm_return))
        confirm.performClick()
        val next = shadowOf(activity).nextStartedActivity
        assertEquals(GeekPlayActivity::class.java.name, next.component?.className)
        assertEquals("settings", next.getStringExtra("page"))
        assertEquals(
            E01GocRepairStage.IDLE,
            E01GocFirmwareManager.repairProgress(activity).stage,
        )
        controller.pause().stop().destroy()
    }

    @Test
    fun carLifeRepairUsesAndroidCopyAndSkipsMfiStep() {
        setRepairProgress(
            stage = E01GocRepairStage.SPP_CONNECTING,
            protocol = E01GocRepairProtocol.CARLIFE,
            deviceName = "Honor",
        )
        val controller = Robolectric.buildActivity(
            E01GocRepairActivity::class.java,
            Intent(context, E01GocRepairActivity::class.java),
        ).setup()
        val activity = controller.get()
        val text = allText(activity)

        assertTrue(text.contains(activity.getString(R.string.goc_repair_android_device, "Honor")))
        assertTrue(
            text.any { it.contains(activity.getString(R.string.goc_repair_step_spp_carlife)) },
        )
        assertTrue(
            text.any {
                it.contains(activity.getString(R.string.goc_repair_step_reconnect_carlife))
            },
        )
        assertTrue(text.none { it.contains(activity.getString(R.string.goc_repair_step_mfi)) })
        assertNoTruncatedText(activity)
        saveScreenshot(layout(activity), "goc-one-click-repair-carlife")
        controller.pause().stop().destroy()
    }

    @Test
    fun carLifeFailurePreservesCompletedRepairSteps() {
        setRepairProgress(
            stage = E01GocRepairStage.FAILED,
            failure = "install-failed",
            failedStage = E01GocRepairStage.INSTALLING,
            protocol = E01GocRepairProtocol.CARLIFE,
            deviceName = "Honor",
        )
        val controller = Robolectric.buildActivity(
            E01GocRepairActivity::class.java,
            Intent(context, E01GocRepairActivity::class.java),
        ).setup()
        val activity = controller.get()
        val text = allText(activity)

        assertTrue(
            text.contains(
                "\u2713  ${activity.getString(R.string.goc_repair_step_prepare)}",
            ),
        )
        assertTrue(
            text.contains(
                "\u2713  ${activity.getString(R.string.goc_repair_step_spp_carlife)}",
            ),
        )
        assertTrue(
            text.contains(
                "!  ${activity.getString(R.string.goc_repair_step_install)}",
            ),
        )
        controller.pause().stop().destroy()
    }

    @Test
    fun carLifeRepairRoutesValidationAndReconnectToWifiDirectHost() {
        val controller = Robolectric.buildActivity(
            E01GocRepairActivity::class.java,
            Intent(context, E01GocRepairActivity::class.java),
        ).create()
        val activity = controller.get()
        val progress = E01GocRepairProgress(
            protocol = E01GocRepairProtocol.CARLIFE,
            stage = E01GocRepairStage.CANDIDATE_READY,
            detail = "candidate-ready",
            failure = null,
            failedStage = null,
            bluetoothAddress = "AA:BB:CC:DD:EE:02",
            bluetoothName = "Honor",
            reconnectPending = false,
        )

        val validation = ReflectionHelpers.callInstanceMethod<Intent>(
            activity,
            "repairHostIntent",
            ReflectionHelpers.ClassParameter.from(E01GocRepairProgress::class.java, progress),
            ReflectionHelpers.ClassParameter.from(
                Boolean::class.javaPrimitiveType,
                true,
            ),
        )
        val reconnect = ReflectionHelpers.callInstanceMethod<Intent>(
            activity,
            "repairHostIntent",
            ReflectionHelpers.ClassParameter.from(E01GocRepairProgress::class.java, progress),
            ReflectionHelpers.ClassParameter.from(
                Boolean::class.javaPrimitiveType,
                false,
            ),
        )

        assertEquals(CarLifeHostActivity::class.java.name, validation.component?.className)
        assertEquals("wifi_direct", validation.getStringExtra(CARLIFE_TRANSPORT_EXTRA))
        assertEquals(
            E01GocRepairProtocol.CARLIFE.name,
            validation.getStringExtra(EXTRA_E01_GOC_REPAIR_PROTOCOL),
        )
        assertTrue(validation.getBooleanExtra(EXTRA_E01_GOC_REPAIR_TEST, false))
        assertEquals(CarLifeHostActivity::class.java.name, reconnect.component?.className)
        assertEquals("wifi_direct", reconnect.getStringExtra(CARLIFE_TRANSPORT_EXTRA))
        assertTrue(!reconnect.getBooleanExtra(EXTRA_E01_GOC_REPAIR_TEST, true))
        controller.destroy()
    }

    @Test
    fun diagnosticsMaintenanceOnlyShowsRestoreForADifferentVerifiedBackup() {
        val controller = Robolectric.buildActivity(GeekPlayActivity::class.java).setup()
        val activity = controller.get()
        openSystemCategory(activity)
        ReflectionHelpers.setField(
            activity,
            "gocFirmwareSnapshot",
            snapshot(
                systemKind = E01GocFirmwareKind.GEEKPLAY,
                backupKind = E01GocFirmwareKind.ORIGINAL,
            ),
        )
        ReflectionHelpers.setField(activity, "gocFirmwareLoading", true)
        openDiagnosticsMaintenance(activity)
        layout(activity)

        assertTrue(findButton(activity, R.string.goc_restore_button).isShown)

        ReflectionHelpers.setField(
            activity,
            "gocFirmwareSnapshot",
            snapshot(
                systemKind = E01GocFirmwareKind.ORIGINAL,
                backupKind = E01GocFirmwareKind.ORIGINAL,
            ),
        )
        ReflectionHelpers.callInstanceMethod<Void>(activity, "render")
        layout(activity)
        assertNull(findButtonOrNull(activity, R.string.goc_restore_button))
        assertNoTruncatedText(activity)
        saveScreenshot(layout(activity), "diagnostics-without-goc-restore")
        controller.pause().stop().destroy()
    }

    private fun setRepairProgress(
        stage: E01GocRepairStage,
        failure: String? = null,
        failedStage: E01GocRepairStage? = null,
        protocol: E01GocRepairProtocol = E01GocRepairProtocol.CARPLAY,
        deviceName: String = "Test iPhone",
    ) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putString("repair_protocol", protocol.name)
            .putString("repair_stage", stage.name)
            .putString("repair_detail", if (failure == null) "test-progress" else "failed")
            .putString("repair_failure", failure)
            .putString("repair_failed_stage", failedStage?.name)
            .putString("repair_bluetooth_address", "AA:BB:CC:DD:EE:01")
            .putString("repair_bluetooth_name", deviceName)
            .commit()
    }

    private fun openSystemCategory(activity: GeekPlayActivity) {
        val system = allViews(layout(activity))
            .filterIsInstance<TextView>()
            .first { it.text.toString() == activity.getString(R.string.settings_category_diagnostics) }
        system.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        layout(activity)
    }

    private fun openDiagnosticsMaintenance(activity: GeekPlayActivity) {
        val diagnostics = allViews(layout(activity))
            .filterIsInstance<TextView>()
            .first { it.text.toString() == activity.getString(R.string.diagnostics_maintenance) }
        diagnostics.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        layout(activity)
    }

    private fun snapshot(
        systemKind: E01GocFirmwareKind,
        backupKind: E01GocFirmwareKind,
    ) = E01GocFirmwareSnapshot(
        rootAvailable = true,
        systemMountSource = "/dev/block/system",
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
        testStage = E01GocTestStage.NOT_STARTED,
        testDetail = null,
        testFailure = null,
        testPassed = false,
    )

    private fun findButton(activity: ComponentActivity, id: Int): Button =
        requireNotNull(findButtonOrNull(activity, id))

    private fun findButtonOrNull(activity: ComponentActivity, id: Int): Button? =
        allViews(activity.findViewById(android.R.id.content))
            .filterIsInstance<Button>()
            .firstOrNull { it.text.toString() == activity.getString(id) }

    private fun allText(activity: ComponentActivity): List<String> =
        allViews(activity.findViewById(android.R.id.content))
            .filterIsInstance<TextView>()
            .map { it.text.toString() }

    private fun assertNoTruncatedText(activity: ComponentActivity) {
        allViews(layout(activity)).filterIsInstance<TextView>().forEach { view ->
            assertTrue("Zero text width: ${view.text}", view.width > 0)
            view.layout?.let { textLayout ->
                for (line in 0 until textLayout.lineCount) {
                    assertEquals("Truncated: ${view.text}", 0, textLayout.getEllipsisCount(line))
                }
            }
        }
    }

    private fun allViews(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) repeat(view.childCount) { addAll(allViews(view.getChildAt(it))) }
    }

    private fun layout(activity: ComponentActivity): View =
        activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0).also {
            it.measure(
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
            )
            it.layout(0, 0, 1920, 720)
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
        const val PREFERENCES = "e01_goc_firmware"
        const val CARLIFE_TRANSPORT_EXTRA =
            "com.shilapi.xcertplay.extra.CARLIFE_TRANSPORT"
    }
}
