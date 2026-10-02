package com.shilapi.xcertplay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationAudioRouteTest {
    @Test
    fun selectableStreamsCoverTheE01AudioServiceRange() {
        assertEquals(
            (NavigationAudioRoute.FIRST_SELECTABLE_STREAM_TYPE..
                NavigationAudioRoute.LAST_SELECTABLE_STREAM_TYPE).toList(),
            NavigationAudioRoute.selectableStreamTypes,
        )
        NavigationAudioRoute.selectableStreamTypes.forEach { streamType ->
            assertEquals(streamType, NavigationAudioRoute.sanitize(streamType))
        }
        assertEquals(
            NavigationAudioRoute.STREAM_NAVI_TTS,
            NavigationAudioRoute.sanitize(
                NavigationAudioRoute.LAST_SELECTABLE_STREAM_TYPE + 1,
            ),
        )
    }

    @Test
    fun legacyNavigationSelectionIsNotFilteredByDeviceModel() {
        assertEquals(
            NavigationAudioRoute.STREAM_NAVI_ALERT,
            NavigationAudioRoute.legacyNavigationStreamType(
                selectedStreamType = NavigationAudioRoute.STREAM_NAVI_ALERT,
            ),
        )
        assertEquals(
            NavigationAudioRoute.STREAM_NAVI_TTS,
            NavigationAudioRoute.legacyNavigationStreamType(
                selectedStreamType = 99,
            ),
        )
    }

    @Test
    fun standardAndroidUsesAudioAttributesAndMediaFocusStream() {
        assertNull(
            NavigationAudioRoute.explicitNavigationStreamType(
                legacyRouting = false,
                selectedStreamType = NavigationAudioRoute.STREAM_NAVI_TTS,
            ),
        )
        assertEquals(
            NavigationAudioRoute.STREAM_MUSIC,
            NavigationAudioRoute.focusStreamType(
                legacyRouting = false,
                selectedStreamType = NavigationAudioRoute.STREAM_NAVI_TTS,
            ),
        )
        assertEquals(
            NavigationAudioRoute.STREAM_NAVI_ALERT,
            NavigationAudioRoute.explicitNavigationStreamType(
                legacyRouting = true,
                selectedStreamType = NavigationAudioRoute.STREAM_NAVI_ALERT,
            ),
        )
    }
}
