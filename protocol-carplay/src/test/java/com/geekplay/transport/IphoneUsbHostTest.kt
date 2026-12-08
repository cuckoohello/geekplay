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
    fun legacyBulkWritesSplitTheWholeFrameAndResumeAfterAShortWrite() {
        val frameSize = 16_384 + 36
        val frame = ByteArray(frameSize) { (it % 251).toByte() }
        for (sdk in listOf(Build.VERSION_CODES.LOLLIPOP_MR1, Build.VERSION_CODES.O_MR1)) {
            val calls = mutableListOf<Triple<Int, Int, Int>>()
            val sent = ByteArray(frameSize)
            var now = 0L

            val written = writeUsbMuxBulk(frame.size, 20, sdk, nowNanos = { now }) { offset, length, timeout ->
                calls += Triple(offset, length, timeout)
                val count = if (calls.size == 1) length - 12 else length
                frame.copyInto(sent, offset, offset, offset + count)
                now += 3_000_000L
                count
            }

            assertEquals(frame.size, written)
            org.junit.Assert.assertArrayEquals(frame, sent)
            assertEquals(listOf(Triple(0, 16_384, 20), Triple(16_372, 48, 17)), calls)
        }
    }

    @Test
    fun legacyBulkWriteStopsAfterAnIncompleteTransferUsesTheDeadline() {
        var now = 0L
        var calls = 0

        val written = writeUsbMuxBulk(16_420, 5, Build.VERSION_CODES.O, nowNanos = { now }) { _, length, timeout ->
            assertEquals(5, timeout)
            calls++
            now += 5_000_000L
            length
        }

        assertEquals(16_384, written)
        assertEquals(1, calls)
    }

    @Test
    fun legacyBulkWriteStopsOnZeroProgressOrErrorAfterAPartialWrite() {
        for (result in listOf(0, -1)) {
            val offsets = mutableListOf<Int>()
            val written = writeUsbMuxBulk(16_420, 20, Build.VERSION_CODES.O, nowNanos = { 0 }) { offset, _, _ ->
                offsets += offset
                if (offset == 0) 16_384 else result
            }

            assertEquals(16_384, written)
            assertEquals(listOf(0, 16_384), offsets)
        }
    }

    @Test
    fun androidNineWritesTheWholeFrameInOneCall() {
        val calls = mutableListOf<Triple<Int, Int, Int>>()
        val written = writeUsbMuxBulk(16_420, 20, Build.VERSION_CODES.P) { offset, length, timeout ->
            calls += Triple(offset, length, timeout)
            length
        }

        assertEquals(16_420, written)
        assertEquals(listOf(Triple(0, 16_420, 20)), calls)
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
