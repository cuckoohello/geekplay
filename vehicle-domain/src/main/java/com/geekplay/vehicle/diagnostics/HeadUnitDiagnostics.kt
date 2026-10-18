package com.geekplay.vehicle.diagnostics

enum class HeadUnitServiceState {
    RUNNING,
    STOPPED,
    RESTARTING,
    UNKNOWN,
    UNREADABLE,
}

data class HeadUnitSocketObservation(
    val present: Boolean,
    val isSocket: Boolean = false,
    val mode: String? = null,
    val ownerUserId: Int? = null,
    val ownerGroupId: Int? = null,
    val listening: Boolean? = null,
    val failureType: String? = null,
)

/** Redacted, read-only platform facts; no device identifiers or credentials are allowed. */
data class HeadUnitDiagnosticsSnapshot(
    val projectionControllerService: HeadUnitServiceState,
    val secondaryBluetoothService: HeadUnitServiceState,
    val bluetoothStack: String?,
    val bluetoothStackFailureType: String? = null,
    val projectionControllerSocket: HeadUnitSocketObservation,
)

fun interface HeadUnitDiagnosticsProvider {
    fun collect(): HeadUnitDiagnosticsSnapshot
}
