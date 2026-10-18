package com.geekplay.projection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ConnectionStartPolicyTest {
    @Test
    fun userProblemsCarryStableCodesAndTypedActionsInsteadOfDisplayCopy() {
        val problem = ProjectionProblem(
            protocolId = ProtocolId("carplay"),
            category = ProjectionProblemCategory.PERMISSION,
            diagnosticCode = "usb.permission-denied",
            requiredAction = RequiredUserAction.GRANT_PERMISSION,
            retryable = true,
        )

        assertEquals(ProjectionProblemCategory.PERMISSION, problem.category)
        assertEquals(ProtocolId("carplay"), problem.protocolId)
        assertEquals(RequiredUserAction.GRANT_PERMISSION, problem.requiredAction)
        assertThrows(IllegalArgumentException::class.java) {
            problem.copy(diagnosticCode = "Display this sentence")
        }
        assertThrows(IllegalArgumentException::class.java) {
            problem.copy(diagnosticCode = "carplay.usb.permission-denied")
        }
    }

    private val target = ConnectionTargetId("opaque-peer")
    private val key = ConnectionMethodKey(ProtocolId("test-protocol"), ConnectionMethodId("wifi"))

    @Test
    fun activeConnectionRequiresAnOfferedDevice() {
        val offer = offer(ConnectionInitiation.SELECT_DEVICE)
        assertEquals(
            ConnectionStartDecision.Rejected(ConnectionStartRejection.DEVICE_REQUIRED),
            ConnectionStartPolicy.evaluate(offer, null, false),
        )
        assertEquals(
            ConnectionStartDecision.Rejected(ConnectionStartRejection.DEVICE_NOT_OFFERED),
            ConnectionStartPolicy.evaluate(offer, ConnectionTargetId("stale"), false),
        )
        assertEquals(
            ConnectionStartDecision.Ready(ConnectionStart.ConnectDevice(key, target)),
            ConnectionStartPolicy.evaluate(offer, target, false),
        )
    }

    @Test
    fun passiveConnectionNeverCarriesAPhantomTarget() {
        val offer = offer(ConnectionInitiation.WAIT_FOR_PHONE)
        for (selection in listOf(null, target, ConnectionTargetId("stale"))) {
            assertEquals(
                ConnectionStartDecision.Ready(ConnectionStart.WaitForPhone(key)),
                ConnectionStartPolicy.evaluate(offer, selection, false),
            )
        }
    }

    @Test
    fun ownershipAndAvailabilityAreRecheckedForEveryInitiation() {
        ConnectionInitiation.entries.forEach { initiation ->
            assertEquals(
                ConnectionStartDecision.Rejected(ConnectionStartRejection.RESOURCES_OWNED),
                ConnectionStartPolicy.evaluate(offer(initiation), target, true),
            )
            assertEquals(
                ConnectionStartDecision.Rejected(ConnectionStartRejection.UNAVAILABLE),
                ConnectionStartPolicy.evaluate(
                    ConnectionOffer(key, initiation, ConnectionAvailability.Unavailable("disabled")),
                    target,
                    false,
                ),
            )
        }
    }

    @Test
    fun usbRequiresAttachRatherThanWirelessStart() {
        assertEquals(
            ConnectionStartDecision.Rejected(ConnectionStartRejection.USB_ATTACH_REQUIRED),
            ConnectionStartPolicy.evaluate(offer(ConnectionInitiation.USB_ATTACH), target, false),
        )
    }

    @Test
    fun additionalProtocolsDoNotNeedDomainChanges() {
        listOf("carplay", "carlife", "android-auto", "iccoa", "hicar", "test-next").forEach { id ->
            val method = ConnectionMethodKey(ProtocolId(id), ConnectionMethodId("wifi-direct"))
            assertEquals(
                ConnectionStartDecision.Ready(ConnectionStart.ConnectDevice(method, target)),
                ConnectionStartPolicy.evaluate(
                    ConnectionOffer(
                        method, ConnectionInitiation.SELECT_DEVICE,
                        ConnectionAvailability.Available, setOf(target),
                    ),
                    target,
                    false,
                ),
            )
        }
    }

    @Test
    fun offerTakesASnapshotOfDiscoveryTargets() {
        val mutable = mutableSetOf(target)
        val offer = ConnectionOffer(key, ConnectionInitiation.SELECT_DEVICE, ConnectionAvailability.Available, mutable)
        mutable.clear()
        assertEquals(setOf(target), offer.targets)
        assertThrows(IllegalArgumentException::class.java) { ProtocolId("Unstable Display Name") }
    }

    private fun offer(initiation: ConnectionInitiation) =
        ConnectionOffer(key, initiation, ConnectionAvailability.Available, setOf(target))
}
