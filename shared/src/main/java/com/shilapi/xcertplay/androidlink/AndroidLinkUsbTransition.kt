package com.shilapi.xcertplay.androidlink

import android.content.Context

/**
 * Short-lived marker used to recognize the generic Google AOA VID/PID after the phone
 * intentionally disconnects and re-enumerates.
 */
object AndroidLinkUsbTransition {
    private const val PREFERENCES = "android_link_usb_transition"
    private const val KEY_EXPECTED_UNTIL = "expected_until"
    private const val EXPECTATION_MILLIS = 30_000L

    fun markExpected(context: Context, nowMillis: Long = System.currentTimeMillis()) {
        context.applicationContext
            .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_EXPECTED_UNTIL, nowMillis + EXPECTATION_MILLIS)
            .apply()
    }

    fun isExpected(context: Context, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val preferences = context.applicationContext.getSharedPreferences(
            PREFERENCES,
            Context.MODE_PRIVATE,
        )
        val expectedUntil = preferences.getLong(KEY_EXPECTED_UNTIL, 0L)
        if (expectedUntil < nowMillis) {
            if (expectedUntil != 0L) preferences.edit().remove(KEY_EXPECTED_UNTIL).apply()
            return false
        }
        return true
    }

    fun clear(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_EXPECTED_UNTIL)
            .apply()
    }
}
