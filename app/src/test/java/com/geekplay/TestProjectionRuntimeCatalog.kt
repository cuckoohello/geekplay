package com.geekplay

import com.geekplay.projection.runtime.ProjectionRuntimeCatalog
import com.geekplay.projection.runtime.ProjectionRuntimeKey
import com.geekplay.projection.runtime.ProjectionRuntimeRegistration
import com.geekplay.projection.runtime.ProjectionSession
import com.geekplay.projection.runtime.ProjectionSessionCloseResult
import com.geekplay.projection.runtime.ProjectionSessionIdentity
import com.geekplay.projection.runtime.ProjectionSessionLifecycleObserver
import com.geekplay.projection.runtime.ProjectionStartRequest
import com.geekplay.projection.runtime.TypedProjectionRuntimeRegistration
import com.geekplay.protocol.carlife.CarLifeLaunchRequest
import com.geekplay.protocol.carlife.CarLifeSession
import com.geekplay.protocol.carlife.carLifeRuntimeRegistration
import com.geekplay.protocol.carplay.CarPlayLaunchRequest
import com.geekplay.protocol.carplay.CarPlaySession
import com.geekplay.protocol.carplay.carPlayRuntimeRegistration
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.vehicle.input.VehicleInputSink

internal fun testProjectionRuntimeCatalog(
    createCarPlaySession: (CarPlayLaunchRequest) -> CarPlaySession,
    createCarLifeSession: (CarLifeLaunchRequest) -> CarLifeSession,
): ProjectionRuntimeCatalog =
    ProjectionRuntimeCatalog(
        listOf(
            carPlayRuntimeRegistration(createCarPlaySession),
            carLifeRuntimeRegistration(createCarLifeSession),
        ),
    )

internal class TestHostProtocolRuntimeFactory(
    override val protocolId: ProtocolId,
) : HostProtocolRuntimeFactory {
    private val key = ProjectionRuntimeKey(
        protocolId = protocolId,
        requestClass = TestProjectionStartRequest::class.java,
        sessionClass = TestProjectionSession::class.java,
    )

    override fun createRegistration(
        environment: HostProtocolRuntimeEnvironment,
    ): ProjectionRuntimeRegistration =
        TypedProjectionRuntimeRegistration(key) {
            TestProjectionSession(protocolId)
        }
}

private class TestProjectionStartRequest(
    protocolId: ProtocolId,
) : ProjectionStartRequest {
    override val connectionMethod =
        ConnectionMethodKey(protocolId, ConnectionMethodId("test"))
}

private class TestProjectionSession(
    protocolId: ProtocolId,
) : ProjectionSession {
    override val connectionMethod =
        ConnectionMethodKey(protocolId, ConnectionMethodId("test"))
    override val identity = ProjectionSessionIdentity()
    override val inputSink = VehicleInputSink { false }

    override fun start(observer: ProjectionSessionLifecycleObserver) = Unit

    override fun closeAndAwait(
        warningTimeoutMillis: Long,
    ): ProjectionSessionCloseResult =
        ProjectionSessionCloseResult(
            completed = true,
            exceededWarningTimeout = false,
        )
}
