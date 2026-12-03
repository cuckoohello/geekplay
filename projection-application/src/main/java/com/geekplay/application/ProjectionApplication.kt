package com.geekplay.application

import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.runtime.ProjectionRuntimeCatalog
import com.geekplay.projection.runtime.ProjectionRuntimeKey
import com.geekplay.projection.runtime.ProjectionStartRequest
import com.geekplay.projection.runtime.ProjectionSessionCloseResult
import com.geekplay.projection.runtime.ProjectionSessionHandle
import com.geekplay.projection.runtime.ProjectionSessionIdentity
import com.geekplay.projection.runtime.ProjectionSessionLifecycleObserver
import com.geekplay.projection.runtime.ProjectionSession
import com.geekplay.projection.runtime.SingleSessionOwner
import com.geekplay.projection.runtime.StartProjectionResult
import com.geekplay.recovery.ProjectionRecoveryActionResult
import com.geekplay.recovery.ProjectionRecoveryBackend
import com.geekplay.recovery.ProjectionRecoveryCaseId
import com.geekplay.recovery.ProjectionRecoveryEffect
import com.geekplay.recovery.ProjectionRecoveryEvent
import com.geekplay.recovery.ProjectionRecoveryFailure
import com.geekplay.recovery.ProjectionRecoveryFailureDisposition
import com.geekplay.recovery.ProjectionRecoveryInstallResult
import com.geekplay.recovery.ProjectionRecoveryMachine
import com.geekplay.recovery.ProjectionRecoveryPlan
import com.geekplay.recovery.ProjectionRecoveryPreflightResult
import com.geekplay.recovery.ProjectionRecoveryReleaseOutcome
import com.geekplay.recovery.ProjectionRecoveryState
import com.geekplay.recovery.ProjectionRecoveryTrigger
import com.geekplay.projection.ProjectionControllerFailure
import com.geekplay.recovery.UnavailableProjectionRecoveryBackend
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.VehicleInputRouter
import com.geekplay.vehicle.input.VehicleInputSink
import java.io.Closeable
import java.util.concurrent.Executor
import java.util.concurrent.Executors

enum class ProjectionPhase {
    IDLE,
    RUNNING,
    STOPPING,
    RECOVERING,
}

sealed interface StopProjectionResult {
    data object NoSession : StopProjectionResult
    data object AlreadyStopping : StopProjectionResult
    data object NotOwner : StopProjectionResult
    data class Stopped(
        val exceededWarningTimeout: Boolean,
        val cleanupFailure: Throwable? = null,
    ) : StopProjectionResult
    data class Incomplete(val exceededWarningTimeout: Boolean) : StopProjectionResult
}

sealed interface ConfirmProjectionRecoveryResult {
    data object Accepted : ConfirmProjectionRecoveryResult
    data object NotAwaitingConfirmation : ConfirmProjectionRecoveryResult
    data object SourceSessionChanged : ConfirmProjectionRecoveryResult
}

fun interface ProjectionRecoveryObserver {
    fun onStateChanged(state: ProjectionRecoveryState)
}

