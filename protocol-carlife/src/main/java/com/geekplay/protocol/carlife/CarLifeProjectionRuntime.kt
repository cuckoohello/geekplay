package com.geekplay.protocol.carlife

import com.geekplay.projection.runtime.ProjectionRuntimeKey
import com.geekplay.projection.runtime.ProjectionRuntimeRegistration
import com.geekplay.projection.runtime.ProjectionStartRequest
import com.geekplay.projection.runtime.ProjectionSessionCloseResult
import com.geekplay.projection.runtime.ProjectionSessionIdentity
import com.geekplay.projection.runtime.ProjectionSessionLifecycleObserver
import com.geekplay.projection.runtime.ProjectionSessionView
import com.geekplay.projection.runtime.TypedProjectionRuntimeRegistration
import com.geekplay.vehicle.input.VehicleInputSink

data class CarLifeProjectionStartRequest(
    val request: CarLifeLaunchRequest,
) : ProjectionStartRequest {
    override val connectionMethod
        get() = request.connectionMethod
}

class CarLifeProjectionSession(
    val session: CarLifeSession,
) : ProjectionSessionView<CarLifePresentation, CarLifeSessionObserver>,
    com.geekplay.projection.runtime.AudioSettingsSession {
    override fun updateNavigationAudioPolicy(policy: com.geekplay.vehicle.audio.NavigationAudioPolicy): Boolean =
        session.updateNavigationAudioPolicy(policy)
    override fun updateAudioOutputs(settings: com.geekplay.vehicle.audio.AudioOutputSettings): Boolean = session.updateAudioOutputs(settings)
    override val connectionMethod
        get() = session.connectionMethod
    override val identity = ProjectionSessionIdentity()
    override val inputSink: VehicleInputSink
        get() = session
    private var lifecycleObserver: ProjectionSessionLifecycleObserver =
        object : ProjectionSessionLifecycleObserver {}

    override fun start(observer: ProjectionSessionLifecycleObserver) {
        lifecycleObserver = observer
        session.observeUsbDisconnect { lifecycleObserver.onPhysicalTransportDisconnected() }
        try {
            session.start()
        } catch (error: Throwable) {
            lifecycleObserver = object : ProjectionSessionLifecycleObserver {}
            throw error
        }
    }

    override fun attachPresentation(
        observer: CarLifeSessionObserver,
    ): CarLifePresentation {
        return session.attachPresentation(
            object : CarLifeSessionObserver {
                override fun onSessionActive() {
                    lifecycleObserver.onActive()
                    observer.onSessionActive()
                }

                override fun onSessionEnded() {
                    lifecycleObserver.onEnded()
                    observer.onSessionEnded()
                }

                override fun onHostUiRequested() =
                    observer.onHostUiRequested()

                override fun onTransportError(error: CarLifeFailure) {
                    lifecycleObserver.onFailure(
                        IllegalStateException(error.detail),
                    )
                    observer.onTransportError(error)
                }

                override fun onDebugLog(message: String) =
                    observer.onDebugLog(message)

                override fun onStatus(status: CarLifeStatus) {
                    observer.onStatus(status)
                    if (status is CarLifeStatus.Failed) {
                        lifecycleObserver.onFailure(
                            IllegalStateException(
                                status.error.detail ?: "CarLife status failed",
                            ),
                        )
                    }
                }

                override fun onScreenStreamChanged(active: Boolean) =
                    observer.onScreenStreamChanged(active)
            },
        )
    }

    override fun observeLifecycle(observer: ProjectionSessionLifecycleObserver) {
        lifecycleObserver = observer
    }

    override fun closeAndAwait(
        warningTimeoutMillis: Long,
    ): ProjectionSessionCloseResult =
        session.closeAndAwait(warningTimeoutMillis).let { result ->
            ProjectionSessionCloseResult(
                completed = result.completed,
                exceededWarningTimeout = result.exceededWarningTimeout,
                cleanupFailure = result.networkRestoreFailure,
            )
        }
}

val CARLIFE_RUNTIME_KEY = ProjectionRuntimeKey(
    protocolId = CARLIFE_PROTOCOL_ID,
    requestClass = CarLifeProjectionStartRequest::class.java,
    sessionClass = CarLifeProjectionSession::class.java,
)

fun carLifeRuntimeRegistration(
    createSession: (CarLifeLaunchRequest) -> CarLifeSession,
): ProjectionRuntimeRegistration =
    TypedProjectionRuntimeRegistration(CARLIFE_RUNTIME_KEY) { request ->
        CarLifeProjectionSession(createSession(request.request))
    }
