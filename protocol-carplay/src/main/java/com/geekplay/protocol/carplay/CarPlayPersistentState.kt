package com.geekplay.protocol.carplay

import android.content.Context
import android.content.SharedPreferences
import com.geekplay.airplay.AirPlayIdentity
import com.geekplay.airplay.PairingStore
import com.geekplay.platform.android.network.HeadUnitNetworkRequest
import com.geekplay.transport.LockdownPairRecord
import java.security.MessageDigest

internal class CarPlayPersistentState(context: Context) {
    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun prefersWirelessIpv4(request: HeadUnitNetworkRequest): Boolean =
        preferences.getString("$IPV4_PREFERENCE_PREFIX${request.mode.name}", null) == request.preferenceFingerprint()

    fun rememberWirelessIpv4(request: HeadUnitNetworkRequest) {
        val key = "$IPV4_PREFERENCE_PREFIX${request.mode.name}"
        val fingerprint = request.preferenceFingerprint()
        if (preferences.getString(key, null) != fingerprint) {
            preferences.edit().putString(key, fingerprint).apply()
        }
    }

    private fun HeadUnitNetworkRequest.preferenceFingerprint(): String {
        val fields = listOf(band.name, channel.toString(), credentials?.ssid.orEmpty(),
            credentials?.security?.name.orEmpty(), credentials?.passphrase.orEmpty())
        return MessageDigest.getInstance("SHA-256")
            .digest(fields.joinToString("\u0000").toByteArray(Charsets.UTF_8)).toHex()
    }

    fun loadIdentity(): AirPlayIdentity {
        val restored = runCatching {
            val privateKey = preferences.getString(KEY_IDENTITY_PRIVATE, null)
                ?: return@runCatching null
            val publicKey = preferences.getString(KEY_IDENTITY_PUBLIC, null)
                ?: return@runCatching null
            val pairingId = preferences.getString(KEY_PAIRING_ID, null)
                ?: return@runCatching null
            AirPlayIdentity(
                privateKey = privateKey.decodeHex(),
                publicKey = publicKey.decodeHex(),
                pairingId = pairingId,
            )
        }.getOrNull()
        if (restored != null) return restored

        return AirPlayIdentity.generate().also { identity ->
            preferences.edit()
                .putString(KEY_IDENTITY_PRIVATE, identity.privateKey.toHex())
                .putString(KEY_IDENTITY_PUBLIC, identity.publicKey.toHex())
                .putString(KEY_PAIRING_ID, identity.pairingId)
                .apply()
        }
    }

    fun loadPairings(): PairingStore {
        val store = PairingStore(::savePairing)
        for (identifier in pairingIds()) {
            val encodedKey = preferences.getString("$PAIRING_KEY_PREFIX$identifier", null) ?: continue
            runCatching { encodedKey.decodeHex() }
                .getOrNull()
                ?.let { key -> store.save(identifier, key) }
        }
        return store
    }

    fun hasPairings(): Boolean = pairingIds().any { identifier ->
        preferences.getString("$PAIRING_KEY_PREFIX$identifier", null)
            ?.let { encoded -> runCatching { encoded.decodeHex() }.getOrNull() }
            ?.isNotEmpty() == true
    }

    fun loadLockdownRecord(): LockdownPairRecord? {
        val hostId = preferences.getString(KEY_LOCKDOWN_HOST_ID, null) ?: return null
        val systemBuid = preferences.getString(KEY_LOCKDOWN_SYSTEM_BUID, null) ?: return null
        val wifiMac = preferences.getString(KEY_LOCKDOWN_WIFI_MAC, null) ?: return null
        val devicePublic = preferences.getString(KEY_LOCKDOWN_DEVICE_PUBLIC, null) ?: return null
        val deviceCert = preferences.getString(KEY_LOCKDOWN_DEVICE_CERT, null) ?: return null
        val hostPrivate = preferences.getString(KEY_LOCKDOWN_HOST_PRIVATE, null) ?: return null
        val hostCert = preferences.getString(KEY_LOCKDOWN_HOST_CERT, null) ?: return null
        val rootPrivate = preferences.getString(KEY_LOCKDOWN_ROOT_PRIVATE, null) ?: return null
        val rootCert = preferences.getString(KEY_LOCKDOWN_ROOT_CERT, null) ?: return null
        return runCatching {
            LockdownPairRecord.restore(
                hostId = hostId,
                systemBuid = systemBuid,
                wifiMacAddress = wifiMac,
                devicePublicKeyPem = devicePublic.decodeHex(),
                deviceCertificatePem = deviceCert.decodeHex(),
                hostPrivateKeyPem = hostPrivate.decodeHex(),
                hostCertificatePem = hostCert.decodeHex(),
                rootPrivateKeyPem = rootPrivate.decodeHex(),
                rootCertificatePem = rootCert.decodeHex(),
            )
        }.getOrNull()
    }

