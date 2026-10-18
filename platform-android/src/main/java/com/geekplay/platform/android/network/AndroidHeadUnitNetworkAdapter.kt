package com.geekplay.platform.android.network

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build

object AndroidHeadUnitNetworkAdapterFactory : HeadUnitNetworkAdapterFactory {
    override fun create(context: Context): HeadUnitNetworkAdapter =
        AndroidHeadUnitNetworkAdapter(context)
}

internal class AndroidHeadUnitNetworkAdapter(
    context: Context,
) : HeadUnitNetworkAdapter {
    override val label = "Android public network"

    private val appContext = context.applicationContext
    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    override fun readiness(mode: HeadUnitNetworkMode): HeadUnitNetworkReadiness {
        if (mode != HeadUnitNetworkMode.WIFI_DIRECT) {
            return HeadUnitNetworkReadiness.READY
        }
        val manager = wifiManager ?: return HeadUnitNetworkReadiness.READY
        return if (manager.isWifiEnabled) {
            HeadUnitNetworkReadiness.READY
        } else {
            HeadUnitNetworkReadiness.WIFI_DISABLED
        }
    }

    override fun acquire(
        request: HeadUnitNetworkRequest,
        deadline: HeadUnitNetworkDeadline,
    ): HeadUnitNetworkLease {
        val missingPermissions = AndroidNetworkPermissions.missing(appContext, request.mode)
        if (missingPermissions.isNotEmpty()) {
            throw HeadUnitNetworkException(
                HeadUnitNetworkFailureReason.PERMISSION,
                "Missing network permission: ${missingPermissions.joinToString()}",
            )
        }
        if (readiness(request.mode) == HeadUnitNetworkReadiness.WIFI_DISABLED) {
            throw HeadUnitNetworkException(
                HeadUnitNetworkFailureReason.WIFI_DISABLED,
                "Wi-Fi must be enabled before starting Wi-Fi Direct",
            )
        }
        val manager = createManager(request)
        return try {
            val timeoutMillis = deadline.remainingMillis()
            if (timeoutMillis <= 0) {
                throw HeadUnitNetworkException(
                    HeadUnitNetworkFailureReason.TIMED_OUT,
                    "Network acquisition deadline expired before startup",
                )
            }
            val info = manager.start(timeoutMillis)
            AndroidHeadUnitNetworkLease(manager, info.toEndpoint())
        } catch (error: Throwable) {
            runCatching { manager.close() }.exceptionOrNull()?.let(error::addSuppressed)
            throw error
        }
    }

    private fun createManager(request: HeadUnitNetworkRequest): WirelessHotspotManager =
        when (request.mode) {
            HeadUnitNetworkMode.WIFI_DIRECT -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && request.credentials == null) {
                    throw HeadUnitNetworkException(
                        HeadUnitNetworkFailureReason.CONFIGURATION,
                        "Wi-Fi Direct credentials are required on Android 10 and newer",
                    )
                }
                WifiP2pGroupManager(
                    context = appContext,
                    requestedCredentials = request.credentials,
                )
            }
            HeadUnitNetworkMode.LOCAL_ONLY_HOTSPOT -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                    throw HeadUnitNetworkException(
                        HeadUnitNetworkFailureReason.UNSUPPORTED,
                        "LocalOnlyHotspot requires Android 8.0 (API 26) or newer",
                    )
                }
                LocalOnlyHotspotManager(appContext)
            }
            HeadUnitNetworkMode.MANUAL_HOTSPOT -> {
                val credentials = requireNotNull(request.credentials)
                ManualHotspotManager(
                    context = appContext,
                    ssid = credentials.ssid,
                    passphrase = credentials.passphrase,
                    band = request.band,
                    channel = request.channel,
                    security = credentials.security,
                )
            }
        }
}

internal class AndroidHeadUnitNetworkLease(
    private val manager: WirelessHotspotManager,
    override val endpoint: HeadUnitNetworkEndpoint,
) : HeadUnitNetworkLease {
    private var outcome: HeadUnitNetworkRestoreOutcome? = null

    @Synchronized
    override fun isValidForReuse(deadline: HeadUnitNetworkDeadline): Boolean =
        outcome == null &&
            (manager as? WifiP2pGroupManager)?.matchesLiveGroup(endpoint, deadline) == true

    @Synchronized
    override fun hasConnectedPeer(deadline: HeadUnitNetworkDeadline): Boolean =
        outcome == null && manager.hasConnectedPeer(deadline)

    @Synchronized
    override fun close(): HeadUnitNetworkRestoreOutcome {
        outcome?.let { return it }
        val failure = try {
            manager.close()
            null
        } catch (error: Throwable) {
            HeadUnitNetworkRestoreFailure(
                resource = HeadUnitNetworkResource.NETWORK_BACKEND,
                detail = error.message ?: error.javaClass.simpleName,
            )
        }
        return HeadUnitNetworkRestoreOutcome(
            releasedResources =
                if (failure == null) {
                    setOf(HeadUnitNetworkResource.NETWORK_BACKEND)
                } else {
                    emptySet()
                },
            failures = listOfNotNull(failure),
        ).also { outcome = it }
    }
}

private fun WirelessHotspotInfo.toEndpoint(): HeadUnitNetworkEndpoint =
    HeadUnitNetworkEndpoint(
        credentials = HeadUnitWifiCredentials(
            ssid = ssid,
            passphrase = passphrase,
            security = security,
        ),
        channel = channel,
        frequencyMHz = frequencyMHz,
        bssid = bssid,
        interfaceName = interfaceName,
        hostAddress = hostAddress,
        bandLabel = bandLabel,
        backend = backend,
        peerDeviceName = peerDeviceName,
    )
