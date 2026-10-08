package com.shilapi.xcertplay.carlife

import android.content.Context
import android.hardware.usb.UsbDevice
import android.view.View
import java.io.Closeable

internal interface CarLifeSessionListener {
    fun onAttached()
    fun onProgress(progressPercent: Int)
    fun onEstablished()
    fun onFirstVideoPacket()
    fun onDetached()
    fun onAuthenticationFailed()
    fun onVersionUnsupported()
    fun onRuntimeFailure(error: Throwable)
}

internal interface CarLifeSession : Closeable {
    val projectionView: View
    fun start()
    fun attachWireless(phoneIp: String) {
        throw CarLifeConnectionException(
            CarLifeFailureKind.WIRELESS_PROTOCOL_UNSUPPORTED,
            "Native wireless CarLife transport is not implemented",
        )
    }
    fun sendHardKey(keyCode: Int): Boolean = false
    fun onResume()
    fun onPause()
}

internal fun interface CarLifeSessionFactory {
    fun create(
        context: Context,
        transport: CarLifeTransport,
        usbDevice: UsbDevice?,
        listener: CarLifeSessionListener,
    ): CarLifeSession
}

internal class CarLifeConnectionException(
    val failureKind: CarLifeFailureKind,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
