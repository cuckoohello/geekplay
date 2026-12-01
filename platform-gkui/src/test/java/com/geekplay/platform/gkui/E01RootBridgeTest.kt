package com.geekplay.platform.gkui

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class E01RootBridgeTest {
    @Test
    fun fixedBinderContractMatchesTheE01FirmwareInterface() {
        assertEquals("ExtraUtilsService", E01RootBridge.SERVICE_NAME)
        assertEquals(
            "com.neusoft.alfus.os.IExtraUtilsService",
            E01RootBridge.DESCRIPTOR,
        )
        assertEquals(6, E01RootBridge.TRANSACTION_GET_MESSAGE)
        assertEquals(8, E01RootBridge.EVENT_SHELL)
        assertEquals(0, E01RootBridge.ACTION_EXEC)
        assertEquals(220, E01RootBridge.MAX_COMMAND_BYTES)
    }

    @Test
    fun foregroundWrapperCapturesStderrAndExitCode() {
        assertEquals(
            "{ /system/bin/id; } 2>&1; rc=\$?; echo __GEEKPLAY_ROOT_RC:\$rc",
            E01RootBridge.wrap("/system/bin/id"),
        )
    }

    @Test
    fun replyClassificationRequiresTheFinalExitMarker() {
        assertEquals(
            E01RootBridge.Result.Success("uid=0(root)"),
            E01RootBridge.classify("uid=0(root)\n__GEEKPLAY_ROOT_RC:0"),
        )
        assertEquals(
            E01RootBridge.Result.CommandFailed(7, "failed"),
            E01RootBridge.classify("failed\n__GEEKPLAY_ROOT_RC:7"),
        )
        assertTrue(
            E01RootBridge.classify("missing") is E01RootBridge.Result.MalformedReply,
        )
    }

    @Test
    fun scriptsOutsideTheOwnedPayloadDirectoryAreRejected() {
        val directory = Files.createTempDirectory("e01-root").toFile()
        val outside = File(directory.parentFile, "outside-e01.sh").apply {
            writeText("#!/system/bin/sh\n")
        }
        val bridge = E01RootBridge(directory) { null }

        assertThrows(IllegalArgumentException::class.java) {
            bridge.executeScript(outside)
        }
    }

    @Test
    fun onlySafeFixedArgumentsReachTheBinderLookup() {
        val directory = File("/tmp/e01-root-test").apply {
            deleteRecursively()
            check(mkdirs())
        }
        val script = File(directory, "inspect-goc.sh").apply {
            writeText("#!/system/bin/sh\n")
        }
        var lookups = 0
        val bridge = E01RootBridge(directory) {
            lookups += 1
            null
        }

        assertEquals(
            E01RootBridge.Result.ServiceUnavailable,
            bridge.executeScript(script, listOf("install", "a".repeat(64))),
        )
        assertEquals(1, lookups)
        assertThrows(IllegalArgumentException::class.java) {
            bridge.executeScript(script, listOf("install;reboot"))
        }
        assertEquals(1, lookups)
    }
}
