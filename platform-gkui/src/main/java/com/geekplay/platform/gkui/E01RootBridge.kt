package com.geekplay.platform.gkui

import android.os.IBinder
import android.os.Parcel
import java.io.File

internal interface E01RootCommandPort {
    fun probeRoot(): E01RootBridge.Result

    fun executeScript(
        script: File,
        arguments: List<String> = emptyList(),
        background: Boolean = false,
    ): E01RootBridge.Result
}

internal class E01RootBridge(
    private val payloadDirectory: File,
    private val binderProvider: () -> IBinder? = ::findExtraUtilsService,
) : E01RootCommandPort {
    override fun probeRoot(): Result =
        executeFixed(PROBE_COMMAND)

    override fun executeScript(
        script: File,
        arguments: List<String>,
        background: Boolean,
    ): Result {
        val allowedDirectory = payloadDirectory.canonicalFile
        val canonicalScript = script.canonicalFile
        require(canonicalScript.parentFile == allowedDirectory && canonicalScript.isFile) {
            "Root script must be an existing app-owned E01 payload"
        }
        require(SAFE_PATH.matches(canonicalScript.absolutePath)) {
            "Unsafe Root script path"
        }
        require(arguments.all(SAFE_ARGUMENT::matches)) {
            "Unsafe Root script argument"
        }
        val command = buildString {
            append("/system/bin/sh ")
            append(canonicalScript.absolutePath)
            arguments.forEach { argument ->
                append(' ')
                append(argument)
            }
            if (background) append(" </dev/null >/dev/null 2>&1 &")
        }
        return executeFixed(command)
    }

    private fun executeFixed(command: String): Result {
        require('\n' !in command && '\r' !in command && '\u0000' !in command) {
            "Root command must be one line"
        }
        val wrapped = wrap(command)
        require(wrapped.toByteArray(Charsets.UTF_8).size <= MAX_COMMAND_BYTES) {
            "Root command exceeds $MAX_COMMAND_BYTES bytes"
        }
        val binder = binderProvider() ?: return Result.ServiceUnavailable
        val output = runCatching { transact(binder, wrapped) }.getOrElse { error ->
            return Result.TransactionFailed(error.javaClass.simpleName)
        }
        return classify(output)
    }

    sealed interface Result {
        data class Success(val output: String) : Result
        data object ServiceUnavailable : Result
        data class TransactionFailed(val kind: String) : Result
        data class CommandFailed(val exitCode: Int, val output: String) : Result
        data class MalformedReply(val output: String) : Result
    }

    companion object {
        const val SERVICE_NAME = "ExtraUtilsService"
        const val DESCRIPTOR = "com.neusoft.alfus.os.IExtraUtilsService"
        const val TRANSACTION_GET_MESSAGE = 6
        const val EVENT_SHELL = 8
        const val ACTION_EXEC = 0
        const val MAX_COMMAND_BYTES = 220

        private const val PROBE_COMMAND = "/system/bin/id"
        private const val RC_MARKER = "__GEEKPLAY_ROOT_RC:"
        private val SAFE_PATH = Regex("^/[A-Za-z0-9_./-]+$")
        private val SAFE_ARGUMENT = Regex("^[A-Za-z0-9_.-]+$")

        fun serviceAvailable(): Boolean = findExtraUtilsService() != null

        internal fun wrap(command: String): String =
            if (command.trimEnd().endsWith('&')) {
                "$command rc=\$?; echo ${RC_MARKER}\$rc"
            } else {
                "{ $command; } 2>&1; rc=\$?; echo ${RC_MARKER}\$rc"
            }

        internal fun classify(output: String): Result {
            val marker = output.lastIndexOf(RC_MARKER)
            if (marker < 0) return Result.MalformedReply(output.trim())
            val body = output.substring(0, marker).trim()
            val exitCode = output.substring(marker + RC_MARKER.length).trim().toIntOrNull()
                ?: return Result.MalformedReply(body)
            return if (exitCode == 0) {
                Result.Success(body)
            } else {
                Result.CommandFailed(exitCode, body)
            }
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
    }
}
