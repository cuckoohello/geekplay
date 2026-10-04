package com.shilapi.xcertplay.iap2

import com.shilapi.xcertplay.iap2.message.Iap2CallState
import com.shilapi.xcertplay.iap2.message.Iap2Messages
import com.shilapi.xcertplay.iap2.message.Iap2PhoneDiagnosticKind
import com.shilapi.xcertplay.iap2.message.Iap2PhoneDiagnostics
import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Iap2PhoneDiagnosticsTest {
    @Test
    fun decodesCallStateWithoutRetainingPrivateStrings() {
        val frame = Iap2Messages.buildRaw(Iap2PhoneDiagnostics.CALL_STATE_UPDATE) {
            string(0, "+15551234567")
            string(1, "Private Caller")
            u8(2, Iap2CallState.INCOMING.wireValue)
            u8(3, 7)
        }

        val event = requireNotNull(Iap2PhoneDiagnostics.decode(frame))

        assertEquals(Iap2PhoneDiagnosticKind.CALL_STATE, event.kind)
        assertEquals(Iap2CallState.INCOMING, event.callState)
        assertEquals(2, event.callStateRaw)
        assertEquals(7, event.directionRaw)
        assertTrue(event.remoteIdentifierPresent)
        assertTrue(event.displayNamePresent)
        assertEquals("0:13B,1:15B,2:1B,3:1B", event.parameterShape)
        assertFalse(event.safeSummary().contains("15551234567"))
        assertFalse(event.safeSummary().contains("Private Caller"))
    }

    @Test
    fun preservesUnknownStatusAsItsRawValue() {
        val frame = Iap2Messages.buildRaw(Iap2PhoneDiagnostics.CALL_STATE_UPDATE) {
            u8(2, 99)
        }

        val event = requireNotNull(Iap2PhoneDiagnostics.decode(frame))

        assertEquals(Iap2CallState.UNKNOWN, event.callState)
        assertEquals(99, event.callStateRaw)
        assertNull(event.directionRaw)
    }

    @Test
    fun communicationsUpdateRecordsOnlyItsShape() {
        val frame = Iap2Messages.buildRaw(Iap2PhoneDiagnostics.COMMUNICATIONS_UPDATE) {
            string(0, "private-value")
            u8(4, 3)
            raw(22, byteArrayOf(1, 2, 3, 4))
        }

        val event = requireNotNull(Iap2PhoneDiagnostics.decode(frame))

        assertEquals(Iap2PhoneDiagnosticKind.COMMUNICATIONS, event.kind)
        assertEquals("0:14B,4:1B,22:4B", event.parameterShape)
        assertNull(event.callState)
        assertFalse(event.safeSummary().contains("private-value"))
    }

    @Test
    fun malformedAndUnrelatedFramesAreIsolated() {
        val malformed = requireNotNull(
            Iap2PhoneDiagnostics.decode(
                Iap2Frame(
                    Iap2PhoneDiagnostics.CALL_STATE_UPDATE,
                    byteArrayOf(0, 3, 0),
                ),
            ),
        )

        assertTrue(malformed.malformed)
        assertEquals("malformed", malformed.parameterShape)
        assertNull(Iap2PhoneDiagnostics.decode(Iap2Frame(0x5001, byteArrayOf())))
    }

    @Test
    fun mapsEveryReferenceReceiverStatus() {
        assertEquals(
            listOf(
                Iap2CallState.DISCONNECTED,
                Iap2CallState.DIALING,
                Iap2CallState.INCOMING,
                Iap2CallState.DISCONNECTING,
                Iap2CallState.ACTIVE,
                Iap2CallState.HELD,
                Iap2CallState.ENDED,
            ),
            (0..6).map(Iap2CallState::fromWire),
        )
    }
}
