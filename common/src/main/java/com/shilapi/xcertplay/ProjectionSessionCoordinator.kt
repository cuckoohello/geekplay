package com.shilapi.xcertplay

import java.lang.ref.WeakReference

internal object ProjectionSessionCoordinator {
    private val lock = Any()
    private var iccoaHost = WeakReference<AndroidLinkHostActivity>(null)
    private var carLifeHost = WeakReference<CarLifeHostActivity>(null)

    fun registerIccoa(host: AndroidLinkHostActivity) {
        synchronized(lock) {
            iccoaHost = WeakReference(host)
        }
    }

    fun unregisterIccoa(host: AndroidLinkHostActivity) {
        synchronized(lock) {
            if (iccoaHost.get() === host) iccoaHost.clear()
        }
    }

    fun registerCarLife(host: CarLifeHostActivity) {
        synchronized(lock) {
            carLifeHost = WeakReference(host)
        }
    }

    fun unregisterCarLife(host: CarLifeHostActivity) {
        synchronized(lock) {
            if (carLifeHost.get() === host) carLifeHost.clear()
        }
    }

    fun stopIccoaForCarLife() {
        val host = synchronized(lock) {
            iccoaHost.get().also { iccoaHost.clear() }
        }
        host?.stopForProtocolSwitch()
    }

    fun stopCarLifeForIccoa() {
        val host = synchronized(lock) {
            carLifeHost.get().also { carLifeHost.clear() }
        }
        host?.stopForProtocolSwitch()
    }

    fun stopWiredAndroidForCarPlay() {
        val hosts = synchronized(lock) {
            val active = listOf(iccoaHost.get(), carLifeHost.get())
            iccoaHost.clear()
            carLifeHost.clear()
            active
        }
        hosts.forEach { host ->
            when (host) {
                is AndroidLinkHostActivity -> host.stopForProtocolSwitch()
                is CarLifeHostActivity -> host.stopForProtocolSwitch()
            }
        }
    }
}
