package com.geekplay.projection.runtime

import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.vehicle.input.VehicleInputSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProjectionRuntimeCatalogTest {
    private val protocolId = ProtocolId("test")
    private val expectedMethod =
        ConnectionMethodKey(protocolId, ConnectionMethodId("expected"))
    private val unexpectedMethod =
        ConnectionMethodKey(protocolId, ConnectionMethodId("unexpected"))
    private val key = ProjectionRuntimeKey(
        protocolId = protocolId,
        requestClass = Request::class.java,
        sessionClass = Session::class.java,
    )

    @Test
    fun runtimeRejectsASessionForAnotherMethodOfTheSameProtocol() {
        val mismatched = Session(unexpectedMethod)
        val catalog = ProjectionRuntimeCatalog(
            listOf(TypedProjectionRuntimeRegistration(key) { mismatched }),
        )

        assertThrows(IllegalArgumentException::class.java) {
            catalog.create(key, Request(expectedMethod))
        }

        assertEquals(1, mismatched.closeCalls)
    }

    private data class Request(
        override val connectionMethod: ConnectionMethodKey,
    ) : ProjectionStartRequest

    private class Session(
        override val connectionMethod: ConnectionMethodKey,
    ) : ProjectionSession {
        override val identity = ProjectionSessionIdentity()
        override val inputSink = VehicleInputSink { false }
        var closeCalls = 0

        override fun start(observer: ProjectionSessionLifecycleObserver) = Unit

        override fun closeAndAwait(
            warningTimeoutMillis: Long,
        ): ProjectionSessionCloseResult {
            closeCalls += 1
            return ProjectionSessionCloseResult(
                completed = true,
                exceededWarningTimeout = false,
            )
        }
    }
}
