package com.shilapi.xcertplay.vehicle

import android.os.IBinder
import android.os.Parcel

internal fun interface E01RpcTransport {
    fun getMessage(opcode: Int, request: ByteArray): ByteArray?
}

internal fun interface E01RpcCommandTransport {
    fun sendMessage(opcode: Int, request: ByteArray): Boolean
}

/**
 * Minimal read-only client for GE13's system RpcService.
 *
 * It intentionally implements only IRpcService transaction 6 (getMessage). No callback
 * registration or sendMessage transaction is exposed from this class.
 */
internal class E01RpcClient(
    private val onDiagnostic: (String) -> Unit = {},
) : E01RpcTransport {
    private val lock = Any()
    private var binder: IBinder? = null
    private var lastFailure: String? = null

    override fun getMessage(opcode: Int, request: ByteArray): ByteArray? = synchronized(lock) {
        require(opcode > 0) { "opcode must be positive" }
        val service = liveBinder() ?: return@synchronized null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeByte(CONTROL_GET)
            data.writeInt(opcode)
            data.writeByteArray(request)
            if (!service.transact(TRANSACTION_GET_MESSAGE, data, reply, 0)) {
                reportFailure("RpcService rejected getMessage transaction")
                return@synchronized null
            }
            reply.readException()
            clearFailure()
            reply.createByteArray()
        } catch (error: Throwable) {
            binder = null
            reportFailure("RpcService getMessage unavailable: ${error.javaClass.simpleName}")
            null
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun liveBinder(): IBinder? {
        binder?.takeIf(IBinder::isBinderAlive)?.let { return it }
        return try {
            val serviceManager = Class.forName("android.os.ServiceManager")
            val getService = serviceManager.getMethod("getService", String::class.java)
            (getService.invoke(null, SERVICE_NAME) as? IBinder)
                ?.takeIf(IBinder::isBinderAlive)
                ?.also {
                    binder = it
                    clearFailure()
                }
                ?: run {
                    reportFailure("RpcService is not registered")
                    null
                }
        } catch (error: Throwable) {
            reportFailure("RpcService lookup unavailable: ${error.javaClass.simpleName}")
            null
        }
    }

    private fun reportFailure(message: String) {
        if (lastFailure != message) {
            lastFailure = message
            onDiagnostic(message)
        }
    }

    private fun clearFailure() {
        if (lastFailure != null) {
            lastFailure = null
            onDiagnostic("RpcService read access restored")
        }
    }

    private companion object {
        const val SERVICE_NAME = "RpcService"
        const val DESCRIPTOR = "com.neusoft.alfus.os.IRpcService"
        const val TRANSACTION_GET_MESSAGE = 6
        const val CONTROL_GET: Byte = 0
    }
}

/**
 * Write-only RpcService client kept separate from [E01RpcClient].
 *
 * Callers must validate the target platform, vehicle power state, payload, and post-write
 * readback before using this transport.
 */
internal class E01RpcCommandClient(
    private val onDiagnostic: (String) -> Unit = {},
) : E01RpcCommandTransport {
    private val lock = Any()
    private var binder: IBinder? = null
    private var lastFailure: String? = null

    override fun sendMessage(opcode: Int, request: ByteArray): Boolean = synchronized(lock) {
        require(opcode > 0) { "opcode must be positive" }
        val service = liveBinder() ?: return@synchronized false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeByte(CONTROL_SEND)
            data.writeInt(opcode)
            data.writeByteArray(request)
            if (!service.transact(TRANSACTION_SEND_MESSAGE, data, reply, 0)) {
                reportFailure("RpcService rejected sendMessage transaction")
                return@synchronized false
            }
            reply.readException()
            if (reply.readInt() == 0) {
                reportFailure("RpcService did not accept sendMessage")
                return@synchronized false
            }
            clearFailure()
            true
        } catch (error: Throwable) {
            binder = null
            reportFailure("RpcService sendMessage unavailable: ${error.javaClass.simpleName}")
            false
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun liveBinder(): IBinder? {
        binder?.takeIf(IBinder::isBinderAlive)?.let { return it }
        return try {
            val serviceManager = Class.forName("android.os.ServiceManager")
            val getService = serviceManager.getMethod("getService", String::class.java)
            (getService.invoke(null, SERVICE_NAME) as? IBinder)
                ?.takeIf(IBinder::isBinderAlive)
                ?.also {
                    binder = it
                    clearFailure()
                }
                ?: run {
                    reportFailure("RpcService is not registered")
                    null
                }
        } catch (error: Throwable) {
            reportFailure("RpcService lookup unavailable: ${error.javaClass.simpleName}")
            null
        }
    }

    private fun reportFailure(message: String) {
        if (lastFailure != message) {
            lastFailure = message
            onDiagnostic(message)
        }
    }

    private fun clearFailure() {
        if (lastFailure != null) {
            lastFailure = null
            onDiagnostic("RpcService write access restored")
        }
    }

    private companion object {
        const val SERVICE_NAME = "RpcService"
        const val DESCRIPTOR = "com.neusoft.alfus.os.IRpcService"
        const val TRANSACTION_SEND_MESSAGE = 5
        const val CONTROL_SEND: Byte = 0
    }
}
