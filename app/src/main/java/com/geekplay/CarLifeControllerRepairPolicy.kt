package com.geekplay

import com.geekplay.protocol.carlife.CarLifeFailureKind

/**
 * Decides which CarLife failures can be explained by the head unit's projection controller.
 *
 * CarLife wireless depends on the controller for the Bluetooth SPP bootstrap. A failed or timed
 * out SPP handshake is the CarLife analogue of CarPlay's iAP2-ready failure; network discovery,
 * pairing and TCP channel failures are owned by the phone or the Wi-Fi session instead.
 */
internal object CarLifeControllerRepairPolicy {
    private val REPAIRABLE_FAILURES = setOf(
        CarLifeFailureKind.WIRELESS_BOOTSTRAP_FAILED,
        CarLifeFailureKind.WIRELESS_BOOTSTRAP_TIMEOUT,
    )

    fun isRepairableFailure(kind: CarLifeFailureKind): Boolean = kind in REPAIRABLE_FAILURES
}
