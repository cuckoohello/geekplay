package com.shilapi.xcertplay

import java.lang.ref.WeakReference

internal object ProjectionSessionCoordinator {
    private val lock = Any()
    private var carLifeHost = WeakReference<CarLifeHostActivity>(null)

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

    fun hasCarLifeHost(): Boolean = synchronized(lock) {
        CarLifeBackgroundSession.hasSession() ||
            carLifeHost.get()?.let { !it.isFinishing && !it.isDestroyed } == true
    }

    fun stopCarLifeForCarPlay() {
        val host = synchronized(lock) {
            carLifeHost.get().also { carLifeHost.clear() }
        }
        if (host != null) {
            host.stopForProtocolSwitch()
        } else {
            CarLifeBackgroundSession.stop()
        }
    }
}
