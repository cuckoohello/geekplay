package com.shilapi.xcertplay.network

import android.content.Context
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.TimeUnit

/**
 * Maps the audio routes advertised to an iPhone onto the GE13 Bluetooth profiles that may be
 * released after its wireless iAP2 tunnel is ready.
 *
 * The ECARX public adapter exposes HFP+A2DP together and A2DP separately. Its public HFP-only
 * method is a no-op on GE13, so that combination remains an explicit unsupported capability.
 */
internal enum class GkuiBluetoothProfileReleaseAction {
    NONE,
    A2DP_ONLY,
    HFP_AND_A2DP,
    UNSUPPORTED_HFP_ONLY,
}

internal object GkuiBluetoothProfileReleasePolicy {
    fun resolve(
        mediaUsesCarPlay: Boolean,
        phoneUsesCarPlay: Boolean,
    ): GkuiBluetoothProfileReleaseAction = when {
        mediaUsesCarPlay && phoneUsesCarPlay ->
            GkuiBluetoothProfileReleaseAction.HFP_AND_A2DP
        mediaUsesCarPlay ->
            GkuiBluetoothProfileReleaseAction.A2DP_ONLY
        phoneUsesCarPlay ->
            GkuiBluetoothProfileReleaseAction.UNSUPPORTED_HFP_ONLY
        else ->
            GkuiBluetoothProfileReleaseAction.NONE
    }
}

internal sealed class GkuiBluetoothProfileReleaseResult {
    data object NotRequired : GkuiBluetoothProfileReleaseResult()
    data object UnsupportedHfpOnly : GkuiBluetoothProfileReleaseResult()

    data class InvalidSelectedAddress(
        val address: String,
    ) : GkuiBluetoothProfileReleaseResult()

    data class TargetProfileUnavailable(
        val action: GkuiBluetoothProfileReleaseAction,
        val address: String,
    ) : GkuiBluetoothProfileReleaseResult()

    data class ServiceUnavailable(
        val action: GkuiBluetoothProfileReleaseAction,
    ) : GkuiBluetoothProfileReleaseResult()

    data class CommandInvoked(
        val action: GkuiBluetoothProfileReleaseAction,
        val apiReply: String,
    ) : GkuiBluetoothProfileReleaseResult()

    data class ApiFailure(
        val action: GkuiBluetoothProfileReleaseAction,
        val reason: String,
    ) : GkuiBluetoothProfileReleaseResult()

    fun diagnosticSummary(): String = when (this) {
        NotRequired -> "not_required"
        UnsupportedHfpOnly -> "unsupported_hfp_only"
        is InvalidSelectedAddress -> "invalid_selected_address=$address"
        is TargetProfileUnavailable ->
            "target_profile_unavailable action=${action.name.lowercase()} address=$address"
        is ServiceUnavailable -> "service_unavailable action=${action.name.lowercase()}"
        is CommandInvoked ->
            "command_invoked action=${action.name.lowercase()} apiReply=$apiReply"
        is ApiFailure -> "api_failure action=${action.name.lowercase()} reason=$reason"
    }
}

/**
 * Narrow testable surface over the public ECARX adapter. A command invocation is successful for
 * handoff purposes even when the vendor API replies with `false` or `0`; those replies are only
 * recorded for diagnostics.
 */
internal interface EcarxBluetoothProfileControl {
    fun awaitBluetoothServiceReady(timeoutMillis: Long): Boolean

    fun disconnectAllProfiles(): Any?

    fun disconnectA2dp(address: String): Any?
}

