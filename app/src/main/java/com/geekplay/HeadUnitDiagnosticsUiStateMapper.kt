package com.geekplay

import android.content.Context
import com.geekplay.ui.host.HostDiagnosticRow
import com.geekplay.ui.host.HostHeadUnitDiagnosticsUiState
import com.geekplay.vehicle.diagnostics.HeadUnitDiagnosticsSnapshot
import com.geekplay.vehicle.diagnostics.HeadUnitServiceState
import com.geekplay.vehicle.diagnostics.HeadUnitSocketObservation

internal object HeadUnitDiagnosticsUiStateMapper {
    fun map(
        context: Context,
        supported: Boolean,
        loading: Boolean,
        failed: Boolean,
        snapshot: HeadUnitDiagnosticsSnapshot?,
    ): HostHeadUnitDiagnosticsUiState {
        if (!supported) return HostHeadUnitDiagnosticsUiState()
        return HostHeadUnitDiagnosticsUiState(
            supported = true,
            loading = loading,
            status = context.getString(
                when {
                    loading -> R.string.head_unit_diagnostics_loading
                    failed -> R.string.head_unit_diagnostics_failed
                    snapshot == null -> R.string.head_unit_diagnostics_not_collected
                    else -> R.string.head_unit_diagnostics_collected
                },
            ),
            rows = snapshot?.let { value ->
                listOf(
                    HostDiagnosticRow(
                        context.getString(R.string.head_unit_diagnostics_controller_service),
                        context.serviceState(value.projectionControllerService),
                    ),
                    HostDiagnosticRow(
                        context.getString(R.string.head_unit_diagnostics_secondary_bluetooth),
                        context.serviceState(value.secondaryBluetoothService),
                    ),
                    HostDiagnosticRow(
                        context.getString(R.string.head_unit_diagnostics_bluetooth_stack),
                        value.bluetoothStack
                            ?: value.bluetoothStackFailureType?.let {
                                context.getString(
                                    R.string.head_unit_diagnostics_unreadable_detail,
                                    it,
                                )
                            }
                            ?: context.getString(R.string.head_unit_diagnostics_unknown),
                    ),
                    HostDiagnosticRow(
                        context.getString(R.string.head_unit_diagnostics_controller_socket),
                        context.socket(value.projectionControllerSocket),
                    ),
                )
            }.orEmpty(),
        )
    }

    private fun Context.serviceState(state: HeadUnitServiceState): String =
        getString(
            when (state) {
                HeadUnitServiceState.RUNNING -> R.string.head_unit_diagnostics_running
                HeadUnitServiceState.STOPPED -> R.string.head_unit_diagnostics_stopped
                HeadUnitServiceState.RESTARTING -> R.string.head_unit_diagnostics_restarting
                HeadUnitServiceState.UNKNOWN -> R.string.head_unit_diagnostics_unknown
                HeadUnitServiceState.UNREADABLE -> R.string.head_unit_diagnostics_unreadable
            },
        )

    private fun Context.socket(value: HeadUnitSocketObservation): String {
        value.failureType?.let {
            return getString(R.string.head_unit_diagnostics_unreadable_detail, it)
        }
        if (!value.present) return getString(R.string.head_unit_diagnostics_not_observed)
        val metadata = getString(
            R.string.head_unit_diagnostics_socket_metadata,
            if (value.isSocket) {
                getString(R.string.head_unit_diagnostics_socket)
            } else {
                getString(R.string.head_unit_diagnostics_not_socket)
            },
            value.mode ?: getString(R.string.head_unit_diagnostics_unknown),
            value.ownerUserId?.toString()
                ?: getString(R.string.head_unit_diagnostics_unknown),
            value.ownerGroupId?.toString()
                ?: getString(R.string.head_unit_diagnostics_unknown),
        )
        val listener = getString(
            when (value.listening) {
                true -> R.string.head_unit_diagnostics_listener_observed
                false -> R.string.head_unit_diagnostics_listener_not_observed
                null -> R.string.head_unit_diagnostics_listener_unknown
            },
        )
        return "$metadata · $listener"
    }
}
