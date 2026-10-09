package com.shilapi.xcertplay.carlife

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarLifeAudioPolicyTest {
    @Test
    fun mediaNeverRequestsAudioFocus() {
        assertNull(
            carLifeAudioFocusGain(
                CarLifeAudioStream.MEDIA,
                isGkui = false,
                navigationDuckingEnabled = true,
            ),
        )
    }

    @Test
    fun standardAndroidTtsFollowsNavigationDuckingPreference() {
        assertNull(
            carLifeAudioFocusGain(
                CarLifeAudioStream.TTS,
                isGkui = false,
                navigationDuckingEnabled = false,
            ),
        )
        assertEquals(
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
            carLifeAudioFocusGain(
                CarLifeAudioStream.TTS,
                isGkui = false,
                navigationDuckingEnabled = true,
            ),
        )
    }

    @Test
    fun gkuiTtsAlwaysRequestsDuckableFocus() {
        assertEquals(
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
            carLifeAudioFocusGain(
                CarLifeAudioStream.TTS,
                isGkui = true,
                navigationDuckingEnabled = false,
            ),
        )
    }

    @Test
    fun voiceRecognitionKeepsTransientFocus() {
        assertEquals(
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
            carLifeAudioFocusGain(
                CarLifeAudioStream.VOICE_RECOGNITION,
                isGkui = false,
                navigationDuckingEnabled = false,
            ),
        )
    }
}
