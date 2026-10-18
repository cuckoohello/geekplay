package com.geekplay

import com.geekplay.projection.ProjectionControllerFailure
import com.geekplay.projection.ProjectionControllerFailurePoint
import com.geekplay.projection.ProjectionRuntimeBackendId
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.recovery.ProjectionRecoveryCaseId
import com.geekplay.recovery.ProjectionRecoveryFailure
import com.geekplay.recovery.ProjectionRecoveryFailureDisposition
import com.geekplay.recovery.ProjectionRecoveryPlan
import com.geekplay.recovery.ProjectionRecoveryState
import com.geekplay.recovery.ProjectionRecoveryTrigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ProjectionRecoveryPresenterTest {
    private val context = RuntimeEnvironment.getApplication().applicationContext
    private val presenter = ProjectionRecoveryPresenter(context) { role -> role.name }

    @Test
    fun productWideStagesMapToOneSharedPresentationVocabulary() {
        assertEquals(
            "PREPARING",
            (presenter.present(
                ProjectionRecoveryState.Preflight(caseId, trigger),
            ) as ProjectionRecoveryPresentation.Stage).message,
        )
        assertEquals(
            "STOPPING",
            (presenter.present(
                ProjectionRecoveryState.StoppingProjection(caseId, trigger, plan),
            ) as ProjectionRecoveryPresentation.Stage).message,
        )
        assertEquals(
            "INSTALLING",
            (presenter.present(
                ProjectionRecoveryState.Install(caseId, plan),
            ) as ProjectionRecoveryPresentation.Stage).message,
        )
    }

    @Test
    fun reconnectKeepsTypedStateOnlyWhenApplicationCanStartItNow() {
        val resume = presenter.present(ProjectionRecoveryState.Resume(caseId, plan))
            as ProjectionRecoveryPresentation.Reconnect
        val reconnectState = ProjectionRecoveryState.Reconnect(caseId, plan)
        val reconnect = presenter.present(reconnectState)
            as ProjectionRecoveryPresentation.Reconnect

        assertNull(resume.state)
        assertEquals(reconnectState, reconnect.state)
        assertEquals("RECONNECTING", reconnect.message)
    }

    @Test
    fun rollbackAndFailureKeepFailureDetailInActionableCopy() {
        val result = presenter.present(
            ProjectionRecoveryState.Failed(
                caseId = caseId,
                plan = plan,
                failedStage = com.geekplay.recovery.ProjectionRecoveryStage.INSTALL,
                failure = failure,
                manualRecoveryRequired = true,
            ),
        ) as ProjectionRecoveryPresentation.Failed

        assertTrue(result.message.contains("install failed"))
    }

    private val caseId = ProjectionRecoveryCaseId(1)
    private val trigger = ProjectionRecoveryTrigger(
        ProjectionControllerFailure(
            connectionMethod = ConnectionMethodKey(
                ProtocolId("test"),
                ConnectionMethodId("test"),
            ),
            point = ProjectionControllerFailurePoint.TRANSPORT_CONNECT,
            runtimeBackendId = ProjectionRuntimeBackendId("test-backend"),
            code = "test-code",
        ),
    )
    private val plan = ProjectionRecoveryPlan(
        operationId = "operation",
        backendId = "backend",
        candidateSha256 = "a".repeat(64),
        target = null,
        sourceMethod = ConnectionMethodKey(
            ProtocolId("test"),
            ConnectionMethodId("test"),
        ),
    )
    private val failure = ProjectionRecoveryFailure(
        code = "failed",
        detail = "install failed",
        disposition = ProjectionRecoveryFailureDisposition.MANUAL_RECOVERY_REQUIRED,
    )
}
