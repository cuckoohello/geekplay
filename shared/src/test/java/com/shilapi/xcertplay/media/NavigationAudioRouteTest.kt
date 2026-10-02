package com.shilapi.xcertplay.media

import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationAudioRouteTest {
    @Test
    fun selectableStreamsCoverEverySupportedAndroidAndOemType() {
        assertEquals(
            (AudioOutputRoute.FIRST_SELECTABLE_STREAM_TYPE..
                AudioOutputRoute.LAST_SELECTABLE_STREAM_TYPE).toList(),
            AudioOutputRoute.selectableStreamTypes,
        )
        AudioOutputRoute.selectableStreamTypes.forEach { streamType ->
            assertEquals(
                streamType,
                AudioOutputRoute.sanitize(
                    streamType,
                    AudioOutputRoute.DEFAULT_MEDIA_STREAM_TYPE,
                ),
            )
        }
        assertEquals(
            AudioOutputRoute.DEFAULT_MEDIA_STREAM_TYPE,
            AudioOutputRoute.sanitize(
                AudioOutputRoute.LAST_SELECTABLE_STREAM_TYPE + 1,
                AudioOutputRoute.DEFAULT_MEDIA_STREAM_TYPE,
            ),
        )
        assertEquals(AudioOutputRoute.selectableStreamTypes, NavigationAudioRoute.selectableStreamTypes)
    }

    @Test
    fun legacyNavigationSelectionIsNotFilteredByDeviceModel() {
        assertEquals(
            NavigationAudioRoute.STREAM_ALARM,
            NavigationAudioRoute.STREAM_NAVIGATION_TURN_HINT,
        )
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

}
