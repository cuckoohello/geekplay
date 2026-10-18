package com.geekplay.ui.host

import com.geekplay.projection.ConnectionInitiation
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HostProtocolChoiceTest {
    @Test
    fun methodsCollapseIntoOneProtocolChoiceWithoutChoosingARepresentativeTransport() {
        val carPlay = ProtocolId("carplay")
        val carLife = ProtocolId("carlife")
        val choices = listOf(
            capability(carPlay, "usb", "CarPlay", available = false),
            capability(carPlay, "wireless", "CarPlay", available = true),
            capability(carLife, "usb", "CarLife", available = false),
        ).toHostProtocolChoices()

        assertEquals(listOf(carPlay, carLife), choices.map(HostProtocolChoice::protocol))
        assertEquals(listOf("CarPlay", "CarLife"), choices.map(HostProtocolChoice::displayName))
        assertTrue(choices[0].selectable)
        assertFalse(choices[1].selectable)
    }

    @Test
    fun inconsistentProtocolIdentityIsRejectedAtTheUiBoundary() {
        val carLife = ProtocolId("carlife")

        assertThrows(IllegalArgumentException::class.java) {
            listOf(
                capability(carLife, "usb", "CarLife", available = true),
                capability(carLife, "wireless", "Carlife", available = true),
            ).toHostProtocolChoices()
        }
    }

    @Test
    fun connectionStateComputesProtocolChoicesOnceForAllUiConsumers() {
        val carPlay = ProtocolId("carplay")
        val state = HostConnectionUiState(
            capabilities = listOf(
                capability(carPlay, "usb", "CarPlay", available = false),
                capability(carPlay, "wireless", "CarPlay", available = true),
            ),
        )

        assertEquals(
            listOf(HostProtocolChoice(carPlay, "CarPlay", selectable = true)),
            state.protocolChoices(
                com.geekplay.configuration.ProjectionSettings(
                    selectedProtocol = carPlay,
                    selectedMethodByProtocol = mapOf(
                        carPlay to ConnectionMethodId("wireless"),
                    ),
                ),
            ),
        )
    }

    @Test
    fun disabledProtocolRemainsVisibleButCannotBeSelected() {
        val carPlay = ProtocolId("carplay")
        val projection = com.geekplay.configuration.ProjectionSettings(
            selectedProtocol = carPlay,
            selectedMethodByProtocol = mapOf(
                carPlay to ConnectionMethodId("wireless"),
            ),
            protocolEnabledOverrides = mapOf(carPlay to false),
        )
        val state = HostConnectionUiState(
            capabilities = listOf(
                capability(carPlay, "wireless", "CarPlay", available = true),
            ),
        )

        assertEquals(
            listOf(HostProtocolChoice(carPlay, "CarPlay", selectable = false)),
            state.protocolChoices(projection),
        )
    }

    @Test
    fun wiredSettingsCopyCannotLeakOntoWirelessMethods() {
        val carPlay = ProtocolId("carplay")

        assertThrows(IllegalArgumentException::class.java) {
            capability(carPlay, "wireless", "CarPlay", available = true).copy(
                wiredSettings = HostWiredConnectionSettings(
                    title = "Allow wired CarPlay",
                    description = "Connect over USB.",
                ),
            )
        }
    }

    @Test
    fun capabilityCannotContradictItsConnectionInitiation() {
        val carPlay = ProtocolId("carplay")

        assertThrows(IllegalArgumentException::class.java) {
            capability(carPlay, "wireless", "CarPlay", available = true).copy(
                initiation = ConnectionInitiation.USB_ATTACH,
            )
        }
    }

    private fun capability(
        protocol: ProtocolId,
        method: String,
        protocolName: String,
        available: Boolean,
    ) = HostConnectionCapability(
        kind =
            if (method == "usb") ConnectionMethodKind.USB
            else ConnectionMethodKind.WIRELESS,
        available = available,
        unavailableReason = "Unavailable".takeUnless { available },
        methodKey = ConnectionMethodKey(protocol, ConnectionMethodId(method)),
        initiation =
            if (method == "usb") ConnectionInitiation.USB_ATTACH
            else ConnectionInitiation.SELECT_DEVICE,
        protocolDisplayName = protocolName,
        methodDisplayName = method,
        connectionDisplayName = "$protocolName · $method",
        wiredSettings =
            if (method == "usb") {
                HostWiredConnectionSettings(
                    title = "Allow wired $protocolName",
                    description = "Connect $protocolName over USB.",
                )
            } else {
                null
            },
        connectionHelp = "Follow the phone prompts.",
    )
}
