package com.geekplay

import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.Intent
import com.geekplay.application.ProjectionPhase
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class WirelessProjectionAutoStartPolicyTest {
    @Test
    fun centralDecisionRequiresIdleExactMethodAndProtocolPolicyApproval() {
        assertEquals(
            CarPlayConnectionMethods.WIRELESS,
            decision(
                method = CarPlayConnectionMethods.WIRELESS,
                policyMethod = CarPlayConnectionMethods.WIRELESS,
                allowed = true,
            ),
        )
        assertEquals(
            null,
            decision(
                method = CarPlayConnectionMethods.WIRELESS,
                policyMethod = CarPlayConnectionMethods.WIRELESS,
                allowed = false,
            ),
        )
        assertEquals(
            null,
            decision(
                method = CarPlayConnectionMethods.USB,
                policyMethod = CarPlayConnectionMethods.WIRELESS,
                allowed = true,
            ),
        )
        ProjectionPhase.entries.filterNot { it == ProjectionPhase.IDLE }.forEach { phase ->
            assertEquals(
                null,
                decision(
                    phase = phase,
                    method = CarPlayConnectionMethods.WIRELESS,
                    policyMethod = CarPlayConnectionMethods.WIRELESS,
                    allowed = true,
                ),
            )
        }
    }

    @Test
    fun registeredCarLifePolicyIsScopedToWifiDirectRatherThanPassiveHotspot() {
        assertEquals(
            CarLifeConnectionMethods.WIFI_DIRECT,
            decision(
                method = CarLifeConnectionMethods.WIFI_DIRECT,
                policyMethod = CarLifeConnectionMethods.WIFI_DIRECT,
                allowed = true,
            ),
        )
        assertEquals(
            null,
            decision(
                method = CarLifeConnectionMethods.HOTSPOT,
                policyMethod = CarLifeConnectionMethods.WIFI_DIRECT,
                allowed = true,
            ),
        )
    }

    @Test
    fun unavailableFutureProtocolNeverAutoStartsAnExistingIntegration() {
        assertEquals(
            null,
            decision(
                method = ConnectionMethodKey(
                    ProtocolId("android-auto"),
                    ConnectionMethodId("wifi-direct"),
                ),
                policyMethod = CarPlayConnectionMethods.WIRELESS,
                allowed = true,
            ),
        )
    }

    @Test
    fun androidReceiverAcceptsOnlyConnectedEvents() {
        assertTrue(
            isAndroidBluetoothConnected(Intent(BluetoothDevice.ACTION_ACL_CONNECTED)),
        )
        assertTrue(
            isAndroidBluetoothConnected(
                Intent(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED).putExtra(
                    BluetoothProfile.EXTRA_STATE,
                    BluetoothProfile.STATE_CONNECTED,
                ),
            ),
        )
        assertFalse(
            isAndroidBluetoothConnected(
                Intent(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED).putExtra(
                    BluetoothProfile.EXTRA_STATE,
                    BluetoothProfile.STATE_DISCONNECTED,
                ),
            ),
        )
        assertFalse(
            isAndroidBluetoothConnected(Intent(BluetoothDevice.ACTION_BOND_STATE_CHANGED)),
        )
    }

    private fun decision(
        phase: ProjectionPhase = ProjectionPhase.IDLE,
        method: ConnectionMethodKey,
        policyMethod: ConnectionMethodKey,
        allowed: Boolean,
    ): ConnectionMethodKey? =
        wirelessProjectionAutoStartDecision(
            phase = phase,
            selectedMethod = method,
            policyMethod = policyMethod,
            policyAllowsStart = allowed,
        )
}
