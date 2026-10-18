package com.geekplay.transport

import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class IphoneUsbHostTest {
    @Test
    fun androidOUsbRequestsUseSixteenKiBReadChunks() {
        assertEquals(16_384, usbMuxReadChunkBytes(Build.VERSION_CODES.O))
        assertEquals(16_384, usbMuxReadChunkBytes(Build.VERSION_CODES.O_MR1))
        assertEquals(true, usesSynchronousUsbMuxRead(Build.VERSION_CODES.O))
        assertEquals(true, usesSynchronousUsbMuxRead(Build.VERSION_CODES.O_MR1))
    }

    @Test
    fun supportedAndroidVersionsUseTheirRequiredReadChunkSizes() {
        assertEquals(65_536, usbMuxReadChunkBytes(Build.VERSION_CODES.LOLLIPOP_MR1))
        assertEquals(65_536, usbMuxReadChunkBytes(Build.VERSION_CODES.N_MR1))
        assertEquals(65_536, usbMuxReadChunkBytes(Build.VERSION_CODES.P))
        assertEquals(false, usesSynchronousUsbMuxRead(Build.VERSION_CODES.N_MR1))
        assertEquals(false, usesSynchronousUsbMuxRead(Build.VERSION_CODES.P))
    }

    @Test
    fun sharedUsbConnectionClosesOnlyAfterEveryDataPathReleasesIt() {
        var closes = 0
        val owner = SharedUsbConnection(owners = 2) { closes++ }

        owner.close()
        assertEquals(0, closes)
        owner.close()
        assertEquals(1, closes)
        assertThrows(IllegalStateException::class.java, owner::close)
        assertEquals(1, closes)
    }
}