    fun saveLockdownRecord(record: LockdownPairRecord) {
        preferences.edit()
            .putString(KEY_LOCKDOWN_HOST_ID, record.hostId)
            .putString(KEY_LOCKDOWN_SYSTEM_BUID, record.systemBuid)
            .putString(KEY_LOCKDOWN_WIFI_MAC, record.wifiMacAddress)
            .putString(KEY_LOCKDOWN_DEVICE_PUBLIC, record.devicePublicKeyPem.toHex())
            .putString(KEY_LOCKDOWN_DEVICE_CERT, record.deviceCertificatePem.toHex())
            .putString(KEY_LOCKDOWN_HOST_PRIVATE, record.hostPrivateKeyPem.toHex())
            .putString(KEY_LOCKDOWN_HOST_CERT, record.hostCertificatePem.toHex())
            .putString(KEY_LOCKDOWN_ROOT_PRIVATE, record.rootPrivateKeyPem.toHex())
            .putString(KEY_LOCKDOWN_ROOT_CERT, record.rootCertificatePem.toHex())
            .apply()
    }

    fun clearLockdownRecord() {
        preferences.edit()
            .remove(KEY_LOCKDOWN_HOST_ID)
            .remove(KEY_LOCKDOWN_SYSTEM_BUID)
            .remove(KEY_LOCKDOWN_WIFI_MAC)
            .remove(KEY_LOCKDOWN_DEVICE_PUBLIC)
            .remove(KEY_LOCKDOWN_DEVICE_CERT)
            .remove(KEY_LOCKDOWN_HOST_PRIVATE)
            .remove(KEY_LOCKDOWN_HOST_CERT)
            .remove(KEY_LOCKDOWN_ROOT_PRIVATE)
            .remove(KEY_LOCKDOWN_ROOT_CERT)
            .apply()
    }

    private fun savePairing(identifier: String, longTermPublicKey: ByteArray) {
        val identifiers =
            preferences.getStringSet(KEY_PAIRING_IDS, emptySet()).orEmpty().toMutableSet()
        identifiers.add(identifier)
        preferences.edit()
            .putString("$PAIRING_KEY_PREFIX$identifier", longTermPublicKey.toHex())
            .putStringSet(KEY_PAIRING_IDS, identifiers)
            .apply()
    }

    private fun pairingIds(): Set<String> =
        preferences.getStringSet(KEY_PAIRING_IDS, emptySet()).orEmpty()

    private fun ByteArray.toHex(): String =
        joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }

    private fun String.decodeHex(): ByteArray {
        require(length % 2 == 0) { "hex string must have even length" }
        return ByteArray(length / 2) { index ->
            substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }

    private companion object {
        const val PREFERENCES_NAME = "geekplay_v1_carplay_pairing"
        const val IPV4_PREFERENCE_PREFIX = "wireless_ipv4."
        const val KEY_IDENTITY_PRIVATE = "identity_private"
        const val KEY_IDENTITY_PUBLIC = "identity_public"
        const val KEY_PAIRING_ID = "pairing_id"
        const val KEY_PAIRING_IDS = "pairing_ids"
        const val PAIRING_KEY_PREFIX = "pairing."
        const val KEY_LOCKDOWN_HOST_ID = "lockdown_host_id"
        const val KEY_LOCKDOWN_SYSTEM_BUID = "lockdown_system_buid"
        const val KEY_LOCKDOWN_WIFI_MAC = "lockdown_wifi_mac"
        const val KEY_LOCKDOWN_DEVICE_PUBLIC = "lockdown_device_public"
        const val KEY_LOCKDOWN_DEVICE_CERT = "lockdown_device_cert"
        const val KEY_LOCKDOWN_HOST_PRIVATE = "lockdown_host_private"
        const val KEY_LOCKDOWN_HOST_CERT = "lockdown_host_cert"
        const val KEY_LOCKDOWN_ROOT_PRIVATE = "lockdown_root_private"
        const val KEY_LOCKDOWN_ROOT_CERT = "lockdown_root_cert"
    }
}
