package com.geekplay.platform.gkui

import com.geekplay.maintenance.ProjectionControllerRepairStage
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class E01FirmwareRepairStageTest {
    private lateinit var stateFile: File

    @Before
    fun setUp() {
        stateFile = File.createTempFile("firmware-state", ".txt")
    }

    @After
    fun tearDown() {
        stateFile.delete()
    }

    @Test
    fun everyScriptStepMapsToTheNeutralLadderMilestone() {
        val expected = mapOf(
            "validating" to ProjectionControllerRepairStage.VERIFYING,
            "preparing-rollback" to ProjectionControllerRepairStage.VERIFYING,
            "remounting-rw" to ProjectionControllerRepairStage.VERIFYING,
            "backing-up" to ProjectionControllerRepairStage.BACKING_UP,
            "stopping-service" to ProjectionControllerRepairStage.STOPPING_SERVICE,
            "remounting-ro" to ProjectionControllerRepairStage.STOPPING_SERVICE,
            "copying-target" to ProjectionControllerRepairStage.WRITING_FIRMWARE,
            "verifying-target" to ProjectionControllerRepairStage.VERIFYING_FIRMWARE,
            "starting-service" to ProjectionControllerRepairStage.STARTING_SERVICE,
            "verifying-service" to ProjectionControllerRepairStage.STARTING_SERVICE,
            "completed" to ProjectionControllerRepairStage.COMPLETED,
        )
        for ((wire, stage) in expected) {
            stateFile.writeText("action=install\nstage=$wire\nlast_stage=$wire\ndetail=x\n")
            assertEquals(wire, stage, e01FirmwareRepairStage(stateFile))
        }
    }

    @Test
    fun aFailedStepKeepsTheLastCompletedMilestone() {
        stateFile.writeText("action=install\nstage=failed\nlast_stage=verifying-target\ndetail=boom\n")

        assertEquals(
            ProjectionControllerRepairStage.VERIFYING_FIRMWARE,
            e01FirmwareRepairStage(stateFile),
        )
    }

    @Test
    fun unknownOrMissingStateReportsNoMilestone() {
        stateFile.writeText("action=install\nstage=failed\nlast_stage=failed\ndetail=boom\n")
        assertNull(e01FirmwareRepairStage(stateFile))
        assertNull(e01FirmwareRepairStage(File(stateFile.parentFile, "missing")))
    }
}
