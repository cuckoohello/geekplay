package com.shilapi.xcertplay.system

import android.content.Context
import android.os.Process
import com.shilapi.xcertplay.carlife.CarLifeStatus
import com.shilapi.xcertplay.installGkuiSystemApp
import com.shilapi.xcertplay.orchestration.CarPlayStatus
import com.shilapi.xcertplay.removeGkuiSystemApp
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class E01GocTemporaryStatusTest {
    private lateinit var context: Context
    private lateinit var stateFile: File

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication().applicationContext
        installGkuiSystemApp(context)
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        val directory = File(context.noBackupFilesDir, "e01-goc").apply {
            check(isDirectory || mkdirs())
        }
        stateFile = File(directory, "temporary-state")
        stateFile.writeText("state=ready\ndetail=candidate-listening\n")
        ReflectionHelpers.setField(E01GocFirmwareManager, "preparedDirectory", directory)
        ReflectionHelpers.setField(
            E01GocFirmwareManager,
            "temporaryOwnerPid",
            Process.myPid(),
        )
    }

    @After
    fun tearDown() {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        removeGkuiSystemApp(context)
        ReflectionHelpers.setField(E01GocFirmwareManager, "temporaryOwnerPid", null)
        ReflectionHelpers.setField(E01GocFirmwareManager, "preparedDirectory", null)
    }

    @Test
    fun sppConnectionRecordsPassAndIgnoresShutdownFailures() {
        val systemSha = "d".repeat(64)
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        preferences.edit().putString("pending_system_sha", systemSha).commit()

        assertTrue(
            E01GocFirmwareManager.recordTemporaryCarPlayStatus(
                context,
                CarPlayStatus.AttachingNetwork,
            ),
        )
        assertEquals(
            E01GocFirmwareManager.GEEKPLAY_SHA256,
            preferences.getString("test_candidate_sha", null),
        )
        assertEquals(systemSha, preferences.getString("test_system_sha", null))
        assertNull(preferences.getString("pending_system_sha", null))
        assertEquals(
            E01GocTestStage.SPP_CONNECTED.name,
            preferences.getString("test_stage", null),
        )
        assertEquals("wireless-spp-connected", preferences.getString("test_detail", null))

        assertFalse(
            E01GocFirmwareManager.recordTemporaryCarPlayStatus(
                context,
                CarPlayStatus.Failed("wireless spp-connect: closed for restore"),
            ),
        )
        assertEquals(
            E01GocTestStage.SPP_CONNECTED.name,
            preferences.getString("test_stage", null),
        )
        assertNull(preferences.getString("test_failure", null))
    }

    @Test
    fun statusWithoutTemporaryOwnerCannotRecordPass() {
        ReflectionHelpers.setField(E01GocFirmwareManager, "temporaryOwnerPid", null)
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        preferences.edit().putString("pending_system_sha", "d".repeat(64)).commit()

        assertFalse(
            E01GocFirmwareManager.recordTemporaryCarPlayStatus(
                context,
                CarPlayStatus.AttachingNetwork,
            ),
        )
        assertNull(preferences.getString("test_candidate_sha", null))
        assertEquals("d".repeat(64), preferences.getString("pending_system_sha", null))
    }

    @Test
    fun handoffStatesRemainDistinctFromACompletedSystemRestore() {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        preferences.edit()
            .putString("test_stage", E01GocTestStage.SPP_CONNECTED.name)
            .putString("test_detail", "wireless-spp-connected")
            .commit()

        stateFile.writeText("state=handoff-ready\ndetail=awaiting-install-claim\n")
        assertEquals(
            E01GocTemporaryState.HANDOFF_READY,
            E01GocFirmwareManager.temporaryProgress(context).temporaryState,
        )
        assertTrue(E01GocFirmwareManager.blocksAutomaticConnection(context))

        stateFile.writeText("state=handed-off\ndetail=candidate-stopped\n")
        assertEquals(
            E01GocTemporaryState.HANDED_OFF,
            E01GocFirmwareManager.temporaryProgress(context).temporaryState,
        )
        assertFalse(E01GocFirmwareManager.blocksAutomaticConnection(context))
    }

    @Test
    fun repairProgressPreservesDeviceFailureStageAndReconnectFlag() {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putString("repair_stage", E01GocRepairStage.FAILED.name)
            .putString("repair_detail", "failed")
            .putString("repair_failure", "target-final-hash-mismatch")
            .putString("repair_failed_stage", E01GocRepairStage.INSTALLING.name)
            .putString("repair_bluetooth_address", "AA:BB:CC:DD:EE:01")
            .putString("repair_bluetooth_name", "Test iPhone")
            .putBoolean("repair_reconnect_pending", true)
            .commit()

        val progress = E01GocFirmwareManager.repairProgress(context)
        assertEquals(E01GocRepairStage.FAILED, progress.stage)
        assertEquals(E01GocRepairProtocol.CARPLAY, progress.protocol)
        assertEquals(E01GocRepairStage.INSTALLING, progress.failedStage)
        assertEquals("target-final-hash-mismatch", progress.failure)
        assertEquals("AA:BB:CC:DD:EE:01", progress.bluetoothAddress)
        assertEquals("Test iPhone", progress.bluetoothName)
        assertTrue(progress.reconnectPending)
    }

    @Test
    fun repairProgressPreservesCarLifeProtocolAcrossProcessRestart() {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putString("repair_protocol", E01GocRepairProtocol.CARLIFE.name)
            .putString("repair_stage", E01GocRepairStage.RECONNECTING.name)
            .putString("repair_bluetooth_address", "AA:BB:CC:DD:EE:02")
            .commit()

        val progress = E01GocFirmwareManager.repairProgress(context)

        assertEquals(E01GocRepairProtocol.CARLIFE, progress.protocol)
        assertEquals(E01GocRepairStage.RECONNECTING, progress.stage)
        assertEquals("AA:BB:CC:DD:EE:02", progress.bluetoothAddress)
    }

    @Test
    fun carLifeBootstrapRecordsPassForCarLifeRepair() {
        val systemSha = "e".repeat(64)
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        preferences.edit()
            .putString("repair_protocol", E01GocRepairProtocol.CARLIFE.name)
            .putString("repair_stage", E01GocRepairStage.SPP_CONNECTING.name)
            .putString("pending_system_sha", systemSha)
            .commit()

        assertTrue(
            E01GocFirmwareManager.recordTemporaryCarLifeStatus(
                context,
                CarLifeStatus.SppConnected,
            ),
        )
        assertEquals(
            E01GocTestStage.SPP_CONNECTED.name,
            preferences.getString("test_stage", null),
        )
        assertEquals("carlife-spp-connected", preferences.getString("test_detail", null))
        assertEquals(
            E01GocRepairStage.SPP_CONNECTED,
            E01GocFirmwareManager.repairProgress(context).stage,
        )
    }

    @Test
    fun mismatchedProtocolCannotAdvanceRepair() {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        preferences.edit()
            .putString("repair_protocol", E01GocRepairProtocol.CARLIFE.name)
            .putString("repair_stage", E01GocRepairStage.SPP_CONNECTING.name)
            .putString("pending_system_sha", "f".repeat(64))
            .commit()

        assertFalse(
            E01GocFirmwareManager.recordTemporaryCarPlayStatus(
                context,
                CarPlayStatus.AttachingNetwork,
            ),
        )
        assertEquals(
            E01GocRepairStage.SPP_CONNECTING,
            E01GocFirmwareManager.repairProgress(context).stage,
        )
        assertEquals("f".repeat(64), preferences.getString("pending_system_sha", null))
    }

    @Test
    fun completionRequiresMatchingProtocolAndReconnectStage() {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        preferences.edit()
            .putString("repair_protocol", E01GocRepairProtocol.CARLIFE.name)
            .putString("repair_stage", E01GocRepairStage.RECONNECTING.name)
            .putString("repair_bluetooth_address", "AA:BB:CC:DD:EE:02")
            .commit()

        assertFalse(
            E01GocFirmwareManager.markOneClickRepairCompleted(
                context,
                E01GocRepairProtocol.CARPLAY,
                "AA:BB:CC:DD:EE:02",
            ),
        )
        assertFalse(
            E01GocFirmwareManager.markOneClickRepairCompleted(
                context,
                E01GocRepairProtocol.CARLIFE,
                "AA:BB:CC:DD:EE:03",
            ),
        )
        assertTrue(
            E01GocFirmwareManager.markOneClickRepairCompleted(
                context,
                E01GocRepairProtocol.CARLIFE,
                "aa:bb:cc:dd:ee:02",
            ),
        )
        assertEquals(
            E01GocRepairStage.COMPLETED,
            E01GocFirmwareManager.repairProgress(context).stage,
        )
        assertEquals(
            "wireless-carlife-active",
            E01GocFirmwareManager.repairProgress(context).detail,
        )
    }

    @Test
    fun reconnectFailureRequiresMatchingProtocolAddressAndStage() {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        preferences.edit()
            .putString("repair_protocol", E01GocRepairProtocol.CARPLAY.name)
            .putString("repair_stage", E01GocRepairStage.RECONNECTING.name)
            .putString("repair_bluetooth_address", "AA:BB:CC:DD:EE:01")
            .putBoolean("repair_reconnect_pending", true)
            .commit()

        assertFalse(
            E01GocFirmwareManager.markOneClickRepairReconnectFailed(
                context,
                E01GocRepairProtocol.CARLIFE,
                "AA:BB:CC:DD:EE:01",
                "wrong-protocol",
            ),
        )
        assertFalse(
            E01GocFirmwareManager.markOneClickRepairReconnectFailed(
                context,
                E01GocRepairProtocol.CARPLAY,
                "AA:BB:CC:DD:EE:02",
                "wrong-address",
            ),
        )
        assertTrue(
            E01GocFirmwareManager.markOneClickRepairReconnectFailed(
                context,
                E01GocRepairProtocol.CARPLAY,
                "aa:bb:cc:dd:ee:01",
                "post-install-reconnect-failed",
            ),
        )

        val progress = E01GocFirmwareManager.repairProgress(context)
        assertEquals(E01GocRepairStage.FAILED, progress.stage)
        assertEquals(E01GocRepairStage.RECONNECTING, progress.failedStage)
        assertEquals("post-install-reconnect-failed", progress.failure)
        assertFalse(progress.reconnectPending)
    }

    private companion object {
        const val PREFERENCES = "e01_goc_firmware"
    }
}
