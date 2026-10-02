package com.shilapi.xcertplay.system

import android.content.Context
import android.os.IBinder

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
    private const val PROBE_COMMAND = "/system/bin/id"

    fun probe(context: Context): Result =
        if (HeadUnitCapabilityResolver.read(context).gocFirmwareManagement) {
            describe(E01RootBridge.execute(PROBE_COMMAND))
        } else {
            Result.ServiceUnavailable
        }

    internal fun probe(binder: IBinder?): Result =
        if (binder == null) Result.ServiceUnavailable
        else describe(E01RootBridge.execute(PROBE_COMMAND, binder))

    private fun describe(commandResult: E01RootBridge.Result): Result =
        when (commandResult) {
            is E01RootBridge.Result.Success -> classifyIdOutput(commandResult.output)
            E01RootBridge.Result.ServiceUnavailable -> Result.ServiceUnavailable
            is E01RootBridge.Result.TransactionFailed ->
                Result.TransactionFailed(commandResult.kind)
            is E01RootBridge.Result.CommandFailed ->
                Result.CommandFailed("id rc=${commandResult.exitCode}")
            is E01RootBridge.Result.MalformedReply ->
                Result.CommandFailed(commandResult.output)
        }

    internal fun classify(output: String): Result {
        return when (val result = E01RootBridge.classify(output)) {
            is E01RootBridge.Result.Success -> classifyIdOutput(result.output)
            is E01RootBridge.Result.CommandFailed -> Result.CommandFailed("id rc=${result.exitCode}")
            is E01RootBridge.Result.MalformedReply -> Result.CommandFailed(result.output)
            E01RootBridge.Result.ServiceUnavailable -> Result.ServiceUnavailable
            is E01RootBridge.Result.TransactionFailed -> Result.TransactionFailed(result.kind)
        }
    }

    private fun classifyIdOutput(output: String): Result {
        val body = output.trim()
        val uid = uidFromIdOutput(body) ?: return Result.CommandFailed(body)
        return if (uid == 0) Result.RootAvailable(body) else Result.NotRoot(uid, body)
    }

    private fun uidFromIdOutput(output: String): Int? {
        val match = Regex("uid=(\\d+)").find(output) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    sealed class Result {
        data object ServiceUnavailable : Result()
        data class TransactionFailed(val kind: String) : Result()
        data class CommandFailed(val detail: String) : Result()
        data class RootAvailable(val idOutput: String) : Result()
        data class NotRoot(val uid: Int, val idOutput: String) : Result()
    }
}
