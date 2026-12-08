package com.geekplay.ui.host

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HostRepairStagesTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun theActiveMilestoneSplitsDoneFromPending() {
        val stages = hostRepairStages(context, repair(stepIndex = 2))

        assertEquals(6, stages.size)
        assertEquals(
            listOf(
                HostConnectionStage.State.DONE,
                HostConnectionStage.State.DONE,
                HostConnectionStage.State.ACTIVE,
                HostConnectionStage.State.PENDING,
                HostConnectionStage.State.PENDING,
                HostConnectionStage.State.PENDING,
            ),
            stages.map(HostConnectionStage::state),
        )
    }

    @Test
    fun aFailedMilestoneIsMarkedInsteadOfActive() {
        val stages = hostRepairStages(
            context,
            repair(stepIndex = 4, state = HostRepairStageState.FAILED),
        )

        assertEquals(
            listOf(
                HostConnectionStage.State.DONE,
                HostConnectionStage.State.DONE,
                HostConnectionStage.State.DONE,
                HostConnectionStage.State.DONE,
                HostConnectionStage.State.FAILED,
                HostConnectionStage.State.PENDING,
            ),
            stages.map(HostConnectionStage::state),
        )
    }

    @Test
    fun beforeTheFirstMilestoneEveryStepIsPending() {
        val stages = hostRepairStages(context, repair(stepIndex = -1))

        assertEquals(
            List(6) { HostConnectionStage.State.PENDING },
            stages.map(HostConnectionStage::state),
        )
    }

    private fun repair(
        stepIndex: Int,
        state: HostRepairStageState = HostRepairStageState.RUNNING,
    ) = HostRepairProgressUiState(
        stageCode = "stopping-service",
        stageLabel = "停止蓝牙服务",
        stepIndex = stepIndex,
        state = state,
    )
}
