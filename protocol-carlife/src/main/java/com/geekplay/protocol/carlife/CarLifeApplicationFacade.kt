package com.geekplay.protocol.carlife

import com.geekplay.application.PreparedProjectionStartResult
import com.geekplay.application.ProjectionApplication
import com.geekplay.application.ProjectionSessionAccessResult
import com.geekplay.application.ProjectionSessionPreparation
import com.geekplay.application.StopProjectionResult

import com.geekplay.projection.runtime.ProjectionSessionHandle
import com.geekplay.vehicle.DisplaySize

class CarLifeConnection internal constructor(
    internal val session: CarLifeSession,
    internal val handle: ProjectionSessionHandle,
    val presentation: CarLifeHostPresentation,
    val displaySize: DisplaySize,
) {
    internal val identity get() = handle.identity
    val connectionMethod get() = session.connectionMethod
    fun mediaEvidence() = session.mediaEvidence()
    fun networkEvidence() = session.networkEvidence()

    fun updateAppearance(appearance: com.geekplay.configuration.HostAppearance) {
        session.updateAppearance(appearance)
    }
}

sealed interface StartCarLifeResult {
    data class Started(val connection: CarLifeConnection) : StartCarLifeResult
    data object Busy : StartCarLifeResult
    data class Failed(val error: Throwable) : StartCarLifeResult
}

sealed interface AttachCarLifeResult {
    data class Attached(val connection: CarLifeConnection) : AttachCarLifeResult
    data object NoSession : AttachCarLifeResult
}

fun ProjectionApplication.startCarLife(
    request: CarLifeLaunchRequest,
    observer: CarLifeSessionObserver,
): StartCarLifeResult =
    when (
        val result = startPrepared(
            key = CARLIFE_RUNTIME_KEY,
            request = CarLifeProjectionStartRequest(request),
            prepare = prepareConnection(observer),
        )
    ) {
        is PreparedProjectionStartResult.Started ->
            StartCarLifeResult.Started(result.value.connection(result.handle))
        PreparedProjectionStartResult.Busy -> StartCarLifeResult.Busy
        is PreparedProjectionStartResult.Failed -> StartCarLifeResult.Failed(result.error)
    }

fun ProjectionApplication.startCarLifeSession(
    observer: CarLifeSessionObserver,
    createSession: () -> CarLifeSession,
): StartCarLifeResult =
    startCarLifeSessionPort(observer) {
        CarLifeProjectionSession(createSession())
    }

private fun ProjectionApplication.startCarLifeSessionPort(
    observer: CarLifeSessionObserver,
    createSession: () -> CarLifeProjectionSession,
): StartCarLifeResult =
    when (
        val result = startPreparedSession(
            protocolId = CARLIFE_PROTOCOL_ID,
            createSession = createSession,
            prepare = prepareConnection(observer),
        )
    ) {
        is PreparedProjectionStartResult.Started ->
            StartCarLifeResult.Started(result.value.connection(result.handle))
        PreparedProjectionStartResult.Busy -> StartCarLifeResult.Busy
        is PreparedProjectionStartResult.Failed -> StartCarLifeResult.Failed(result.error)
    }

fun ProjectionApplication.attachCarLife(
    observer: CarLifeSessionObserver,
): AttachCarLifeResult =
    when (
        val result = accessSession(CARLIFE_RUNTIME_KEY) { session ->
            val delegate = session.attachPresentation(observer)
            PreparedCarLifeConnection(
                session = session.session,
                presentation = CarLifeHostPresentation(delegate),
                displaySize = session.session.displaySize,
            ).connection(
                ProjectionSessionHandle(session.connectionMethod, session.identity),
            )
        }
    ) {
        is ProjectionSessionAccessResult.Accessed ->
            AttachCarLifeResult.Attached(result.value)
        ProjectionSessionAccessResult.NoSession,
        ProjectionSessionAccessResult.NotOwner,
        -> AttachCarLifeResult.NoSession
    }

fun ProjectionApplication.startRecoveryCarLife(
    caseId: com.geekplay.recovery.ProjectionRecoveryCaseId,
    request: CarLifeLaunchRequest,
    observer: CarLifeSessionObserver,
): StartCarLifeResult =
    when (
        val result = startRecoveryPrepared(
            caseId = caseId,
            key = CARLIFE_RUNTIME_KEY,
            request = CarLifeProjectionStartRequest(request),
            prepare = prepareConnection(observer),
        )
    ) {
        is PreparedProjectionStartResult.Started ->
            StartCarLifeResult.Started(result.value.connection(result.handle))
        PreparedProjectionStartResult.Busy -> StartCarLifeResult.Busy
        is PreparedProjectionStartResult.Failed -> StartCarLifeResult.Failed(result.error)
    }

fun ProjectionApplication.stopCarLife(
    expected: CarLifeConnection? = null,
    warningTimeoutMillis: Long,
    onDeferredCleanupFailure: ((Throwable) -> Unit)? = null,
): StopProjectionResult =
    expected?.let { stop(it.handle, warningTimeoutMillis, onDeferredCleanupFailure) }
        ?: stopProtocol(CARLIFE_PROTOCOL_ID, warningTimeoutMillis, onDeferredCleanupFailure)

private fun prepareConnection(
    observer: CarLifeSessionObserver,
): (
    CarLifeProjectionSession,
    com.geekplay.projection.runtime.ProjectionSessionLifecycleObserver,
) -> ProjectionSessionPreparation<PreparedCarLifeConnection> =
    { session, lifecycleObserver ->
        session.observeLifecycle(lifecycleObserver)
        val presentation = session.attachPresentation(observer)
        ProjectionSessionPreparation(
            value = PreparedCarLifeConnection(
                session = session.session,
                presentation = CarLifeHostPresentation(presentation),
                displaySize = session.session.displaySize,
            ),
            discardOnFailure = presentation::close,
        )
    }

private data class PreparedCarLifeConnection(
    val session: CarLifeSession,
    val presentation: CarLifeHostPresentation,
    val displaySize: DisplaySize,
) {
    fun connection(handle: ProjectionSessionHandle): CarLifeConnection =
        CarLifeConnection(
            session = session,
            handle = handle,
            presentation = presentation,
            displaySize = displaySize,
        )
}
