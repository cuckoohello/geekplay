package com.shilapi.xcertplay

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class DiagnosticRedactorTest {
    @Test fun payloadAndCredentialLinesNeverReachReports() {
        for (line in listOf("TRACE IAP2 tx key", "passphrase=secret", "token=secret", "certificate bytes=607", "rx body={phone: 'Jane'}", "ok\nsecret", "ssid=Home", "device name=Jane Smith’s iPhone")) {
            assertNull(line, DiagnosticRedactor.redact(line))
        }
    }
    @Test fun stateTransitionsSurviveWithoutAddressesOrIdentifiers() {
        val line = DiagnosticRedactor.redact("connected peer=C0:A6:00:29:58:0A ip=192.168.31.71 id=0123456789abcdef0123456789abcdef ipv6=fe80::1234:5678:abcd:9%usb0")!!
        assertTrue(line.contains("connected"))
        assertFalse(line.contains("C0:A6")); assertFalse(line.contains("192.168")); assertFalse(line.contains("012345")); assertFalse(line.contains("fe80"))
    }
    @Test fun logRotationIsBoundedAndRedactionHappensBeforeDisk() {
        val folder = Files.createTempDirectory("geekplay-log-test").toFile()
        try {
            val log = SessionLogFile(folder.resolve("geekplay.log"))
            log.reset("started")
            log.append("password=secret")
            repeat(1600) { log.append("connection state " + "x".repeat(690)) }
            log.append("CarPlay connected")
            log.close()
            assertTrue(folder.resolve("geekplay.log").length() <= SessionLogFile.MAX_BYTES + 701)
            assertTrue(folder.resolve("previous.log").length() <= SessionLogFile.MAX_BYTES + 701)
            assertTrue(folder.resolve("geekplay.log").readText().contains("CarPlay connected"))
            assertFalse(folder.listFiles()!!.any { it.readText().contains("secret") })
        } finally { folder.deleteRecursively() }
    }
    @Test fun failuresSurviveLaterSuccessfulSessionsAndOldestHistoryExpires() {
        val folder = Files.createTempDirectory("geekplay-history-test").toFile()
        try {
            repeat(10) { session ->
                SessionLogFile(folder.resolve("geekplay.log")).use {
                    it.reset("session=$session")
                    it.append(if (session == 3) "USB permission rejected code=0" else "CarPlay connected")
                    it.append("password=secret")
                }
            }
            val history = SessionLogFile.REPORT_NAMES.map { folder.resolve(it).readText() }
            assertEquals(8, folder.listFiles()!!.size)
            assertTrue(history.first().contains("session=2"))
            assertTrue(history.last().contains("session=9"))
            assertTrue(history.any { it.contains("rejected code=0") })
            assertFalse(history.any { it.contains("secret") })
        } finally { folder.deleteRecursively() }
    }
}
