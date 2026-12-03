package com.geekplay.projection.runtime

import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProjectionControllerFailure
import com.geekplay.vehicle.input.VehicleInputSink
import java.util.Collections

data class ProjectionSessionCloseResult(
    val completed: Boolean,
    val exceededWarningTimeout: Boolean,
    val cleanupFailure: Throwable? = null,
)

/** Opaque ownership identity; equality is intentionally referential. */
class ProjectionSessionIdentity

interface ProjectionSessionLifecycleObserver {
    fun onActive() = Unit
    fun onEnded() = Unit
    fun onPhysicalTransportDisconnected() = Unit
    fun onFailure(error: Throwable) = Unit
    fun onControllerFailure(failure: ProjectionControllerFailure) = Unit
}

/**
 * Minimal protocol-neutral process boundary.
 *
 * Protocol implementations retain discovery, settings, transport, authentication, presentation,
 * recovery and wire state. This port exposes only what exclusive application ownership requires.
 */
interface ProjectionSession {
    val connectionMethod: ConnectionMethodKey
    val protocolId: ProtocolId
        get() = connectionMethod.protocol
    val identity: ProjectionSessionIdentity
    val inputSink: VehicleInputSink

    fun start(observer: ProjectionSessionLifecycleObserver)
    fun closeAndAwait(warningTimeoutMillis: Long): ProjectionSessionCloseResult
}

/** Optional, semantic live control; it does not renegotiate transport or media formats. */
interface AudioSettingsSession {
    fun updateNavigationAudioPolicy(policy: com.geekplay.vehicle.audio.NavigationAudioPolicy): Boolean
    fun updateAudioOutputs(settings: com.geekplay.vehicle.audio.AudioOutputSettings): Boolean
}

interface ProjectionSessionView<
    Presentation,
    Observer,
    > : ProjectionSession {
    fun observeLifecycle(observer: ProjectionSessionLifecycleObserver)
    fun attachPresentation(observer: Observer): Presentation
}

/** Namespaced command interpreted by exactly one integration runtime. */
interface ProjectionStartRequest {
    val connectionMethod: ConnectionMethodKey
    val protocolId: ProtocolId
        get() = connectionMethod.protocol
}

class ProjectionSessionHandle(
    val connectionMethod: ConnectionMethodKey,
    val identity: ProjectionSessionIdentity,
) {
    val protocolId: ProtocolId
        get() = connectionMethod.protocol
}


sealed interface StartProjectionResult {
    data class Started(val handle: ProjectionSessionHandle) : StartProjectionResult
    data object Busy : StartProjectionResult
    data class Failed(val error: Throwable) : StartProjectionResult
}

/**
 * Type token for one protocol vertical's runtime request/session pair.
 *
 * Protocol payloads remain opaque to the catalog. Runtime type evidence prevents a central request
 * union or protocol-specific cast from appearing in product orchestration.
 */
data class ProjectionRuntimeKey<
    Request : ProjectionStartRequest,
    Session : ProjectionSession,
    >(
    val protocolId: ProtocolId,
    val requestClass: Class<Request>,
    val sessionClass: Class<Session>,
)

interface ProjectionRuntimeRegistration {
    val protocolId: ProtocolId
    val key: ProjectionRuntimeKey<*, *>
    fun createChecked(request: ProjectionStartRequest): ProjectionSession
}

class TypedProjectionRuntimeRegistration<
    Request : ProjectionStartRequest,
    Session : ProjectionSession,
    >(
    override val key: ProjectionRuntimeKey<Request, Session>,
    private val create: (Request) -> Session,
) : ProjectionRuntimeRegistration {
    override val protocolId: ProtocolId
        get() = key.protocolId

    override fun createChecked(request: ProjectionStartRequest): ProjectionSession {
        require(key.requestClass.isInstance(request)) {
            "${protocolId.value} runtime received ${request::class.java.name}; " +
                "expected ${key.requestClass.name}"
        }
        val typedRequest = requireNotNull(key.requestClass.cast(request))
        val session = create(typedRequest)
        if (!key.sessionClass.isInstance(session)) {
            runCatching { session.closeAndAwait(0) }
            throw IllegalArgumentException(
                "${protocolId.value} runtime returned ${session::class.java.name}; " +
                    "expected ${key.sessionClass.name}",
            )
        }
        if (session.protocolId != protocolId) {
            runCatching { session.closeAndAwait(0) }
            throw IllegalArgumentException(
                "Projection runtime returned ${session.protocolId.value} for ${protocolId.value}",
            )
        }
        if (session.connectionMethod != request.connectionMethod) {
            runCatching { session.closeAndAwait(0) }
            throw IllegalArgumentException(
                "Projection runtime returned ${session.connectionMethod.method.value} for " +
                    "${request.connectionMethod.method.value}",
            )
        }
        return session
    }
}

