package com.shilapi.xcertplay.carlife

import android.content.Context
import android.util.Log
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.network.GkuiLegacySoftApManager
import com.shilapi.xcertplay.network.WifiApConfigurationLookup
import com.shilapi.xcertplay.network.WirelessHotspotInfo
import com.shilapi.xcertplay.network.WirelessNetworkReadiness
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode

internal interface CarLifeHotspotSession : AutoCloseable {
    fun prepare(timeoutMillis: Long): WirelessHotspotInfo
    fun isReady(): Boolean
}

internal fun interface CarLifeHotspotSessionFactory {
    fun create(context: Context): CarLifeHotspotSession
}

internal object GkuiCarLifeHotspotSessionFactory : CarLifeHotspotSessionFactory {
    override fun create(context: Context): CarLifeHotspotSession =
        GkuiCarLifeHotspotSession(context.applicationContext)
}

private class GkuiCarLifeHotspotSession(
    private val context: Context,
) : CarLifeHotspotSession {
    private val manager = GkuiLegacySoftApManager(
        context = context,
        fallbackSsid = AirPlayPersistence.loadManualHotspotSsid(context),
        fallbackPassphrase = AirPlayPersistence.loadManualHotspotPassphrase(context),
        fallbackBand = AirPlayPersistence.loadManualHotspotBand(context),
        fallbackChannel = AirPlayPersistence.loadManualHotspotChannel(context),
        fallbackSecurity = AirPlayPersistence.loadManualHotspotSecurity(context),
        onDiagnostic = { Log.d(TAG, it) },
    )

    override fun prepare(timeoutMillis: Long): WirelessHotspotInfo =
        manager.start(timeoutMillis)

    override fun isReady(): Boolean =
        WifiApConfigurationLookup(context).isEnabled() &&
            WirelessNetworkReadiness.observe(
                context,
                WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            ).ready == true

    override fun close() {
        manager.close()
    }

    private companion object {
        const val TAG = "geekplay-carlife"
    }
}
