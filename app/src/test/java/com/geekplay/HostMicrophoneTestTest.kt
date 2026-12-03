package com.geekplay

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HostMicrophoneTestTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun inactiveSettingsDoNotCaptureAndStoppedRecorderCallbacksCannotReviveTheTest() {
        var active = false
        var created = 0
        lateinit var monitor: FakeMonitor
        val test = HostMicrophoneTest(context, gainPercent = { 170 }, isActive = { active }, onChanged = {},
            monitorFactory = { gain, onPeak, onStopped ->
                assertEquals(170, gain())
                created++
                FakeMonitor(onPeak, onStopped).also { monitor = it }
            })
        test.start()
        assertEquals(0, created)
        active = true
        test.start()
        assertTrue(test.state.running)
        test.stop()
        active = false
        monitor.peak(90)
        monitor.stop(IllegalStateException("Late capture result"))
        assertEquals(HostMicrophoneTestState(), test.state)
        test.start()
        assertEquals(1, created)
    }

    @Test
    fun reportsBoundedPeakChangesAndResetsOnStop() {
        lateinit var monitor: FakeMonitor
        val states = mutableListOf<HostMicrophoneTestState>()
        val test = HostMicrophoneTest(
            context = context,
            gainPercent = { 100 },
            isActive = { true },
            onChanged = states::add,
            monitorFactory = { _, onPeak, onStopped ->
                FakeMonitor(onPeak, onStopped).also { monitor = it }
            },
        )

        test.start()
        monitor.peak(1)
        monitor.peak(2)

        assertTrue(test.state.running)
        assertEquals(2, test.state.peakPercent)
        test.stop()
        assertFalse(test.state.running)
        assertEquals(0, test.state.peakPercent)
        assertTrue(monitor.closed)
    }

    @Test
    fun monitorFailureBecomesTypedStateWithoutRestarting() {
        lateinit var monitor: FakeMonitor
        val test = HostMicrophoneTest(
            context = context,
            gainPercent = { 100 },
            isActive = { true },
            onChanged = {},
            monitorFactory = { _, onPeak, onStopped ->
                FakeMonitor(onPeak, onStopped).also { monitor = it }
            },
        )

        test.start()
        monitor.stop(IllegalStateException("capture failed"))

        assertFalse(test.state.running)
        assertTrue(test.state.failed)
    }

    private class FakeMonitor(
        private val onPeak: (Int) -> Unit,
        private val onStopped: (Throwable?) -> Unit,
    ) : HostMicrophoneMonitor {
        var closed = false

        override fun start(): Boolean = true

        fun peak(value: Int) = onPeak(value)

        fun stop(error: Throwable?) = onStopped(error)

        override fun close() {
            closed = true
        }
    }
}
