package com.shilapi.xcertplay

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.wifi.WifiManager
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.network.WifiApConfigurationLookup
import com.shilapi.xcertplay.network.WirelessBluetoothBackendResolver
import com.shilapi.xcertplay.network.WirelessBluetoothBackendType
import com.shilapi.xcertplay.orchestration.ManualHotspotBand
import com.shilapi.xcertplay.system.HeadUnitCapabilities
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One read-only observation, shared by the information screen and the exported report. */
internal data class HeadUnitInfoRow(val label: Int, val value: String)
internal data class HeadUnitInfoSection(val title: Int, val rows: List<HeadUnitInfoRow>)
internal data class HeadUnitInfoSnapshot(
    val collectedAt: String,
    val sections: List<HeadUnitInfoSection>,
) {
    fun report(context: Context): String = buildString {
        appendLine("Head-unit information · $collectedAt")
        appendLine(context.getString(R.string.head_info_limits))
        sections.forEach { section ->
            appendLine("[${context.getString(section.title)}]")
            section.rows.forEach { appendLine("${context.getString(it.label)}: ${it.value}") }
        }
    }
}

/** Null means unreadable/unknown. False is retained as an actual negative observation. */
internal data class HeadUnitReading<T>(val value: T?, val failure: String? = null)

internal fun <T> readHeadUnitValue(read: () -> T?): HeadUnitReading<T> = try {
    HeadUnitReading(read())
} catch (failure: Exception) {
    val cause = if (failure is InvocationTargetException) failure.targetException else failure
    // Exception messages from vendor APIs can contain device identifiers or credentials.
    HeadUnitReading(null, cause.javaClass.simpleName)
}

internal enum class HeadUnitBluetoothMode(val text: Int) {
    VENDOR(R.string.head_info_bt_vendor),
    STANDARD(R.string.head_info_bt_standard),
    BOTH(R.string.head_info_bt_both),
    UNKNOWN(R.string.head_info_bt_unknown),
}

internal fun headUnitBluetoothMode(
    gocState: String?,
    mtkState: String?,
    adapterState: Int?,
): HeadUnitBluetoothMode {
    val vendorRunning = gocState == "running" || mtkState == "running"
    val standardOn = adapterState == BluetoothAdapter.STATE_ON
    return when {
        vendorRunning && standardOn -> HeadUnitBluetoothMode.BOTH
        vendorRunning -> HeadUnitBluetoothMode.VENDOR
        standardOn -> HeadUnitBluetoothMode.STANDARD
        else -> HeadUnitBluetoothMode.UNKNOWN
    }
}

/** /proc/net/unix's ACCEPTCON flag establishes listening, not permission to connect. */
internal fun hasGocSppListener(lines: Sequence<String>): Boolean = lines.any { line ->
    val columns = line.trim().split(Regex("\\s+"))
    columns.size >= 8 &&
        columns[7] in setOf("/dev/socket/goc_spp", "@goc_spp") &&
        (columns[3].toLongOrNull(16) ?: 0L) and 0x10000L != 0L &&
        columns[4] == "0001"
}

internal fun usbDiagnosticDescriptor(device: UsbDevice, permission: Boolean): String {
    val interfaces = (0 until device.interfaceCount).joinToString(", ") { index ->
        val intf = device.getInterface(index)
        "${intf.interfaceClass}/${intf.interfaceSubclass}/${intf.interfaceProtocol}"
    }
    // Do not include deviceName (bus path), productName, serial number or manufacturer strings.
    return "VID:PID=%04X:%04X · interfaces=[$interfaces] · permission=$permission"
        .format(Locale.ROOT, device.vendorId, device.productId)
}

/** No scans, pairing, socket connections, service binding, root commands or radio changes. */
internal class HeadUnitDiagnostics(private val context: Context) {
    private fun text(id: Int) = context.getString(id)
    private fun unknown(failure: String? = null): String =
        if (failure == null) text(R.string.head_info_unknown)
        else context.getString(R.string.head_info_unreadable, failure)

    internal fun <T> describe(reading: HeadUnitReading<T>, format: (T) -> String): String =
        reading.value?.let(format) ?: unknown(reading.failure)

    private fun row(label: Int, read: () -> String?) =
        HeadUnitInfoRow(label, describe(readHeadUnitValue(read)) { it.ifBlank { unknown() } })

    private fun supported(value: Boolean) =
        text(if (value) R.string.head_info_supported else R.string.head_info_not_advertised)

    private fun feature(label: Int, name: String) =
        row(label) { supported(context.packageManager.hasSystemFeature(name)) }

