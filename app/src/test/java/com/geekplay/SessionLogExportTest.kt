package com.geekplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SessionLogExportTest {
    @get:Rule val temporary = TemporaryFolder()
    private val environment = SessionLogEnvironment("0.9.3", "geely.e01.ge13.gkui", 22)

    @Test
    fun oneReportContainsBothProtocolsAndAllRetainedConnectionModesWithoutSecrets() {
        val logs = temporary.newFolder("logs")
        val cache = temporary.newFolder("cache")
        val carPlay = File(logs, SessionLogProtocol.CARPLAY.fileName)
        SessionLogFile(carPlay, 420).use { log ->
            log.appendTimestamped("protocol=carplay method=usb transport=wired", 1, beginsConnection = true)
            log.appendTimestamped("USB transport error: accessory stream closed", 2)
            log.appendTimestamped("protocol=carplay method=wireless transport=wireless wifiMode=WIFI_P2P", 3, beginsConnection = true)
            log.appendTimestamped("Retry 1: AirPlay stream timed out after 1200 ms; peer=192.168.0.45", 4)
        }
        SessionLogFile(carPlay, 420).use { log ->
            log.appendTimestamped("protocol=carplay method=wireless transport=wireless wifiMode=HEAD_UNIT_HOTSPOT", 5, beginsConnection = true)
            log.appendTimestamped("Network ready channel=6; ssid=Family hotspot passphrase=do not share", 6)
        }
        SessionLogFile(File(logs, SessionLogProtocol.CARLIFE.fileName)).use { log ->
            log.appendTimestamped("protocol=carlife method=usb transport=wired", 7, beginsConnection = true)
            log.appendTimestamped("CarLife failure CL-103: accessory switch timed out", 8)
        }

        val report = requireNotNull(SessionLogExport(logs, cache).prepare(environment)).readText()
        val expected = listOf("=== CarPlay ===", "transport=wired", "accessory stream closed", "wifiMode=WIFI_P2P",
            "Retry 1: AirPlay stream timed out after 1200 ms", "wifiMode=HEAD_UNIT_HOTSPOT", "channel=6", "=== CarLife ===", "CL-103")
        val offsets = expected.map { report.indexOf(it) }
        assertTrue(report, offsets.all { it >= 0 } && offsets.zipWithNext().all { (a, b) -> a < b })
        assertFalse(report.contains("[Earlier connection records have rotated out.]"))
        assertFalse(report.contains("192.168.0.45"))
        assertFalse(report.contains("Family hotspot"))
        assertFalse(report.contains("do not share"))
    }

    @Test
    fun appOnlyLogsDoNotExportAndShareCacheDoesNotGrowWithEachExport() {
        val logs = temporary.newFolder("logs")
        val cache = temporary.newFolder("cache")
        val file = File(logs, SessionLogProtocol.CARLIFE.fileName)
        val export = SessionLogExport(logs, cache)
        SessionLogFile(file).use { it.appendTimestamped("Settings opened", 1) }
        assertNull(export.prepare(environment))
        assertTrue(cache.listFiles().orEmpty().isEmpty())

        SessionLogFile(file).use { it.appendTimestamped("protocol=carlife method=usb transport=wired", 2, beginsConnection = true) }
        repeat(4) { requireNotNull(export.prepare(environment)) }
        assertEquals(2, cache.listFiles().orEmpty().size)
    }

    @Test
    fun exportMarksAConnectionWhoseBeginningHasRolledOut() {
        val logs = temporary.newFolder("logs")
        val cache = temporary.newFolder("cache")
        SessionLogFile(File(logs, SessionLogProtocol.CARPLAY.fileName), 256).use { log ->
            log.appendTimestamped("protocol=carplay transport=wired", 0, beginsConnection = true)
            repeat(5) { index -> log.appendTimestamped("Detail $index: ${"x".repeat(116)}", index.toLong() + 1) }
        }
        val report = requireNotNull(SessionLogExport(logs, cache).prepare(environment)).readText()
        assertTrue(report.contains("[Earlier connection records have rotated out.]"))
        assertTrue(report.contains("Detail 4"))
        assertFalse(report.contains("CONNECTION START"))
    }

    @Test
    fun anExistingUnmarkedLogWithARealAttemptRemainsUsefulAfterUpgrade() {
        val logs = temporary.newFolder("logs")
        val cache = temporary.newFolder("cache")
        File(logs, SessionLogProtocol.CARPLAY.fileName).writeText(
            "geekplay log started path=/data/user/0/private\n" +
                "12:01:01.001  Starting CarPlay at 1920x720; transport=wired\n" +
                "12:01:02.001  Wired data path closed prematurely\n",
        )
        val report = requireNotNull(SessionLogExport(logs, cache).prepare(environment)).readText()
        assertTrue(report.contains("[Older records do not include complete connection boundaries.]"))
        assertTrue(report.contains("Wired data path closed prematurely"))
        assertFalse(report.contains("/data/user/0/private"))
    }

    @Test
    fun masksIpv6PathsDeviceNamesAndQuotedOrMultitokenCredentials() {
        val message = "2026-12-05T12:00:00.001+0800  Decoder failed on [fe80::1000%wlan0], storing /data/user/0/report.log"
        val safe = sanitizeSessionLogLine(message)
        assertTrue(safe.startsWith("2026-12-05T12:00:00.001+0800  Decoder failed"))
        assertFalse(safe.contains("fe80"))
        assertFalse(safe.contains("/data/"))
        assertEquals("Bluetooth attempt=2 name=*", sanitizeSessionLogLine("Bluetooth attempt=2 name=Custom Phone Name address=AF:00:23:44:23:56"))
        assertEquals("credentials error: wifi_password=*", sanitizeSessionLogLine("credentials error: wifi_password=x fakeKey=y z"))
        assertEquals("Payload {\"ssid\":*", sanitizeSessionLogLine("Payload {\"ssid\":\"sensitive\"}"))
    }
}
