package com.geekplay.ui.host

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostCommandBoundaryTest {
    @Test
    fun commandFamiliesAreDisjointAndExhaustTheUiBoundary() {
        val families = listOf(
            HostSettingsCommand::class.java,
            HostConnectionCommand::class.java,
            HostProtocolCommand::class.java,
            HostVehicleCommand::class.java,
            HostMaintenanceCommand::class.java,
        )
        val commandTypes = families.flatMap { it.declaredClasses.toList() }

        assertTrue(commandTypes.isNotEmpty())
        assertEquals(commandTypes.size, commandTypes.distinct().size)
        commandTypes.forEach { command ->
            assertTrue(HostUiCommand::class.java.isAssignableFrom(command))
            assertEquals(
                1,
                families.count { family -> family.isAssignableFrom(command) },
            )
        }
    }

    @Test
    fun settingsAndConnectionCommandsRemainDisjointWithoutAMarkerHierarchy() {
        assertTrue(
            HostSettingsCommand::class.java.declaredClasses.any {
                it == HostSettingsCommand.SetConnectionKindEnabled::class.java
            },
        )
        assertTrue(
            HostSettingsCommand::class.java.declaredClasses.any {
                it == HostSettingsCommand.SetProtocolEnabled::class.java
            },
        )
        assertFalse(
            HostConnectionCommand::class.java.declaredClasses.any {
                it.simpleName == "SetConnectionKindEnabled" ||
                    it.simpleName == "SetProtocolEnabled"
            },
        )
        assertFalse(
            HostSettingsCommand::class.java.declaredClasses.any {
                it.simpleName == "Mutation"
            },
        )
    }

    @Test
    fun protocolAndWirelessModeSelectionsHaveDistinctCommands() {
        assertTrue(
            HostConnectionCommand::class.java.declaredClasses.any {
                it == HostConnectionCommand.SelectProtocol::class.java
            },
        )
        assertFalse(
            HostConnectionCommand::class.java.declaredClasses.any {
                it.simpleName == "SelectMethod"
            },
        )
    }
}
