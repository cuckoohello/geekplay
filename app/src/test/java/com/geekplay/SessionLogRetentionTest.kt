package com.geekplay

import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.usage.UsageTrigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class SessionLogRetentionTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun onlyNewAttemptsGetAConnectionBoundaryNotAutomaticRecoveryOrReturningToUi() {
        val attempts = mutableListOf<Pair<ConnectionMethodKind, UsageTrigger>>()
        val gate = ProtocolConnectionStartState(
            CarPlayConnectionMethods.USB.protocol,
            CarPlayConnectionMethods.USB,
        ) { kind, trigger -> attempts += kind to trigger }
        gate.configure(ConnectionMethodKind.USB, ProjectionLaunchTrigger.USER_OPEN)
        gate.configure(ConnectionMethodKind.USB, ProjectionLaunchTrigger.USB_ATTACH)
        gate.startFromHome(ConnectionMethodKind.WIRELESS, startsOwnedProtocol = true)
        gate.configure(ConnectionMethodKind.WIRELESS, ProjectionLaunchTrigger.USER_OPEN)
        gate.configure(ConnectionMethodKind.WIRELESS, ProjectionLaunchTrigger.USER_RETURN)
        gate.retry(ConnectionMethodKind.WIRELESS)
        assertEquals(
            listOf(
                ConnectionMethodKind.USB to UsageTrigger.USB_ATTACH,
                ConnectionMethodKind.WIRELESS to UsageTrigger.USER,
                ConnectionMethodKind.WIRELESS to UsageTrigger.RETRY,
            ),
            attempts,
        )
    }

    @Test
    fun rotationRetainsThePreviousFailureAndReopenAppendsWithoutErasingIt() {
        val active = File(temporary.root, "carplay.log")
        val previous = File(temporary.root, "carplay.prev.log")
        SessionLogFile(active, 256).use { log ->
            log.appendTimestamped("protocol=carplay transport=wired", 1, beginsConnection = true)
            log.appendTimestamped("Failed before rotation: ${"a".repeat(90)}", 2)
            log.appendTimestamped("Recovery after rotation: ${"b".repeat(90)}", 3)
        }
        assertTrue(previous.readText().contains("Failed before rotation"))
        assertTrue(active.readText().contains("Recovery after rotation"))
        assertTrue(active.readText().startsWith(SessionLogFile.SEGMENT_CONTINUED))

        SessionLogFile(active, 256).use { it.appendTimestamped("After reopening", 4) }
        assertTrue(previous.readText().contains("Failed before rotation"))
        assertTrue(active.readText().contains("Recovery after rotation"))
        assertTrue(active.readText().contains("After reopening"))
        assertTrue(active.length() <= 256 && previous.length() <= 256)
    }

    @Test
    fun rotationFailureStopsWritingWithoutErasingTheFullSegment() {
        val active = File(temporary.root, "carplay.log")
        SessionLogFile(active, 256).use { it.appendTimestamped("Important: ${"a".repeat(150)}", 1) }
        val original = active.readBytes()
        // rename must not replace this directory or truncate the current log.
        val previous = temporary.newFolder("carplay.prev.log")
        File(previous, "sentinel").writeText("preserve this")
        val failures = mutableListOf<IOException>()
        SessionLogFile(active, 256, failures::add).use { log ->
            log.appendTimestamped("b".repeat(120), 2)
            log.appendTimestamped("writing must stay stopped after failure", 3)
        }
        assertEquals(original.toList(), active.readBytes().toList())
        assertEquals(1, failures.size)
        assertTrue(active.length() <= 256)
    }

    @Test
    fun exportSnapshotStaysFixedWhileWriterAppendsAndRotates() {
        val active = File(temporary.root, "carplay.log")
        SessionLogFile(active, 256).use { it.appendTimestamped("Original: ${"a".repeat(130)}", 1) }
        val expected = active.readText()
        val openSnapshot = SessionLogFile.openSegments(active).single()
        openSnapshot.use { input ->
            SessionLogFile(active, 256).use { log ->
                log.appendTimestamped("New after snapshot", 2)
                log.appendTimestamped("Force rotation: ${"b".repeat(130)}", 3)
            }
            assertEquals(expected, input.reader().readText())
        }
        assertTrue(File(temporary.root, "carplay.prev.log").isFile)
        assertFalse(active.readText() == expected)
    }
}
