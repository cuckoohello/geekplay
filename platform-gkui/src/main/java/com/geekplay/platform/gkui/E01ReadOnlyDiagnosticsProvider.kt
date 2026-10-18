package com.geekplay.platform.gkui

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.geekplay.vehicle.diagnostics.HeadUnitDiagnosticsProvider
import com.geekplay.vehicle.diagnostics.HeadUnitDiagnosticsSnapshot
import com.geekplay.vehicle.diagnostics.HeadUnitServiceState
import com.geekplay.vehicle.diagnostics.HeadUnitSocketObservation
import java.io.File
import java.lang.reflect.InvocationTargetException

/**
 * Read-only E01 controller observations.
 *
 * This Adapter never connects to the socket, binds a service, invokes root, or changes a radio.
 */
internal object E01ReadOnlyDiagnosticsProvider : HeadUnitDiagnosticsProvider {
    override fun collect(): HeadUnitDiagnosticsSnapshot {
        val controller = readProperty(PROJECTION_CONTROLLER_SERVICE_PROPERTY)
        val secondaryBluetooth = readProperty(SECONDARY_BLUETOOTH_SERVICE_PROPERTY)
        val stack = readProperty(BLUETOOTH_STACK_PROPERTY)
        return HeadUnitDiagnosticsSnapshot(
            projectionControllerService = controller.asServiceState(),
            secondaryBluetoothService = secondaryBluetooth.asServiceState(),
            bluetoothStack = stack.value,
            bluetoothStackFailureType = stack.failureType,
            projectionControllerSocket = observeControllerSocket(),
        )
    }

    private fun observeControllerSocket(): HeadUnitSocketObservation {
        val metadata = try {
            val stat = Os.stat(PROJECTION_CONTROLLER_SOCKET)
            HeadUnitSocketObservation(
                present = true,
                isSocket = OsConstants.S_ISSOCK(stat.st_mode),
                mode = (stat.st_mode and 0x1ff).toString(8).padStart(3, '0'),
                ownerUserId = stat.st_uid,
                ownerGroupId = stat.st_gid,
            )
        } catch (failure: ErrnoException) {
            if (failure.errno == OsConstants.ENOENT) {
                HeadUnitSocketObservation(present = false)
            } else {
                HeadUnitSocketObservation(
                    present = false,
                    failureType = failure.javaClass.simpleName,
                )
            }
        } catch (failure: Throwable) {
            HeadUnitSocketObservation(
                present = false,
                failureType = safeFailureType(failure),
            )
        }
        if (!metadata.present || metadata.failureType != null) return metadata
        val listener = try {
            File(PROC_UNIX).useLines { lines -> hasControllerListener(lines) }
        } catch (failure: Throwable) {
            return metadata.copy(failureType = safeFailureType(failure))
        }
        return metadata.copy(listening = listener)
    }

    private fun hasControllerListener(lines: Sequence<String>): Boolean =
        lines.any { line ->
            val columns = line.trim().split(WHITESPACE)
            columns.size >= 8 &&
                columns[7] in CONTROLLER_SOCKET_NAMES &&
                (columns[3].toLongOrNull(16) ?: 0L) and ACCEPTING_SOCKET_FLAG != 0L &&
                columns[4] == STREAM_SOCKET_TYPE
        }

    private fun readProperty(name: String): PropertyReading = try {
        val properties = Class.forName("android.os.SystemProperties")
        val value = properties.getMethod("get", String::class.java)
            .invoke(null, name) as? String
        PropertyReading(value?.trim()?.takeIf(String::isNotEmpty))
    } catch (failure: Throwable) {
        PropertyReading(null, safeFailureType(failure))
    }

    private fun PropertyReading.asServiceState(): HeadUnitServiceState {
        if (failureType != null) return HeadUnitServiceState.UNREADABLE
        return when (value?.lowercase()) {
            "running" -> HeadUnitServiceState.RUNNING
            "stopped" -> HeadUnitServiceState.STOPPED
            "restarting" -> HeadUnitServiceState.RESTARTING
            else -> HeadUnitServiceState.UNKNOWN
        }
    }

    private fun safeFailureType(failure: Throwable): String {
        val cause =
            if (failure is InvocationTargetException) failure.targetException else failure
        return cause.javaClass.simpleName
    }

    private data class PropertyReading(
        val value: String?,
        val failureType: String? = null,
    )

    private const val PROJECTION_CONTROLLER_SERVICE_PROPERTY = "init.svc.gocsdk"
    private const val SECONDARY_BLUETOOTH_SERVICE_PROPERTY = "init.svc.mtkbt"
    private const val BLUETOOTH_STACK_PROPERTY = "ro.btstack"
    private const val PROJECTION_CONTROLLER_SOCKET = "/dev/socket/goc_spp"
    private const val PROC_UNIX = "/proc/net/unix"
    private const val ACCEPTING_SOCKET_FLAG = 0x10000L
    private const val STREAM_SOCKET_TYPE = "0001"
    private val CONTROLLER_SOCKET_NAMES =
        setOf(PROJECTION_CONTROLLER_SOCKET, "@goc_spp")
    private val WHITESPACE = Regex("\\s+")
}
