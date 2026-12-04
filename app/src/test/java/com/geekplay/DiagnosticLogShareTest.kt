package com.geekplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticLogShareTest {
    @Test
    fun masksMacAddressesAndCredentialValues() {
        val redacted = DiagnosticLogShare.redact(
            "peer=AA:BB:CC:DD:EE:FF password=hunter2 psk:abc123 pin=123456",
        )

        assertTrue(redacted.contains("AA:BB:**:**:EE:FF"))
        assertTrue(redacted.contains("password=<redacted>"))
        assertTrue(redacted.contains("psk=<redacted>"))
        assertTrue(redacted.contains("pin=<redacted>"))
        assertFalse(redacted.contains("hunter2"))
        assertFalse(redacted.contains("abc123"))
        assertFalse(redacted.contains("123456"))
    }

    @Test
    fun includesTheHeadUnitHeaderBeforeTheLog() {
        val text = DiagnosticLogShare.compose("{\"profileId\":\"geely.e01\"}", "session log")

        assertTrue(text.startsWith("{\"profileId\":\"geely.e01\"}\n\n"))
        assertTrue(text.endsWith("session log"))
    }

    @Test
    fun leavesOrdinaryLogLinesUnchanged() {
        val line = "airplay audio format type=100 audioType=media codec=OPUS"

        assertTrue(DiagnosticLogShare.redact(line) == line)
    }
}
