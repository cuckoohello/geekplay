package com.shilapi.xcertplay.orchestration

/** Evidence belongs to one AirPlay session in one wireless attempt. */
internal class WirelessHandoffState {
    private var owner: Any? = null
    private var requested = false
    private var active = false
    private var rendered = false
    private var tunnelStarted = false
    private var tunnelReady = false
    private var ended = false

    @Synchronized fun accept(session: Any): Boolean {
        if (ended) return false
        if (owner == null) owner = session
        return owner === session
    }

    @Synchronized fun sessionActive(session: Any): Boolean =
        accept(session).also { if (it) active = true }

    @Synchronized fun frameRendered(session: Any): Boolean =
        accept(session).also { if (it) rendered = true }

    @Synchronized fun handoffRequested(session: Any): Boolean =
        accept(session).also { if (it) requested = true }

    @Synchronized fun tunnelStarted(session: Any): Boolean =
        accept(session).also { if (it) tunnelStarted = true }

    @Synchronized fun tunnelReady(session: Any): Boolean =
        accept(session).also { if (it) tunnelReady = true }

    @Synchronized fun sessionEnded(session: Any): Boolean {
        if (owner !== session || ended) return false
        ended = true
        return true
    }

    @Synchronized fun mayKeepWifi(): Boolean =
        !ended && (requested || active || rendered || tunnelStarted || tunnelReady)

    @Synchronized fun hasLiveWifi(): Boolean = !ended && (active || rendered || tunnelReady)

    @Synchronized fun mayReleaseBluetooth(): Boolean = !ended && requested && tunnelReady
}
