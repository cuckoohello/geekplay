package com.shilapi.xcertplay.system

import android.content.Context
import android.os.Process
import com.shilapi.xcertplay.orchestration.CarPlayStatus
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

    private companion object {
        const val PREFERENCES = "e01_goc_firmware"
    }
}
