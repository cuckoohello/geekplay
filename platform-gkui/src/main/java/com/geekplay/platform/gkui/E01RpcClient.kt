package com.geekplay.platform.gkui

import android.os.IBinder
import android.os.Parcel

internal fun interface E01RpcTransport {
    fun getMessage(opcode: Int, request: ByteArray): ByteArray?
}

internal fun interface E01RpcCommandTransport {
    fun sendMessage(opcode: Int, request: ByteArray): Boolean
}

internal fun interface E01RpcBinderLookup {
    fun find(): IBinder?
}

internal object E01RpcService {
    private val androidLookup = E01RpcBinderLookup {
        val serviceManager = Class.forName("android.os.ServiceManager")
        val getService = serviceManager.getMethod("getService", String::class.java)
        (getService.invoke(null, SERVICE_NAME) as? IBinder)
            ?.takeIf(IBinder::isBinderAlive)
    }

    fun serviceAvailable(): Boolean =
        try {
            androidLookup.find() != null
        } catch (_: Exception) {
            false
        }

    fun binderLookup(): E01RpcBinderLookup = androidLookup

    private const val SERVICE_NAME = "RpcService"
}

/**
 * Minimal read-only Adapter for GE13's `IRpcService.getMessage`.
 */
internal class E01RpcClient(
    private val onDiagnostic: (String) -> Unit = {},
    private val binderLookup: E01RpcBinderLookup = E01RpcService.binderLookup(),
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
            if (error is Error) throw error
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
            binderLookup.find()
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
            if (error is Error) throw error
            reportFailure("RpcService lookup unavailable: ${error.javaClass.simpleName}")
            null
        }
    }

    private fun reportFailure(message: String) {
        if (lastFailure == message) return
        lastFailure = message
        onDiagnostic(message)
    }

    private fun clearFailure() {
        if (lastFailure == null) return
        lastFailure = null
        onDiagnostic("RpcService read access restored")
    }

    private companion object {
        const val DESCRIPTOR = "com.neusoft.alfus.os.IRpcService"
        const val TRANSACTION_GET_MESSAGE = 6
        const val CONTROL_GET: Byte = 0
    }
}

/**
 * Write-only Adapter for GE13's `IRpcService.sendMessage`.
 */
internal class E01RpcCommandClient(
    private val onDiagnostic: (String) -> Unit = {},
    private val binderLookup: E01RpcBinderLookup = E01RpcService.binderLookup(),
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
            if (error is Error) throw error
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
            binderLookup.find()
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
            if (error is Error) throw error
            reportFailure("RpcService lookup unavailable: ${error.javaClass.simpleName}")
            null
        }
    }

    private fun reportFailure(message: String) {
        if (lastFailure == message) return
        lastFailure = message
        onDiagnostic(message)
    }

    private fun clearFailure() {
        if (lastFailure == null) return
        lastFailure = null
        onDiagnostic("RpcService write access restored")
    }

    private companion object {
        const val DESCRIPTOR = "com.neusoft.alfus.os.IRpcService"
        const val TRANSACTION_SEND_MESSAGE = 5
        const val CONTROL_SEND: Byte = 0
    }
}