internal class GkuiBluetoothProfileReleaseExecutor(
    private val control: EcarxBluetoothProfileControl,
) {
    fun execute(
        action: GkuiBluetoothProfileReleaseAction,
        selectedAddress: String,
        profiles: BluetoothAudioProfileSnapshot,
    ): GkuiBluetoothProfileReleaseResult {
        when (action) {
            GkuiBluetoothProfileReleaseAction.NONE ->
                return GkuiBluetoothProfileReleaseResult.NotRequired
            GkuiBluetoothProfileReleaseAction.UNSUPPORTED_HFP_ONLY ->
                return GkuiBluetoothProfileReleaseResult.UnsupportedHfpOnly
            GkuiBluetoothProfileReleaseAction.A2DP_ONLY,
            GkuiBluetoothProfileReleaseAction.HFP_AND_A2DP -> Unit
        }
        if (profiles.backend != WirelessBluetoothBackendType.GOC) {
            return GkuiBluetoothProfileReleaseResult.TargetProfileUnavailable(
                action = action,
                address = selectedAddress,
            )
        }
        val address = normalizeWirelessBluetoothAddress(selectedAddress)
            ?: return GkuiBluetoothProfileReleaseResult.InvalidSelectedAddress(selectedAddress)
        val mediaAddresses = profiles.mediaAddresses
            .mapNotNullTo(linkedSetOf(), ::normalizeWirelessBluetoothAddress)
        val phoneAddresses = profiles.phoneAddresses
            .mapNotNullTo(linkedSetOf(), ::normalizeWirelessBluetoothAddress)
        val targetHasRequiredProfiles = when (action) {
            GkuiBluetoothProfileReleaseAction.A2DP_ONLY -> address in mediaAddresses
            GkuiBluetoothProfileReleaseAction.HFP_AND_A2DP ->
                address in mediaAddresses && address in phoneAddresses
            GkuiBluetoothProfileReleaseAction.NONE,
            GkuiBluetoothProfileReleaseAction.UNSUPPORTED_HFP_ONLY -> false
        }
        if (!targetHasRequiredProfiles) {
            return GkuiBluetoothProfileReleaseResult.TargetProfileUnavailable(action, address)
        }
        return try {
            if (!control.awaitBluetoothServiceReady(SERVICE_READY_TIMEOUT_MILLIS)) {
                GkuiBluetoothProfileReleaseResult.ServiceUnavailable(action)
            } else {
                val reply = when (action) {
                    GkuiBluetoothProfileReleaseAction.A2DP_ONLY ->
                        control.disconnectA2dp(address)
                    GkuiBluetoothProfileReleaseAction.HFP_AND_A2DP ->
                        control.disconnectAllProfiles()
                    GkuiBluetoothProfileReleaseAction.NONE,
                    GkuiBluetoothProfileReleaseAction.UNSUPPORTED_HFP_ONLY -> error("handled above")
                }
                GkuiBluetoothProfileReleaseResult.CommandInvoked(
                    action = action,
                    apiReply = reply?.toString() ?: "null",
                )
            }
        } catch (error: Exception) {
            GkuiBluetoothProfileReleaseResult.ApiFailure(
                action = action,
                reason = error.message ?: error.javaClass.simpleName,
            )
        }
    }

    private companion object {
        const val SERVICE_READY_TIMEOUT_MILLIS = 3_000L
    }
}

/**
 * Runtime-only ECARX adapter bridge. The adapter is a framework jar on GE13, so the APK must not
 * link it at build time. Reflection still calls the public `Bt` API, never the GOC serial protocol.
 */
internal class ReflectiveEcarxBluetoothProfileControl(
    private val createBt: () -> Any,
    private val nowNanos: () -> Long = System::nanoTime,
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
) : EcarxBluetoothProfileControl {
    private val bt: Any by lazy(LazyThreadSafetyMode.NONE) { createBt() }

    override fun awaitBluetoothServiceReady(timeoutMillis: Long): Boolean {
        require(timeoutMillis >= 0) { "timeoutMillis must not be negative" }
        val settings = invoke(bt, "getBtSettings")
            ?: throw IllegalStateException("ECARX Bt.getBtSettings returned null")
        val deadline = nowNanos() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (true) {
            if (invoke(settings, "isBluetoothServiceReady") as? Boolean == true) return true
            val remainingNanos = deadline - nowNanos()
            if (remainingNanos <= 0) return false
            pause(TimeUnit.NANOSECONDS.toMillis(remainingNanos).coerceIn(1L, 100L))
        }
    }

    override fun disconnectAllProfiles(): Any? {
        val settings = invoke(bt, "getBtSettings")
            ?: throw IllegalStateException("ECARX Bt.getBtSettings returned null")
        return invoke(settings, "reqBtDisconnectAll")
    }

    override fun disconnectA2dp(address: String): Any? {
        val a2dp = invoke(bt, "getA2dp")
            ?: throw IllegalStateException("ECARX Bt.getA2dp returned null")
        return invoke(a2dp, "reqA2dpDisconnect", address)
    }

    private fun invoke(target: Any, name: String, vararg args: Any): Any? {
        val method = target.javaClass.methods.firstOrNull {
            it.name == name && it.parameterTypes.size == args.size
        } ?: throw IllegalStateException(
            "ECARX ${target.javaClass.name} does not expose $name/${args.size}",
        )
        return try {
            method.invoke(target, *args)
        } catch (error: InvocationTargetException) {
            throw IllegalStateException(
                "ECARX ${target.javaClass.name}.$name failed",
                error.targetException,
            )
        }
    }

    internal companion object {
        private const val BT_CLASS = "com.ecarx.xui.adaptapi.bt.Bt"

        fun fromContext(context: Context): ReflectiveEcarxBluetoothProfileControl {
            val appContext = context.applicationContext
            return ReflectiveEcarxBluetoothProfileControl(
                createBt = {
                    val api = Class.forName(BT_CLASS, true, appContext.classLoader)
                    api.getMethod("create", Context::class.java).invoke(null, appContext)
                        ?: throw IllegalStateException("ECARX Bt.create returned null")
                },
            )
        }
    }
}
