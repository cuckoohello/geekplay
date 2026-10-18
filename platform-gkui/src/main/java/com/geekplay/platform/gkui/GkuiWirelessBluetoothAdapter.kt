package com.geekplay.platform.gkui

import com.geekplay.network.WirelessBluetoothServiceEndpoints
import android.content.Context
import com.geekplay.network.WirelessBluetoothAdapter
import com.geekplay.network.WirelessBluetoothBackendType
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.network.WirelessBluetoothConnection
import com.geekplay.network.WirelessBluetoothConnectException
import com.geekplay.network.WirelessBluetoothDevice
import com.geekplay.network.WirelessBluetoothFailureKind
import com.geekplay.network.WirelessBluetoothHandoffResult
import com.geekplay.network.WirelessBluetoothEndpoint
import com.geekplay.network.WirelessBluetoothPeerRequirement
import com.geekplay.network.WirelessBluetoothReadiness
import com.geekplay.network.normalizeWirelessBluetoothAddress
import com.geekplay.transport.BlockingDuplexByteStream
import java.io.IOException

object GkuiWirelessBluetoothAdapterFactory : WirelessBluetoothAdapterFactory {
    override fun create(context: Context): WirelessBluetoothAdapter =
        GkuiWirelessBluetoothAdapter(
            lookup = EcarxConnectedPhoneLookup(context),
            connectEndpoint = { endpoint, address ->
                GocSppTransport.connect(
                    address,
                    when (endpoint.serviceUuid) {
                        WirelessBluetoothServiceEndpoints.ACCESSORY_CONTROL.serviceUuid ->
                            GocRfcommService.IAP2
                        WirelessBluetoothServiceEndpoints.SERIAL_PORT.serviceUuid ->
                            GocRfcommService.SERIAL_PORT
                        else -> error(
                            "GOC SPP does not support endpoint ${endpoint.serviceUuid}",
                        )
                    },
                )
            },
            profileRelease = GkuiBluetoothProfileRelease(
                ReflectiveEcarxBluetoothProfileControl.fromContext(context),
            ),
        )
}

