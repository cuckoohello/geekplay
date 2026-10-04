package com.shilapi.xcertplay

internal enum class E01CenterKeyDecision {
    IGNORED,
    PLAY_PAUSE,
    BLOCKED_BY_WORK_MODE,
    TOO_LONG,
}

internal class E01CenterKeyInterpreter(
    private val maximumShortPressDurationMs: Long = DEFAULT_MAXIMUM_SHORT_PRESS_DURATION_MS,
) {
    private var downAtMs: Long? = null

    @Synchronized
    fun onKeyEvent(
        keyCode: Int,
        action: Int,
        eventTimeMs: Long,
        workMode: Int,
    ): E01CenterKeyDecision {
        if (keyCode != CENTER_KEY_CODE) return E01CenterKeyDecision.IGNORED
        return when (action) {
            ACTION_DOWN -> {
                downAtMs = eventTimeMs
                E01CenterKeyDecision.IGNORED
            }

            ACTION_UP -> {
                val pressedAtMs = downAtMs
                downAtMs = null
                if (pressedAtMs == null) {
                    E01CenterKeyDecision.IGNORED
                } else if (eventTimeMs - pressedAtMs !in 0..maximumShortPressDurationMs) {
                    E01CenterKeyDecision.TOO_LONG
                } else if (workMode != NORMAL_WORK_MODE) {
                    E01CenterKeyDecision.BLOCKED_BY_WORK_MODE
                } else {
                    E01CenterKeyDecision.PLAY_PAUSE
                }
            }

            ACTION_LONG_RELEASE -> {
                downAtMs = null
                E01CenterKeyDecision.TOO_LONG
            }

            else -> E01CenterKeyDecision.IGNORED
        }
    }

    @Synchronized
    fun reset() {
        downAtMs = null
    }

    companion object {
        const val CENTER_KEY_CODE = 267
        const val ACTION_UP = 0
        const val ACTION_DOWN = 1
        const val ACTION_LONG_RELEASE = 3
        const val NORMAL_WORK_MODE = 0
        const val DEFAULT_MAXIMUM_SHORT_PRESS_DURATION_MS = 800L
    }
}
