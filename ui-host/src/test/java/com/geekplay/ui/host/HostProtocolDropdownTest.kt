package com.geekplay.ui.host

import android.widget.Spinner
import com.geekplay.projection.ProtocolId
import com.geekplay.ui.geekplay.GeekPlayHostUiProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HostProtocolDropdownTest {
    private val context = RuntimeEnvironment.getApplication()
    private val palette = GeekPlayHostUiProvider.palette(dark = false)

    @Test
    fun directChoicesRemainPreferredUntilProtocolCountWouldCrowdTheHeader() {
        assertFalse(usesProtocolDropdown(1))
        assertFalse(usesProtocolDropdown(2))
        assertFalse(usesProtocolDropdown(3))
        assertTrue(usesProtocolDropdown(4))
        assertTrue(usesProtocolDropdown(50))
    }

    @Test
    fun dropdownCarriesAllProtocolsAndSubmitsOnlyAChangedSelection() {
        val choices = (0 until 50).map { index ->
            capability(ProtocolId("protocol-$index"))
        }
        val selected = choices[17].protocol
        val commands = mutableListOf<ProtocolId>()
        val dropdown = hostProtocolDropdown(context, palette)

        dropdown.bindHostProtocolDropdown(
            palette = palette,
            choices = choices,
            selectedProtocol = selected,
            selectionEnabled = true,
            onSelected = commands::add,
        )

        assertEquals(50, dropdown.adapter.count)
        assertEquals("Protocol 17", dropdown.selectedItem.toString())
        assertTrue(dropdown.isEnabled)
        dropdown.onItemSelectedListener!!.onItemSelected(dropdown, null, 17, 17L)
        assertTrue(commands.isEmpty())
        dropdown.onItemSelectedListener!!.onItemSelected(dropdown, null, 42, 42L)
        assertEquals(listOf(ProtocolId("protocol-42")), commands)
    }

    @Test
    fun oneProtocolIsVisibleButNotEditable() {
        val protocol = ProtocolId("carplay")
        val dropdown: Spinner = hostProtocolDropdown(context, palette)

        dropdown.bindHostProtocolDropdown(
            palette = palette,
            choices = listOf(capability(protocol)),
            selectedProtocol = protocol,
            selectionEnabled = true,
            onSelected = {},
        )

        assertFalse(dropdown.isEnabled)
        assertEquals("Carplay", dropdown.selectedItem.toString())
    }

    @Test
    fun unavailableProtocolCannotBeSubmittedFromTheDropdown() {
        val available = capability(ProtocolId("carplay"))
        val unavailable = capability(ProtocolId("hicar")).copy(
            selectable = false,
        )
        val commands = mutableListOf<ProtocolId>()
        val dropdown = hostProtocolDropdown(context, palette)

        dropdown.bindHostProtocolDropdown(
            palette = palette,
            choices = listOf(available, unavailable),
            selectedProtocol = available.protocol,
            selectionEnabled = true,
            onSelected = commands::add,
        )
        dropdown.onItemSelectedListener!!.onItemSelected(dropdown, null, 1, 1L)

        assertTrue(commands.isEmpty())
        assertFalse((dropdown.adapter as android.widget.ListAdapter).isEnabled(1))
    }

    private fun capability(protocol: ProtocolId): HostProtocolChoice =
        HostProtocolChoice(
            protocol = protocol,
            displayName = protocol.value
                .split('-')
                .joinToString(" ") { it.replaceFirstChar(Char::uppercase) },
            selectable = true,
        )
}
