package com.geekplay

import android.app.Activity
import com.geekplay.application.ProjectionApplication
import com.geekplay.application.ProjectionPhase
import com.geekplay.projection.ProjectionControllerFailure
import com.geekplay.projection.ProjectionControllerFailurePoint
import com.geekplay.projection.ProjectionRuntimeBackendId
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.runtime.ProjectionRuntimeCatalog
import com.geekplay.projection.runtime.ProjectionRuntimeKey
import com.geekplay.projection.runtime.ProjectionSession
import com.geekplay.projection.runtime.ProjectionSessionCloseResult
import com.geekplay.projection.runtime.ProjectionSessionIdentity
import com.geekplay.projection.runtime.ProjectionSessionLifecycleObserver
import com.geekplay.projection.runtime.ProjectionStartRequest
import com.geekplay.projection.runtime.StartProjectionResult
import com.geekplay.projection.runtime.TypedProjectionRuntimeRegistration
import com.geekplay.recovery.ProjectionRecoveryActionResult
import com.geekplay.recovery.ProjectionRecoveryBackend
import com.geekplay.recovery.ProjectionRecoveryCaseId
import com.geekplay.recovery.ProjectionRecoveryEligibility
import com.geekplay.recovery.ProjectionRecoveryInstallResult
import com.geekplay.recovery.ProjectionRecoveryPlan
import com.geekplay.recovery.ProjectionRecoveryPreflightResult
import com.geekplay.recovery.ProjectionRecoveryReleaseOutcome
import com.geekplay.recovery.ProjectionRecoveryState
import com.geekplay.recovery.ProjectionRecoveryTrigger
import com.geekplay.vehicle.input.VehicleInputSink
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ProjectionRecoveryUiControllerTest {
    @Test
    fun matchingRecoveryOwnsObservationConfirmationAndReconnectDispatch() {
        val fixture = RecoveryFixture()
        val stages = mutableListOf<Pair<String, Boolean>>()
        val reconnects = mutableListOf<ProjectionRecoveryState.Reconnect?>()
        val controller = fixture.controller(
            protocolId = fixture.protocolId,
            onStage = { message, attention -> stages += message to attention },
            onReconnect = { reconnects += it },
        )
        controller.start()
        controller.start()

        fixture.failSession()
        val awaiting =
            fixture.application.recoveryState as ProjectionRecoveryState.AwaitConfirmation
        fixture.application.confirmRecovery(awaiting.caseId, warningTimeoutMillis = 4_000)

        assertEquals(
            listOf(
                fixture.activity.getString(R.string.projection_recovery_preparing) to false,
                fixture.activity.getString(R.string.carplay_recovery_stopping) to false,
                fixture.activity.getString(R.string.projection_recovery_testing) to false,
                fixture.activity.getString(R.string.projection_recovery_installing) to false,
                fixture.activity.getString(R.string.projection_recovery_installing) to false,
                fixture.activity.getString(R.string.carplay_recovery_reconnecting) to false,
            ),
            stages,
        )
        assertEquals(
            listOf(fixture.application.recoveryState as ProjectionRecoveryState.Reconnect),
            reconnects,
        )
        assertEquals(ProjectionPhase.RECOVERING, fixture.application.phase)

        controller.close()
    }

    @Test
    fun foreignProtocolRecoveryAndClosedObservationAreIgnored() {
        val fixture = RecoveryFixture()
        val foreignStages = mutableListOf<String>()
        val foreignController = fixture.controller(
            protocolId = ProtocolId("other"),
            onStage = { message, _ -> foreignStages += message },
            onReconnect = {},
        )
        val closedStages = mutableListOf<String>()
        val closedController = fixture.controller(
            protocolId = fixture.protocolId,
            onStage = { message, _ -> closedStages += message },
            onReconnect = {},
        )
        foreignController.start()
        closedController.start()
        closedController.close()

        fixture.failSession()
        val awaiting =
            fixture.application.recoveryState as ProjectionRecoveryState.AwaitConfirmation
        fixture.application.confirmRecovery(awaiting.caseId, warningTimeoutMillis = 4_000)

        assertTrue(foreignStages.isEmpty())
        assertTrue(closedStages.isEmpty())
        foreignController.close()
    }

    @Test
    fun recoveryFromAnotherMethodOfTheSameProtocolCanBeRejected() {
        val fixture = RecoveryFixture()
        val stages = mutableListOf<String>()
        val controller = ProjectionRecoveryUiController(
            context = fixture.activity,
            acceptsMethod = { method ->
                method == ConnectionMethodKey(
                    fixture.protocolId,
                    ConnectionMethodId("other"),
                )
            },
            application = fixture.application,
            warningTimeoutMillis = 4_000,
            confirmationTitleResource = R.string.carplay_recovery_confirm_title,
            confirmationMessageResource = R.string.carplay_recovery_confirm_message,
            confirmationActionResource = R.string.projection_recovery_confirm_action,
            confirmationCancelResource = R.string.settings_cancel,
            stoppingMessageResource = R.string.carplay_recovery_stopping,
            reconnectingMessageResource = R.string.carplay_recovery_reconnecting,
            postToUi = { action -> action() },
            canPresent = { true },
            onStage = { message, _ -> stages += message },
            onReconnect = {},
        )
        controller.start()

        fixture.failSession()

        assertTrue(stages.isEmpty())
        controller.close()
    }

    private class RecoveryFixture {
        val protocolId = ProtocolId("test")
        private val request = TestStartRequest(protocolId)
        private val session = TestProjectionSession(protocolId)
        private val runtimeKey = ProjectionRuntimeKey(
            protocolId = protocolId,
            requestClass = TestStartRequest::class.java,
            sessionClass = TestProjectionSession::class.java,
        )
        private val backend = SuccessfulRecoveryBackend()
        val application = ProjectionApplication(
            runtimeCatalog = ProjectionRuntimeCatalog(
                listOf(
                    TypedProjectionRuntimeRegistration(runtimeKey) { session },
                ),
            ),
            stopCompletionExecutor = Executor(Runnable::run),
            recoveryBackend = backend,
            recoveryExecutor = Executor(Runnable::run),
        )
        val activity: Activity =
            Robolectric.buildActivity(Activity::class.java).setup().get()

        init {
            assertTrue(application.start(request) is StartProjectionResult.Started)
        }

        fun controller(
            protocolId: ProtocolId,
            onStage: (String, Boolean) -> Unit,
            onReconnect: (ProjectionRecoveryState.Reconnect?) -> Unit,
        ) = ProjectionRecoveryUiController(
            context = activity,
            acceptsMethod = { method -> method.protocol == protocolId },
            application = application,
            warningTimeoutMillis = 4_000,
            confirmationTitleResource = R.string.carplay_recovery_confirm_title,
            confirmationMessageResource = R.string.carplay_recovery_confirm_message,
            confirmationActionResource = R.string.projection_recovery_confirm_action,
            confirmationCancelResource = R.string.settings_cancel,
            stoppingMessageResource = R.string.carplay_recovery_stopping,
            reconnectingMessageResource = R.string.carplay_recovery_reconnecting,
            postToUi = { action -> action() },
            canPresent = { true },
            onStage = onStage,
            onReconnect = onReconnect,
        )

        fun failSession() {
            session.observer.onControllerFailure(
                ProjectionControllerFailure(
                    connectionMethod = ConnectionMethodKey(
                    protocolId,
                    ConnectionMethodId("test"),
                ),
                    point = ProjectionControllerFailurePoint.TRANSPORT_CONNECT,
                    runtimeBackendId = ProjectionRuntimeBackendId("test-backend"),
                    code = "test-failure",
                ),
            )
        }
    }

    private data class TestStartRequest(
        private val requestedProtocol: ProtocolId,
    ) : ProjectionStartRequest {
        override val connectionMethod =
            ConnectionMethodKey(requestedProtocol, ConnectionMethodId("test"))
    }

    private class TestProjectionSession(
        protocolId: ProtocolId,
    ) : ProjectionSession {
        override val connectionMethod =
            ConnectionMethodKey(protocolId, ConnectionMethodId("test"))
        override val identity = ProjectionSessionIdentity()
        override val inputSink = VehicleInputSink { false }
        lateinit var observer: ProjectionSessionLifecycleObserver

        override fun start(observer: ProjectionSessionLifecycleObserver) {
            this.observer = observer
        }

        override fun closeAndAwait(
            warningTimeoutMillis: Long,
        ) = ProjectionSessionCloseResult(
            completed = true,
            exceededWarningTimeout = false,
        )
    }

    private class SuccessfulRecoveryBackend : ProjectionRecoveryBackend {
        override val backendId = "test-backend"

        override fun classify(
            failure: ProjectionControllerFailure,
        ): ProjectionRecoveryEligibility = ProjectionRecoveryEligibility.Eligible

        override fun preflight(
            caseId: ProjectionRecoveryCaseId,
            trigger: ProjectionRecoveryTrigger,
        ): ProjectionRecoveryPreflightResult =
            ProjectionRecoveryPreflightResult.Ready(
                ProjectionRecoveryPlan(
                    operationId = "operation-${caseId.value}",
                    backendId = backendId,
                    candidateSha256 = "a".repeat(64),
                    target = null,
                    sourceMethod = trigger.failure.connectionMethod,
                ),
            )

        override fun startTemporaryTest(
            plan: ProjectionRecoveryPlan,
        ): ProjectionRecoveryActionResult = ProjectionRecoveryActionResult.Succeeded

        override fun requestHandoff(
            plan: ProjectionRecoveryPlan,
        ): ProjectionRecoveryActionResult = ProjectionRecoveryActionResult.Succeeded

        override fun install(
            plan: ProjectionRecoveryPlan,
        ): ProjectionRecoveryInstallResult = ProjectionRecoveryInstallResult.Installed

        override fun rollback(
            plan: ProjectionRecoveryPlan,
        ): ProjectionRecoveryActionResult = ProjectionRecoveryActionResult.Succeeded

        override fun pendingResume(): ProjectionRecoveryPlan? = null

        override fun resume(
            plan: ProjectionRecoveryPlan,
        ): ProjectionRecoveryActionResult = ProjectionRecoveryActionResult.Succeeded

        override fun release(
            plan: ProjectionRecoveryPlan,
            outcome: ProjectionRecoveryReleaseOutcome,
        ) = Unit
    }
}