internal class GkuiWirelessBluetoothAdapter(
    private val lookup: GkuiConnectedPhoneLookup,
    private val connectEndpoint: (
        WirelessBluetoothEndpoint,
        String,
    ) -> BlockingDuplexByteStream,
    private val profileRelease: GkuiBluetoothProfileRelease,
) : WirelessBluetoothAdapter {
    override val backend = WirelessBluetoothBackendType.PLATFORM_SPP
    override val label = "GOC SPP"

    override fun readiness(): WirelessBluetoothReadiness =
        WirelessBluetoothReadiness.READY

    override fun devices(
        timeoutMillis: Long,
        endpoint: WirelessBluetoothEndpoint,
    ): List<WirelessBluetoothDevice> {
        val devices = lookup.connectedDevices(
            timeoutMillis = timeoutMillis,
            requirement = when (endpoint.peerRequirement) {
                WirelessBluetoothPeerRequirement.ALL_AUDIO_PROFILES ->
                    GkuiConnectedPhoneRequirement.ALL_AUDIO_PROFILES
                WirelessBluetoothPeerRequirement.ANY_AUDIO_PROFILE ->
                    GkuiConnectedPhoneRequirement.ANY_AUDIO_PROFILE
            },
        )
        if (
            endpoint.peerRequirement == WirelessBluetoothPeerRequirement.ALL_AUDIO_PROFILES &&
            devices.size > 1
        ) {
            throw IOException(
                "GKUI endpoint ${endpoint.serviceUuid} requires exactly one phone " +
                    "connected to HFP and A2DP",
            )
        }
        return devices
    }

    override fun connect(
        device: WirelessBluetoothDevice,
        endpoint: WirelessBluetoothEndpoint,
    ): WirelessBluetoothConnection {
        if (endpoint.serviceUuid !in SUPPORTED_ENDPOINTS) {
            throw WirelessBluetoothConnectException(
                backend = backend,
                kind = WirelessBluetoothFailureKind.TRANSPORT_CONNECT,
                mayTryNextDevice = false,
                message = "GOC SPP does not support endpoint ${endpoint.serviceUuid}",
            )
        }
        val normalizedAddress = normalizeWirelessBluetoothAddress(device.address)
            ?: throw WirelessBluetoothConnectException(
                backend = backend,
                kind = WirelessBluetoothFailureKind.DEVICE_NOT_PAIRED,
                mayTryNextDevice = false,
                message = "Invalid Bluetooth address: ${device.address}",
            )
        if (endpoint.peerRequirement == WirelessBluetoothPeerRequirement.ANY_AUDIO_PROFILE) {
            requireConnectedAudioProfile(normalizedAddress)
        }
        val stream = try {
            connectEndpoint(endpoint, normalizedAddress)
        } catch (error: Throwable) {
            if (error is Error) throw error
            throw WirelessBluetoothConnectException(
                backend = backend,
                kind = WirelessBluetoothFailureKind.TRANSPORT_CONNECT,
                mayTryNextDevice = false,
                message = "GOC SPP connection failed for $normalizedAddress",
                cause = error,
            )
        }
        return WirelessBluetoothConnection(
            stream = stream,
            // GKUI's GOC firmware expects the selected phone in the accessory-MAC field.
            accessoryBluetoothMac = normalizedAddress,
        )
    }

    private fun requireConnectedAudioProfile(address: String) {
        val profiles = try {
            lookup.connectedAudioProfiles(PROFILE_LOOKUP_TIMEOUT_MILLIS)
        } catch (error: Throwable) {
            if (error is Error) throw error
            throw WirelessBluetoothConnectException(
                backend = backend,
                kind = WirelessBluetoothFailureKind.DEVICE_NOT_CONNECTED,
                mayTryNextDevice = false,
                message = "Could not verify GKUI audio profiles for $address",
                cause = error,
            )
        }
        val connected = profiles.mediaAddresses + profiles.phoneAddresses
        if (connected.none { it.equals(address, ignoreCase = true) }) {
            throw WirelessBluetoothConnectException(
                backend = backend,
                kind = WirelessBluetoothFailureKind.DEVICE_NOT_CONNECTED,
                mayTryNextDevice = false,
                message = "Selected phone $address is not connected to HFP or A2DP",
            )
        }
    }

    override fun completeHandoff(
        device: WirelessBluetoothDevice,
        isCancelled: () -> Boolean,
    ): WirelessBluetoothHandoffResult {
        if (isCancelled()) return WirelessBluetoothHandoffResult.Skipped("cancelled")
        val profiles = try {
            lookup.connectedAudioProfiles(PROFILE_LOOKUP_TIMEOUT_MILLIS)
        } catch (error: Exception) {
            return WirelessBluetoothHandoffResult.Skipped(
                "profile_lookup=${error.message ?: error.javaClass.simpleName}",
            )
        }
        return when (
            val result = profileRelease.release(
                selectedAddress = device.address,
                profiles = profiles,
                isCancelled = isCancelled,
            )
        ) {
            is GkuiProfileReleaseResult.Completed ->
                WirelessBluetoothHandoffResult.Completed(
                    "all_profiles apiReply=${result.apiReply}",
                )
            is GkuiProfileReleaseResult.Skipped ->
                WirelessBluetoothHandoffResult.Skipped(result.reason)
        }
    }

    override fun close() {
        lookup.close()
    }

    private companion object {
        const val PROFILE_LOOKUP_TIMEOUT_MILLIS = 3_000L
        val SUPPORTED_ENDPOINTS = setOf(
            WirelessBluetoothServiceEndpoints.ACCESSORY_CONTROL.serviceUuid,
            WirelessBluetoothServiceEndpoints.SERIAL_PORT.serviceUuid,
        )
    }
}
