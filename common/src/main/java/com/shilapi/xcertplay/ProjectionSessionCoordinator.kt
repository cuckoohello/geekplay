package com.shilapi.xcertplay

import java.lang.ref.WeakReference

internal object ProjectionSessionCoordinator {
    private val lock = Any()
    private var iccoaHost = WeakReference<AndroidLinkHostActivity>(null)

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

    fun stopIccoaForCarPlay() {
        val host = synchronized(lock) {
            iccoaHost.get().also { iccoaHost.clear() }
        }
        host?.stopForProtocolSwitch()
    }
}
