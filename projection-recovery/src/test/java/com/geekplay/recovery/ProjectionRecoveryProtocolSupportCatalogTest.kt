package com.geekplay.recovery

import com.geekplay.projection.ProtocolId
import com.geekplay.transport.BlockingDuplexByteStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ProjectionRecoveryProtocolSupportCatalogTest {
    @Test
    fun openProtocolIdsResolveWithoutCentralEnumeration() {
        val supports = (0 until 50).map { index ->
            FakeSupport(ProtocolId("protocol-$index"))
        }
        val catalog = ProjectionRecoveryProtocolSupportCatalog(supports)

        assertEquals(supports, catalog.supports)
        supports.forEach { support ->
            assertEquals(support, catalog.require(support.protocolId))
        }
        assertNull(catalog.find(ProtocolId("future")))
    }

    @Test
    fun duplicateProtocolSupportIsRejected() {
        val support = FakeSupport(ProtocolId("duplicate"))

        assertThrows(IllegalArgumentException::class.java) {
            ProjectionRecoveryProtocolSupportCatalog(listOf(support, support))
        }
    }

    private class FakeSupport(
        override val protocolId: ProtocolId,
    ) : ProjectionRecoveryProtocolSupport {
        override val channel = ProjectionRecoveryChannels.SERIAL_PORT

        override fun validateCandidateLink(
            stream: BlockingDuplexByteStream,
        ): ProjectionRecoveryValidationFailure? = null
    }
}
