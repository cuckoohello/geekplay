package com.shilapi.xcertplay.androidlink

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AndroidLinkUsbTransitionTest {
    private val context
        get() = RuntimeEnvironment.getApplication()

    @Before
    fun clearMarker() {
        AndroidLinkUsbTransition.clear(context)
    }

    @Test
    fun markerAllowsOnlyTheShortReenumerationWindow() {
        AndroidLinkUsbTransition.markExpected(context, nowMillis = 1_000L)

        assertTrue(AndroidLinkUsbTransition.isExpected(context, nowMillis = 20_000L))
        assertFalse(AndroidLinkUsbTransition.isExpected(context, nowMillis = 31_001L))
        assertFalse(AndroidLinkUsbTransition.isExpected(context, nowMillis = 31_002L))
    }

    @Test
    fun clearEndsTheWindowImmediately() {
        AndroidLinkUsbTransition.markExpected(context, nowMillis = 1_000L)
        AndroidLinkUsbTransition.clear(context)

        assertFalse(AndroidLinkUsbTransition.isExpected(context, nowMillis = 1_001L))
    }

    @Test
    fun explicitRetryRestartsTheAccessoryTrustWindow() {
        AndroidLinkUsbTransition.markExpected(context, nowMillis = 1_000L)
        AndroidLinkUsbTransition.clear(context)

        prepareAndroidLinkRetry(context, nowMillis = 40_000L)

        assertTrue(AndroidLinkUsbTransition.isExpected(context, nowMillis = 40_001L))
        assertFalse(AndroidLinkUsbTransition.isExpected(context, nowMillis = 70_001L))
    }
}
