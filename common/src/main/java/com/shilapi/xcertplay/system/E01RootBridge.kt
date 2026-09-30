package com.shilapi.xcertplay.system

import android.os.IBinder
import android.os.Parcel
import java.io.File

/**
 * Restricted client for the E01 ExtraUtilsService shell transaction.
 *
 * Callers may execute only app-owned scripts whose path and arguments pass the fixed token
 * validation below. No Intent, preference, network value, or other user-controlled shell input is
 * accepted by this bridge.
 */
internal object E01RootBridge {
    private const val SERVICE_NAME = "ExtraUtilsService"
    private const val DESCRIPTOR = "com.neusoft.alfus.os.IExtraUtilsService"
    private const val TRANSACTION_GET_MESSAGE = 6
    private const val EVENT_SHELL = 8
    private const val ACTION_EXEC = 0
    private const val RC_MARKER = "__GEEKPLAY_ROOT_RC:"
    private const val MAX_COMMAND_BYTES = 220
    private val SAFE_PATH = Regex("^/[A-Za-z0-9_./-]+$")
    private val SAFE_ARGUMENT = Regex("^[A-Za-z0-9_.-]+$")

    fun executeScript(
        script: File,
        arguments: List<String> = emptyList(),
        background: Boolean = false,
        binder: IBinder? = findExtraUtilsService(),
    ): Result {
        require(script.isAbsolute && SAFE_PATH.matches(script.absolutePath)) {
            "Unsafe Root script path"
        }
        require(arguments.all(SAFE_ARGUMENT::matches)) {
            "Unsafe Root script argument"
        }
        val command = buildString {
            append("/system/bin/sh ")
            append(script.absolutePath)
            arguments.forEach {
                append(' ')
                append(it)
            }
            if (background) append(" </dev/null >/dev/null 2>&1 &")
        }
        return execute(command, binder)
    }

    fun execute(
        command: String,
        binder: IBinder? = findExtraUtilsService(),
    ): Result {
        require('\n' !in command && '\r' !in command && '\u0000' !in command) {
            "Root command must be one line"
        }
        val wrapped = wrap(command)
        require(wrapped.toByteArray(Charsets.UTF_8).size <= MAX_COMMAND_BYTES) {
            "Root command exceeds $MAX_COMMAND_BYTES bytes"
        }
        val service = binder ?: return Result.ServiceUnavailable
        val output = runCatching { transact(service, wrapped) }.getOrElse { error ->
            return Result.TransactionFailed(error.javaClass.simpleName)
        }
        return classify(output)
    }

    internal fun wrap(command: String): String {
        if (command.trimEnd().endsWith('&')) {
            return "$command rc=\$?; echo ${RC_MARKER}\$rc"
        }
        return "{ $command; } 2>&1; rc=\$?; echo ${RC_MARKER}\$rc"
    }

    internal fun classify(output: String): Result {
        val marker = output.lastIndexOf(RC_MARKER)
        if (marker < 0) return Result.MalformedReply(output.trim())
        val body = output.substring(0, marker).trim()
        val rc = output.substring(marker + RC_MARKER.length).trim().toIntOrNull()
            ?: return Result.MalformedReply(body)
        return if (rc == 0) Result.Success(body) else Result.CommandFailed(rc, body)
    }

    private fun findExtraUtilsService(): IBinder? = runCatching {
        val serviceManager = Class.forName("android.os.ServiceManager")
        val method = serviceManager.getMethod("getService", String::class.java)
        method.invoke(null, SERVICE_NAME) as? IBinder
    }.getOrNull()

    private fun transact(binder: IBinder, command: String): String {
        val request = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            request.writeInterfaceToken(DESCRIPTOR)
            request.writeInt(EVENT_SHELL)
            request.writeInt(ACTION_EXEC)
            request.writeByteArray(command.toByteArray(Charsets.UTF_8))
            check(binder.transact(TRANSACTION_GET_MESSAGE, request, reply, 0)) {
                "Binder transaction rejected"
            }
            reply.readException()
            String(reply.createByteArray() ?: byteArrayOf(), Charsets.UTF_8)
        } finally {
            reply.recycle()
            request.recycle()
        }
    }

    sealed class Result {
        data class Success(val output: String) : Result()
        data object ServiceUnavailable : Result()
        data class TransactionFailed(val kind: String) : Result()
        data class CommandFailed(val exitCode: Int, val output: String) : Result()
        data class MalformedReply(val output: String) : Result()
    }
}