class ProjectionApplication(
    private val runtimeCatalog: ProjectionRuntimeCatalog = ProjectionRuntimeCatalog.EMPTY,
    private val stopCompletionExecutor: Executor = createStopCompletionExecutor(),
    private val recoveryBackend: ProjectionRecoveryBackend =
        UnavailableProjectionRecoveryBackend,
    private val recoveryExecutor: Executor = createRecoveryExecutor(),
    private val vehicleInputRouter: VehicleInputRouter = VehicleInputRouter(),
    private val releaseIdleProjectionResources: () -> Unit = {},
) : VehicleInputSink {
    private val lifecycleLock = Any()
    private val owner = SingleSessionOwner<OwnedApplicationOperation>()
    private val recoveryMachine = ProjectionRecoveryMachine()
    private val recoverySources =
        mutableMapOf<ProjectionRecoveryCaseId, RecoverySource>()
    private val recoveryPlans =
        mutableMapOf<ProjectionRecoveryCaseId, ProjectionRecoveryPlan>()
    private val recoveryObservers = linkedSetOf<ProjectionRecoveryObserver>()
    private val disconnectObservers = linkedSetOf<() -> Unit>()
    @Volatile var userDisconnected: Boolean = false
        private set
    @Volatile var userDisconnectInProgress: Boolean = false
        private set
    @Volatile var userDisconnectCleanupFailure: Throwable? = null
        private set

    fun allowExplicitConnection(): Boolean = synchronized(lifecycleLock) {
        if (userDisconnectInProgress || phase == ProjectionPhase.STOPPING ||
            phase == ProjectionPhase.RECOVERING) return@synchronized false
        userDisconnected = false
        userDisconnectCleanupFailure = null
        true
    }

    fun observeUserDisconnect(observer: () -> Unit): Closeable {
        synchronized(lifecycleLock) { disconnectObservers += observer }
        if (userDisconnected) observer()
        return Closeable { synchronized(lifecycleLock) { disconnectObservers -= observer } }
    }

    /** Revokes pending starts before asynchronous teardown, irrespective of the UI entry point. */
    fun disconnectByUser(warningTimeoutMillis: Long = 4_000L) = requestDisconnect(null, warningTimeoutMillis)

    private fun requestDisconnect(expected: OwnedProjectionSession?, warningTimeoutMillis: Long = 4_000L) {
        val handle = synchronized(lifecycleLock) {
            val active = owner.current() as? OwnedProjectionSession
            if (expected != null && active !== expected) return
            userDisconnected = true
            if (userDisconnectInProgress) return
            userDisconnectInProgress = true
            if (active != null) userDisconnectCleanupFailure = null
            active?.let(::deactivateVehicleInputLocked)
            active?.let { ProjectionSessionHandle(it.connectionMethod, it.sessionIdentity) }
        }
        publishUserDisconnect()
        stopCompletionExecutor.execute {
            try {
                if (handle != null) stop(handle, warningTimeoutMillis)
                val state = recoveryMachine.state
                when (state) {
                    is ProjectionRecoveryState.AwaitConfirmation -> declineRecovery(state.caseId)
                    is ProjectionRecoveryState.Reconnect -> cancelRecoveryReconnect(state.caseId)
                    else -> Unit // Never interrupt an in-flight firmware write.
                }
            } finally {
                userDisconnectInProgress = false
                publishUserDisconnect()
            }
        }
    }

    private fun publishUserDisconnect() {
        val observers = synchronized(lifecycleLock) { disconnectObservers.toList() }
        observers.forEach { runCatching { it() } }
    }

    fun updateNavigationAudioPolicy(policy: com.geekplay.vehicle.audio.NavigationAudioPolicy): Boolean =
        synchronized(lifecycleLock) {
            val session = (owner.current() as? OwnedProjectionSession)?.session ?: return@synchronized false
            (session as? com.geekplay.projection.runtime.AudioSettingsSession)
                ?.updateNavigationAudioPolicy(policy) == true
        }

    fun updateAudioOutputs(settings: com.geekplay.vehicle.audio.AudioOutputSettings): Boolean = synchronized(lifecycleLock) {
        val session = (owner.current() as? OwnedProjectionSession)?.session ?: return@synchronized false
        (session as? com.geekplay.projection.runtime.AudioSettingsSession)?.updateAudioOutputs(settings) == true
    }

    val phase: ProjectionPhase
        get() = when (owner.phase) {
            SingleSessionOwner.Phase.IDLE -> ProjectionPhase.IDLE
            SingleSessionOwner.Phase.RUNNING ->
                if (owner.current() is OwnedRecoveryOperation) {
                    ProjectionPhase.RECOVERING
                } else {
                    ProjectionPhase.RUNNING
                }
            SingleSessionOwner.Phase.STOPPING -> ProjectionPhase.STOPPING
        }

    val activeMethod: ConnectionMethodKey?
        get() = (owner.current() as? OwnedProjectionSession)?.connectionMethod

    val recoveryState: ProjectionRecoveryState
        get() = recoveryMachine.state

    /** Off-main exit barrier after the active session has fully stopped. */
    fun releaseIdleResources() = synchronized(lifecycleLock) {
        check(owner.phase == SingleSessionOwner.Phase.IDLE) {
            "Projection must stop before releasing idle resources"
        }
        releaseIdleProjectionResources()
    }

    override fun submit(input: VehicleInput): Boolean =
        vehicleInputRouter.submit(input)

    fun <
        Request : ProjectionStartRequest,
        Session : ProjectionSession,
        Value,
        > startPrepared(
        key: ProjectionRuntimeKey<Request, Session>,
        request: Request,
        prepare: (
            session: Session,
            lifecycleObserver: ProjectionSessionLifecycleObserver,
        ) -> ProjectionSessionPreparation<Value>,
    ): PreparedProjectionStartResult<Value> =
        startPreparedSession(
            protocolId = key.protocolId,
            createSession = { runtimeCatalog.create(key, request) },
            prepare = prepare,
        )

    fun start(
        request: ProjectionStartRequest,
        observer: ProjectionSessionLifecycleObserver = object :
            ProjectionSessionLifecycleObserver {},
    ): StartProjectionResult = synchronized(lifecycleLock) {
        if (userDisconnected || userDisconnectInProgress) return@synchronized StartProjectionResult.Busy
        val reservation = OwnedSessionReservation(request.protocolId)
        if (!owner.installIfIdle(reservation)) {
            return@synchronized StartProjectionResult.Busy
        }
        val session = try {
            runtimeCatalog.create(request)
        } catch (error: Throwable) {
            check(owner.relinquishRunning(reservation)) {
                "Failed runtime construction lost its Projection Session reservation"
            }
            return@synchronized StartProjectionResult.Failed(error)
        }
        val owned = OwnedProjectionSession(session)
        check(owner.replaceRunning(reservation, owned)) {
            "Projection ownership changed during serialized runtime construction"
        }
        startOwnedSession(owned, observer)
    }

    fun <Session : ProjectionSession, Value> startPreparedSession(
        protocolId: ProtocolId,
        createSession: () -> Session,
        prepare: (
            session: Session,
            lifecycleObserver: ProjectionSessionLifecycleObserver,
        ) -> ProjectionSessionPreparation<Value>,
    ): PreparedProjectionStartResult<Value> = synchronized(lifecycleLock) {
        if (userDisconnected || userDisconnectInProgress) return@synchronized PreparedProjectionStartResult.Busy
        val reservation = OwnedSessionReservation(protocolId)
        if (!owner.installIfIdle(reservation)) {
            return@synchronized PreparedProjectionStartResult.Busy
        }
        val session = try {
            createSession()
        } catch (error: Throwable) {
            check(owner.relinquishRunning(reservation)) {
                "Failed runtime construction lost its Projection Session reservation"
            }
            return@synchronized PreparedProjectionStartResult.Failed(error)
        }
        require(session.protocolId == protocolId) {
            "Prepared session returned ${session.protocolId.value} for ${protocolId.value}"
        }
        val owned = OwnedProjectionSession(session)
        check(owner.replaceRunning(reservation, owned)) {
            "Projection ownership changed during serialized runtime construction"
        }
        val lifecycleObserver = lifecycleObserver(owned)
        var preparation: ProjectionSessionPreparation<Value>? = null
        try {
            preparation = prepare(session, lifecycleObserver)
            session.start(lifecycleObserver)
            PreparedProjectionStartResult.Started(
                handle = ProjectionSessionHandle(session.connectionMethod, session.identity),
                value = preparation.value,
            )
        } catch (error: Throwable) {
            preparation?.discard()
            completeFailedStart(owned)
            PreparedProjectionStartResult.Failed(error)
        }
    }

    fun <
        Request : ProjectionStartRequest,
        Session : ProjectionSession,
        Value,
        > accessSession(
        key: ProjectionRuntimeKey<Request, Session>,
        expected: ProjectionSessionHandle? = null,
        action: (Session) -> Value,
    ): ProjectionSessionAccessResult<Value> = synchronized(lifecycleLock) {
        val current = owner.current()
            ?: return@synchronized ProjectionSessionAccessResult.NoSession
        val owned = current as? OwnedProjectionSession
            ?: return@synchronized ProjectionSessionAccessResult.NotOwner
        if (owned.protocol != key.protocolId || !key.sessionClass.isInstance(owned.session)) {
            return@synchronized ProjectionSessionAccessResult.NotOwner
        }
        if (
            expected != null &&
            (
                expected.connectionMethod != owned.connectionMethod ||
                    expected.identity !== owned.sessionIdentity
                )
        ) {
            return@synchronized ProjectionSessionAccessResult.NotOwner
        }
        val session = requireNotNull(key.sessionClass.cast(owned.session))
        ProjectionSessionAccessResult.Accessed(action(session))
    }

    internal fun startSession(
        session: ProjectionSession,
        observer: ProjectionSessionLifecycleObserver = object :
            ProjectionSessionLifecycleObserver {},
    ): StartProjectionResult = synchronized(lifecycleLock) {
        if (owner.phase != SingleSessionOwner.Phase.IDLE) {
            return@synchronized StartProjectionResult.Busy
        }
        val owned = OwnedProjectionSession(session)
        check(owner.installIfIdle(owned)) {
            "Projection ownership changed during serialized runtime installation"
        }
        startOwnedSession(owned, observer)
    }

    private fun startOwnedSession(
        owned: OwnedProjectionSession,
        observer: ProjectionSessionLifecycleObserver,
    ): StartProjectionResult {
        val session = owned.session
        return try {
            session.start(
                object : ProjectionSessionLifecycleObserver {
                    override fun onActive() {
                        activateVehicleInput(owned)
                        observer.onActive()
                    }

                    override fun onEnded() {
                        deactivateVehicleInput(owned)
                        observer.onEnded()
                    }

                    override fun onPhysicalTransportDisconnected() = requestDisconnect(owned)

                    override fun onFailure(error: Throwable) {
                        observer.onFailure(error)
                    }

                    override fun onControllerFailure(failure: ProjectionControllerFailure) {
                        observeRecoveryFailure(owned, failure)
                        observer.onControllerFailure(failure)
                    }
                },
            )
            StartProjectionResult.Started(
                ProjectionSessionHandle(session.connectionMethod, session.identity),
            )
        } catch (error: Throwable) {
            completeFailedStart(owned)
            StartProjectionResult.Failed(error)
        }
    }

    private fun lifecycleObserver(
        source: OwnedProjectionSession,
    ): ProjectionSessionLifecycleObserver =
        object : ProjectionSessionLifecycleObserver {
            override fun onActive() = activateVehicleInput(source)
            override fun onEnded() = deactivateVehicleInput(source)
            override fun onPhysicalTransportDisconnected() = requestDisconnect(source)
            override fun onFailure(error: Throwable) = deactivateVehicleInput(source)
            override fun onControllerFailure(failure: ProjectionControllerFailure) =
                run {
                    deactivateVehicleInput(source)
                    observeRecoveryFailure(source, failure)
                }
        }

    fun observeRecovery(observer: ProjectionRecoveryObserver): Closeable {
        synchronized(lifecycleLock) {
            recoveryObservers += observer
        }
        observer.onStateChanged(recoveryMachine.state)
        return Closeable {
            synchronized(lifecycleLock) {
                recoveryObservers -= observer
            }
        }
    }

    fun confirmRecovery(
        caseId: ProjectionRecoveryCaseId,
        warningTimeoutMillis: Long,
    ): ConfirmProjectionRecoveryResult {
        require(warningTimeoutMillis >= 0) { "warningTimeoutMillis must not be negative" }
        val effects = synchronized(lifecycleLock) {
            if (userDisconnected) return ConfirmProjectionRecoveryResult.SourceSessionChanged
            val awaiting =
                recoveryMachine.state as? ProjectionRecoveryState.AwaitConfirmation
                    ?: return ConfirmProjectionRecoveryResult.NotAwaitingConfirmation
            if (awaiting.caseId != caseId) {
                return ConfirmProjectionRecoveryResult.NotAwaitingConfirmation
            }
            val source = recoverySources[caseId]
                ?: return ConfirmProjectionRecoveryResult.SourceSessionChanged
            if (owner.current() !== source.session) {
                return ConfirmProjectionRecoveryResult.SourceSessionChanged
            }
            source.warningTimeoutMillis = warningTimeoutMillis
            recoveryMachine.dispatch(ProjectionRecoveryEvent.Confirm(caseId))
        }
        publishRecoveryState()
        processRecoveryEffects(effects)
        return ConfirmProjectionRecoveryResult.Accepted
    }

    fun declineRecovery(caseId: ProjectionRecoveryCaseId): Boolean {
        val awaiting =
            recoveryMachine.state as? ProjectionRecoveryState.AwaitConfirmation
                ?: return false
        if (awaiting.caseId != caseId) return false
        val effects = recoveryMachine.dispatch(ProjectionRecoveryEvent.Decline(caseId))
        if (recoveryMachine.state !is ProjectionRecoveryState.Idle) return false
        synchronized(lifecycleLock) {
            recoverySources.remove(caseId)
        }
        runCatching {
            recoveryBackend.release(
                awaiting.plan,
                ProjectionRecoveryReleaseOutcome.DECLINED,
            )
        }
        publishRecoveryState()
        processRecoveryEffects(effects)
        return true
    }

    fun resumePendingRecovery(): Boolean {
        val plan = recoveryBackend.pendingResume() ?: return false
        val effects = synchronized(lifecycleLock) {
            if (owner.phase != SingleSessionOwner.Phase.IDLE) return false
            val nextEffects =
                recoveryMachine.dispatch(ProjectionRecoveryEvent.ResumePending(plan))
            val resume = recoveryMachine.state as? ProjectionRecoveryState.Resume
                ?: return false
            if (!owner.installIfIdle(OwnedRecoveryOperation(resume.caseId, plan))) {
                recoveryMachine.dispatch(ProjectionRecoveryEvent.Reset)
                return false
            }
            recoveryPlans[resume.caseId] = plan
            nextEffects
        }
        publishRecoveryState()
        processRecoveryEffects(effects)
        return true
    }

    fun <
        Request : ProjectionStartRequest,
        Session : ProjectionSession,
        Value,
        > startRecoveryPrepared(
        caseId: ProjectionRecoveryCaseId,
        key: ProjectionRuntimeKey<Request, Session>,
        request: Request,
        prepare: (
            session: Session,
            lifecycleObserver: ProjectionSessionLifecycleObserver,
        ) -> ProjectionSessionPreparation<Value>,
    ): PreparedProjectionStartResult<Value> {
        val recovery = synchronized(lifecycleLock) {
            if (userDisconnected) return PreparedProjectionStartResult.Busy
            val reconnect = recoveryMachine.state as? ProjectionRecoveryState.Reconnect
                ?: return PreparedProjectionStartResult.Busy
            if (reconnect.caseId != caseId) return PreparedProjectionStartResult.Busy
            val operation = owner.current() as? OwnedRecoveryOperation
                ?: return PreparedProjectionStartResult.Busy
            if (
                operation.caseId != caseId ||
                operation.plan.sourceMethod != request.connectionMethod ||
                operation.reconnectEnding ||
                operation.reconnectingSession != null
            ) {
                return PreparedProjectionStartResult.Busy
            }
            operation
        }
        val session = try {
            runtimeCatalog.create(key, request)
        } catch (error: Throwable) {
            failRecoveryReconnect(caseId, error)
            return PreparedProjectionStartResult.Failed(error)
        }
        val owned = OwnedProjectionSession(session)
        val lifecycleObserver = recoveryLifecycleObserver(recovery, owned)
        var preparation: ProjectionSessionPreparation<Value>? = null
        return try {
            preparation = prepare(session, lifecycleObserver)
            synchronized(lifecycleLock) {
                if (userDisconnected || owner.current() !== recovery || recovery.reconnectEnding ||
                    recovery.reconnectingSession != null
                ) {
                    preparation.discard()
                    owned.closeAndAwait(0)
                    return PreparedProjectionStartResult.Busy
                }
                recovery.reconnectingSession = owned
                session.start(lifecycleObserver)
            }
            PreparedProjectionStartResult.Started(
                handle = ProjectionSessionHandle(session.connectionMethod, session.identity),
                value = preparation.value,
            )
        } catch (error: Throwable) {
            preparation?.discard()
            synchronized(lifecycleLock) {
                if (recovery.reconnectingSession === owned) {
                    recovery.reconnectingSession = null
                }
            }
            runCatching { owned.closeAndAwait(0) }
            failRecoveryReconnect(caseId, error)
            PreparedProjectionStartResult.Failed(error)
        }
    }

    private fun markRecoveryReconnectSucceeded(caseId: ProjectionRecoveryCaseId): Boolean {
        val before = recoveryMachine.state
        val effects =
            recoveryMachine.dispatch(ProjectionRecoveryEvent.ReconnectSucceeded(caseId))
        if (recoveryMachine.state === before) return false
        publishRecoveryState()
        processRecoveryEffects(effects)
        return true
    }

    fun markManualRecoveryCompleted(caseId: ProjectionRecoveryCaseId): Boolean {
        val ownsRecovery = synchronized(lifecycleLock) {
            (owner.current() as? OwnedRecoveryOperation)?.caseId == caseId
        }
        if (!ownsRecovery) return false
        val before = recoveryMachine.state
        val effects =
            recoveryMachine.dispatch(ProjectionRecoveryEvent.ManualRecoveryCompleted(caseId))
        if (recoveryMachine.state === before) return false
        publishRecoveryState()
        processRecoveryEffects(effects)
        return true
    }

    private fun completeRecoveryReconnect(
        recovery: OwnedRecoveryOperation,
        reconnecting: OwnedProjectionSession,
    ) {
        val transferred = synchronized(lifecycleLock) {
            if (userDisconnected || owner.current() !== recovery ||
                recovery.reconnectingSession !== reconnecting
            ) {
                false
            } else {
                recovery.reconnectingSession = null
                owner.replaceRunning(recovery, reconnecting).also { replaced ->
                    if (replaced) activateVehicleInputLocked(reconnecting)
                }
            }
        }
        if (transferred) {
            markRecoveryReconnectSucceeded(recovery.caseId)
        }
    }

    private fun recoveryLifecycleObserver(
        recovery: OwnedRecoveryOperation,
        reconnecting: OwnedProjectionSession,
    ): ProjectionSessionLifecycleObserver =
        object : ProjectionSessionLifecycleObserver {
            override fun onActive() {
                completeRecoveryReconnect(recovery, reconnecting)
            }

            override fun onEnded() {
                deactivateVehicleInput(reconnecting)
                failRecoveryReconnect(
                    recovery.caseId,
                    IllegalStateException("Recovery reconnect session ended"),
                )
            }

            override fun onFailure(error: Throwable) =
                run {
                    deactivateVehicleInput(reconnecting)
                    failRecoveryReconnect(recovery.caseId, error)
                }

            override fun onControllerFailure(failure: ProjectionControllerFailure) {
                deactivateVehicleInput(reconnecting)
                val current = synchronized(lifecycleLock) { owner.current() }
                if (current === recovery) {
                    failRecoveryReconnect(
                        recovery.caseId,
                        IllegalStateException(failure.code),
                    )
                } else if (current === reconnecting) {
                    observeRecoveryFailure(reconnecting, failure)
                }
            }
        }

    private fun activateVehicleInput(source: OwnedProjectionSession) {
        synchronized(lifecycleLock) {
            if (owner.current() === source) activateVehicleInputLocked(source)
        }
    }

    private fun activateVehicleInputLocked(source: OwnedProjectionSession) {
        if (source.vehicleInputSession != null) return
        source.vehicleInputSession = vehicleInputRouter.bind(source.inputSink)
    }

    private fun deactivateVehicleInput(source: OwnedProjectionSession) {
        synchronized(lifecycleLock) {
            deactivateVehicleInputLocked(source)
        }
    }

    private fun deactivateVehicleInputLocked(source: OwnedProjectionSession) {
        source.vehicleInputSession?.close()
        source.vehicleInputSession = null
    }

    private fun failRecoveryReconnect(
        caseId: ProjectionRecoveryCaseId,
        error: Throwable,
    ) {
        val reconnecting = synchronized(lifecycleLock) {
            val recovery = owner.current() as? OwnedRecoveryOperation
            if (recovery?.caseId != caseId || recovery.reconnectEnding) return
            recovery.reconnectEnding = true
            recovery.reconnectingSession.also {
                recovery.reconnectingSession = null
            }
        }
        recoveryExecutor.execute {
            val close = runCatching { reconnecting?.closeAndAwait(Long.MAX_VALUE) }.getOrElse { return@execute }
            if (close?.completed == false) return@execute
            val reconnectDetail = error.message ?: error.javaClass.simpleName
            val cleanup = close?.cleanupFailure
            dispatchRecovery(
                ProjectionRecoveryEvent.ActionFailed(
                    caseId = caseId,
                    failure = ProjectionRecoveryFailure(
                        code = "projection-reconnect-failed",
                        detail = if (cleanup == null) reconnectDetail else {
                            "$reconnectDetail; cleanup: ${cleanup.message ?: cleanup.javaClass.simpleName}"
                        },
                        disposition =
                            ProjectionRecoveryFailureDisposition.AUTOMATIC_ROLLBACK,
                    ),
                ),
            )
        }
    }

    private fun cancelRecoveryReconnect(caseId: ProjectionRecoveryCaseId) {
        failRecoveryReconnect(caseId, IllegalStateException("Projection reconnect cancelled by the user"))
    }

    private fun observeRecoveryFailure(
        source: OwnedProjectionSession,
        failure: ProjectionControllerFailure,
    ) {
        val effects = synchronized(lifecycleLock) {
            if (userDisconnected || owner.current() !== source) return
            when (val state = recoveryMachine.state) {
                is ProjectionRecoveryState.Ineligible,
                is ProjectionRecoveryState.Complete,
                -> recoveryMachine.dispatch(ProjectionRecoveryEvent.Reset)
                is ProjectionRecoveryState.Failed ->
                    if (!state.manualRecoveryRequired) {
                        recoveryMachine.dispatch(ProjectionRecoveryEvent.Reset)
                    }
                else -> Unit
            }
            val nextEffects = recoveryMachine.dispatch(
                ProjectionRecoveryEvent.ObserveFailure(
                    ProjectionRecoveryTrigger(failure),
                ),
            )
            val caseId = (recoveryMachine.state as? ProjectionRecoveryState.Classifying)?.caseId
                ?: return
            recoverySources[caseId] = RecoverySource(source)
            nextEffects
        }
        processRecoveryEffects(effects)
    }

    private fun publishRecoveryState() {
        val state = recoveryMachine.state
        val observers = synchronized(lifecycleLock) { recoveryObservers.toList() }
        observers.forEach { observer ->
            runCatching { observer.onStateChanged(state) }
        }
    }

    private fun processRecoveryEffects(effects: List<ProjectionRecoveryEffect>) {
        effects.forEach { effect ->
            when (effect) {
                is ProjectionRecoveryEffect.Classify -> {
                    val eligibility = runCatching {
                        recoveryBackend.classify(effect.trigger.failure)
                    }.getOrElse { error ->
                        com.geekplay.recovery.ProjectionRecoveryEligibility.Ineligible(
                            reason =
                                com.geekplay.recovery
                                    .ProjectionRecoveryIneligibility.PREFLIGHT_REJECTED,
                            detail =
                                error.message
                                    ?: error.javaClass.simpleName,
                        )
                    }
                    dispatchRecovery(
                        ProjectionRecoveryEvent.Classified(
                            caseId = effect.caseId,
                            eligibility = eligibility,
                        ),
                    )
                }
                is ProjectionRecoveryEffect.RunPreflight -> {
                    recoveryExecutor.execute {
                        val result = runCatching {
                            recoveryBackend.preflight(effect.caseId, effect.trigger)
                        }.getOrElse { error ->
                            ProjectionRecoveryPreflightResult.Rejected(
                                reason =
                                    com.geekplay.recovery
                                        .ProjectionRecoveryIneligibility.PREFLIGHT_REJECTED,
                                detail =
                                    error.message
                                        ?: error.javaClass.simpleName,
                            )
                        }.let { result ->
                            if (result is ProjectionRecoveryPreflightResult.Ready &&
                                result.plan.backendId != recoveryBackend.backendId
                            ) {
                                ProjectionRecoveryPreflightResult.Rejected(
                                    reason =
                                        com.geekplay.recovery
                                            .ProjectionRecoveryIneligibility.PREFLIGHT_REJECTED,
                                    detail = "Recovery backend returned a foreign plan",
                                )
                            } else {
                                result
                            }
                        }
                        dispatchRecovery(
                            ProjectionRecoveryEvent.PreflightFinished(
                                caseId = effect.caseId,
                                result = result,
                            ),
                        )
                    }
                }
                is ProjectionRecoveryEffect.StopProjection -> {
                    recoveryExecutor.execute {
                        stopProjectionForRecovery(effect)
                    }
                }
                is ProjectionRecoveryEffect.StartTemporaryTest -> {
                    runRecoveryAction(effect.caseId) {
                        recoveryBackend.startTemporaryTest(effect.plan)
                    }
                }
                is ProjectionRecoveryEffect.RequestHandoff -> {
                    runRecoveryAction(effect.caseId) {
                        recoveryBackend.requestHandoff(effect.plan)
                    }
                }
                is ProjectionRecoveryEffect.Install -> {
                    recoveryExecutor.execute {
                        val result = runCatching {
                            recoveryBackend.install(effect.plan)
                        }.getOrElse { error ->
                            ProjectionRecoveryInstallResult.Failed(
                                backendException(error),
                            )
                        }
                        dispatchRecovery(
                            ProjectionRecoveryEvent.InstallFinished(
                                caseId = effect.caseId,
                                result = result,
                            ),
                        )
                    }
                }
                is ProjectionRecoveryEffect.PersistRebootPending -> Unit
                is ProjectionRecoveryEffect.Resume -> {
                    runRecoveryAction(effect.caseId) {
                        recoveryBackend.resume(effect.plan)
                    }
                }
                is ProjectionRecoveryEffect.Reconnect ->
                    if (userDisconnected) cancelRecoveryReconnect(effect.caseId) else Unit
                is ProjectionRecoveryEffect.Rollback -> {
                    recoveryExecutor.execute {
                        when (
                            val result = runCatching {
                                recoveryBackend.rollback(effect.plan)
                            }.getOrElse { error ->
                                ProjectionRecoveryActionResult.Failed(
                                    backendException(
                                        error,
                                        ProjectionRecoveryFailureDisposition
                                            .MANUAL_RECOVERY_REQUIRED,
                                    ),
                                )
                            }
                        ) {
                            ProjectionRecoveryActionResult.Succeeded ->
                                dispatchRecovery(
                                    ProjectionRecoveryEvent.RollbackSucceeded(effect.caseId),
                                )
                            is ProjectionRecoveryActionResult.Failed ->
                                dispatchRecovery(
                                    ProjectionRecoveryEvent.RollbackFailed(
                                        effect.caseId,
                                        result.failure,
                                    ),
                                )
                        }
                    }
                }
                is ProjectionRecoveryEffect.ReleaseRecoveryOwnership -> {
                    releaseRecoveryOwnership(effect.caseId)
                }
            }
        }
    }

    private fun runRecoveryAction(
        caseId: ProjectionRecoveryCaseId,
        operation: () -> ProjectionRecoveryActionResult,
    ) {
        recoveryExecutor.execute {
            when (
                val result = runCatching(operation).getOrElse { error ->
                    ProjectionRecoveryActionResult.Failed(backendException(error))
                }
            ) {
                ProjectionRecoveryActionResult.Succeeded -> {
                    val event = when (recoveryMachine.state) {
                        is ProjectionRecoveryState.TemporaryTest ->
                            ProjectionRecoveryEvent.TemporaryTestSucceeded(caseId)
                        is ProjectionRecoveryState.Handoff ->
                            ProjectionRecoveryEvent.HandoffSucceeded(caseId)
                        is ProjectionRecoveryState.Resume ->
                            ProjectionRecoveryEvent.ResumeSucceeded(caseId)
                        else -> return@execute
                    }
                    dispatchRecovery(event)
                }
                is ProjectionRecoveryActionResult.Failed ->
                    dispatchRecovery(
                        ProjectionRecoveryEvent.ActionFailed(caseId, result.failure),
                    )
            }
        }
    }

    private fun stopProjectionForRecovery(effect: ProjectionRecoveryEffect.StopProjection) {
        val stop = synchronized(lifecycleLock) {
            val source = recoverySources[effect.caseId]
                ?: return failRecoveryStop(effect.caseId, "Recovery source session is missing")
            deactivateVehicleInputLocked(source.session)
            val lease = owner.beginStop(source.session)
                ?: return failRecoveryStop(
                    effect.caseId,
                    "Recovery source session no longer owns projection",
                )
            RecoveryStop(
                lease = lease,
                session = source.session,
                warningTimeoutMillis = source.warningTimeoutMillis,
                plan = effect.plan,
            )
        }
        val closeResult = runCatching {
            stop.session.closeAndAwait(stop.warningTimeoutMillis)
        }.getOrElse { error ->
            failRecoveryStop(
                effect.caseId,
                error.message ?: error.javaClass.simpleName,
                ProjectionRecoveryFailureDisposition.MANUAL_RECOVERY_REQUIRED,
            )
            return
        }
        if (closeResult.completed) {
            finishRecoveryStop(effect.caseId, stop, closeResult)
        } else {
            stopCompletionExecutor.execute {
                val result = runCatching { stop.session.closeAndAwait(Long.MAX_VALUE) }.getOrNull()
                if (result?.completed == true) {
                    finishRecoveryStop(effect.caseId, stop, result)
                }
            }
        }
    }

    private fun finishRecoveryStop(
        caseId: ProjectionRecoveryCaseId,
        stop: RecoveryStop,
        result: ProjectionSessionCloseResult,
    ) {
        val failure = result.cleanupFailure
        if (failure == null) {
            acquireRecoveryOwnership(caseId, stop)
        } else {
            finishStop(stop.lease, result)
            synchronized(lifecycleLock) { recoverySources.remove(caseId) }
            // Only preflight ran: release its journal without performing a firmware rollback.
            runCatching { recoveryBackend.release(stop.plan, ProjectionRecoveryReleaseOutcome.DECLINED) }
            failRecoveryStop(caseId, failure.message ?: failure.javaClass.simpleName)
        }
    }

    private fun acquireRecoveryOwnership(
        caseId: ProjectionRecoveryCaseId,
        stop: RecoveryStop,
    ) {
        try {
            releaseIdleProjectionResources()
        } catch (error: Exception) {
            failRecoveryStop(
                caseId,
                error.message ?: "Could not release idle projection resources",
                ProjectionRecoveryFailureDisposition.MANUAL_RECOVERY_REQUIRED,
            )
            return
        }
        val acquired = synchronized(lifecycleLock) {
            if (!owner.finishStop(stop.lease)) {
                false
            } else {
                owner.installIfIdle(OwnedRecoveryOperation(caseId, stop.plan)).also { installed ->
                    if (installed) recoveryPlans[caseId] = stop.plan
                }
            }
        }
        if (acquired) {
            dispatchRecovery(ProjectionRecoveryEvent.ProjectionStopped(caseId))
        } else {
            failRecoveryStop(
                caseId,
                "Could not acquire Recovery Operation ownership",
                ProjectionRecoveryFailureDisposition.MANUAL_RECOVERY_REQUIRED,
            )
        }
    }

    private fun failRecoveryStop(
        caseId: ProjectionRecoveryCaseId,
        detail: String,
        disposition: ProjectionRecoveryFailureDisposition =
            ProjectionRecoveryFailureDisposition.NO_ROLLBACK,
    ) {
        dispatchRecovery(
            ProjectionRecoveryEvent.ActionFailed(
                caseId = caseId,
                failure = ProjectionRecoveryFailure(
                    code = "projection-stop-failed",
                    detail = detail,
                    disposition = disposition,
                ),
            ),
        )
    }

    private fun releaseRecoveryOwnership(caseId: ProjectionRecoveryCaseId) {
        val plan = synchronized(lifecycleLock) {
            val recovery = owner.current() as? OwnedRecoveryOperation
            if (recovery?.caseId == caseId) {
                val lease = owner.beginStop(recovery)
                if (lease != null) {
                    check(owner.finishStop(lease)) {
                        "Matching Recovery Operation stop lease was rejected"
                    }
                }
            }
            recoverySources.remove(caseId)
            recoveryPlans.remove(caseId) ?: recovery?.takeIf { it.caseId == caseId }?.plan
        }
        if (plan != null) {
            val outcome =
                if (recoveryMachine.state is ProjectionRecoveryState.Complete) {
                    ProjectionRecoveryReleaseOutcome.COMPLETED
                } else {
                    ProjectionRecoveryReleaseOutcome.ROLLED_BACK
                }
            runCatching { recoveryBackend.release(plan, outcome) }
        }
        if (userDisconnected && !userDisconnectInProgress) publishUserDisconnect()
    }

    private fun dispatchRecovery(event: ProjectionRecoveryEvent) {
        val before = recoveryMachine.state
        val effects = recoveryMachine.dispatch(event)
        if (recoveryMachine.state != before) publishRecoveryState()
        processRecoveryEffects(effects)
    }

    private fun backendException(
        error: Throwable,
        disposition: ProjectionRecoveryFailureDisposition =
            ProjectionRecoveryFailureDisposition.AUTOMATIC_ROLLBACK,
    ): ProjectionRecoveryFailure =
        ProjectionRecoveryFailure(
            code = "backend-exception",
            detail = error.message ?: error.javaClass.simpleName,
            disposition = disposition,
        )

    fun stop(
        expected: ProjectionSessionHandle,
        warningTimeoutMillis: Long,
        onDeferredCleanupFailure: ((Throwable) -> Unit)? = null,
    ): StopProjectionResult =
        stopOwned(
            expectedProtocol = expected.protocolId,
            expectedMethod = expected.connectionMethod,
            expectedSession = expected.identity,
            warningTimeoutMillis = warningTimeoutMillis,
            onDeferredCleanupFailure = onDeferredCleanupFailure,
        )

    private fun stopOwned(
        expectedProtocol: ProtocolId,
        expectedMethod: ConnectionMethodKey?,
        expectedSession: ProjectionSessionIdentity?,
        warningTimeoutMillis: Long,
        onDeferredCleanupFailure: ((Throwable) -> Unit)?,
    ): StopProjectionResult {
        require(warningTimeoutMillis >= 0) { "warningTimeoutMillis must not be negative" }
        val lease = synchronized(lifecycleLock) {
            val current = owner.current()
            if (current == null) {
                return when (owner.phase) {
                    SingleSessionOwner.Phase.STOPPING -> StopProjectionResult.AlreadyStopping
                    else -> StopProjectionResult.NoSession
                }
            }
            val active = current as? OwnedProjectionSession
                ?: return StopProjectionResult.NotOwner
            if (
                active.protocol != expectedProtocol ||
                expectedMethod != null && active.connectionMethod != expectedMethod ||
                expectedSession != null && active.sessionIdentity !== expectedSession
            ) {
                return StopProjectionResult.NotOwner
            }
            deactivateVehicleInputLocked(active)
            owner.beginStop(active)
                ?: error("Running Projection Session could not enter Stopping")
        }
        val projection = lease.session as OwnedProjectionSession
        val closeResult = projection.closeAndAwait(warningTimeoutMillis)
        if (!closeResult.completed) {
            finishStopEventually(lease, onDeferredCleanupFailure)
            return StopProjectionResult.Incomplete(closeResult.exceededWarningTimeout)
        }
        finishStop(lease, closeResult)
        return StopProjectionResult.Stopped(closeResult.exceededWarningTimeout, closeResult.cleanupFailure)
    }

    fun stopProtocol(
        protocolId: ProtocolId,
        warningTimeoutMillis: Long,
        onDeferredCleanupFailure: ((Throwable) -> Unit)? = null,
    ): StopProjectionResult =
        stopOwned(
            expectedProtocol = protocolId,
            expectedMethod = null,
            expectedSession = null,
            warningTimeoutMillis = warningTimeoutMillis,
            onDeferredCleanupFailure = onDeferredCleanupFailure,
        )

    private fun completeFailedStart(session: OwnedProjectionSession) {
        deactivateVehicleInputLocked(session)
        val lease = owner.beginStop(session)
            ?: error("Failed startup lost Projection Session ownership")
        val closeResult = session.closeAndAwait(0)
        if (closeResult.completed) {
            finishStop(lease, closeResult)
        } else {
            finishStopEventually(lease)
        }
    }

    private fun finishStopEventually(
        lease: SingleSessionOwner.StopLease<OwnedApplicationOperation>,
        onDeferredCleanupFailure: ((Throwable) -> Unit)? = null,
    ) {
        val session = lease.session as? OwnedProjectionSession
            ?: error("Only Projection Sessions have asynchronous teardown")
        stopCompletionExecutor.execute {
            val result = runCatching { session.closeAndAwait(Long.MAX_VALUE) }.getOrNull()
            if (result?.completed == true) {
                finishStop(lease, result)
                result.cleanupFailure?.let { onDeferredCleanupFailure?.invoke(it) }
            }
        }
    }

    private fun finishStop(
        lease: SingleSessionOwner.StopLease<OwnedApplicationOperation>,
        result: ProjectionSessionCloseResult,
    ) {
        val notifyDisconnect = synchronized(lifecycleLock) {
            check(owner.finishStop(lease)) { "Matching Projection Session stop lease was rejected" }
            if (userDisconnected) userDisconnectCleanupFailure = result.cleanupFailure
            userDisconnected && !userDisconnectInProgress
        }
        if (notifyDisconnect) publishUserDisconnect()
    }

    companion object {
        private fun createStopCompletionExecutor(): Executor =
            Executors.newSingleThreadExecutor { task ->
                Thread(task, "projection-stop-completion").apply { isDaemon = true }
            }

        private fun createRecoveryExecutor(): Executor =
            Executors.newSingleThreadExecutor { task ->
                Thread(task, "projection-recovery").apply { isDaemon = true }
            }
    }
}

