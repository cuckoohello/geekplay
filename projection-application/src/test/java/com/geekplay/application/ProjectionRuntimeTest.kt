package com.geekplay.application

import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.runtime.ProjectionRuntimeCatalog
import com.geekplay.projection.runtime.ProjectionRuntimeRegistration
import com.geekplay.projection.runtime.ProjectionStartRequest
import com.geekplay.projection.runtime.ProjectionSessionCloseResult
import com.geekplay.projection.runtime.ProjectionSessionHandle
import com.geekplay.projection.runtime.ProjectionSessionIdentity
import com.geekplay.projection.runtime.ProjectionSessionLifecycleObserver
import com.geekplay.projection.runtime.ProjectionSession
import com.geekplay.projection.runtime.StartProjectionResult
import com.geekplay.projection.runtime.ProjectionRuntimeKey
import com.geekplay.projection.runtime.TypedProjectionRuntimeRegistration
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.VehicleInputRouter
import com.geekplay.vehicle.input.VehicleInputSink
import java.util.ArrayDeque
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectionRuntimeTest {
    @Test
    fun userDisconnectSuppressesPendingAndBackgroundStartsUntilExplicitConnection() {
        val completion = ManualExecutor()
        val sessions = mutableListOf<FakeRuntimeSession>()
        val application = ProjectionApplication(
            runtimeCatalog = catalog(thirdProtocol) {
                FakeRuntimeSession(thirdProtocol).also(sessions::add)
            },
            stopCompletionExecutor = completion,
        )
        assertTrue(application.start(Request(thirdProtocol)) is StartProjectionResult.Started)
        application.disconnectByUser()
        assertTrue(application.userDisconnected)
        assertTrue(application.userDisconnectInProgress)
        assertFalse(application.allowExplicitConnection())
        completion.runNext()
        assertEquals(1, sessions.single().closeCalls)
        assertEquals(ProjectionPhase.IDLE, application.phase)
        assertFalse(application.userDisconnectInProgress)
        assertEquals(StartProjectionResult.Busy, application.start(Request(thirdProtocol)))
        assertTrue(application.allowExplicitConnection())
        assertTrue(application.start(Request(thirdProtocol)) is StartProjectionResult.Started)
        assertEquals(2, sessions.size)
    }

    @Test
    fun disconnectReportsLateCleanupFailureWithoutKeepingTheSessionOwned() {
        val completion = ManualExecutor()
        val failure = IllegalStateException("Wi-Fi did not restore")
        val session = FakeRuntimeSession(
            thirdProtocol,
            closeResults = ArrayDeque(listOf(
                ProjectionSessionCloseResult(completed = false, exceededWarningTimeout = true),
                ProjectionSessionCloseResult(completed = true, exceededWarningTimeout = false, cleanupFailure = failure),
            )),
        )
        val application = ProjectionApplication(stopCompletionExecutor = completion)
        assertTrue(application.startSession(session) is StartProjectionResult.Started)
        val observed = mutableListOf<Throwable?>()
        application.observeUserDisconnect { observed += application.userDisconnectCleanupFailure }.use {
            application.disconnectByUser(warningTimeoutMillis = 0)
            completion.runNext()
            assertEquals(ProjectionPhase.STOPPING, application.phase)
            assertNull(observed.last())

            completion.runNext()
            assertEquals(ProjectionPhase.IDLE, application.phase)
            assertSame(failure, observed.last())
            assertTrue(application.allowExplicitConnection())
            assertNull(application.userDisconnectCleanupFailure)
        }
    }

    @Test
    fun physicalDisconnectStopsOnlyTheOwnerAndSuppressesAutomaticRestarts() {
        val completion = ManualExecutor()
        val sessions = mutableListOf<FakeRuntimeSession>()
        val application = ProjectionApplication(
            runtimeCatalog = catalog(thirdProtocol) { FakeRuntimeSession(thirdProtocol).also(sessions::add) },
            stopCompletionExecutor = completion,
        )
        assertTrue(application.start(Request(thirdProtocol)) is StartProjectionResult.Started)
        val disconnected = sessions.single()
        disconnected.observer.onPhysicalTransportDisconnected()
        assertTrue(application.userDisconnectInProgress)
        completion.runNext()
        assertEquals(1, disconnected.closeCalls)
        assertEquals(StartProjectionResult.Busy, application.start(Request(thirdProtocol)))
        assertTrue(application.allowExplicitConnection())
        assertTrue(application.start(Request(thirdProtocol)) is StartProjectionResult.Started)
        disconnected.observer.onPhysicalTransportDisconnected()
        assertFalse(application.userDisconnected)
        assertEquals(0, sessions.last().closeCalls)
    }

    private val thirdProtocol = ProtocolId("android-auto")

    @Test
    fun activeOwnershipPreservesExactMethodWithinAProtocol() {
        val first = testMethod(thirdProtocol, "wifi-direct")
        val second = testMethod(thirdProtocol, "hotspot")
        val application = application()

        application.startSession(FakeRuntimeSession(first))
        assertEquals(first, application.activeMethod)
        application.stopProtocol(thirdProtocol, warningTimeoutMillis = 0)

        application.startSession(FakeRuntimeSession(second))
        assertEquals(second, application.activeMethod)
    }

    @Test
    fun thirdProtocolRunsWithoutAnApplicationProtocolEnumBranch() {
        val router = VehicleInputRouter(executor = Executor(Runnable::run))
        val session = FakeRuntimeSession(thirdProtocol)
        val catalog = catalog(thirdProtocol) { session }
        val application = application(router, runtimeCatalog = catalog)

        val result = application.start(Request(thirdProtocol))
        val handle = (result as StartProjectionResult.Started).handle

        assertEquals(testMethod(thirdProtocol), application.activeMethod)
        assertEquals(ProjectionPhase.RUNNING, application.phase)
        assertFalse(application.submit(VehicleInput.MediaNext))

        session.observer.onActive()

        assertTrue(application.submit(VehicleInput.MediaNext))
        assertEquals(listOf(VehicleInput.MediaNext), session.inputs)
        assertEquals(
            StopProjectionResult.Stopped(exceededWarningTimeout = false),
            application.stop(handle, warningTimeoutMillis = 4_000),
        )
        assertEquals(ProjectionPhase.IDLE, application.phase)
        assertFalse(application.submit(VehicleInput.MediaNext))
    }

    @Test
    fun preparedThirdProtocolStartReturnsTypedValueAndRollsBackPreparation() {
        val startedSession = FakeRuntimeSession(thirdProtocol)
        val application = application(
            runtimeCatalog = catalog(thirdProtocol) { startedSession },
        )

        val started = application.startPrepared(
            key = key(thirdProtocol),
            request = Request(thirdProtocol),
        ) { _, _ ->
            ProjectionSessionPreparation("presentation")
        }

        assertEquals(
            "presentation",
            (started as PreparedProjectionStartResult.Started).value,
        )
        assertEquals(ProjectionPhase.RUNNING, application.phase)
        application.stop(started.handle, warningTimeoutMillis = 0)

        var discarded = false
        val failedSession = FakeRuntimeSession(
            thirdProtocol,
            startFailure = IllegalStateException("start failed"),
        )
        val failedApplication = application(
            runtimeCatalog = catalog(thirdProtocol) { failedSession },
        )
        val failed = failedApplication.startPrepared(
            key = key(thirdProtocol),
            request = Request(thirdProtocol),
        ) { _, _ ->
            ProjectionSessionPreparation("partial") {
                discarded = true
            }
        }

        assertTrue(failed is PreparedProjectionStartResult.Failed)
        assertTrue(discarded)
        assertEquals(1, failedSession.closeCalls)
        assertEquals(ProjectionPhase.IDLE, failedApplication.phase)
    }

    @Test
    fun typedSessionAccessRejectsStaleAndCrossProtocolHandles() {
        val session = FakeRuntimeSession(thirdProtocol)
        val application = application()
        val started =
            application.startSession(session) as StartProjectionResult.Started

        assertEquals(
            "active",
            (
                application.accessSession(
                    key = key(thirdProtocol),
                    expected = started.handle,
                ) { "active" } as ProjectionSessionAccessResult.Accessed
                ).value,
        )
        assertEquals(
            ProjectionSessionAccessResult.NotOwner,
            application.accessSession(
                key = key(thirdProtocol),
                expected = ProjectionSessionHandle(
                    testMethod(thirdProtocol),
                    ProjectionSessionIdentity(),
                ),
            ) { "stale" },
        )
        assertEquals(
            ProjectionSessionAccessResult.NotOwner,
            application.accessSession(
                key = key(ProtocolId("hicar")),
            ) { "wrong-protocol" },
        )
    }

    @Test
    fun busyOwnerPreventsAnotherRuntimeFactoryFromCreatingResources() {
        var createCalls = 0
        val hicar = ProtocolId("hicar")
        val catalog = catalog(hicar) {
            createCalls += 1
            FakeRuntimeSession(hicar)
        }
        val application = application(runtimeCatalog = catalog)
        val active = FakeRuntimeSession(thirdProtocol)
        val activeResult = application.startSession(active)
        assertTrue(activeResult is StartProjectionResult.Started)

        assertEquals(
            StartProjectionResult.Busy,
            application.start(Request(hicar)),
        )
        assertEquals(0, createCalls)
        assertEquals(testMethod(thirdProtocol), application.activeMethod)
    }

    @Test
    fun runtimeFactoryCannotReenterBeforeItsReservationIsCommitted() {
        var reentrantResult: StartProjectionResult? = null
        lateinit var application: ProjectionApplication
        val catalog = catalog(thirdProtocol) {
            reentrantResult = application.startSession(
                FakeRuntimeSession(ProtocolId("hicar")),
            )
            FakeRuntimeSession(thirdProtocol)
        }
        application = application(runtimeCatalog = catalog)

        val result = application.start(Request(thirdProtocol))

        assertTrue(result is StartProjectionResult.Started)
        assertEquals(StartProjectionResult.Busy, reentrantResult)
        assertEquals(testMethod(thirdProtocol), application.activeMethod)
    }

    @Test
    fun staleOrCrossProtocolHandleCannotStopCurrentOwner() {
        val application = application()
        val session = FakeRuntimeSession(thirdProtocol)
        val handle = (
            application.startSession(session) as StartProjectionResult.Started
            ).handle

        assertEquals(
            StopProjectionResult.NotOwner,
            application.stop(
                ProjectionSessionHandle(testMethod(ProtocolId("hicar")), handle.identity),
                warningTimeoutMillis = 0,
            ),
        )
        assertEquals(
            StopProjectionResult.NotOwner,
            application.stop(
                ProjectionSessionHandle(testMethod(thirdProtocol), ProjectionSessionIdentity()),
                warningTimeoutMillis = 0,
            ),
        )
        assertEquals(testMethod(thirdProtocol), application.activeMethod)
    }

    @Test
    fun handleForAnotherMethodOfTheSameProtocolCannotStopCurrentOwner() {
        val application = application()
        val activeMethod = testMethod(thirdProtocol, "wifi-direct")
        val session = FakeRuntimeSession(activeMethod)
        val handle = (
            application.startSession(session) as StartProjectionResult.Started
            ).handle

        assertEquals(
            StopProjectionResult.NotOwner,
            application.stop(
                ProjectionSessionHandle(
                    testMethod(thirdProtocol, "hotspot"),
                    handle.identity,
                ),
                warningTimeoutMillis = 0,
            ),
        )
        assertEquals(activeMethod, application.activeMethod)
    }

    @Test
    fun failedStartClosesSessionAndReleasesOwnership() {
        val application = application()
        val failed = FakeRuntimeSession(
            thirdProtocol,
            startFailure = IllegalStateException("boom"),
        )

        assertTrue(application.startSession(failed) is StartProjectionResult.Failed)
        assertEquals(1, failed.closeCalls)
        assertEquals(ProjectionPhase.IDLE, application.phase)
        assertTrue(
            application.startSession(FakeRuntimeSession(ProtocolId("iccoa"))) is
                StartProjectionResult.Started,
        )
    }

    @Test
    fun incompleteTeardownBlocksReplacementUntilTheSameGenerationCompletes() {
        val executor = ManualExecutor()
        val application = application(stopCompletionExecutor = executor)
        val session = FakeRuntimeSession(
            thirdProtocol,
            closeResults = ArrayDeque(
                listOf(
                    ProjectionSessionCloseResult(
                        completed = false,
                        exceededWarningTimeout = true,
                    ),
                    ProjectionSessionCloseResult(
                        completed = true,
                        exceededWarningTimeout = false,
                    ),
                ),
            ),
        )
        val handle = (
            application.startSession(session) as StartProjectionResult.Started
            ).handle

        assertEquals(
            StopProjectionResult.Incomplete(exceededWarningTimeout = true),
            application.stop(handle, warningTimeoutMillis = 4_000),
        )
        assertEquals(ProjectionPhase.STOPPING, application.phase)
        assertEquals(
            StartProjectionResult.Busy,
            application.startSession(FakeRuntimeSession(ProtocolId("hicar"))),
        )

        executor.runNext()

        assertEquals(ProjectionPhase.IDLE, application.phase)
        assertTrue(
            application.startSession(FakeRuntimeSession(ProtocolId("hicar"))) is
                StartProjectionResult.Started,
        )
    }

    @Test
    fun unregisteredRequestFailsWithoutAcquiringOwnership() {
        val emptyCatalog = ProjectionRuntimeCatalog(emptyList())
        val application = application(runtimeCatalog = emptyCatalog)

        val result = application.start(Request(thirdProtocol))

        assertTrue(result is StartProjectionResult.Failed)
        assertEquals(ProjectionPhase.IDLE, application.phase)
        assertEquals(null, application.activeMethod)
    }

    @Test
    fun runtimeCatalogRejectsDuplicatesAndMismatchedFactories() {
        val first = registration(thirdProtocol) { FakeRuntimeSession(thirdProtocol) }
        assertThrows(IllegalArgumentException::class.java) {
            ProjectionRuntimeCatalog(listOf(first, first))
        }
        val mismatched = FakeRuntimeSession(ProtocolId("different-protocol"))
        val catalog = catalog(thirdProtocol) {
            mismatched
        }

        assertThrows(IllegalArgumentException::class.java) {
            catalog.create(Request(thirdProtocol))
        }
        assertEquals(1, mismatched.closeCalls)
    }

    @Test
    fun runtimeCatalogDefensivelyCopiesRegistrations() {
        val registrations = mutableListOf(
            registration(thirdProtocol) { FakeRuntimeSession(thirdProtocol) },
        )
        val catalog = ProjectionRuntimeCatalog(registrations)
        registrations.clear()

        assertEquals(1, catalog.registrations.size)
        assertEquals(thirdProtocol, catalog.registrations.single().protocolId)
    }

    private fun application(
        router: VehicleInputRouter = VehicleInputRouter(executor = Executor(Runnable::run)),
        stopCompletionExecutor: Executor = Executor(Runnable::run),
        runtimeCatalog: ProjectionRuntimeCatalog = ProjectionRuntimeCatalog.EMPTY,
    ) = ProjectionApplication(
        runtimeCatalog = runtimeCatalog,
        stopCompletionExecutor = stopCompletionExecutor,
        vehicleInputRouter = router,
    )

    private fun catalog(
        protocolId: ProtocolId,
        create: () -> ProjectionSession,
    ) = ProjectionRuntimeCatalog(listOf(registration(protocolId, create)))

    private fun registration(
        protocolId: ProtocolId,
        create: () -> ProjectionSession,
    ): ProjectionRuntimeRegistration {
        return TypedProjectionRuntimeRegistration(key(protocolId)) { request ->
            assertEquals(protocolId, request.protocolId)
            create()
        }
    }

    private fun key(
        protocolId: ProtocolId,
    ): ProjectionRuntimeKey<Request, ProjectionSession> =
        ProjectionRuntimeKey(
            protocolId = protocolId,
            requestClass = Request::class.java,
            sessionClass = ProjectionSession::class.java,
        )

    private data class Request(
        private val requestedProtocol: ProtocolId,
    ) : ProjectionStartRequest {
        override val connectionMethod = testMethod(requestedProtocol)
    }

    private class FakeRuntimeSession(
        override val connectionMethod: ConnectionMethodKey,
        private val startFailure: Throwable? = null,
        private val closeResults: ArrayDeque<ProjectionSessionCloseResult> = ArrayDeque(
            listOf(
                ProjectionSessionCloseResult(
                    completed = true,
                    exceededWarningTimeout = false,
                ),
            ),
        ),
    ) : ProjectionSession {
        constructor(
            protocolId: ProtocolId,
            startFailure: Throwable? = null,
            closeResults: ArrayDeque<ProjectionSessionCloseResult> = ArrayDeque(
                listOf(
                    ProjectionSessionCloseResult(
                        completed = true,
                        exceededWarningTimeout = false,
                    ),
                ),
            ),
        ) : this(testMethod(protocolId), startFailure, closeResults)

        override val identity = ProjectionSessionIdentity()
        override val inputSink = VehicleInputSink { input ->
            inputs += input
            true
        }
        val inputs = mutableListOf<VehicleInput>()
        var closeCalls = 0
        lateinit var observer: ProjectionSessionLifecycleObserver

        override fun start(observer: ProjectionSessionLifecycleObserver) {
            this.observer = observer
            startFailure?.let { throw it }
        }

        override fun closeAndAwait(
            warningTimeoutMillis: Long,
        ): ProjectionSessionCloseResult {
            closeCalls += 1
            return closeResults.removeFirst()
        }
    }

    private class ManualExecutor : Executor {
        private val commands = ArrayDeque<Runnable>()

        override fun execute(command: Runnable) {
            commands += command
        }

        fun runNext() {
            commands.removeFirst().run()
        }
    }

    private companion object {
        fun testMethod(
            protocolId: ProtocolId,
            methodId: String = "test",
        ) = ConnectionMethodKey(protocolId, ConnectionMethodId(methodId))
    }
}
