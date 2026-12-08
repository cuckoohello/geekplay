package com.geekplay.protocol.carplay

import com.geekplay.projection.runtime.ProjectionRuntimeKey
import com.geekplay.projection.runtime.ProjectionRuntimeRegistration
import com.geekplay.projection.runtime.ProjectionStartRequest
import com.geekplay.projection.runtime.ProjectionSessionCloseResult
import com.geekplay.projection.runtime.ProjectionSessionIdentity
import com.geekplay.projection.runtime.ProjectionSessionLifecycleObserver
import com.geekplay.projection.runtime.ProjectionSessionView
import com.geekplay.projection.runtime.TypedProjectionRuntimeRegistration
import com.geekplay.vehicle.input.VehicleInputSink
import com.geekplay.orchestration.CarPlayFailure
import com.geekplay.orchestration.CarPlayStatus

data class CarPlayProjectionStartRequest(
    val request: CarPlayLaunchRequest,
) : ProjectionStartRequest {
    override val connectionMethod
        get() = request.connectionMethod
}

class CarPlayProjectionSession(
    val session: CarPlaySession,
) : ProjectionSessionView<CarPlayPresentation, CarPlaySessionObserver>,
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
        session.observeWiredDeviceDisconnect { lifecycleObserver.onPhysicalTransportDisconnected() }
        try {
            session.start()
        } catch (error: Throwable) {
            lifecycleObserver = object : ProjectionSessionLifecycleObserver {}
            throw error
        }
    }

    override fun attachPresentation(
        observer: CarPlaySessionObserver,
    ): CarPlayPresentation {
        return session.attachPresentation(
            object : CarPlaySessionObserver {
                override fun onSessionActive() {
                    lifecycleObserver.onActive()
                    observer.onSessionActive()
                }

                override fun onSessionEnded() {
                    lifecycleObserver.onEnded()
                    observer.onSessionEnded()
                }

                override fun onHostUiRequested() = observer.onHostUiRequested()

                override fun onTransportError(failure: CarPlayFailure) {
                    lifecycleObserver.onFailure(
                        IllegalStateException(failure.detail),
                    )
                    observer.onTransportError(failure)
                }

                override fun onDebugLog(message: String) =
                    observer.onDebugLog(message)

                override fun onStatus(status: CarPlayStatus) {
                    observer.onStatus(status)
                    if (status is CarPlayStatus.Failed) {
                        lifecycleObserver.onFailure(
                            IllegalStateException(
                                status.failure.detail ?: "CarPlay status failed",
                            ),
                        )
                    }
                }

                override fun onScreenStreamChanged(type: Int, active: Boolean) =
                    observer.onScreenStreamChanged(type, active)

                override fun onStartupVideoChanged() = observer.onStartupVideoChanged()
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
            )
        }
}

val CARPLAY_RUNTIME_KEY = ProjectionRuntimeKey(
    protocolId = CARPLAY_PROTOCOL_ID,
    requestClass = CarPlayProjectionStartRequest::class.java,
    sessionClass = CarPlayProjectionSession::class.java,
)

fun carPlayRuntimeRegistration(
    createSession: (CarPlayLaunchRequest) -> CarPlaySession,
): ProjectionRuntimeRegistration =
    TypedProjectionRuntimeRegistration(CARPLAY_RUNTIME_KEY) { request ->
        CarPlayProjectionSession(createSession(request.request))
    }
