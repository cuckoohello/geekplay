package com.shilapi.xcertplay.system

import android.content.Context
import com.shilapi.xcertplay.removeGkuiSystemApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class E01GocPlatformBoundaryTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication().applicationContext

    @Before
    @After
    fun reset() {
        removeGkuiSystemApp(context)
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun nonGkuiDiscardsStaleRepairStateWithoutInspectingFirmware() {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putString("repair_stage", E01GocRepairStage.REBOOTING.name)
            .putBoolean("repair_reconnect_pending", true)
            .commit()

        val repair = E01GocFirmwareManager.repairProgress(context)
        val snapshot = E01GocFirmwareManager.inspect(context)

        assertEquals(E01GocRepairStage.IDLE, repair.stage)
        assertFalse(repair.reconnectPending)
        assertEquals("unsupported-platform", snapshot.failure)
        assertNull(
            context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                .getString("repair_stage", null),
        )
    }

    @Test
    fun nonGkuiRejectsEveryPrivilegedEntryPoint() {
        listOf(
            E01GocFirmwareManager.startTemporaryTest(context),
            E01GocFirmwareManager.install(context),
            E01GocFirmwareManager.restore(context),
            E01GocFirmwareManager.beginOneClickRepair(
                context,
                "AA:BB:CC:DD:EE:01",
                "iPhone",
                E01GocRepairProtocol.CARPLAY,
            ),
            E01GocFirmwareManager.requestOneClickRepairHandoff(context),
            E01GocFirmwareManager.installOneClickRepair(context),
        ).forEach { result ->
            assertEquals(
                E01GocOperationResult.Failure("unsupported-platform"),
                result,
            )
        }
        assertFalse(E01GocFirmwareManager.blocksAutomaticConnection(context))
        assertNull(E01GocFirmwareManager.consumePendingRepairReconnect(context))
        E01GocFirmwareManager.requestTemporaryStop(context)
        assertEquals(E01RootProbe.Result.ServiceUnavailable, E01RootProbe.probe(context))
    }

    private companion object {
        const val PREFERENCES = "e01_goc_firmware"
    }
}
