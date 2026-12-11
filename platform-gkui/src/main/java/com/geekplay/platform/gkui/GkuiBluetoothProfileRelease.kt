package com.geekplay.platform.gkui

import android.content.Context
import com.geekplay.network.normalizeWirelessBluetoothAddress
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.TimeUnit

internal interface GkuiBluetoothProfileControl {
    fun awaitBluetoothServiceReady(timeoutMillis: Long): Boolean

    fun disconnectAllProfiles(): Any?
}

internal sealed interface GkuiProfileReleaseResult {
    data class Completed(
        val apiReply: String,
    ) : GkuiProfileReleaseResult

    data class Skipped(
        val reason: String,
    ) : GkuiProfileReleaseResult
}

internal class GkuiBluetoothProfileRelease(
    private val control: GkuiBluetoothProfileControl,
) {
    fun release(
        selectedAddress: String,
        profiles: GkuiAudioProfileSnapshot,
        isCancelled: () -> Boolean = { false },
    ): GkuiProfileReleaseResult {
        if (isCancelled()) return GkuiProfileReleaseResult.Skipped("cancelled")
        val address = normalizeWirelessBluetoothAddress(selectedAddress)
            ?: return GkuiProfileReleaseResult.Skipped("invalid_selected_address")
        val mediaAddresses = profiles.mediaAddresses
            .mapNotNullTo(linkedSetOf(), ::normalizeWirelessBluetoothAddress)
        val phoneAddresses = profiles.phoneAddresses
            .mapNotNullTo(linkedSetOf(), ::normalizeWirelessBluetoothAddress)
        if (address !in mediaAddresses && address !in phoneAddresses) {
            return GkuiProfileReleaseResult.Skipped("selected_profiles_unavailable")
        }
        return try {
            if (!control.awaitBluetoothServiceReady(SERVICE_READY_TIMEOUT_MILLIS)) {
                GkuiProfileReleaseResult.Skipped("service_unavailable")
            } else if (isCancelled()) {
                GkuiProfileReleaseResult.Skipped("cancelled")
            } else {
                GkuiProfileReleaseResult.Completed(
                    apiReply = control.disconnectAllProfiles()?.toString() ?: "null",
                )
            }
        } catch (error: Exception) {
            GkuiProfileReleaseResult.Skipped(
                "api_failure=${error.message ?: error.javaClass.simpleName}",
            )
        }
    }

    private companion object {
        const val SERVICE_READY_TIMEOUT_MILLIS = 3_000L
    }
}

/**
 * Runtime bridge to the public ECARX `Bt` adapter supplied by the GKUI framework image.
 */
internal class ReflectiveEcarxBluetoothProfileControl(
    private val createBt: () -> Any,
    private val nowNanos: () -> Long = System::nanoTime,
    private val pause: (Long) -> Unit = Thread::sleep,
) : GkuiBluetoothProfileControl {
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
            try {
                pause(TimeUnit.NANOSECONDS.toMillis(remainingNanos).coerceIn(1L, 100L))
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                throw interrupted
            }
        }
    }

    override fun disconnectAllProfiles(): Any? {
        val settings = invoke(bt, "getBtSettings")
            ?: throw IllegalStateException("ECARX Bt.getBtSettings returned null")
        return invoke(settings, "reqBtDisconnectAll")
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