/** Type-checked build-time catalog consumed by product recovery orchestration. */
class ProjectionRuntimeCatalog(
    registrations: List<ProjectionRuntimeRegistration>,
) {
    val registrations: List<ProjectionRuntimeRegistration> =
        Collections.unmodifiableList(ArrayList(registrations))
    private val byId = this.registrations.associateBy { it.protocolId }

    init {
        require(byId.size == this.registrations.size) {
            "Duplicate projection runtime registration"
        }
    }

    fun registration(protocolId: ProtocolId): ProjectionRuntimeRegistration? =
        byId[protocolId]

    fun create(request: ProjectionStartRequest): ProjectionSession {
        val registration = requireNotNull(byId[request.protocolId]) {
            "Unregistered projection runtime: ${request.protocolId.value}"
        }
        return registration.createChecked(request)
    }

    fun <Request : ProjectionStartRequest, Session : ProjectionSession> create(
        key: ProjectionRuntimeKey<Request, Session>,
        request: Request,
    ): Session {
        val registration = requireNotNull(byId[key.protocolId]) {
            "Unregistered projection runtime: ${key.protocolId.value}"
        }
        require(registration.key == key) {
            "Projection runtime key mismatch for ${key.protocolId.value}"
        }
        val session = try {
            registration.createChecked(request)
        } catch (error: Throwable) {
            throw error
        }
        if (!key.sessionClass.isInstance(session)) {
            runCatching { session.closeAndAwait(0) }
            throw IllegalArgumentException(
                "Projection runtime returned ${session::class.java.name}; " +
                    "expected ${key.sessionClass.name}",
            )
        }
        return requireNotNull(key.sessionClass.cast(session))
    }

    companion object {
        val EMPTY = ProjectionRuntimeCatalog(emptyList())
    }
}

/**
 * Process-local ownership for any exclusive application operation.
 *
 * A running operation becomes unavailable when stopping starts, but a replacement remains blocked
 * until the exact [StopLease] completes.
 */
class SingleSessionOwner<Session : Any> {
    enum class Phase {
        IDLE,
        RUNNING,
        STOPPING,
    }

    class StopLease<Session : Any> internal constructor(
        val session: Session,
    )

    private var running: Session? = null
    private var stopping: StopLease<Session>? = null

    val phase: Phase
        @Synchronized get() = when {
            stopping != null -> Phase.STOPPING
            running != null -> Phase.RUNNING
            else -> Phase.IDLE
        }

    @Synchronized
    fun current(): Session? = running

    @Synchronized
    fun installIfIdle(session: Session): Boolean {
        if (running != null || stopping != null) return false
        running = session
        return true
    }

    @Synchronized
    fun replaceRunning(expected: Session, replacement: Session): Boolean {
        if (stopping != null || running !== expected) return false
        running = replacement
        return true
    }

    @Synchronized
    fun relinquishRunning(expected: Session): Boolean {
        if (stopping != null || running !== expected) return false
        running = null
        return true
    }

    @Synchronized
    fun beginStop(expected: Session? = null): StopLease<Session>? {
        val active = running ?: return null
        if (expected != null && expected !== active) return null
        return StopLease(active).also { lease ->
            running = null
            stopping = lease
        }
    }

    @Synchronized
    fun finishStop(lease: StopLease<Session>): Boolean {
        if (stopping !== lease) return false
        stopping = null
        return true
    }
}
