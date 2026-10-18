package com.geekplay.protocol.carplay

import android.view.Surface
import com.geekplay.airplay.AirPlayContact
import com.geekplay.media.MediaMetricsMonitor
import com.geekplay.media.host.HostPointerAction
import com.geekplay.media.host.HostPointerContact
import com.geekplay.media.host.HostPointerFrame
import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayHostPresentationTest {
    @Test
    fun mapsAtMostTwoContactsToNormalizedCarPlayCoordinates() {
        val delegate = FakePresentation()
        val adapter = CarPlayHostPresentation(delegate)

        assertTrue(
            adapter.sendPointerFrame(
                HostPointerFrame(
                    HostPointerAction.MOVE,
                    200,
                    100,
                    listOf(
                        HostPointerContact(5, 50f, 25f, true),
                        HostPointerContact(9, 200f, 100f, false),
                        HostPointerContact(11, 10f, 10f, true),
                    ),
                ),
            ),
        )

        assertEquals(
            listOf(
                AirPlayContact(0, 0.25, 0.25, true),
                AirPlayContact(1, 1.0, 1.0, false),
            ),
            delegate.contacts,
        )
    }

    @Test
    fun closeRetiresEveryHostCapability() {
        val delegate = FakePresentation()
        val adapter = CarPlayHostPresentation(delegate)
        adapter.close()

        assertFalse(adapter.sendPointerFrame(HostPointerFrame.cancel()))
        assertFalse(adapter.updateDisplay(DisplaySize(100, 100)))
        adapter.setNightMode(true)
        assertEquals(1, delegate.closeCount)
        assertEquals(emptyList<AirPlayContact>(), delegate.contacts)
        assertFalse(delegate.night)
    }

    private class FakePresentation : CarPlayPresentation {
        var contacts = emptyList<AirPlayContact>()
        var night = false
        var closeCount = 0

        override fun replaceSurface(surface: Surface?) = Unit
        override fun detachSurface(surface: Surface) = Unit
        override fun sendTouch(contacts: List<AirPlayContact>): Boolean {
            this.contacts = contacts
            return true
        }

        override fun setNightMode(night: Boolean) {
            this.night = night
        }

        override fun updateDisplay(size: DisplaySize): Boolean = true
        override fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?) = Unit
        override fun close() {
            closeCount++
        }
    }
}
