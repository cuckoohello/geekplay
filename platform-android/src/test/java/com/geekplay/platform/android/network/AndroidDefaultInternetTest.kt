package com.geekplay.platform.android.network

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo

@RunWith(RobolectricTestRunner::class)
class AndroidDefaultInternetTest {
    @Suppress("DEPRECATION")
    @Test
    @Config(sdk = [23])
    fun legacyConnectivityChangeCanSignalAnotherWifiWithoutAnIntermediateDisconnect() {
        val context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        fun connectedWifi() = ShadowNetworkInfo.newInstance(
            NetworkInfo.DetailedState.CONNECTED, ConnectivityManager.TYPE_WIFI, 0, true, true,
        )
        val shadow = shadowOf(manager)
        shadow.setActiveNetworkInfo(connectedWifi())
        var signals = 0
        val observation = AndroidDefaultInternet(context).observe { signals++ }

        shadow.setActiveNetworkInfo(connectedWifi())
        context.sendBroadcast(Intent(ConnectivityManager.CONNECTIVITY_ACTION))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, signals)

        observation.close()
        context.sendBroadcast(Intent(ConnectivityManager.CONNECTIVITY_ACTION))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, signals)
    }

    @Test
    @Config(sdk = [28])
    fun validatesTheSameDefaultNetworkWithoutTreatingDuplicateCallbacksAsNewOpportunities() {
        val context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = requireNotNull(manager.activeNetwork)
        val capabilities = ShadowNetworkCapabilities.newInstance()
        val shadow = shadowOf(manager)
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadow.setNetworkCapabilities(network, capabilities)

        var signals = 0
        val observation = AndroidDefaultInternet(context).observe { signals++ }
        val callback = shadow.networkCallbacks.single()
        callback.onCapabilitiesChanged(network, capabilities)
        assertEquals(0, signals)

        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        callback.onCapabilitiesChanged(network, capabilities)
        callback.onCapabilitiesChanged(network, capabilities)
        assertEquals(1, signals)
        observation.close()
        assertEquals(0, shadow.networkCallbacks.size)
    }
}
