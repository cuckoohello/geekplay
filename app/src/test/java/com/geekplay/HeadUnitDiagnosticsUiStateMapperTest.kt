package com.geekplay

import com.geekplay.vehicle.diagnostics.HeadUnitDiagnosticsSnapshot
import com.geekplay.vehicle.diagnostics.HeadUnitServiceState
import com.geekplay.vehicle.diagnostics.HeadUnitSocketObservation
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
class HeadUnitDiagnosticsUiStateMapperTest {
    private val context: android.content.Context = RuntimeEnvironment.getApplication()

    @Test
    fun mapsTypedFactsWithoutPlatformImplementationNames() {
        val state = HeadUnitDiagnosticsUiStateMapper.map(
            context = context,
            supported = true,
            loading = false,
            failed = false,
            snapshot = HeadUnitDiagnosticsSnapshot(
                projectionControllerService = HeadUnitServiceState.RUNNING,
                secondaryBluetoothService = HeadUnitServiceState.STOPPED,
                bluetoothStack = "vendor",
                projectionControllerSocket = HeadUnitSocketObservation(
                    present = true,
                    isSocket = true,
                    mode = "660",
                    ownerUserId = 1000,
                    ownerGroupId = 1002,
                    listening = true,
                ),
            ),
        )

        assertTrue(state.supported)
        assertEquals(4, state.rows.size)
        assertEquals(context.getString(R.string.head_unit_diagnostics_running), state.rows[0].value)
        assertTrue(state.rows[3].value.contains("660"))
        assertTrue(state.rows[3].value.contains("1000"))
        assertTrue(state.rows[3].value.contains("1002"))
    }

    @Test
    fun reportsOnlyFailureTypeAndHidesUnsupportedProvider() {
        val supported = HeadUnitDiagnosticsUiStateMapper.map(
            context = context,
            supported = true,
            loading = false,
            failed = false,
            snapshot = HeadUnitDiagnosticsSnapshot(
                projectionControllerService = HeadUnitServiceState.UNREADABLE,
                secondaryBluetoothService = HeadUnitServiceState.UNKNOWN,
                bluetoothStack = null,
                bluetoothStackFailureType = "SecurityException",
                projectionControllerSocket = HeadUnitSocketObservation(
                    present = false,
                    failureType = "ErrnoException",
                ),
            ),
        )
        val unsupported = HeadUnitDiagnosticsUiStateMapper.map(
            context = context,
            supported = false,
            loading = false,
            failed = false,
            snapshot = null,
        )

        assertTrue(supported.rows[2].value.contains("SecurityException"))
        assertTrue(supported.rows[3].value.contains("ErrnoException"))
        assertFalse(unsupported.supported)
        assertTrue(unsupported.rows.isEmpty())
    }
}
