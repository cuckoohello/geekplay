package com.shilapi.xcertplay.system

import android.os.IBinder
import android.os.Parcel

/**
 * Minimal, read-only probe over the vendor ExtraUtilsService Binder to determine whether the
 * current process can obtain a root-privileged execution channel on Geely E01.
 *
 * The probe intentionally exposes no free-form command surface. It runs one hard-coded shell
 * expression via `EVENT_SHELL` (`8`) + `ACTION_EXEC` (`0`) on transaction `6`, then parses the
 * uid marker and result-code footer that the vendor `popen()` implementation returns.
 *
 * See docs/GEELY-E01-APP-ROOT-BRIDGE.zh-CN.md for the underlying analysis.
 */
object E01RootProbe {
    private const val SERVICE_NAME = "ExtraUtilsService"
    private const val DESCRIPTOR = "com.neusoft.alfus.os.IExtraUtilsService"
    private const val TRANSACTION_GET_MESSAGE = 6
    private const val EVENT_SHELL = 8
    private const val ACTION_EXEC = 0
    private const val RC_MARKER = "__GEEKPLAY_RC:"

    // /system/bin/id is present on GE13 and returns uid/gid text on stdout; the trailing rc echo
    // proves the child terminated so we can distinguish a stalled channel from a rootless one.
    private const val PROBE_COMMAND =
        "/system/bin/id; rc=\$?; echo ${RC_MARKER}\$rc"

    fun probe(binder: IBinder? = findExtraUtilsService()): Result {
        val service = binder ?: return Result.ServiceUnavailable
        val output = runCatching { transact(service) }.getOrElse { error ->
            return Result.TransactionFailed(error.javaClass.simpleName)
        }
        return classify(output)
    }

    internal fun classify(output: String): Result {
        val marker = output.indexOf(RC_MARKER)
        if (marker < 0) return Result.CommandFailed(output.trim())
        val body = output.substring(0, marker).trim()
        val rcText = output.substring(marker + RC_MARKER.length).trim()
        val rc = rcText.toIntOrNull() ?: return Result.CommandFailed(body)
        if (rc != 0) return Result.CommandFailed("id rc=$rc")
        val uid = uidFromIdOutput(body) ?: return Result.CommandFailed(body)
        return if (uid == 0) Result.RootAvailable(body) else Result.NotRoot(uid, body)
    }

    private fun uidFromIdOutput(body: String): Int? {
        val match = Regex("uid=(\\d+)").find(body) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    private fun findExtraUtilsService(): IBinder? = runCatching {
        val serviceManager = Class.forName("android.os.ServiceManager")
        val method = serviceManager.getMethod("getService", String::class.java)
        method.invoke(null, SERVICE_NAME) as? IBinder
    }.getOrNull()

    private fun transact(binder: IBinder): String {
        val request = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            request.writeInterfaceToken(DESCRIPTOR)
            request.writeInt(EVENT_SHELL)
            request.writeInt(ACTION_EXEC)
            request.writeByteArray(PROBE_COMMAND.toByteArray(Charsets.UTF_8))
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
        data object ServiceUnavailable : Result()
        data class TransactionFailed(val kind: String) : Result()
        data class CommandFailed(val detail: String) : Result()
        data class RootAvailable(val idOutput: String) : Result()
        data class NotRoot(val uid: Int, val idOutput: String) : Result()
    }
}
