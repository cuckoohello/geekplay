package com.shilapi.xcertplay

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import com.shilapi.xcertplay.host.R
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBluetoothAdapter
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowSystemProperties
import org.robolectric.util.ReflectionHelpers
import java.lang.reflect.InvocationTargetException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HeadUnitDiagnosticsTest {
    private val context by lazy { AppLanguage.ENGLISH.wrap(RuntimeEnvironment.getApplication()) }

    @Before
    fun resetGkuiPlatform() {
        removeGkuiSystemApp(RuntimeEnvironment.getApplication())
    }

    @After
    fun tearDownGkuiPlatform() {
        removeGkuiSystemApp(RuntimeEnvironment.getApplication())
    }

    @Test
    fun preservesNegativeUnknownAndDeniedReadings() {
        val diagnostics = HeadUnitDiagnostics(context)
        assertEquals("yes", diagnostics.describe(readHeadUnitValue { true }) { if (it) "yes" else "no" })
        assertEquals("no", diagnostics.describe(readHeadUnitValue { false }) { if (it) "yes" else "no" })
        assertEquals(
            context.getString(R.string.head_info_unknown),
            diagnostics.describe(readHeadUnitValue<Boolean> { null }) { it.toString() },
        )
        val denied = readHeadUnitValue<Boolean> {
            throw InvocationTargetException(SecurityException("secret phone address"))
        }
        assertNull(denied.value)
        assertEquals("SecurityException", denied.failure)
        assertEquals(
            context.getString(R.string.head_info_unreadable, "SecurityException"),
            diagnostics.describe(denied) { it.toString() },
        )
    }

    @Test
    fun classifiesOnlyObservedActiveBluetoothPaths() {
        data class Case(val goc: String?, val mtk: String?, val adapter: Int?, val expected: HeadUnitBluetoothMode)
        val cases = listOf(
            Case(null, null, null, HeadUnitBluetoothMode.UNKNOWN),
            Case("stopped", "", BluetoothAdapter.STATE_OFF, HeadUnitBluetoothMode.UNKNOWN),
            Case("", "", BluetoothAdapter.STATE_TURNING_ON, HeadUnitBluetoothMode.UNKNOWN),
            Case("running", null, null, HeadUnitBluetoothMode.VENDOR),
            Case(null, "running", BluetoothAdapter.STATE_OFF, HeadUnitBluetoothMode.VENDOR),
            Case(null, null, BluetoothAdapter.STATE_ON, HeadUnitBluetoothMode.STANDARD),
            Case("running", "", BluetoothAdapter.STATE_ON, HeadUnitBluetoothMode.BOTH),
        )
        cases.forEach {
            assertEquals(it.toString(), it.expected, headUnitBluetoothMode(it.goc, it.mtk, it.adapter))
        }
    }

    @Test
    fun requiresAnExactListeningStreamSocketInProcEvidence() {
        val listener = "abc: 00000002 00000000 00010000 0001 01 123 /dev/socket/goc_spp"
        assertTrue(hasGocSppListener(sequenceOf("Num RefCount Protocol Flags Type St Inode Path", listener)))
        assertTrue(hasGocSppListener(sequenceOf(listener.replace("/dev/socket/goc_spp", "@goc_spp"))))
        listOf(
            listener.replace("00010000", "00000000"),
            listener.replace("00010000", "invalid"),
            listener.replace("0001 01", "0002 01"),
            listener.replace("goc_spp", "goc_spp_backup"),
            "incomplete line",
        ).forEach { assertFalse(it, hasGocSppListener(sequenceOf(it))) }
        assertFalse(hasGocSppListener(emptySequence()))
    }

    @Test
    fun reportsVendorPathWhenTheStandardAdapterIsAbsent() {
        installGkuiSystemApp(RuntimeEnvironment.getApplication())
        ShadowBluetoothAdapter.setIsBluetoothSupported(false)
        ShadowSystemProperties.override("init.svc.gocsdk", "running")
        ShadowSystemProperties.override("init.svc.mtkbt", "stopped")
        val rows = HeadUnitDiagnostics(context).collect().values()
        assertEquals(context.getString(R.string.head_info_bt_vendor), rows[R.string.head_info_bt_mode])
        assertEquals(context.getString(R.string.head_info_unknown), rows[R.string.head_info_bt_adapter])
        assertEquals("running", rows[R.string.head_info_gocsdk])
        assertEquals("stopped", rows[R.string.head_info_mtkbt])
    }

    @Test
    fun isolatesMissingServicesAndPermissionFailures() {
        val denied = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getSystemService(name: String): Any? = when (name) {
                Context.WIFI_SERVICE, Context.BLUETOOTH_SERVICE -> throw SecurityException("private data")
                Context.USB_SERVICE -> null
                else -> super.getSystemService(name)
            }
        }
        val snapshot = HeadUnitDiagnostics(denied).collect()
        val rows = snapshot.values()
        assertEquals(context.getString(R.string.head_info_unknown), rows[R.string.head_info_usb_devices])
        listOf(R.string.head_info_bt_adapter, R.string.head_info_wifi_5ghz).forEach {
            assertEquals(context.getString(R.string.head_info_unreadable, "SecurityException"), rows[it])
        }
        assertEquals("9 · API 28", rows[R.string.head_info_android])
        assertFalse(snapshot.report(context).contains("private data"))
    }

    @Test
    fun reportsFiveGhzWithoutInferringHotspotSupportOrChangingRadios() {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val wifiShadow = shadowOf(wifi)
        wifiShadow.setWifiState(WifiManager.WIFI_STATE_DISABLED)
        wifiShadow.setIs5GHzBandSupported(true)
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_WIFI_DIRECT, true)
        val adapter = BluetoothAdapter.getDefaultAdapter()
        shadowOf(adapter).setState(BluetoothAdapter.STATE_OFF)
        var rows = HeadUnitDiagnostics(context).collect().values()
        assertEquals(context.getString(R.string.head_info_supported), rows[R.string.head_info_wifi_5ghz])
        assertEquals(context.getString(R.string.head_info_supported), rows[R.string.head_info_wifi_direct])
        listOf(
            R.string.head_info_gocsdk,
            R.string.head_info_mtkbt,
            R.string.head_info_ro_btstack,
            R.string.head_info_spp_socket,
            R.string.head_info_spp_listener,
            R.string.head_info_hotspot_state,
            R.string.head_info_hotspot_band,
            R.string.head_info_hotspot_channel,
        ).forEach { assertFalse(rows.containsKey(it)) }
        assertEquals(WifiManager.WIFI_STATE_DISABLED, wifi.wifiState)
        assertEquals(BluetoothAdapter.STATE_OFF, adapter.state)
        assertFalse(adapter.isDiscovering)
        wifiShadow.setIs5GHzBandSupported(false)
        rows = HeadUnitDiagnostics(context).collect().values()
        assertEquals(context.getString(R.string.head_info_not_advertised), rows[R.string.head_info_wifi_5ghz])
    }

    @Test
    fun exportsAllSectionsWithoutHotspotCredentialsOrPhoneIdentifiers() {
        ShadowBuild.setProduct("GKUI")
        installGkuiSystemApp(RuntimeEnvironment.getApplication())
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val configuration = WifiConfiguration().apply {
            SSID = "private-hotspot-name"
            preSharedKey = "private-hotspot-password"
        }
        ReflectionHelpers.setField(configuration, "apBand", 1)
        ReflectionHelpers.setField(configuration, "apChannel", 149)
        wifi.javaClass.getMethod("setWifiApConfiguration", WifiConfiguration::class.java)
            .invoke(wifi, configuration)
        val usb = Shadow.newInstanceOf(UsbDevice::class.java)
        ReflectionHelpers.setField(usb, "mName", "private-usb-path")
        ReflectionHelpers.setField(usb, "mVendorId", 0x05ac)
        ReflectionHelpers.setField(usb, "mProductId", 0x12a8)
        ReflectionHelpers.setField(usb, "mSerialNumber", "private-phone-serial")
        val intf = Shadow.newInstanceOf(UsbInterface::class.java)
        ReflectionHelpers.setField(intf, "mClass", 2)
        ReflectionHelpers.setField(intf, "mSubclass", 13)
        ReflectionHelpers.setField(intf, "mProtocol", 0)
        ReflectionHelpers.setField(usb, "mInterfaces", arrayOf(intf))
        shadowOf(context.getSystemService(Context.USB_SERVICE) as UsbManager).addOrUpdateUsbDevice(usb, false)
        val snapshot = HeadUnitDiagnostics(context).collect()
        val rows = snapshot.values()
        assertEquals("5 GHz", rows[R.string.head_info_hotspot_band])
        assertEquals("149", rows[R.string.head_info_hotspot_channel])
        assertEquals(
            "VID:PID=05AC:12A8 · interfaces=[2/13/0] · permission=false",
            rows[R.string.head_info_usb_devices],
        )
        assertEquals(context.getString(R.string.head_info_gkui), rows[R.string.head_info_wireless_eligibility])
        val report = snapshot.report(context)
        assertFalse(report.contains("private-"))
        assertTrue(report.contains(snapshot.collectedAt))
        snapshot.sections.forEach { section ->
            assertTrue(report.contains("[${context.getString(section.title)}]"))
            section.rows.forEach { assertTrue(report.contains("${context.getString(it.label)}: ${it.value}")) }
        }
        assertTrue(report.contains(context.getString(R.string.head_info_limits)))
        assertEquals(5, snapshot.sections.size)
    }

    @Test
    @Config(sdk = [23])
    fun supportsLegacyAndroidAndBothLanguages() {
        listOf(AppLanguage.ENGLISH, AppLanguage.SIMPLIFIED_CHINESE).forEach { language ->
            val localized = language.wrap(RuntimeEnvironment.getApplication())
            val snapshot = HeadUnitDiagnostics(localized).collect()
            assertEquals("6.0.1 · API 23", snapshot.values()[R.string.head_info_android])
            assertEquals(
                localized.getString(R.string.head_info_android_rfcomm),
                snapshot.values()[R.string.head_info_wireless_eligibility],
            )
            assertTrue(snapshot.report(localized).contains(localized.getString(R.string.head_info_wifi_limits_value)))
        }
    }

    private fun HeadUnitInfoSnapshot.values() =
        sections.flatMap { it.rows }.associate { it.label to it.value }
}
