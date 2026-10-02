package com.shilapi.xcertplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeelyVrKeyRoutingTest {
    @Test
    fun interceptsValidShortAndLongPressForActiveForegroundProjection() {
        listOf(
            GeelyVrKeyReceiver.ACTION_SHORT_PRESS,
            GeelyVrKeyReceiver.ACTION_LONG_PRESS,
        ).forEach { actionType ->
            assertTrue(
                GeelyVrKeyRouting.shouldIntercept(
                    action = GeelyVrKeyReceiver.ACTION_RVOICEASSIST,
                    eventType = GeelyVrKeyReceiver.EVENT_TYPE_VOICE_ASSIST,
                    actionType = actionType,
                    ordered = true,
                    projectionForeground = true,
                    sessionActive = true,
                    siriEnabled = true,
                ),
            )
        }
    }

    @Test
    fun preservesOemVoiceAssistantOutsideActiveForegroundProjection() {
        listOf(
            false to true,
            true to false,
        ).forEach { (projectionForeground, sessionActive) ->
            assertFalse(
                GeelyVrKeyRouting.shouldIntercept(
                    action = GeelyVrKeyReceiver.ACTION_RVOICEASSIST,
                    eventType = GeelyVrKeyReceiver.EVENT_TYPE_VOICE_ASSIST,
                    actionType = GeelyVrKeyReceiver.ACTION_SHORT_PRESS,
                    ordered = true,
                    projectionForeground = projectionForeground,
                    sessionActive = sessionActive,
                    siriEnabled = true,
                ),
            )
        }
    }

    @Test
    fun neverInterceptsUnorderedOrUnrelatedBroadcasts() {
        assertFalse(
            GeelyVrKeyRouting.shouldIntercept(
                action = GeelyVrKeyReceiver.ACTION_RVOICEASSIST,
                eventType = GeelyVrKeyReceiver.EVENT_TYPE_VOICE_ASSIST,
                actionType = GeelyVrKeyReceiver.ACTION_SHORT_PRESS,
                ordered = false,
                projectionForeground = true,
                sessionActive = true,
                siriEnabled = true,
            ),
        )
        assertFalse(
            GeelyVrKeyRouting.shouldIntercept(
                action = "ecarx.intent.action.ECARX_KEY_RCALL_EVENT",
                eventType = GeelyVrKeyReceiver.EVENT_TYPE_VOICE_ASSIST,
                actionType = GeelyVrKeyReceiver.ACTION_SHORT_PRESS,
                ordered = true,
                projectionForeground = true,
                sessionActive = true,
                siriEnabled = true,
            ),
        )
    }

    @Test
    fun preservesOemVoiceAssistantWhenSteeringWheelSiriIsDisabled() {
        assertFalse(
            GeelyVrKeyRouting.shouldIntercept(
                action = GeelyVrKeyReceiver.ACTION_RVOICEASSIST,
                eventType = GeelyVrKeyReceiver.EVENT_TYPE_VOICE_ASSIST,
                actionType = GeelyVrKeyReceiver.ACTION_SHORT_PRESS,
                ordered = true,
                projectionForeground = true,
                sessionActive = true,
                siriEnabled = false,
            ),
        )
    }

    @Test
    fun neverInterceptsGeelyBroadcastOnStandardAndroid() {
        assertFalse(
            GeelyVrKeyRouting.shouldIntercept(
                action = GeelyVrKeyReceiver.ACTION_RVOICEASSIST,
                eventType = GeelyVrKeyReceiver.EVENT_TYPE_VOICE_ASSIST,
                actionType = GeelyVrKeyReceiver.ACTION_SHORT_PRESS,
                ordered = true,
                projectionForeground = true,
                sessionActive = true,
                siriEnabled = true,
                gkui = false,
            ),
        )
    }

    @Test
    fun rejectsMissingOrInvalidExtras() {
        listOf(
            -1 to GeelyVrKeyReceiver.ACTION_SHORT_PRESS,
            200005 to GeelyVrKeyReceiver.ACTION_SHORT_PRESS,
            GeelyVrKeyReceiver.EVENT_TYPE_VOICE_ASSIST to -1,
            GeelyVrKeyReceiver.EVENT_TYPE_VOICE_ASSIST to 2,
        ).forEach { (eventType, actionType) ->
            assertFalse(
                GeelyVrKeyRouting.shouldIntercept(
                    action = GeelyVrKeyReceiver.ACTION_RVOICEASSIST,
                    eventType = eventType,
                    actionType = actionType,
                    ordered = true,
                    projectionForeground = true,
                    sessionActive = true,
                    siriEnabled = true,
                ),
            )
        }
    }
}
