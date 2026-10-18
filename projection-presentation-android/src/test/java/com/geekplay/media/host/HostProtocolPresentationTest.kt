package com.geekplay.media.host

import android.view.Surface
import com.geekplay.projection.ProtocolId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class HostProtocolPresentationTest {
    @Test
    fun pointerFrameOwnsAnImmutableValidatedSnapshot() {
        val contacts = mutableListOf(HostPointerContact(7, 12f, 34f, down = true))
        val frame = HostPointerFrame(HostPointerAction.DOWN, 100, 200, contacts)
        contacts.clear()

        assertEquals(listOf(HostPointerContact(7, 12f, 34f, true)), frame.contacts)
        assertNotSame(contacts, frame.contacts)
        assertThrows(IllegalArgumentException::class.java) {
            HostPointerFrame(
                HostPointerAction.MOVE,
                100,
                200,
                listOf(
                    HostPointerContact(1, 1f, 1f, true),
                    HostPointerContact(1, 2f, 2f, true),
                ),
            )
        }
    }

    @Test
    fun catalogSupportsManyProtocolsWithoutCentralBranches() {
        val registrations = (0 until 50).map { index ->
            ProtocolId("protocol-$index")
        }
        val catalog = HostProtocolPresentationCatalog(registrations)

        assertTrue(catalog.contains(ProtocolId("protocol-37")))
        assertFalse(catalog.contains(ProtocolId("future")))
    }

    @Test
    fun duplicateProtocolRegistrationIsRejected() {
        val registration = ProtocolId("duplicate")

        assertThrows(IllegalArgumentException::class.java) {
            HostProtocolPresentationCatalog(listOf(registration, registration))
        }
    }

    @Test
    fun mountControllerRejectsUnknownProtocolsAndRetiresReplacedPresentation() {
        val registered = registration("registered")
        val catalog = HostProtocolPresentationCatalog(listOf(registered))
        val controller = HostProtocolPresentationMountController(catalog)
        val first = FakePresentation(registered)
        val second = FakePresentation(registered)

        controller.mount(first)
        assertTrue(controller.sendPointerFrame(HostPointerFrame.cancel()))
        controller.mount(second)

        assertEquals(1, first.closeCount)
        assertEquals(second, controller.current)
        assertFalse(controller.unmount(first))
        assertTrue(controller.unmount(second))
        assertEquals(1, second.closeCount)
        assertThrows(IllegalArgumentException::class.java) {
            controller.mount(FakePresentation(ProtocolId("unknown")))
        }
    }

    private fun registration(id: String) = ProtocolId(id)

    private class FakePresentation(
        override val protocolId: ProtocolId,
    ) : HostProtocolPresentation {
        var closeCount = 0

        override fun replaceSurface(surface: Surface?) = Unit
        override fun detachSurface(surface: Surface) = Unit
        override fun sendPointerFrame(frame: HostPointerFrame): Boolean = true
        override fun close() {
            closeCount++
        }
    }
}