    private fun property(name: String) = readHeadUnitValue {
        val properties = Class.forName("android.os.SystemProperties")
        (properties.getMethod("get", String::class.java).invoke(null, name) as? String)
            ?.takeIf { it.isNotBlank() }
    }

    @SuppressLint("MissingPermission")
    private fun bluetoothScanMode(adapter: BluetoothAdapter?): Int? {
        adapter ?: return null
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        return adapter.scanMode
    }

    fun collect(): HeadUnitInfoSnapshot {
        val capabilities = HeadUnitCapabilityResolver.read(context)
        val wirelessBluetoothBackend = WirelessBluetoothBackendResolver.type(context)
        val sections = listOf(
            HeadUnitInfoSection(
                R.string.head_info_platform,
                listOf(
                    row(R.string.head_info_android) {
                        "${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}"
                    },
                    row(R.string.head_info_wireless_eligibility) {
                        text(
                            when (wirelessBluetoothBackend) {
                                WirelessBluetoothBackendType.GOC -> R.string.head_info_gkui
                                WirelessBluetoothBackendType.ANDROID_RFCOMM ->
                                    R.string.head_info_android_rfcomm
                                WirelessBluetoothBackendType.UNAVAILABLE ->
                                    R.string.head_info_wireless_unavailable
                            },
                        )
                    },
                    row(R.string.head_info_ecarx) {
                        text(if (capabilities.isGkui) R.string.head_info_observed
                        else R.string.head_info_not_confirmed)
                    },
                ),
            ),
            usbSection(),
            bluetoothSection(capabilities),
            wifiSection(capabilities),
            HeadUnitInfoSection(
                R.string.head_info_build,
                listOf(
                    row(R.string.manufacturer) { "${Build.MANUFACTURER} / ${Build.BRAND}" },
                    row(R.string.model) { Build.MODEL },
                    row(R.string.head_info_device_product) { "${Build.DEVICE} / ${Build.PRODUCT}" },
                    row(R.string.head_info_board_hardware) { "${Build.BOARD} / ${Build.HARDWARE}" },
                    row(R.string.head_info_build_id) { Build.DISPLAY },
                    row(R.string.head_info_fingerprint) { Build.FINGERPRINT },
                    row(R.string.head_info_security_patch) {
                        if (Build.VERSION.SDK_INT >= 23) Build.VERSION.SECURITY_PATCH else null
                    },
                    row(R.string.head_info_abis) { Build.SUPPORTED_ABIS.joinToString(", ") },
                    row(R.string.head_info_screen) {
                        val metrics = context.resources.displayMetrics
                        "${metrics.widthPixels} × ${metrics.heightPixels} px · ${metrics.densityDpi} dpi"
                    },
                ),
            ),
        )
        return HeadUnitInfoSnapshot(
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT).format(Date()),
            sections,
        )
    }

    private fun usbSection(): HeadUnitInfoSection = HeadUnitInfoSection(
        R.string.head_info_usb,
        listOf(
            feature(R.string.head_info_usb_host, PackageManager.FEATURE_USB_HOST),
            row(R.string.head_info_usb_devices) {
                val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
                    ?: return@row null
                val devices = manager.deviceList.values
                if (devices.isEmpty()) text(R.string.head_info_no_usb)
                else devices.sortedWith(compareBy({ it.vendorId }, { it.productId })).joinToString("\n") {
                    usbDiagnosticDescriptor(it, manager.hasPermission(it))
                }
            },
            row(R.string.head_info_usb_limits) { text(R.string.head_info_usb_limits_value) },
        ),
    )

    private fun bluetoothSection(capabilities: HeadUnitCapabilities): HeadUnitInfoSection {
        val adapter = readHeadUnitValue {
            (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        }
        val state = if (adapter.value == null) HeadUnitReading<Int>(null, adapter.failure)
        else readHeadUnitValue { adapter.value.state }
        val gocState = if (capabilities.e01Diagnostics) {
            property("init.svc.gocsdk")
        } else {
            HeadUnitReading(null)
        }
        val mtkState = if (capabilities.e01Diagnostics) {
            property("init.svc.mtkbt")
        } else {
            HeadUnitReading(null)
        }
        val rows = mutableListOf(
            row(R.string.head_info_bt_mode) {
                text(headUnitBluetoothMode(gocState.value, mtkState.value, state.value).text)
            },
            HeadUnitInfoRow(R.string.head_info_bt_adapter, describe(state) {
                when (it) {
                    BluetoothAdapter.STATE_ON -> text(R.string.common_on)
                    BluetoothAdapter.STATE_OFF -> text(R.string.common_off)
                    BluetoothAdapter.STATE_TURNING_ON, BluetoothAdapter.STATE_TURNING_OFF ->
                        text(R.string.head_info_transitioning)
                    else -> unknown()
                }
            }),
            row(R.string.head_info_bt_scan_mode) {
                when (bluetoothScanMode(adapter.value)) {
                    BluetoothAdapter.SCAN_MODE_NONE -> text(R.string.head_info_bt_scan_none)
                    BluetoothAdapter.SCAN_MODE_CONNECTABLE -> text(R.string.head_info_bt_connectable)
                    BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE ->
                        text(R.string.head_info_bt_discoverable)
                    else -> null
                }
            },
        )
        if (capabilities.e01Diagnostics) {
            rows += HeadUnitInfoRow(R.string.head_info_gocsdk, describe(gocState) { it })
            rows += HeadUnitInfoRow(R.string.head_info_mtkbt, describe(mtkState) { it })
            rows += HeadUnitInfoRow(
                R.string.head_info_ro_btstack,
                describe(property("ro.btstack")) { it },
            )
            rows += row(R.string.head_info_spp_socket) {
                try {
                    val stat = Os.stat("/dev/socket/goc_spp")
                    val type = if (OsConstants.S_ISSOCK(stat.st_mode)) "socket" else "non-socket"
                    "$type · mode=${(stat.st_mode and 0x1ff).toString(8)} · " +
                        "uid=${stat.st_uid} · gid=${stat.st_gid}"
                } catch (failure: ErrnoException) {
                    if (failure.errno == OsConstants.ENOENT) {
                        text(R.string.head_info_not_observed)
                    } else {
                        throw failure
                    }
                }
            }
            rows += row(R.string.head_info_spp_listener) {
                val listening = File("/proc/net/unix").useLines { hasGocSppListener(it) }
                text(
                    if (listening) {
                        R.string.head_info_observed
                    } else {
                        R.string.head_info_not_observed
                    },
                )
            }
        }
        rows += row(R.string.head_info_bt_limits) { text(R.string.head_info_bt_limits_value) }
        return HeadUnitInfoSection(
            R.string.head_info_bluetooth,
            rows,
        )
    }

    private fun wifiSection(capabilities: HeadUnitCapabilities): HeadUnitInfoSection {
        val manager = readHeadUnitValue {
            context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        }
        val wifi = manager.value
        val rows = mutableListOf(
            row(R.string.head_info_wifi_state) {
                when (wifi?.wifiState) {
                    WifiManager.WIFI_STATE_ENABLED -> text(R.string.common_on)
                    WifiManager.WIFI_STATE_DISABLED -> text(R.string.common_off)
                    WifiManager.WIFI_STATE_ENABLING, WifiManager.WIFI_STATE_DISABLING ->
                        text(R.string.head_info_transitioning)
                    else -> unknown(manager.failure)
                }
            },
            row(R.string.head_info_wifi_5ghz) {
                wifi?.let { supported(it.is5GHzBandSupported) } ?: unknown(manager.failure)
            },
            feature(R.string.head_info_wifi_direct, PackageManager.FEATURE_WIFI_DIRECT),
        )
        if (capabilities.e01Diagnostics) {
            val ap = readHeadUnitValue { WifiApConfigurationLookup(context).read() }
            rows += row(R.string.head_info_hotspot_state) {
                if (wifi == null) return@row unknown(manager.failure)
                when (wifi.javaClass.getMethod("getWifiApState").invoke(wifi) as? Int) {
                    11 -> text(R.string.common_off)
                    13 -> text(R.string.common_on)
                    10, 12 -> text(R.string.head_info_transitioning)
                    14 -> text(R.string.head_info_failed)
                    else -> null
                }
            }
            rows += HeadUnitInfoRow(R.string.head_info_hotspot_band, describe(ap) {
                when (it.band) {
                    ManualHotspotBand.GHZ_2_4 -> "2.4 GHz"
                    ManualHotspotBand.GHZ_5 -> "5 GHz"
                    ManualHotspotBand.AUTO -> text(R.string.head_info_band_auto)
                    null -> unknown()
                }
            })
            rows += HeadUnitInfoRow(R.string.head_info_hotspot_channel, describe(ap) {
                it.channel?.toString() ?: unknown()
            })
        }
        rows += row(R.string.head_info_wifi_limits) { text(R.string.head_info_wifi_limits_value) }
        return HeadUnitInfoSection(
            R.string.head_info_wifi,
            rows,
        )
    }
}
