package com.geekplay.protocol.carplay

import com.geekplay.application.PreparedProjectionStartResult
import com.geekplay.application.ProjectionApplication
import com.geekplay.application.ProjectionSessionAccessResult
import com.geekplay.application.ProjectionSessionPreparation
import com.geekplay.application.StopProjectionResult

import com.geekplay.projection.runtime.ProjectionSessionHandle
import com.geekplay.vehicle.DisplaySize

class CarPlayConnection internal constructor(
    internal val session: CarPlaySession,
    internal val handle: ProjectionSessionHandle,
    val presentation: CarPlayHostPresentation,
    val reusedAirPlayService: Boolean,
) {
    internal val identity get() = handle.identity
    val connectionMethod get() = session.connectionMethod
    val displaySize: DisplaySize get() = session.displaySize
    val startupVideo get() = session.startupVideo
    fun mediaEvidence() = session.mediaEvidence()
    fun networkEvidence() = session.networkEvidence()
    fun currentLaunchRequest() = session.currentLaunchRequest()
    fun showVideoTrialHome(trial: CarPlayVideoTrial) = session.showVideoTrialHome(trial)
}

sealed interface StartCarPlayResult {
    data class Started(val connection: CarPlayConnection) : StartCarPlayResult
    data object Busy : StartCarPlayResult
    data class Failed(val error: Throwable) : StartCarPlayResult
}

sealed interface AttachCarPlayResult {
    data class Attached(val connection: CarPlayConnection) : AttachCarPlayResult
    data object NoSession : AttachCarPlayResult
}

sealed interface ReconcileCarPlayResult {
    data object Accepted : ReconcileCarPlayResult
    data object Unchanged : ReconcileCarPlayResult
    data object NoSession : ReconcileCarPlayResult
    data object NotOwner : ReconcileCarPlayResult
}

fun ProjectionApplication.startCarPlay(
    request: CarPlayLaunchRequest,
    observer: CarPlaySessionObserver,
): StartCarPlayResult =
    when (
        val result = startPrepared(
            key = CARPLAY_RUNTIME_KEY,
            request = CarPlayProjectionStartRequest(request),
            prepare = prepareConnection(observer, reusedAirPlayService = false),
        )
    ) {
        is PreparedProjectionStartResult.Started ->
            StartCarPlayResult.Started(result.value.connection(result.handle))
        PreparedProjectionStartResult.Busy -> StartCarPlayResult.Busy
        is PreparedProjectionStartResult.Failed -> StartCarPlayResult.Failed(result.error)
    }

fun ProjectionApplication.startCarPlaySession(
    observer: CarPlaySessionObserver,
    createSession: () -> CarPlaySession,
): StartCarPlayResult =
    startCarPlaySessionPort(observer) {
        CarPlayProjectionSession(createSession())
    }

private fun ProjectionApplication.startCarPlaySessionPort(
    observer: CarPlaySessionObserver,
    createSession: () -> CarPlayProjectionSession,
): StartCarPlayResult =
    when (
        val result = startPreparedSession(
            protocolId = CARPLAY_PROTOCOL_ID,
            createSession = createSession,
            prepare = prepareConnection(observer, reusedAirPlayService = false),
        )
    ) {
        is PreparedProjectionStartResult.Started ->
            StartCarPlayResult.Started(result.value.connection(result.handle))
        PreparedProjectionStartResult.Busy -> StartCarPlayResult.Busy
        is PreparedProjectionStartResult.Failed -> StartCarPlayResult.Failed(result.error)
    }

fun ProjectionApplication.attachCarPlay(
    observer: CarPlaySessionObserver,
): AttachCarPlayResult =
    when (
        val result = accessSession(CARPLAY_RUNTIME_KEY) { session ->
            val delegate = session.attachPresentation(observer)
            PreparedCarPlayConnection(
                session = session.session,
                presentation = CarPlayHostPresentation(delegate),
                reusedAirPlayService = session.session.hasActiveAirPlayAttachment,
            ).connection(
                ProjectionSessionHandle(session.connectionMethod, session.identity),
            )
        }
    ) {
        is ProjectionSessionAccessResult.Accessed ->
            AttachCarPlayResult.Attached(result.value)
        ProjectionSessionAccessResult.NoSession,
        ProjectionSessionAccessResult.NotOwner,
        -> AttachCarPlayResult.NoSession
    }

fun ProjectionApplication.reconcileCarPlay(
    expected: CarPlayConnection,
    request: CarPlayLaunchRequest,
    displayOnly: Boolean = false,
): ReconcileCarPlayResult =
    when (
        val result = accessSession(
            key = CARPLAY_RUNTIME_KEY,
            expected = expected.handle,
        ) { session ->
            if (displayOnly) session.session.reconcileDisplay(request.display)
            else {
                session.session.reconcile(request)
                true
            }
        }
    ) {
        is ProjectionSessionAccessResult.Accessed ->
            if (result.value) ReconcileCarPlayResult.Accepted else ReconcileCarPlayResult.Unchanged
        ProjectionSessionAccessResult.NoSession -> ReconcileCarPlayResult.NoSession
        ProjectionSessionAccessResult.NotOwner -> ReconcileCarPlayResult.NotOwner
    }

fun ProjectionApplication.startRecoveryCarPlay(
    caseId: com.geekplay.recovery.ProjectionRecoveryCaseId,
    request: CarPlayLaunchRequest,
    observer: CarPlaySessionObserver,
): StartCarPlayResult =
    when (
        val result = startRecoveryPrepared(
            caseId = caseId,
            key = CARPLAY_RUNTIME_KEY,
            request = CarPlayProjectionStartRequest(request),
            prepare = prepareConnection(observer, reusedAirPlayService = false),
        )
    ) {
        is PreparedProjectionStartResult.Started ->
            StartCarPlayResult.Started(result.value.connection(result.handle))
        PreparedProjectionStartResult.Busy -> StartCarPlayResult.Busy
        is PreparedProjectionStartResult.Failed -> StartCarPlayResult.Failed(result.error)
    }

fun ProjectionApplication.stop(
    expected: CarPlayConnection? = null,
    warningTimeoutMillis: Long,
): StopProjectionResult =
    expected?.let { stop(it.handle, warningTimeoutMillis) }
        ?: stopProtocol(CARPLAY_PROTOCOL_ID, warningTimeoutMillis)

private fun prepareConnection(
    observer: CarPlaySessionObserver,
    reusedAirPlayService: Boolean,
): (
    CarPlayProjectionSession,
    com.geekplay.projection.runtime.ProjectionSessionLifecycleObserver,
) -> ProjectionSessionPreparation<PreparedCarPlayConnection> =
    { session, lifecycleObserver ->
        session.observeLifecycle(lifecycleObserver)
        val presentation = session.attachPresentation(observer)
        ProjectionSessionPreparation(
            value = PreparedCarPlayConnection(
                session = session.session,
                presentation = CarPlayHostPresentation(presentation),
                reusedAirPlayService = reusedAirPlayService,
            ),
            discardOnFailure = presentation::close,
        )
    }

private data class PreparedCarPlayConnection(
    val session: CarPlaySession,
    val presentation: CarPlayHostPresentation,
    val reusedAirPlayService: Boolean,
) {
    fun connection(handle: ProjectionSessionHandle): CarPlayConnection =
        CarPlayConnection(
            session = session,
            handle = handle,
            presentation = presentation,
            reusedAirPlayService = reusedAirPlayService,
        )
}
