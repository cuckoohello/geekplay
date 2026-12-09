package com.geekplay

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the single controller-maintenance flow.
 *
 * The project previously shipped two repair stacks: a protocol-driven recovery state machine with
 * its own UI and the controller-maintenance backend. Keeping both made the home screen and the
 * settings screen disagree about which stack owned a repair. These assertions fail if the removed
 * stack, its persisted resume state or a second repair entry point comes back.
 */
class ControllerMaintenanceFlowGuardTest {
    @Test
    fun removedRecoveryStackDoesNotReturn() {
        listOf(
            "app/src/main/java/com/geekplay/ProjectionRecoveryConfirmationController.kt",
            "app/src/main/java/com/geekplay/ProjectionRecoveryPresenter.kt",
            "app/src/main/java/com/geekplay/ProjectionRecoveryUiController.kt",
            "projection-maintenance/src/main/java/com/geekplay/maintenance/ProjectionRecoveryMachine.kt",
            "projection-recovery/src/main/java/com/geekplay/recovery/ProjectionRecoveryMachine.kt",
            "app/src/test/java/com/geekplay/ProjectionRecoveryPresenterTest.kt",
            "app/src/test/java/com/geekplay/ProjectionRecoveryUiControllerTest.kt",
            "projection-maintenance/src/test/java/com/geekplay/maintenance/ProjectionRecoveryMachineTest.kt",
            "projection-recovery/src/test/java/com/geekplay/recovery/ProjectionRecoveryMachineTest.kt",
        ).forEach { removed ->
            assertFalse(
                "removed recovery flow file returned: $removed",
                projectPath(removed).exists(),
            )
        }

        val sources = productionSources()
        listOf(
            "ProjectionRecoveryMachine",
            "ProjectionRecoveryPresenter",
            "ProjectionRecoveryUiController",
            "ProjectionRecoveryConfirmationController",
            "RECOVERY_HANDOFF",
            "RECONNECT_PENDING",
            "reconnectPending",
            "reconnect_pending",
            "pendingResume",
            "resumeToken",
        ).forEach { symbol ->
            val hits = sources
                .filter { symbol in it.readText() }
                .map { it.relativeTo(projectRoot()).path }
            assertTrue("legacy recovery symbol $symbol returned in $hits", hits.isEmpty())
        }

        val phase = projectFile(
            "projection-application/src/main/java/com/geekplay/application/ProjectionApplication.kt",
        ).readText()
        assertFalse("ProjectionPhase.RECOVERING returned", "RECOVERING" in phase)
    }

    @Test
    fun homeAndSettingsSubmitTheSameMaintenanceCoordinator() {
        val carPlay = projectFile(
            "app/src/main/java/com/geekplay/CarPlayProtocolCoordinator.kt",
        ).readText()
        val carLife = projectFile(
            "app/src/main/java/com/geekplay/CarLifeProtocolCoordinator.kt",
        ).readText()
        val settings = projectFile(
            "app/src/main/java/com/geekplay/HostSettingsSupportController.kt",
        ).readText()
        val settingsPages = projectFile(
            "ui-host/src/main/java/com/geekplay/ui/host/HostSettingsPages.kt",
        ).readText()
        val repairController = projectFile(
            "app/src/main/java/com/geekplay/ProtocolControllerRepairController.kt",
        ).readText()

        listOf(carPlay, carLife).forEachIndexed { index, source ->
            val protocol = if (index == 0) "CarPlay" else "CarLife"
            assertTrue(
                "$protocol repair must use the shared repair controller",
                "ProtocolControllerRepairController(" in source,
            )
            assertTrue(
                "$protocol repair must submit through the maintenance coordinator",
                "repairController.requestRepair(" in source,
            )
            assertTrue(
                "$protocol repair must render the shared ladder",
                "repairController.progress()" in source,
            )
        }
        assertTrue(
            "the shared repair controller must submit the maintenance command",
            "maintenance.repair(" in repairController,
        )
        assertTrue(
            "CarLife must handle the shared repair command",
            "is HostConnectionCommand.RepairProjectionController ->" in carLife &&
                "repairProjectionController(command.methodKey)" in carLife,
        )
        assertTrue(
            "settings repair must use direct replacement without a phone",
            "maintenance.replaceDirectlyIfAllowed(" in settings,
        )
        assertTrue(
            "settings must not use the phone-validated repair path",
            "maintenance.repairIfAllowed(" !in settings,
        )
        assertTrue(
            "the phone-validated repair guard must not survive as dead API",
            "fun repairIfAllowed(" !in repairController,
        )
        assertTrue(
            "settings restore must submit through the same coordinator",
            "maintenance.restoreOriginalIfAllowed(" in settings,
        )
        assertTrue(
            "settings maintenance UI must not render the home repair ladder",
            "hostRepairStages(" !in settingsPages,
        )
        assertTrue(
            "settings maintenance must submit the shared repair command",
            "HostMaintenanceCommand.RepairProjectionController" in settingsPages,
        )
        assertTrue(
            "settings maintenance must not render the home repair progress block",
            "HostSettingsDynamicView.PROJECTION_CONTROLLER_REPAIR" !in settingsPages,
        )
    }

    private fun productionSources(): List<File> =
        listOf(
            "app/src/main/java",
            "ui-host/src/main/java",
            "ui-geekplay/src/main/java",
            "projection-maintenance/src/main/java",
            "projection-application/src/main/java",
            "protocol-carplay/src/main/java",
            "protocol-carlife/src/main/java",
            "platform-gkui/src/main/java",
        ).flatMap { relative ->
            projectRoot().resolve(relative).walkTopDown()
                .filter(File::isFile)
                .filter { it.extension == "kt" }
                .toList()
        }

    private fun projectFile(relativePath: String): File =
        projectPath(relativePath).also {
            check(it.isFile) { "Missing project file: $it" }
        }

    private fun projectPath(relativePath: String): File =
        projectRoot().resolve(relativePath)

    private fun projectRoot(): File {
        val workingDirectory = requireNotNull(System.getProperty("user.dir"))
        return generateSequence(File(workingDirectory).absoluteFile) {
            it.parentFile
        }.firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("Could not locate repository root")
    }
}
