package com.shilapi.xcertplay

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], manifest = Config.NONE)
class HostNetworkSettingsTest {
    @Test
    fun hiddenPackageVisibilityRetainsFiniteStandardFallbacks() {
        val candidates = HostNetworkSettings.candidates(
            RuntimeEnvironment.getApplication(),
            WirelessHotspotMode.WIFI_P2P,
            legacySoftAp = false,
        )

        assertEquals(
            listOf(
                Settings.ACTION_WIFI_SETTINGS,
                Settings.ACTION_WIRELESS_SETTINGS,
                Settings.ACTION_SETTINGS,
            ),
            candidates.map { it.intent.action },
        )
        assertTrue(candidates.all { it.label == R.string.host_open_car_settings })
    }

    @Test
    fun openTriesCandidatesInOrderAndStopsAfterFirstSuccessfulLaunch() {
        val candidates = listOf(
            destination("first"),
            destination("second"),
            destination("third"),
        )
        val attempted = mutableListOf<String?>()

        val opened = HostNetworkSettings.open(candidates) { intent ->
            attempted += intent.action
            when (intent.action) {
                "first" -> throw ActivityNotFoundException()
                "second" -> throw SecurityException()
            }
        }

        assertTrue(opened)
        assertEquals(listOf("first", "second", "third"), attempted)
    }

    @Test
    fun openReturnsFalseWhenEveryCandidateIsUnavailable() {
        val candidates = listOf(destination("first"), destination("second"))

        assertFalse(
            HostNetworkSettings.open(candidates) {
                throw ActivityNotFoundException()
            },
        )
    }

    private fun destination(action: String) = HostNetworkSettings.Destination(
        Intent(action),
        R.string.host_open_car_settings,
    )
}
