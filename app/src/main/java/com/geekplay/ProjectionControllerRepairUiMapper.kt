package com.geekplay

import android.content.Context
import com.geekplay.maintenance.ProjectionControllerRepairStage
import com.geekplay.ui.host.HostRepairProgressUiState
import com.geekplay.ui.host.HostRepairStageState

internal object ProjectionControllerRepairUiMapper {
    fun progress(
        context: Context,
        stage: ProjectionControllerRepairStage,
        failed: Boolean,
    ): HostRepairProgressUiState =
        HostRepairProgressUiState(
            stageCode = stage.wireCode(),
            stageLabel = context.getString(stage.labelResource()),
            stepIndex = stage.ladderIndex(),
            state = if (failed) HostRepairStageState.FAILED else HostRepairStageState.RUNNING,
        )

    private fun ProjectionControllerRepairStage.wireCode(): String =
        when (this) {
            ProjectionControllerRepairStage.PREPARING -> "preparing"
            ProjectionControllerRepairStage.WAITING_FOR_PHONE -> "waiting-phone"
            ProjectionControllerRepairStage.VERIFYING -> "validating"
            ProjectionControllerRepairStage.BACKING_UP -> "backing-up"
            ProjectionControllerRepairStage.STOPPING_SERVICE -> "stopping-service"
            ProjectionControllerRepairStage.WRITING_FIRMWARE -> "copying-target"
            ProjectionControllerRepairStage.VERIFYING_FIRMWARE -> "verifying-target"
            ProjectionControllerRepairStage.STARTING_SERVICE -> "starting-service"
            ProjectionControllerRepairStage.COMPLETED -> "completed"
        }

    private fun ProjectionControllerRepairStage.ladderIndex(): Int =
        when (this) {
            ProjectionControllerRepairStage.PREPARING -> -1
            ProjectionControllerRepairStage.WAITING_FOR_PHONE -> 0
            ProjectionControllerRepairStage.VERIFYING -> 0
            ProjectionControllerRepairStage.BACKING_UP -> 1
            ProjectionControllerRepairStage.STOPPING_SERVICE -> 2
            ProjectionControllerRepairStage.WRITING_FIRMWARE -> 3
            ProjectionControllerRepairStage.VERIFYING_FIRMWARE -> 4
            ProjectionControllerRepairStage.STARTING_SERVICE -> 5
            ProjectionControllerRepairStage.COMPLETED -> 6
        }

    private fun ProjectionControllerRepairStage.labelResource(): Int =
        when (this) {
            ProjectionControllerRepairStage.PREPARING -> R.string.carplay_repair_stage_preparing
            ProjectionControllerRepairStage.WAITING_FOR_PHONE -> R.string.carplay_repair_stage_waiting_phone
            ProjectionControllerRepairStage.VERIFYING -> R.string.carplay_repair_stage_verifying
            ProjectionControllerRepairStage.BACKING_UP -> R.string.carplay_repair_stage_backing_up
            ProjectionControllerRepairStage.STOPPING_SERVICE -> R.string.carplay_repair_stage_stopping_service
            ProjectionControllerRepairStage.WRITING_FIRMWARE -> R.string.carplay_repair_stage_writing_firmware
            ProjectionControllerRepairStage.VERIFYING_FIRMWARE -> R.string.carplay_repair_stage_verifying_firmware
            ProjectionControllerRepairStage.STARTING_SERVICE -> R.string.carplay_repair_stage_starting_service
            ProjectionControllerRepairStage.COMPLETED -> R.string.carplay_repair_stage_completed
        }
}
