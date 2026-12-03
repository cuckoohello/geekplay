package com.geekplay.platform.gkui

import android.content.Context
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import com.geekplay.platform.android.network.HeadUnitNetworkDeadline
import com.geekplay.platform.android.network.HeadUnitNetworkException
import com.geekplay.platform.android.network.HeadUnitNetworkFailureReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowWifiManager

@RunWith(RobolectricTestRunner::class)
// Current Robolectric starts at API 23, which retains the same legacy SoftAP signature.
@Config(sdk = [23], shadows = [GkuiSoftApSwitchTest.SoftApShadow::class])
class GkuiSoftApSwitchTest {
    @Test
    fun enablingUsesTheOemConfigurationWithoutReadingOrResubmittingIt() {
        val (radio, shadow) = radio()

        assertTrue(radio.setSoftApEnabled(true, HeadUnitNetworkDeadline.afterMillis(1_000)))
        assertEquals(listOf(true), shadow.requests)
        assertNull(shadow.submittedConfiguration)
        assertEquals(0, shadow.configurationReads)
        assertEquals(GkuiRadioState.ENABLED, radio.softApState())
    }

    @Test
    fun disablingAlsoLeavesTheOemConfigurationUntouched() {
        val (radio, shadow) = radio()
        shadow.apState = 13

        assertTrue(radio.setSoftApEnabled(false, HeadUnitNetworkDeadline.afterMillis(1_000)))
        assertEquals(listOf(false), shadow.requests)
        assertNull(shadow.submittedConfiguration)
        assertEquals(0, shadow.configurationReads)
        assertEquals(GkuiRadioState.DISABLED, radio.softApState())
    }

    @Test
    fun permissionFailurePreservesTheRealCauseAndItsMessage() {
        val (radio, shadow) = radio()
        val denied = SecurityException("Requires android.permission.CHANGE_NETWORK_STATE")
        shadow.failure = denied

        val error = assertThrows(HeadUnitNetworkException::class.java) {
            radio.setSoftApEnabled(true, HeadUnitNetworkDeadline.afterMillis(1_000))
        }
        assertEquals(HeadUnitNetworkFailureReason.HOTSPOT_UNAVAILABLE, error.reason)
        assertSame(denied, error.cause)
        assertTrue(error.message.orEmpty().contains("android.permission.CHANGE_NETWORK_STATE"))
    }

    @Test
    fun acceptedRequestDoesNotReplaceTheEnabledStateReadback() {
        val (radio, shadow) = radio()
        shadow.updateState = false

        assertFalse(radio.setSoftApEnabled(true, HeadUnitNetworkDeadline.afterMillis(10)))
        assertEquals(listOf(true), shadow.requests)
        assertEquals(GkuiRadioState.DISABLED, radio.softApState())
    }

    private fun radio(): Pair<ReflectiveGkuiRadioControl, SoftApShadow> {
        val context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
        return ReflectiveGkuiRadioControl(context) to Shadow.extract(manager)
    }

    @Implements(WifiManager::class)
    class SoftApShadow : ShadowWifiManager() {
        var apState = 11
        var updateState = true
        var failure: RuntimeException? = null
        var configurationReads = 0
        var submittedConfiguration: WifiConfiguration? = null
        val requests = mutableListOf<Boolean>()

        @Implementation
        fun getWifiApState(): Int = apState

        @Implementation
        public override fun getWifiApConfiguration(): WifiConfiguration {
            configurationReads++
            return WifiConfiguration()
        }

        @Implementation
        fun setWifiApEnabled(configuration: WifiConfiguration?, enabled: Boolean): Boolean {
            failure?.let { throw it }
            submittedConfiguration = configuration
            requests += enabled
            if (updateState) apState = if (enabled) 13 else 11
            return true
        }
    }
}
