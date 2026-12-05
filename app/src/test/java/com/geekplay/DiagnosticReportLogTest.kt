package com.geekplay

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiagnosticReportLogTest {
    @get:Rule val temporary = TemporaryFolder()
    private val environment = SessionLogEnvironment("0.9.3", "geely.e01.ge13.gkui", 22)

    @Test
    fun onlyTheNewestConnectionIsAttachedEvenIfAnotherProtocolAppearsLaterInTheExport() {
        val logs = temporary.newFolder()
        SessionLogFile(File(logs, SessionLogProtocol.CARPLAY.fileName)).use { log ->
            log.appendTimestamped("Old attempt", 1, beginsConnection = true)
            log.appendTimestamped("Old failure", 2)
            log.appendTimestamped("New attempt", 5, beginsConnection = true)
            log.appendTimestamped("Newest failure; ssid=Private Wi-Fi passphrase=secret", 6)
            log.appendTimestamped("Bonjour resolved endpoint=CarPlayBonjourEndpoint(serviceName=Alex's Phone, host=192.168.0.4)", 7)
        }
        SessionLogFile(File(logs, SessionLogProtocol.CARLIFE.fileName)).use { log ->
            log.appendTimestamped("Prior attempt", 3, beginsConnection = true)
            log.appendTimestamped("Prior failure", 4)
        }
        val export = requireNotNull(SessionLogExport(logs, temporary.newFolder()).prepare(environment))
        val report = requireNotNull(latestDiagnosticReportLog(export))

        assertFalse(report.shortened)
        assertTrue("New attempt" in report.text && "Newest failure; ssid=*" in report.text)
        assertTrue("serviceName=*" in report.text)
        assertFalse(listOf("Old attempt", "Old failure", "Prior attempt", "Prior failure", "Private Wi-Fi", "secret", "Alex's Phone").any { it in report.text })
    }

    @Test
    fun aLongSessionKeepsItsStartAndUtf8TailWithinTheUploadLimit() {
        val logs = temporary.newFolder()
        SessionLogFile(File(logs, SessionLogProtocol.CARLIFE.fileName)).use { log ->
            log.appendTimestamped("Attempt start", 1, beginsConnection = true)
            log.appendTimestamped("Discarded detail", 2)
            repeat(45) { index -> log.appendTimestamped("Detail $index ${"诊断 ".repeat(600)}", 3L + index) }
            log.appendTimestamped("Final diagnostic", 100)
        }
        val export = requireNotNull(SessionLogExport(logs, temporary.newFolder()).prepare(environment))
        val report = requireNotNull(latestDiagnosticReportLog(export))
        assertTrue(report.shortened)
        assertTrue(report.text.toByteArray(Charsets.UTF_8).size <= 64 * 1024)
        assertTrue("Attempt start" in report.text && "Final diagnostic" in report.text)
        assertFalse("Discarded detail" in report.text)
    }

    @Test
    fun neverAttachesAnOlderSessionInsteadOfNewerUnscopedRecords() {
        val export = temporary.newFile().apply { writeText("""
            GeekPlay session log
            === CarPlay ===
            2026-12-05T18:00:00.000+0800  CONNECTION START old session
            === CarLife ===
            [Earlier connection records have rotated out.]
            2026-12-05T19:00:00.000+0800  Most recent log line
        """.trimIndent()) }
        assertNull(latestDiagnosticReportLog(export))
    }
}
