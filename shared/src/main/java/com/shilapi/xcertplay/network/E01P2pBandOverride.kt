package com.shilapi.xcertplay.network

import android.content.Context
import com.shilapi.xcertplay.system.E01RootBridge
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver

/**
 * One-shot GKUI Wi-Fi Direct 5 GHz override.
 *
 * On GE13 the wpa_supplicant p2p0 interface drives Wi-Fi P2P. Sending `P2P_SET` runtime commands
 * via `wpa_cli -g /data/misc/wifi/sockets/wpa_wlan0 -i p2p0` configures the GO frequency without
 * patching the firmware or editing /system. Under regulatory domain CN only UNII-1 (5180-5240 MHz)
 * is enabled, so disallowing 2.4 GHz and UNII-2/UNII-3 forces the next GO instance onto 5180 MHz
 * (channel 36).
 *
 * - `country CN` pins the regulatory domain.
 * - `disallow_freq 2412-2484,5250-6000` prunes 2.4 GHz and UNII-2/UNII-3 so the daemon can only
 *   pick UNII-1 channels.
 * - `listen_channel 1` keeps the social channel in 2.4 GHz so negotiation still works.
 *
 * On [close] the disallow_freq is cleared so subsequent Wi-Fi Direct sessions can pick any
 * supported band. Non-GKUI head units short-circuit to a no-op.
 */
class E01P2pBandOverride(
    private val context: Context,
    private val executor: (String) -> E01RootBridge.Result = { E01RootBridge.execute(it) },
    private val onDiagnostic: (String) -> Unit = {},
) : AutoCloseable {
    private val isGkui =
        HeadUnitCapabilityResolver.read(context.applicationContext).isGkui
    private var applied = false

    fun applyFiveGhz(): Boolean {
        if (!isGkui) {
            onDiagnostic("p2p-5g override skipped: non-GKUI platform")
            return false
        }
        for (command in APPLY_COMMANDS) {
            if (!executeWpaCli(command, "apply")) return false
        }
        applied = true
        onDiagnostic("p2p-5g override: constrained Wi-Fi Direct to UNII-1 (ch36)")
        return true
    }

    override fun close() {
        if (!isGkui || !applied) return
        applied = false
        if (executeWpaCli(REVERT_COMMAND, "revert")) {
            onDiagnostic("p2p-5g override: cleared disallow_freq")
        }
    }

    sealed class VerifyResult {
        data object Supported : VerifyResult()
        data object NotGkui : VerifyResult()
        data class Failed(val reason: String) : VerifyResult()
    }

    /**
     * Non-destructive check that `wpa_cli` can reach the p2p0 control socket. Sends a `PING`
     * command and expects a `PONG` reply via the Root bridge. The command does not change any
     * supplicant state.
     */
    fun verify(): VerifyResult {
        if (!isGkui) return VerifyResult.NotGkui
        return when (val result = executor("$WPA_CLI_PREFIX PING")) {
            is E01RootBridge.Result.Success ->
                if (result.output.contains("PONG")) VerifyResult.Supported
                else VerifyResult.Failed("wpa_cli PING returned: ${result.output.trim()}")
            else -> VerifyResult.Failed("wpa_cli PING failed: $result")
        }
    }

    private fun executeWpaCli(payload: String, phase: String): Boolean {
        val command = "$WPA_CLI_PREFIX $payload"
        return when (val result = executor(command)) {
            is E01RootBridge.Result.Success -> true
            else -> {
                onDiagnostic("p2p-5g override $phase failed ($payload): $result")
                false
            }
        }
    }

    internal companion object {
        internal const val WPA_CLI_PREFIX =
            "/system/bin/wpa_cli -g /data/misc/wifi/sockets/wpa_wlan0 -i p2p0"
        internal val APPLY_COMMANDS = listOf(
            "P2P_SET country CN",
            "P2P_SET disallow_freq 2412-2484,5250-6000",
            "P2P_SET listen_channel 1",
        )
        internal const val REVERT_COMMAND = "P2P_SET disallow_freq \"\""
    }
}
