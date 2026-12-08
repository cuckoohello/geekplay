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

class ProjectionApplication(
    private val runtimeCatalog: ProjectionRuntimeCatalog = ProjectionRuntimeCatalog.EMPTY,
    private val stopCompletionExecutor: Executor = createStopCompletionExecutor(),
    private val vehicleInputRouter: VehicleInputRouter = VehicleInputRouter(),
    private val releaseIdleProjectionResources: () -> Unit = {},
) : VehicleInputSink {
    private val lifecycleLock = Any()
    private val owner = SingleSessionOwner<OwnedApplicationOperation>()
    private val disconnectObservers = linkedSetOf<() -> Unit>()
    @Volatile var userDisconnected: Boolean = false
        private set
    @Volatile var userDisconnectInProgress: Boolean = false
        private set
    @Volatile var userDisconnectCleanupFailure: Throwable? = null
        private set

    fun allowExplicitConnection(): Boolean = synchronized(lifecycleLock) {
        if (userDisconnectInProgress || phase == ProjectionPhase.STOPPING) return@synchronized false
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
            SingleSessionOwner.Phase.RUNNING -> ProjectionPhase.RUNNING
            SingleSessionOwner.Phase.STOPPING -> ProjectionPhase.STOPPING
        }

    val activeMethod: ConnectionMethodKey?
        get() = (owner.current() as? OwnedProjectionSession)?.connectionMethod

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
