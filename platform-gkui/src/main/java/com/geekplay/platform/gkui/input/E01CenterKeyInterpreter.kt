package com.geekplay.platform.gkui.input

internal enum class E01CenterKeyDecision {
    IGNORED,
    PLAY_PAUSE,
    BLOCKED_BY_WORK_MODE,
    TOO_LONG,
}

internal class E01CenterKeyInterpreter(
    private val maximumShortPressDurationMillis: Long =
        DEFAULT_MAXIMUM_SHORT_PRESS_DURATION_MILLIS,
) {
    private var pressedAtMillis: Long? = null

    init {
        require(maximumShortPressDurationMillis >= 0) {
            "Maximum E01 center-key press duration must not be negative"
        }
    }

    @Synchronized
    fun onKeyEvent(
        keyCode: Int,
        action: Int,
        eventTimeMillis: Long,
        workMode: Int,
    ): E01CenterKeyDecision {
        if (keyCode != CENTER_KEY_CODE) return E01CenterKeyDecision.IGNORED
        return when (action) {
            ACTION_DOWN -> {
                pressedAtMillis = eventTimeMillis
                E01CenterKeyDecision.IGNORED
            }
            ACTION_UP -> {
                val startedAt = pressedAtMillis
                pressedAtMillis = null
                when {
                    startedAt == null -> E01CenterKeyDecision.IGNORED
                    eventTimeMillis - startedAt !in
                        0..maximumShortPressDurationMillis ->
                        E01CenterKeyDecision.TOO_LONG
                    workMode != NORMAL_WORK_MODE ->
                        E01CenterKeyDecision.BLOCKED_BY_WORK_MODE
                    else -> E01CenterKeyDecision.PLAY_PAUSE
                }
            }
            ACTION_LONG_RELEASE -> {
                pressedAtMillis = null
                E01CenterKeyDecision.TOO_LONG
            }
            else -> E01CenterKeyDecision.IGNORED
        }
    }

    @Synchronized
    fun reset() {
        pressedAtMillis = null
    }

    companion object {
        const val CENTER_KEY_CODE = 267
        const val ACTION_UP = 0
        const val ACTION_DOWN = 1
        const val ACTION_LONG_RELEASE = 3
        const val NORMAL_WORK_MODE = 0
        const val DEFAULT_MAXIMUM_SHORT_PRESS_DURATION_MILLIS = 800L
    }
}
