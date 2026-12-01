package com.geekplay.protocol.carlife

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.util.Log
import com.geekplay.configuration.HostAppearance
import java.io.Closeable
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

internal enum class CarLifeThemeState(
    val protocolValue: Int,
) {
    DAY(0),
    NIGHT(1),
}

internal fun resolveCarLifeThemeState(
    appearance: HostAppearance,
    systemUiMode: Int,
): CarLifeThemeState =
    if (
        appearance.resolveDark(
            systemUiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES,
        )
    ) {
        CarLifeThemeState.NIGHT
    } else {
        CarLifeThemeState.DAY
    }

internal class CarLifeThemeSynchronizer(
    private val sender: CarLifeFrameSender,
) {
    private var established = false
    private var lastSentState: CarLifeThemeState? = null

    @Synchronized
    fun onEstablished(state: CarLifeThemeState): Boolean {
        established = true
        return sendIfChanged(state)
    }

    @Synchronized
    fun onStateChanged(state: CarLifeThemeState): Boolean =
        established && sendIfChanged(state)

    private fun sendIfChanged(state: CarLifeThemeState): Boolean {
        if (lastSentState == state) return false
        val sent = sender.send(
            CarLifeFrame(
                channel = CarLifeChannel.COMMAND,
                serviceType = CarLifeService.HU_THEME_CHANGE,
                payload = CarLifeProtoCodec.encode(CarLifeThemeChange(state)),
            ),
        )
        if (sent) lastSentState = state
        return sent
    }
}

internal interface CarLifeThemePublisher : Closeable {
    fun onEstablished()
    fun updateAppearance(appearance: HostAppearance)
}

internal object NoOpCarLifeThemePublisher : CarLifeThemePublisher {
    override fun onEstablished() = Unit
    override fun updateAppearance(appearance: HostAppearance) = Unit
    override fun close() = Unit
}

internal class AndroidCarLifeThemePublisher(
    context: Context,
    sender: CarLifeFrameSender,
    initialAppearance: HostAppearance,
    private val executor: Executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "carlife-theme").apply { isDaemon = true }
    },
) : CarLifeThemePublisher, ComponentCallbacks {
    private val appContext = context.applicationContext
    private val synchronizer = CarLifeThemeSynchronizer(sender)
    private val lifecycleLock = Any()
    private var established = false
    private var closed = false
    private var callbacksRegistered = false
    private var appearance = initialAppearance

    override fun onEstablished() {
        synchronized(lifecycleLock) {
            if (closed || established) return
            established = true
            appContext.registerComponentCallbacks(this)
            callbacksRegistered = true
        }
        send(appContext.resources.configuration.uiMode, initial = true)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        if (isActive()) send(newConfig.uiMode, initial = false)
    }

    override fun updateAppearance(appearance: HostAppearance) {
        val shouldSend = synchronized(lifecycleLock) {
            if (closed || this.appearance == appearance) return
            this.appearance = appearance
            established
        }
        if (shouldSend) send(appContext.resources.configuration.uiMode, initial = false)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onLowMemory() = Unit

    override fun close() {
        val unregister = synchronized(lifecycleLock) {
            if (closed) return
            closed = true
            callbacksRegistered.also { callbacksRegistered = false }
        }
        if (unregister) appContext.unregisterComponentCallbacks(this)
        (executor as? ExecutorService)?.shutdownNow()
    }

    private fun send(systemUiMode: Int, initial: Boolean) {
        val currentAppearance = synchronized(lifecycleLock) {
            if (closed) return
            appearance
        }
        val state = resolveCarLifeThemeState(currentAppearance, systemUiMode)
        executor.execute {
            if (!isActive()) return@execute
            val sent =
                if (initial) synchronizer.onEstablished(state)
                else synchronizer.onStateChanged(state)
            if (sent) Log.i(TAG, "Sent CarLife theme ${state.name} (${state.protocolValue})")
        }
    }

    private fun isActive(): Boolean =
        synchronized(lifecycleLock) { established && !closed }

    private companion object {
        const val TAG = "CarLifeTheme"
    }
}
