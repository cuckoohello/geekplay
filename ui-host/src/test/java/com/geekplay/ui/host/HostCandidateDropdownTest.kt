package com.geekplay.ui.host

import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.ui.geekplay.GeekPlayHostUiProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HostCandidateDropdownTest {
    private val context = RuntimeEnvironment.getApplication()
    private val palette = GeekPlayHostUiProvider.palette(dark = false)
    private val method = ConnectionMethodKey(
        ProtocolId("carplay"),
        ConnectionMethodId("wireless"),
    )

    @Test
    fun oneCandidateIsAutoSelectedWithoutPresentingAFalseDropdownAffordance() {
        val dropdown = hostCandidateDropdown(
            context = context,
            palette = palette,
            candidates = listOf(candidate("only")),
            selectedCandidateId = null,
            selectionEnabled = true,
            onSelected = {},
        )

        assertFalse(dropdown.isEnabled)
        assertFalse(dropdown.background is HostDropdownBackground)
    }

    @Test
    fun multipleCandidatesRemainEditableAndExposeTheDropdownAffordance() {
        val dropdown = hostCandidateDropdown(
            context = context,
            palette = palette,
            candidates = listOf(candidate("first"), candidate("second")),
            selectedCandidateId = "first",
            selectionEnabled = true,
            onSelected = {},
        )

        assertTrue(dropdown.isEnabled)
        assertTrue(dropdown.background is HostDropdownBackground)
    }

    private fun candidate(id: String) = HostWirelessProjectionCandidate(
        id = id,
        name = id,
        detail = "Paired",
        methodKey = method,
    )
}
