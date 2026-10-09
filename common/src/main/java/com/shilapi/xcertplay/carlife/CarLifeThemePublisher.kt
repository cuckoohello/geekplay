package com.shilapi.xcertplay.carlife

import android.content.ComponentCallbacks
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.util.Log
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.CarPlayThemeMode
import com.shilapi.xcertplay.resolveCarPlayDarkMode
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

internal data class CarLifeThemeChange(
    val state: CarLifeThemeState,
)

internal fun resolveCarLifeThemeState(
    themeMode: CarPlayThemeMode,
    systemUiMode: Int,
): CarLifeThemeState =
    if (resolveCarPlayDarkMode(themeMode, systemUiMode)) {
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
}

internal fun interface CarLifeThemePublisherFactory {
    fun create(
        context: Context,
        sender: CarLifeFrameSender,
    ): CarLifeThemePublisher
}

internal object AndroidCarLifeThemePublisherFactory : CarLifeThemePublisherFactory {
    override fun create(
        context: Context,
        sender: CarLifeFrameSender,
    ): CarLifeThemePublisher = AndroidCarLifeThemePublisher(context, sender)
}

internal class AndroidCarLifeThemePublisher(
    context: Context,
    sender: CarLifeFrameSender,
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
    private var preferenceListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    override fun onEstablished() {
        synchronized(lifecycleLock) {
            if (closed || established) return
            established = true
            appContext.registerComponentCallbacks(this)
            callbacksRegistered = true
            preferenceListener = AirPlayPersistence.observeCarPlayThemeMode(appContext) { mode ->
                enqueue(mode, appContext.resources.configuration.uiMode)
            }
        }
        val state = resolveCarLifeThemeState(
            AirPlayPersistence.loadCarPlayThemeMode(appContext),
            appContext.resources.configuration.uiMode,
        )
        if (isActive()) logIfSent(state, synchronizer.onEstablished(state))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        if (!isActive()) return
        enqueue(
            AirPlayPersistence.loadCarPlayThemeMode(appContext),
            newConfig.uiMode,
        )
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onLowMemory() = Unit

    override fun close() {
        val registration = synchronized(lifecycleLock) {
            if (closed) return
            closed = true
            val current = callbacksRegistered to preferenceListener
            callbacksRegistered = false
            preferenceListener = null
            current
        }
        if (registration.first) appContext.unregisterComponentCallbacks(this)
        registration.second?.let { listener ->
            AirPlayPersistence.stopObservingCarPlayThemeMode(appContext, listener)
        }
        (executor as? ExecutorService)?.shutdownNow()
    }

    private fun enqueue(
        themeMode: CarPlayThemeMode,
        systemUiMode: Int,
    ) {
        if (!isActive()) return
        val state = resolveCarLifeThemeState(themeMode, systemUiMode)
        executor.execute {
            if (!isActive()) return@execute
            logIfSent(state, synchronizer.onStateChanged(state))
        }
    }

    private fun isActive(): Boolean =
        synchronized(lifecycleLock) { established && !closed }

    private fun logIfSent(state: CarLifeThemeState, sent: Boolean) {
        if (sent) Log.i(TAG, "Sent CarLife theme ${state.name} (${state.protocolValue})")
    }

    private companion object {
        const val TAG = "CarLifeTheme"
    }
}
