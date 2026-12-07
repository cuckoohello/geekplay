package com.geekplay.application

import com.geekplay.protocol.carplay.AttachCarPlayResult
import com.geekplay.protocol.carplay.CarPlayConnection
import com.geekplay.protocol.carplay.ReconcileCarPlayResult
import com.geekplay.protocol.carplay.StartCarPlayResult
import com.geekplay.protocol.carplay.attachCarPlay
import com.geekplay.protocol.carplay.reconcileCarPlay
import com.geekplay.protocol.carplay.startCarPlaySession
import com.geekplay.protocol.carplay.startRecoveryCarPlay
import com.geekplay.protocol.carplay.stop
import com.geekplay.protocol.carlife.AttachCarLifeResult
import com.geekplay.protocol.carlife.CarLifeConnection
import com.geekplay.protocol.carlife.StartCarLifeResult
import com.geekplay.protocol.carlife.attachCarLife
import com.geekplay.protocol.carlife.startCarLifeSession
import com.geekplay.protocol.carlife.startRecoveryCarLife
import com.geekplay.protocol.carlife.stopCarLife

import com.geekplay.projection.ConnectionMethodKey

import android.view.Surface
import com.geekplay.airplay.AirPlayContact
import com.geekplay.airplay.AirPlayIcon
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.media.MediaMetricsMonitor
import com.geekplay.network.WirelessBluetoothBackendType
import com.geekplay.orchestration.CarPlayFailure
import com.geekplay.orchestration.CarPlayFailureKind
import com.geekplay.orchestration.CarPlayFailureStage
import com.geekplay.orchestration.CarPlayStatus
import com.geekplay.protocol.carlife.CarLifeCloseResult
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.protocol.carlife.CarLifeConnectionException
import com.geekplay.protocol.carlife.CarLifeFailure
import com.geekplay.protocol.carlife.CarLifeFailureKind
import com.geekplay.protocol.carlife.CarLifeLaunchRequest
import com.geekplay.protocol.carlife.CarLifePresentation
import com.geekplay.protocol.carlife.CarLifeSession
import com.geekplay.protocol.carlife.CarLifeSessionObserver
import com.geekplay.protocol.carlife.CarLifeStatus
import com.geekplay.protocol.carplay.CarPlayCloseResult
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.protocol.carplay.CarPlayDisplayFacts
import com.geekplay.protocol.carplay.CarPlayLaunchRequest
import com.geekplay.protocol.carplay.CarPlayPlatformCapabilities
import com.geekplay.protocol.carplay.CarPlayPresentation
import com.geekplay.protocol.carplay.CarPlaySession
import com.geekplay.protocol.carplay.CarPlaySessionObserver
import com.geekplay.recovery.ProjectionRecoveryActionResult
import com.geekplay.recovery.ProjectionRecoveryBackend
import com.geekplay.recovery.ProjectionRecoveryCaseId
import com.geekplay.projection.ProjectionControllerFailure
import com.geekplay.recovery.ProjectionRecoveryEligibility
import com.geekplay.recovery.ProjectionRecoveryInstallResult
import com.geekplay.recovery.ProjectionRecoveryIneligibility
import com.geekplay.recovery.ProjectionRecoveryPlan
import com.geekplay.recovery.ProjectionRecoveryPreflightResult
import com.geekplay.recovery.ProjectionRecoveryReleaseOutcome
import com.geekplay.recovery.ProjectionRecoveryState
import com.geekplay.recovery.ProjectionRecoveryTarget
import com.geekplay.recovery.ProjectionRecoveryTrigger
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.VehicleInputRouter
import java.util.ArrayDeque
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectionApplicationTest {
    @Test
    fun vehicleInputBindsOnlyWhileTheCarPlaySessionIsActive() {
        val router = VehicleInputRouter(executor = Executor(Runnable::run))
        val application = testApplication(vehicleInputRouter = router)
        val session = FakeSession()
        val connection =
            (application.start(session) as StartCarPlayResult.Started).connection

        assertFalse(application.submit(VehicleInput.MediaNext))
        session.observer.onSessionActive()
        assertTrue(application.submit(VehicleInput.MediaNext))
        assertEquals(listOf(VehicleInput.MediaNext), session.vehicleInputs)
        session.onClose = {
            assertFalse(application.submit(VehicleInput.MediaPrevious))
        }

        assertTrue(application.stop(connection, 4_000) is StopProjectionResult.Stopped)
        assertFalse(application.submit(VehicleInput.MediaNext))
    }

    @Test
    fun carPlayHostUiRequestReachesTheActivityObserver() {
        val application = testApplication()
        val session = FakeSession()
        var requests = 0
        application.startCarPlaySession(
            object : CarPlaySessionObserver {
                override fun onHostUiRequested() {
                    requests += 1
                }
            },
        ) { session }

        session.observer.onHostUiRequested()

        assertEquals(1, requests)
    }

    @Test
    fun staleCarPlayObserverCannotCaptureReplacementInputGeneration() {
        val router = VehicleInputRouter(executor = Executor(Runnable::run))
        val application = testApplication(vehicleInputRouter = router)
        val first = FakeSession()
        val firstConnection =
            (application.start(first) as StartCarPlayResult.Started).connection
        val staleObserver = first.observer
        first.observer.onSessionActive()
        assertTrue(application.stop(firstConnection, 4_000) is StopProjectionResult.Stopped)

        val second = FakeSession()
        application.start(second)
        second.observer.onSessionActive()
        staleObserver.onSessionActive()

        assertTrue(application.submit(VehicleInput.MediaPlayPause))
        assertTrue(first.vehicleInputs.isEmpty())
        assertEquals(listOf(VehicleInput.MediaPlayPause), second.vehicleInputs)
    }

    @Test
    fun carLifeUsesTheSameVehicleInputGenerationOwnership() {
        val router = VehicleInputRouter(executor = Executor(Runnable::run))
        val application = testApplication(vehicleInputRouter = router)
        val session = FakeCarLifeSession()
        val connection =
            (application.start(session) as StartCarLifeResult.Started).connection

        assertFalse(application.submit(VehicleInput.VoiceAssistant))
        session.observer.onSessionActive()
        assertTrue(application.submit(VehicleInput.VoiceAssistant))
        assertEquals(listOf(VehicleInput.VoiceAssistant), session.vehicleInputs)

        assertTrue(
            application.stopCarLife(connection, 4_000) is StopProjectionResult.Stopped,
        )
        assertFalse(application.submit(VehicleInput.VoiceAssistant))
    }

    @Test
    fun startPublishesOwnershipBeforeStartingAndBusyDoesNotConstruct() {
        val application = testApplication()
        val session = FakeSession()
        session.onStart = {
            assertEquals(ProjectionPhase.RUNNING, application.phase)
        }

        val first = application.start(session)
        var secondConstructed = false
        val second = application.startCarPlaySession(observer) {
            secondConstructed = true
            FakeSession()
        }

        assertTrue(first is StartCarPlayResult.Started)
        assertEquals(StartCarPlayResult.Busy, second)
        assertFalse(secondConstructed)
        assertEquals(1, session.startCalls)
    }

    @Test
    fun activityReattachmentDoesNotConstructOrRestartSession() {
        val application = testApplication()
        val session = FakeSession()
        application.start(session)

        val attached = application.attachCarPlay(observer)

        assertTrue(attached is AttachCarPlayResult.Attached)
        assertEquals(2, session.attachCalls)
        assertEquals(1, session.startCalls)
    }

    @Test
    fun carLifeOwnsTheSameLeaseAndBlocksCarPlayUntilTeardownCompletes() {
        val application = testApplication()
        val carLifeSession = FakeCarLifeSession()

        val started = application.start(carLifeSession)
        var carPlayConstructed = false
        val blocked = application.startCarPlaySession(observer) {
            carPlayConstructed = true
            FakeSession()
        }

        assertTrue(started is StartCarLifeResult.Started)
        assertEquals(StartCarPlayResult.Busy, blocked)
        assertFalse(carPlayConstructed)
        assertEquals(CarLifeConnectionMethods.WIFI_DIRECT, application.activeMethod)
        assertEquals(AttachCarPlayResult.NoSession, application.attachCarPlay(observer))
        assertTrue(application.attachCarLife(carLifeObserver) is AttachCarLifeResult.Attached)

        val connection = (started as StartCarLifeResult.Started).connection
        assertTrue(
            application.stopCarLife(connection, 4_000) is StopProjectionResult.Stopped,
        )
        assertEquals(ProjectionPhase.IDLE, application.phase)
    }

    @Test
    fun carPlayOwnershipBlocksCarLifeConstruction() {
        val application = testApplication()
        application.start(FakeSession())
        var carLifeConstructed = false

        val blocked = application.startCarLifeSession(carLifeObserver) {
            carLifeConstructed = true
            FakeCarLifeSession()
        }

        assertEquals(StartCarLifeResult.Busy, blocked)
        assertFalse(carLifeConstructed)
        assertEquals(AttachCarLifeResult.NoSession, application.attachCarLife(carLifeObserver))
    }

    @Test
    fun incompleteCarLifeTeardownBlocksBothProtocolReplacements() {
        val application = testApplication()
        val session = FakeCarLifeSession(
            closeResult = CarLifeCloseResult(
                completed = false,
                exceededWarningTimeout = true,
            ),
        )
        val connection =
            (application.start(session) as StartCarLifeResult.Started).connection

        val stopped = application.stopCarLife(connection, 4_000)
        val carPlayReplacement = application.start(FakeSession())
        val carLifeReplacement = application.start(FakeCarLifeSession())

        assertEquals(StopProjectionResult.Incomplete(true), stopped)
        assertEquals(ProjectionPhase.STOPPING, application.phase)
        assertEquals(StartCarPlayResult.Busy, carPlayReplacement)
        assertEquals(StartCarLifeResult.Busy, carLifeReplacement)
    }

    @Test
    fun incompleteCarLifeTeardownReturnsToIdleAfterTheSameLeaseCompletes() {
        val stopExecutor = ManualExecutor()
        val application = testApplication(stopExecutor)
        val session = FakeCarLifeSession(
            closeResult = CarLifeCloseResult(
                completed = false,
                exceededWarningTimeout = true,
            ),
        )
        val connection =
            (application.start(session) as StartCarLifeResult.Started).connection

        assertEquals(
            StopProjectionResult.Incomplete(true),
            application.stopCarLife(connection, 4_000),
        )
        assertEquals(ProjectionPhase.STOPPING, application.phase)

        session.closeResult = CarLifeCloseResult(
            completed = true,
            exceededWarningTimeout = false,
        )
        stopExecutor.runNext()

        assertEquals(ProjectionPhase.IDLE, application.phase)
        assertTrue(application.start(FakeSession()) is StartCarPlayResult.Started)
    }

    @Test
    fun stopUnpublishesBeforeTeardownAndReturnsToIdleOnlyAfterCompletion() {
        val application = testApplication()
        val session = FakeSession()
        session.onClose = {
            assertEquals(ProjectionPhase.STOPPING, application.phase)
            assertEquals(AttachCarPlayResult.NoSession, application.attachCarPlay(observer))
        }
        val connection = (application.start(session) as StartCarPlayResult.Started).connection

        val stopped = application.stop(connection, warningTimeoutMillis = 4_000)

        assertEquals(StopProjectionResult.Stopped(false), stopped)
        assertEquals(ProjectionPhase.IDLE, application.phase)
    }

    @Test
    fun incompleteTeardownKeepsReplacementBlocked() {
        val application = testApplication()
        val session = FakeSession(
            closeResult = CarPlayCloseResult(
                completed = false,
                exceededWarningTimeout = true,
            ),
        )
        val connection = (application.start(session) as StartCarPlayResult.Started).connection

        val stopped = application.stop(connection, warningTimeoutMillis = 4_000)
        val replacement = application.start(FakeSession())

        assertEquals(StopProjectionResult.Incomplete(true), stopped)
        assertEquals(ProjectionPhase.STOPPING, application.phase)
        assertEquals(StartCarPlayResult.Busy, replacement)
    }

    @Test
    fun incompleteCarPlayTeardownReturnsToIdleAfterTheSameLeaseCompletes() {
        val stopExecutor = ManualExecutor()
        val application = testApplication(stopExecutor)
        val session = FakeSession(
            closeResult = CarPlayCloseResult(
                completed = false,
                exceededWarningTimeout = true,
            ),
        )
        val connection = (application.start(session) as StartCarPlayResult.Started).connection

        assertEquals(
            StopProjectionResult.Incomplete(true),
            application.stop(connection, warningTimeoutMillis = 4_000),
        )
        assertEquals(ProjectionPhase.STOPPING, application.phase)

        session.closeResult = CarPlayCloseResult(
            completed = true,
            exceededWarningTimeout = false,
        )
        stopExecutor.runNext()

        assertEquals(ProjectionPhase.IDLE, application.phase)
        assertTrue(application.start(FakeCarLifeSession()) is StartCarLifeResult.Started)
    }

    @Test
    fun staleConnectionCannotStopNewerSession() {
        val application = testApplication()
        val first = (application.start(FakeSession()) as StartCarPlayResult.Started).connection
        assertTrue(application.stop(first, 4_000) is StopProjectionResult.Stopped)
        val second = (application.start(FakeSession()) as StartCarPlayResult.Started).connection

        val staleStop = application.stop(first, 4_000)

        assertEquals(StopProjectionResult.NotOwner, staleStop)
        assertEquals(ProjectionPhase.RUNNING, application.phase)
        assertTrue(application.stop(second, 4_000) is StopProjectionResult.Stopped)
    }

    @Test
    fun startupFailureClosesPartialSessionAndRestoresIdle() {
        val application = testApplication()
        val session = FakeSession().apply {
            startFailure = IllegalStateException("boom")
        }

        val result = application.start(session)

        assertTrue(result is StartCarPlayResult.Failed)
        assertEquals(1, session.closeCalls)
        assertEquals(ProjectionPhase.IDLE, application.phase)
    }

    @Test
    fun reconcileKeepsSessionOwnershipAndPresentationAttached() {
        val application = testApplication()
        val session = FakeSession()
        val connection = (application.start(session) as StartCarPlayResult.Started).connection
        val request = launchRequest()

        val result = application.reconcileCarPlay(connection, request)

        assertEquals(ReconcileCarPlayResult.Accepted, result)
        assertEquals(listOf(request), session.reconcileRequests)
        assertEquals(ProjectionPhase.RUNNING, application.phase)
        assertEquals(1, session.startCalls)
        assertEquals(1, session.attachCalls)
    }

    @Test
    fun staleConnectionCannotReconcileNewerSession() {
        val application = testApplication()
        val first = (application.start(FakeSession()) as StartCarPlayResult.Started).connection
        assertTrue(application.stop(first, 4_000) is StopProjectionResult.Stopped)
        val secondSession = FakeSession()
        application.start(secondSession)

        val result = application.reconcileCarPlay(first, launchRequest())

        assertEquals(ReconcileCarPlayResult.NotOwner, result)
        assertTrue(secondSession.reconcileRequests.isEmpty())
    }

    @Test
    fun eligibleFailureWaitsForConfirmationBeforeStoppingProjection() {
        val backend = FakeRecoveryBackend()
        val application = testApplication(recoveryBackend = backend)
        val session = FakeSession()
        application.start(session)

        session.observer.onStatus(recoverableFailure())

        assertTrue(application.recoveryState is ProjectionRecoveryState.AwaitConfirmation)
        assertEquals(listOf("preflight"), backend.calls)
        assertEquals(0, session.closeCalls)
        assertEquals(ProjectionPhase.RUNNING, application.phase)
    }

    @Test
    fun confirmedRecoveryOwnsResourcesUntilReconnectCompletes() {
        val backend = FakeRecoveryBackend()
        val application = testApplication(recoveryBackend = backend)
        val session = FakeSession()
        application.start(session)
        session.observer.onStatus(recoverableFailure())
        val caseId =
            (application.recoveryState as ProjectionRecoveryState.AwaitConfirmation).caseId

        val confirmed = application.confirmRecovery(caseId, warningTimeoutMillis = 4_000)

        assertEquals(ConfirmProjectionRecoveryResult.Accepted, confirmed)
        assertEquals(
            listOf("preflight", "temporary-test", "handoff", "install"),
            backend.calls,
        )
        assertEquals(1, session.closeCalls)
        assertTrue(application.recoveryState is ProjectionRecoveryState.Reconnect)
        assertEquals(ProjectionPhase.RECOVERING, application.phase)
        assertEquals(StartCarPlayResult.Busy, application.start(FakeSession()))
        assertEquals(StartCarLifeResult.Busy, application.start(FakeCarLifeSession()))
    }

    @Test
    fun recoveryReconnectTransfersOwnershipOnlyAfterSessionBecomesActive() {
        val backend = FakeRecoveryBackend()
        val reconnecting = FakeSession()
        val application = testApplication(
            recoveryBackend = backend,
            createCarPlaySession = { reconnecting },
        )
        val failed = FakeSession()
        application.start(failed)
        failed.observer.onStatus(recoverableFailure())
        val caseId =
            (application.recoveryState as ProjectionRecoveryState.AwaitConfirmation).caseId
        application.confirmRecovery(caseId, warningTimeoutMillis = 4_000)

        val result = application.startRecoveryCarPlay(
            caseId = caseId,
            request = launchRequest(),
            observer = observer,
        )

        assertTrue(result is StartCarPlayResult.Started)
        assertEquals(ProjectionPhase.RECOVERING, application.phase)
        assertEquals(null, application.activeMethod)

        reconnecting.observer.onSessionActive()

        assertEquals(ProjectionPhase.RUNNING, application.phase)
        assertEquals(CarPlayConnectionMethods.WIRELESS, application.activeMethod)
        assertTrue(application.recoveryState is ProjectionRecoveryState.Complete)
        assertEquals("release-COMPLETED", backend.calls.last())

        reconnecting.observer.onStatus(recoverableFailure())

        assertTrue(application.recoveryState is ProjectionRecoveryState.AwaitConfirmation)
        assertEquals(ProjectionPhase.RUNNING, application.phase)
    }

    @Test
    fun explicitDisconnectAtRecoveryReconnectRollsBackWithoutOpeningAnotherSession() {
        val backend = FakeRecoveryBackend()
        val application = testApplication(recoveryBackend = backend)
        val failed = FakeSession()
        application.start(failed)
        failed.observer.onStatus(recoverableFailure())
        val awaiting = application.recoveryState as ProjectionRecoveryState.AwaitConfirmation
        application.confirmRecovery(awaiting.caseId, warningTimeoutMillis = 4_000)
        assertEquals(ProjectionPhase.RECOVERING, application.phase)

        application.disconnectByUser()

        assertTrue(application.userDisconnected)
        assertEquals(ProjectionPhase.IDLE, application.phase)
        assertTrue(backend.calls.contains("rollback"))
        assertEquals(StartCarPlayResult.Busy, application.startRecoveryCarPlay(awaiting.caseId, launchRequest(), observer))
        assertTrue(application.allowExplicitConnection())
    }

    @Test
    fun recoveryCannotInstallASecondSessionWhileTheFirstFailureIsWaitingForRollback() {
        val pending = ManualExecutor()
        var defer = false
        var created = 0
        val reconnecting = FakeSession()
        val application = testApplication(
            recoveryBackend = FakeRecoveryBackend(),
            recoveryExecutor = Executor { if (defer) pending.execute(it) else it.run() },
            createCarPlaySession = { created++; reconnecting },
        )
        val failed = FakeSession()
        application.start(failed)
        failed.observer.onStatus(recoverableFailure())
        val caseId = (application.recoveryState as ProjectionRecoveryState.AwaitConfirmation).caseId
        application.confirmRecovery(caseId, warningTimeoutMillis = 4_000)
        assertTrue(application.startRecoveryCarPlay(caseId, launchRequest(), observer) is StartCarPlayResult.Started)

        defer = true
        reconnecting.observer.onSessionEnded()
        assertTrue(application.recoveryState is ProjectionRecoveryState.Reconnect)
        assertEquals(StartCarPlayResult.Busy, application.startRecoveryCarPlay(caseId, launchRequest(), observer))
        assertEquals(1, created)
        defer = false
        pending.runNext()
        assertEquals(ProjectionPhase.IDLE, application.phase)
    }

    @Test
    fun failedRecoveryReconnectClosesProjectionBeforeFirmwareRollback() {
        val events = mutableListOf<String>()
        val backend = FakeRecoveryBackend(
            onRollback = { events += "rollback" },
        )
        val reconnecting = FakeSession().apply {
            onClose = { events += "close-projection" }
        }
        val application = testApplication(
            recoveryBackend = backend,
            createCarPlaySession = { reconnecting },
        )
        val failed = FakeSession()
        application.start(failed)
        failed.observer.onStatus(recoverableFailure())
        val caseId =
            (application.recoveryState as ProjectionRecoveryState.AwaitConfirmation).caseId
        application.confirmRecovery(caseId, warningTimeoutMillis = 4_000)
        application.startRecoveryCarPlay(caseId, launchRequest(), observer)

        reconnecting.observer.onStatus(
            CarPlayStatus.Failed(
                CarPlayFailure(
                    stage = CarPlayFailureStage.WIRELESS_IAP2_READY,
                    kind = CarPlayFailureKind.IAP2_READY,
                    detail = "post-install reconnect failed",
                    wirelessBackend = WirelessBluetoothBackendType.PLATFORM_SPP,
                ),
            ),
        )

        assertEquals(listOf("close-projection", "rollback"), events)
        assertTrue(application.recoveryState is ProjectionRecoveryState.Failed)
        assertEquals(ProjectionPhase.IDLE, application.phase)
        assertEquals("release-ROLLED_BACK", backend.calls.last())
    }

    @Test
    fun incompleteProjectionStopBlocksRecoveryAndBothProtocolsUntilCompletion() {
        val stopExecutor = ManualExecutor()
        val backend = FakeRecoveryBackend()
        val application = testApplication(
            stopCompletionExecutor = stopExecutor,
            recoveryBackend = backend,
        )
        val session = FakeSession(
            closeResult = CarPlayCloseResult(
                completed = false,
                exceededWarningTimeout = true,
            ),
        )
        application.start(session)
        session.observer.onStatus(recoverableFailure())
        val caseId =
            (application.recoveryState as ProjectionRecoveryState.AwaitConfirmation).caseId

        application.confirmRecovery(caseId, warningTimeoutMillis = 4_000)

        assertEquals(ProjectionPhase.STOPPING, application.phase)
        assertTrue(application.recoveryState is ProjectionRecoveryState.StoppingProjection)
        assertEquals(listOf("preflight"), backend.calls)
        assertEquals(StartCarPlayResult.Busy, application.start(FakeSession()))
        assertEquals(StartCarLifeResult.Busy, application.start(FakeCarLifeSession()))

        session.closeResult = CarPlayCloseResult(
            completed = true,
            exceededWarningTimeout = false,
        )
        stopExecutor.runNext()

        assertEquals(ProjectionPhase.RECOVERING, application.phase)
        assertTrue(application.recoveryState is ProjectionRecoveryState.Reconnect)
        assertEquals(
            listOf("preflight", "temporary-test", "handoff", "install"),
            backend.calls,
        )
    }

    @Test
    fun recoveryDoesNotStartIfTheCarLifeSessionStoppedButWifiDidNotRestore() {
        val backend = FakeRecoveryBackend()
        val stopExecutor = ManualExecutor()
        val application = testApplication(recoveryBackend = backend, stopCompletionExecutor = stopExecutor)
        val failed = FakeCarLifeSession(CarLifeCloseResult(false, true))
        application.start(failed)
        failed.observer.onStatus(recoverableCarLifeFailure())
        val awaiting = application.recoveryState as ProjectionRecoveryState.AwaitConfirmation
        application.confirmRecovery(awaiting.caseId, warningTimeoutMillis = 0)
        assertEquals(ProjectionPhase.STOPPING, application.phase)

        failed.closeResult = CarLifeCloseResult(true, false, restoreFailure())
        stopExecutor.runNext()

        val state = application.recoveryState as ProjectionRecoveryState.Failed
        assertEquals("projection-stop-failed", state.failure.code)
        assertEquals("Wi-Fi stayed off", state.failure.detail)
        assertFalse("temporary-test" in backend.calls)
        assertFalse("install" in backend.calls)
        assertEquals(listOf("preflight", "release-DECLINED"), backend.calls)
        assertEquals(ProjectionPhase.IDLE, application.phase)
    }

    @Test
    fun failedCarLifeRecoveryReconnectPreservesRestoreFailureAndStillRollsBack() {
        val backend = FakeRecoveryBackend()
        val reconnecting = FakeCarLifeSession(CarLifeCloseResult(true, false, restoreFailure()))
        val application = testApplication(recoveryBackend = backend, createCarLifeSession = { reconnecting })
        val failed = FakeCarLifeSession()
        application.start(failed)
        failed.observer.onStatus(recoverableCarLifeFailure())
        val awaiting = application.recoveryState as ProjectionRecoveryState.AwaitConfirmation
        application.confirmRecovery(awaiting.caseId, warningTimeoutMillis = 0)
        assertTrue(application.startRecoveryCarLife(awaiting.caseId, carLifeLaunchRequest(), carLifeObserver) is StartCarLifeResult.Started)

        reconnecting.observer.onSessionEnded()

        val state = application.recoveryState as ProjectionRecoveryState.Failed
        assertTrue(state.failure.detail.contains("Wi-Fi stayed off"))
        assertTrue("rollback" in backend.calls)
        assertEquals(ProjectionPhase.IDLE, application.phase)
    }

    private fun recoverableCarLifeFailure() = CarLifeStatus.Failed(CarLifeFailure(
        CarLifeFailureKind.WIRELESS_BOOTSTRAP_FAILED,
        wirelessBackend = WirelessBluetoothBackendType.PLATFORM_SPP,
    ))

    private fun restoreFailure() =
        CarLifeConnectionException(CarLifeFailureKind.NETWORK_RELEASE_FAILED, "Wi-Fi stayed off")

    @Test
    fun platformSppCarLifeFailureRecoversAndReconnectsCarLifeOnly() {
        val backend = FakeRecoveryBackend()
        val reconnecting = FakeCarLifeSession()
        val application = testApplication(
            recoveryBackend = backend,
            createCarLifeSession = { reconnecting },
        )
        val failed = FakeCarLifeSession()
        application.start(failed)

        failed.observer.onStatus(
            CarLifeStatus.Failed(
                CarLifeFailure(
                    kind = CarLifeFailureKind.WIRELESS_BOOTSTRAP_FAILED,
                    detail = "typed platform SPP failure",
                    wirelessBackend = WirelessBluetoothBackendType.PLATFORM_SPP,
                ),
            ),
        )
        val awaiting =
            application.recoveryState as ProjectionRecoveryState.AwaitConfirmation
        assertEquals(
            CarLifeConnectionMethods.WIFI_DIRECT,
            awaiting.plan.sourceMethod,
        )

        application.confirmRecovery(awaiting.caseId, warningTimeoutMillis = 4_000)

        assertTrue(application.recoveryState is ProjectionRecoveryState.Reconnect)
        assertEquals(
            StartCarPlayResult.Busy,
            application.startRecoveryCarPlay(
                awaiting.caseId,
                launchRequest(),
                observer,
            ),
        )
        val request = carLifeLaunchRequest()
        val result = application.startRecoveryCarLife(
            awaiting.caseId,
            request,
            carLifeObserver,
        )
        assertTrue(result is StartCarLifeResult.Started)
        reconnecting.observer.onSessionActive()

        assertEquals(ProjectionPhase.RUNNING, application.phase)
        assertEquals(CarLifeConnectionMethods.WIFI_DIRECT, application.activeMethod)
        assertTrue(application.recoveryState is ProjectionRecoveryState.Complete)
        assertEquals("release-COMPLETED", backend.calls.last())
    }

    @Test
    fun androidRfcommCarLifeFailureNeverOffersControllerRecovery() {
        val backend = FakeRecoveryBackend()
        val application = testApplication(recoveryBackend = backend)
        val session = FakeCarLifeSession()
        application.start(session)

        session.observer.onStatus(
            CarLifeStatus.Failed(
                CarLifeFailure(
                    kind = CarLifeFailureKind.WIRELESS_BOOTSTRAP_FAILED,
                    wirelessBackend = WirelessBluetoothBackendType.ANDROID_RFCOMM,
                ),
            ),
        )

        assertTrue(application.recoveryState is ProjectionRecoveryState.Ineligible)
        assertTrue(backend.calls.isEmpty())
        assertEquals(ProjectionPhase.RUNNING, application.phase)
    }

    @Test
    fun staleRecoveryCaseCannotStopANewerProjectionSession() {
        val backend = FakeRecoveryBackend()
        val application = testApplication(recoveryBackend = backend)
        val firstSession = FakeSession()
        val first =
            (application.start(firstSession) as StartCarPlayResult.Started).connection
        firstSession.observer.onStatus(recoverableFailure())
        val caseId =
            (application.recoveryState as ProjectionRecoveryState.AwaitConfirmation).caseId
        assertTrue(application.stop(first, 4_000) is StopProjectionResult.Stopped)
        val secondSession = FakeSession()
        application.start(secondSession)

        val result = application.confirmRecovery(caseId, warningTimeoutMillis = 4_000)

        assertEquals(ConfirmProjectionRecoveryResult.SourceSessionChanged, result)
        assertEquals(0, secondSession.closeCalls)
        assertEquals(ProjectionPhase.RUNNING, application.phase)
    }

    @Test
    fun backendUnsupportedFailureNeverRunsRecoveryPreflight() {
        val backend = FakeRecoveryBackend()
        val application = testApplication(recoveryBackend = backend)
        val session = FakeSession()
        application.start(session)
        val observedStates = mutableListOf<ProjectionRecoveryState>()
        application.observeRecovery { observedStates += it }

        session.observer.onStatus(
            CarPlayStatus.Failed(
                recoverableFailure().failure.copy(
                    wirelessBackend = WirelessBluetoothBackendType.ANDROID_RFCOMM,
                ),
            ),
        )

        assertTrue(application.recoveryState is ProjectionRecoveryState.Ineligible)
        assertFalse(observedStates.any { it is ProjectionRecoveryState.Classifying })
        assertTrue(backend.calls.isEmpty())
        assertEquals(0, session.closeCalls)
        assertEquals(ProjectionPhase.RUNNING, application.phase)
    }

    @Test
    fun backendCanAcceptAnotherTransportWithoutApplicationChanges() {
        val backend = FakeRecoveryBackend(
            classifier = { ProjectionRecoveryEligibility.Eligible },
        )
        val application = testApplication(recoveryBackend = backend)
        val session = FakeCarLifeSession()
        application.start(session)

        session.observer.onStatus(
            CarLifeStatus.Failed(
                CarLifeFailure(
                    kind = CarLifeFailureKind.WIRELESS_BOOTSTRAP_FAILED,
                    wirelessBackend = WirelessBluetoothBackendType.ANDROID_RFCOMM,
                ),
            ),
        )

        assertTrue(application.recoveryState is ProjectionRecoveryState.AwaitConfirmation)
        assertEquals(listOf("preflight"), backend.calls)
    }

    private fun testApplication(
        stopCompletionExecutor: Executor = Executor(Runnable::run),
        recoveryBackend: ProjectionRecoveryBackend = FakeRecoveryBackend(reject = true),
        recoveryExecutor: Executor = Executor(Runnable::run),
        createCarPlaySession: (CarPlayLaunchRequest) -> CarPlaySession = {
            error("Public CarPlay factory is not used by these tests")
        },
        createCarLifeSession: (CarLifeLaunchRequest) -> CarLifeSession = {
            error("Public CarLife factory is not used by these tests")
        },
        vehicleInputRouter: VehicleInputRouter = VehicleInputRouter(),
    ): ProjectionApplication =
        ProjectionApplication(
            runtimeCatalog = com.geekplay.testProjectionRuntimeCatalog(
                createCarPlaySession,
                createCarLifeSession,
            ),
            stopCompletionExecutor = stopCompletionExecutor,
            recoveryBackend = recoveryBackend,
            recoveryExecutor = recoveryExecutor,
            vehicleInputRouter = vehicleInputRouter,
        )

    private fun ProjectionApplication.start(session: FakeSession): StartCarPlayResult =
        startCarPlaySession(observer) { session }

    private fun ProjectionApplication.start(
        session: FakeCarLifeSession,
    ): StartCarLifeResult =
        startCarLifeSession(carLifeObserver) { session }

    private object Observer : CarPlaySessionObserver
    private val observer: CarPlaySessionObserver = Observer
    private object CarLifeObserver : CarLifeSessionObserver
    private val carLifeObserver: CarLifeSessionObserver = CarLifeObserver

    private fun recoverableFailure(): CarPlayStatus.Failed =
        CarPlayStatus.Failed(
            CarPlayFailure(
                stage = CarPlayFailureStage.WIRELESS_BLUETOOTH_TRANSPORT,
                kind = CarPlayFailureKind.TRANSPORT_CONNECT,
                detail = "typed GOC transport failure",
                wirelessBackend = WirelessBluetoothBackendType.PLATFORM_SPP,
            ),
        )

    private fun launchRequest(): CarPlayLaunchRequest =
        CarPlayLaunchRequest(
            productIdentity =
                com.geekplay.configuration.ProductIdentity("Test Product", "test-product"),
            settings = CarPlaySettings(),
            capabilities = CarPlayPlatformCapabilities(
                apiLevel = 21,
                microphoneAvailable = false,
                advancedAudioChannelMappingSupported = false,
            ),
            display = CarPlayDisplayFacts(
                displaySize = DisplaySize(1_280, 720),
                maximumWidthPixels = 1_280,
                maximumHeightPixels = 720,
                safeArea = null,
                icon = AirPlayIcon(1, 1, byteArrayOf(1)),
            ),
        )

    private fun carLifeLaunchRequest(): CarLifeLaunchRequest =
        CarLifeLaunchRequest(
            connectionMethod = CarLifeConnectionMethods.WIFI_DIRECT,
            displaySize = DisplaySize(1_280, 720),
            microphoneEnabled = false,
            wirelessEndpointProvider = object :
                com.geekplay.protocol.carlife.CarLifeWirelessEndpointProvider {
                override fun awaitPhoneAddress(
                    onStatus: (CarLifeStatus) -> Unit,
                ): String = "192.168.49.2"

                override fun close() = Unit
            },
        )

    private class FakeSession(
        var closeResult: CarPlayCloseResult =
            CarPlayCloseResult(completed = true, exceededWarningTimeout = false),
    ) : CarPlaySession {
        override val connectionMethod = CarPlayConnectionMethods.WIRELESS
        override val displaySize = DisplaySize(1_280, 720)
        override var hasActiveAirPlayAttachment = false
        var startCalls = 0
        var attachCalls = 0
        var closeCalls = 0
        val reconcileRequests = mutableListOf<CarPlayLaunchRequest>()
        var startFailure: Throwable? = null
        var onStart: () -> Unit = {}
        var onClose: () -> Unit = {}
        val vehicleInputs = mutableListOf<VehicleInput>()
        lateinit var observer: CarPlaySessionObserver

        override fun start() {
            startCalls++
            onStart()
            startFailure?.let { throw it }
        }

        override fun attachPresentation(observer: CarPlaySessionObserver): CarPlayPresentation {
            attachCalls++
            this.observer = observer
            return FakePresentation()
        }

        override fun reconcile(request: CarPlayLaunchRequest) {
            reconcileRequests += request
        }
        override fun reconcileDisplay(display: com.geekplay.protocol.carplay.CarPlayDisplayFacts) = false

        override fun submit(input: VehicleInput): Boolean {
            vehicleInputs += input
            return true
        }

        override fun closeAndAwait(warningTimeoutMillis: Long): CarPlayCloseResult {
            closeCalls++
            onClose()
            return closeResult
        }
    }

    private class FakePresentation : CarPlayPresentation {
        override fun replaceSurface(surface: Surface?) = Unit
        override fun detachSurface(surface: Surface) = Unit
        override fun sendTouch(contacts: List<AirPlayContact>): Boolean = true
        override fun setNightMode(night: Boolean) = Unit
        override fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?) = Unit
        override fun close() = Unit
    }

    private class FakeCarLifeSession(
        var closeResult: CarLifeCloseResult =
            CarLifeCloseResult(completed = true, exceededWarningTimeout = false),
    ) : CarLifeSession {
        override val connectionMethod = CarLifeConnectionMethods.WIFI_DIRECT
        override val displaySize = DisplaySize(1_280, 720)
        var startCalls = 0
        var attachCalls = 0
        var closeCalls = 0
        val vehicleInputs = mutableListOf<VehicleInput>()
        lateinit var observer: CarLifeSessionObserver

        override fun start() {
            startCalls++
        }

        override fun updateAppearance(
            appearance: com.geekplay.configuration.HostAppearance,
        ) = Unit

        override fun attachPresentation(observer: CarLifeSessionObserver): CarLifePresentation {
            attachCalls++
            this.observer = observer
            return FakeCarLifePresentation()
        }

        override fun submit(input: VehicleInput): Boolean {
            vehicleInputs += input
            return true
        }

        override fun closeAndAwait(warningTimeoutMillis: Long): CarLifeCloseResult {
            closeCalls++
            return closeResult
        }
    }

    private class FakeCarLifePresentation : CarLifePresentation {
        override fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?) = Unit
        override fun replaceSurface(surface: Surface?) = Unit
        override fun detachSurface(surface: Surface) = Unit
        override fun sendTouch(
            action: Int,
            viewX: Float,
            viewY: Float,
            viewWidth: Int,
            viewHeight: Int,
        ): Boolean = true
        override fun close() = Unit
    }

    private class FakeRecoveryBackend(
        private val reject: Boolean = false,
        private val onRollback: () -> Unit = {},
        private val classifier: (ProjectionControllerFailure) -> ProjectionRecoveryEligibility =
            { failure ->
                when {
                    failure.runtimeBackendId != WirelessBluetoothBackendType.PLATFORM_SPP.runtimeId ->
                        ProjectionRecoveryEligibility.Ineligible(
                            ProjectionRecoveryIneligibility.BACKEND_UNSUPPORTED,
                            "backend unsupported",
                        )
                    failure.point ==
                        com.geekplay.projection
                            .ProjectionControllerFailurePoint.OTHER ->
                        ProjectionRecoveryEligibility.Ineligible(
                            ProjectionRecoveryIneligibility.FAILURE_POINT_NOT_RECOVERABLE,
                            "failure point unsupported",
                        )
                    else -> ProjectionRecoveryEligibility.Eligible
                }
            },
    ) : ProjectionRecoveryBackend {
        override val backendId = "test-backend"
        val calls = mutableListOf<String>()

        override fun classify(
            failure: ProjectionControllerFailure,
        ): ProjectionRecoveryEligibility =
            if (reject) {
                ProjectionRecoveryEligibility.Ineligible(
                    ProjectionRecoveryIneligibility.PLATFORM_UNSUPPORTED,
                    "unsupported",
                )
            } else {
                classifier(failure)
            }

        override fun preflight(
            caseId: ProjectionRecoveryCaseId,
            trigger: ProjectionRecoveryTrigger,
        ): ProjectionRecoveryPreflightResult {
            calls += "preflight"
            return if (reject) {
                ProjectionRecoveryPreflightResult.Rejected(
                    ProjectionRecoveryIneligibility.PLATFORM_UNSUPPORTED,
                    "unsupported",
                )
            } else {
                    ProjectionRecoveryPreflightResult.Ready(
                        plan(trigger.failure.connectionMethod),
                    )
            }
        }

        override fun startTemporaryTest(
            plan: ProjectionRecoveryPlan,
        ): ProjectionRecoveryActionResult {
            calls += "temporary-test"
            return ProjectionRecoveryActionResult.Succeeded
        }

        override fun requestHandoff(
            plan: ProjectionRecoveryPlan,
        ): ProjectionRecoveryActionResult {
            calls += "handoff"
            return ProjectionRecoveryActionResult.Succeeded
        }

        override fun install(
            plan: ProjectionRecoveryPlan,
        ): ProjectionRecoveryInstallResult {
            calls += "install"
            return ProjectionRecoveryInstallResult.Installed
        }

        override fun rollback(
            plan: ProjectionRecoveryPlan,
        ): ProjectionRecoveryActionResult {
            calls += "rollback"
            onRollback()
            return ProjectionRecoveryActionResult.Succeeded
        }

        override fun pendingResume(): ProjectionRecoveryPlan? = null

        override fun resume(
            plan: ProjectionRecoveryPlan,
        ): ProjectionRecoveryActionResult {
            calls += "resume"
            return ProjectionRecoveryActionResult.Succeeded
        }

        override fun release(
            plan: ProjectionRecoveryPlan,
            outcome: ProjectionRecoveryReleaseOutcome,
        ) {
            calls += "release-${outcome.name}"
        }

        private fun plan(
            method: ConnectionMethodKey = CarPlayConnectionMethods.WIRELESS,
        ): ProjectionRecoveryPlan =
            ProjectionRecoveryPlan(
                operationId = "test-operation",
                backendId = backendId,
                candidateSha256 = "a".repeat(64),
                target =
                    ProjectionRecoveryTarget(
                        stableId = "AA:BB:CC:DD:EE:01",
                        label = "Driver",
                    ),
                sourceMethod = method,
            )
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
}