private sealed interface OwnedApplicationOperation

private class OwnedSessionReservation(
    val protocol: ProtocolId,
) : OwnedApplicationOperation

private class OwnedProjectionSession(
    val session: ProjectionSession,
) : OwnedApplicationOperation {
    val protocol: ProtocolId
        get() = session.protocolId
    val connectionMethod: ConnectionMethodKey
        get() = session.connectionMethod
    val sessionIdentity: ProjectionSessionIdentity
        get() = session.identity
    val inputSink: VehicleInputSink
        get() = session.inputSink
    var vehicleInputSession: VehicleInputRouter.Session? = null

    fun closeAndAwait(warningTimeoutMillis: Long): ProjectionSessionCloseResult =
        session.closeAndAwait(warningTimeoutMillis)
}

private class OwnedRecoveryOperation(
    val caseId: ProjectionRecoveryCaseId,
    val plan: ProjectionRecoveryPlan,
) : OwnedApplicationOperation {
    var reconnectingSession: OwnedProjectionSession? = null
    var reconnectEnding = false
}

private data class RecoverySource(
    val session: OwnedProjectionSession,
    var warningTimeoutMillis: Long = 0,
)

private data class RecoveryStop(
    val lease: SingleSessionOwner.StopLease<OwnedApplicationOperation>,
    val session: OwnedProjectionSession,
    val warningTimeoutMillis: Long,
    val plan: ProjectionRecoveryPlan,
)
