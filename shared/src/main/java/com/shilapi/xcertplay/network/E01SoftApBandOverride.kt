package com.shilapi.xcertplay.network

import android.content.Context
import com.shilapi.xcertplay.system.E01RootBridge
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver

/**
 * One-shot GKUI SoftAp 5 GHz override.
 *
 * The MediaTek netd on GE13 rewrites /data/misc/wifi/hostapd.conf each time CMD_START_AP fires. At
 * offset 0x20d58 it reads `wifi.tethering.channel` and selects `hw_mode=a` when the value is >= 15,
 * `hw_mode=g` otherwise. Setting the property to 36 and triggering an enable cycle therefore pins
 * the SoftAp to 5 GHz UNII-1 ch36 (5180 MHz) without touching the firmware.
 *
 * - If the SoftAp is already enabled on 5 GHz (channel >= 15), no action is required.
 * - If the SoftAp is enabled on 2.4 GHz, the property is set and the AP is disabled then enabled
 *   so netd re-reads the property and rewrites hostapd.conf.
 * - If the SoftAp is disabled, the property is set so the next CMD_START_AP picks the 5 GHz band.
 *
 * The previous property value is captured on first apply and restored on [close]. Non-GKUI head
 * units short-circuit to Skipped.
 */
class E01SoftApBandOverride(
    private val context: Context,
    private val executor: (String) -> E01RootBridge.Result = { E01RootBridge.execute(it) },
    private val onDiagnostic: (String) -> Unit = {},
) : AutoCloseable {
    private val isGkui =
        HeadUnitCapabilityResolver.read(context.applicationContext).isGkui
    private var previousPropertyValue: String? = null
    private var applied = false

    sealed class BandResult {
        data object Skipped : BandResult()
        data object AlreadyFiveGhz : BandResult()
        data object AppliedWithoutRestart : BandResult()
        data object AppliedWithRestart : BandResult()
        data class Failed(val reason: String) : BandResult()
    }

    fun applyFiveGhz(apControl: WifiApConfigurationLookup): BandResult {
        if (!isGkui) {
            onDiagnostic("softap-5g override skipped: non-GKUI platform")
            return BandResult.Skipped
        }
        val previous = readProperty()
            ?: return BandResult.Failed("could not read current tethering channel property")
        if (previousPropertyValue == null) previousPropertyValue = previous
        val state = readCurrentApState()
        val targetChannel = TARGET_CHANNEL_FIVE_GHZ
        return when (state) {
            is CurrentApState.FiveGhz -> {
                onDiagnostic(
                    "softap-5g override: already on 5 GHz (channel=${state.channel}); no action",
                )
                applied = true
                BandResult.AlreadyFiveGhz
            }
            is CurrentApState.TwoFourGhz -> {
                if (!writeProperty(targetChannel.toString())) {
                    return BandResult.Failed("setprop wifi.tethering.channel failed")
                }
                if (!apControl.ensureDisabled()) {
                    return BandResult.Failed("could not disable SoftAp for band switch")
                }
                if (!apControl.ensureEnabled()) {
                    return BandResult.Failed("could not re-enable SoftAp after band switch")
                }
                applied = true
                onDiagnostic(
                    "softap-5g override: restarted SoftAp to switch to channel $targetChannel",
                )
                BandResult.AppliedWithRestart
            }
            CurrentApState.Disabled -> {
                if (!writeProperty(targetChannel.toString())) {
                    return BandResult.Failed("setprop wifi.tethering.channel failed")
                }
                applied = true
                onDiagnostic(
                    "softap-5g override: property armed; next CMD_START_AP uses channel $targetChannel",
                )
                BandResult.AppliedWithoutRestart
            }
            CurrentApState.Unknown -> BandResult.Failed("could not inspect hostapd.conf")
        }
    }

    override fun close() {
        if (!isGkui || !applied) return
        val previous = previousPropertyValue
        previousPropertyValue = null
        applied = false
        if (previous == null) return
        if (writeProperty(previous)) {
            onDiagnostic("softap-5g override: restored wifi.tethering.channel=$previous")
        } else {
            onDiagnostic("softap-5g override: failed to restore wifi.tethering.channel")
        }
    }

    sealed class VerifyResult {
        data object Supported : VerifyResult()
        data object NotGkui : VerifyResult()
        data class Failed(val reason: String) : VerifyResult()
    }

    /**
     * Non-destructive check that the Root bridge, getprop/setprop, and the hostapd.conf path all
     * work. Reads the current property, writes it back to itself (a no-op from the hostapd
     * perspective) and tries to read hostapd.conf. Returns [VerifyResult.Supported] when the full
     * round-trip succeeds. Does not change the SoftAp band.
     */
    fun verify(): VerifyResult {
        if (!isGkui) return VerifyResult.NotGkui
        val current = readProperty() ?: return VerifyResult.Failed("getprop failed")
        if (!writeProperty(current)) {
            return VerifyResult.Failed("setprop failed")
        }
        when (val result = executor("/system/bin/cat $HOSTAPD_CONF")) {
            is E01RootBridge.Result.Success -> {}
            is E01RootBridge.Result.CommandFailed -> {}
            else -> return VerifyResult.Failed("hostapd.conf unreadable: $result")
        }
        return VerifyResult.Supported
    }

    private fun readProperty(): String? =
        when (val result = executor("/system/bin/getprop $PROPERTY_NAME")) {
            is E01RootBridge.Result.Success -> result.output.trim()
            else -> {
                onDiagnostic("softap-5g override: getprop failed: $result")
                null
            }
        }

    private fun writeProperty(value: String): Boolean =
        when (val result = executor("/system/bin/setprop $PROPERTY_NAME $value")) {
            is E01RootBridge.Result.Success -> true
            else -> {
                onDiagnostic("softap-5g override: setprop $value failed: $result")
                false
            }
        }

    private fun readCurrentApState(): CurrentApState {
        val result = executor("/system/bin/cat $HOSTAPD_CONF")
        val text = when (result) {
            is E01RootBridge.Result.Success -> result.output
            is E01RootBridge.Result.CommandFailed -> return CurrentApState.Disabled
            else -> {
                onDiagnostic("softap-5g override: cat hostapd.conf failed: $result")
                return CurrentApState.Unknown
            }
        }
        val channel = parseChannel(text) ?: return CurrentApState.Disabled
        return if (channel >= FIVE_GHZ_CHANNEL_THRESHOLD) {
            CurrentApState.FiveGhz(channel)
        } else {
            CurrentApState.TwoFourGhz(channel)
        }
    }

    private sealed class CurrentApState {
        data object Disabled : CurrentApState()
        data object Unknown : CurrentApState()
        data class TwoFourGhz(val channel: Int) : CurrentApState()
        data class FiveGhz(val channel: Int) : CurrentApState()
    }

    internal companion object {
        internal const val PROPERTY_NAME = "wifi.tethering.channel"
        internal const val HOSTAPD_CONF = "/data/misc/wifi/hostapd.conf"
        internal const val TARGET_CHANNEL_FIVE_GHZ = 36
        internal const val FIVE_GHZ_CHANNEL_THRESHOLD = 15

        internal fun parseChannel(hostapdConf: String): Int? {
            for (raw in hostapdConf.lineSequence()) {
                val line = raw.trim()
                if (line.startsWith("#")) continue
                if (!line.startsWith("channel=")) continue
                return line.substringAfter("channel=").trim().toIntOrNull()
            }
            return null
        }
    }
}
