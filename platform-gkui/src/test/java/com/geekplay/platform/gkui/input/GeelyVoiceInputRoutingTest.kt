package com.geekplay.platform.gkui.input

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeelyVoiceInputRoutingTest {
    @Test
    fun acceptsOnlyExactOrderedShortAndLongVoiceEvents() {
        listOf(
            GeelyVoiceInputSource.ACTION_SHORT_PRESS,
            GeelyVoiceInputSource.ACTION_LONG_PRESS,
        ).forEach { actionType ->
            assertTrue(
                GeelyVoiceInputRouting.shouldRoute(
                    action = GeelyVoiceInputSource.ACTION_RVOICEASSIST,
                    eventType = GeelyVoiceInputSource.EVENT_TYPE_VOICE_ASSIST,
                    actionType = actionType,
                    ordered = true,
                ),
            )
        }
    }

    @Test
    fun rejectsUnorderedUnrelatedAndMalformedEvents() {
        assertFalse(
            GeelyVoiceInputRouting.shouldRoute(
                action = GeelyVoiceInputSource.ACTION_RVOICEASSIST,
                eventType = GeelyVoiceInputSource.EVENT_TYPE_VOICE_ASSIST,
                actionType = GeelyVoiceInputSource.ACTION_SHORT_PRESS,
                ordered = false,
            ),
        )
        assertFalse(
            GeelyVoiceInputRouting.shouldRoute(
                action = "ecarx.intent.action.ECARX_KEY_RCALL_EVENT",
                eventType = GeelyVoiceInputSource.EVENT_TYPE_VOICE_ASSIST,
                actionType = GeelyVoiceInputSource.ACTION_SHORT_PRESS,
                ordered = true,
            ),
        )
        listOf(
            -1 to GeelyVoiceInputSource.ACTION_SHORT_PRESS,
            200005 to GeelyVoiceInputSource.ACTION_SHORT_PRESS,
            GeelyVoiceInputSource.EVENT_TYPE_VOICE_ASSIST to -1,
            GeelyVoiceInputSource.EVENT_TYPE_VOICE_ASSIST to 2,
        ).forEach { (eventType, actionType) ->
            assertFalse(
                GeelyVoiceInputRouting.shouldRoute(
                    action = GeelyVoiceInputSource.ACTION_RVOICEASSIST,
                    eventType = eventType,
                    actionType = actionType,
                    ordered = true,
                ),
            )
        }
    }
}
