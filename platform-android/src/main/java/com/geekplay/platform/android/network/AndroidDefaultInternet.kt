package com.geekplay.platform.android.network

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.Closeable

/** Passive signals for ordinary Internet requests; does not request or bind a network. */
class AndroidDefaultInternet(context: Context) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    fun hasRoute(): Boolean =
        if (Build.VERSION.SDK_INT >= 24) {
            manager.activeNetwork?.let(manager::getNetworkCapabilities)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        } else {
            manager.activeNetworkInfo?.isConnected == true
        }

    @Suppress("DEPRECATION")
    fun observe(onOpportunity: () -> Unit): Closeable {
        if (Build.VERSION.SDK_INT >= 24) return observeDefaultNetwork(onOpportunity)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!isInitialStickyBroadcast && hasRoute()) onOpportunity()
            }
        }
        app.registerReceiver(receiver, IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION))
        return Closeable { app.unregisterReceiver(receiver) }
    }

    @RequiresApi(24)
    private fun observeDefaultNetwork(onOpportunity: () -> Unit): Closeable {
        var current = manager.activeNetwork
        var readiness = internetReadiness(current?.let(manager::getNetworkCapabilities))
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (network != current) {
                    current = network
                    readiness = 0
                    if (Build.VERSION.SDK_INT < 26) onOpportunity()
                }
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                if (network != current) return
                val next = internetReadiness(capabilities)
                val improved = next > readiness
                readiness = next
                if (improved) onOpportunity()
            }

            override fun onLost(network: Network) {
                if (network == current) {
                    current = null
                    readiness = 0
                }
            }
        }
        manager.registerDefaultNetworkCallback(callback)
        return Closeable { manager.unregisterNetworkCallback(callback) }
    }

    @RequiresApi(23)
    private fun internetReadiness(capabilities: NetworkCapabilities?): Int = when {
        capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) != true -> 0
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> 2
        else -> 1
    }
}
