package com.shilapi.xcertplay.system

import com.shilapi.xcertplay.carlife.CarLifeFailure
import com.shilapi.xcertplay.carlife.CarLifeFailureKind
import com.shilapi.xcertplay.carlife.CarLifeStatus
import com.shilapi.xcertplay.orchestration.CarPlayStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class E01GocFirmwareManagerTest {
    @Test
    fun classifiesSystemFromItsVehicleBackupRelationship() {
        assertEquals(
            E01GocFirmwareKind.GEEKPLAY,
            E01GocFirmwareManager.classifySystemSha(
                systemSha256 = E01GocFirmwareManager.GEEKPLAY_SHA256.uppercase(),
                backupExists = false,
                backupSha256 = null,
            ),
        )
        assertEquals(
            E01GocFirmwareKind.ORIGINAL,
            E01GocFirmwareManager.classifySystemSha(
                systemSha256 = "a".repeat(64),
                backupExists = false,
                backupSha256 = null,
            ),
        )
        assertEquals(
            E01GocFirmwareKind.UNREADABLE,
            E01GocFirmwareManager.classifySystemSha(
                systemSha256 = null,
                backupExists = false,
                backupSha256 = null,
            ),
        )
        val backupSha = "b".repeat(64)
        assertEquals(
            E01GocFirmwareKind.ORIGINAL,
            E01GocFirmwareManager.classifySystemSha(
                systemSha256 = backupSha,
                backupExists = true,
                backupSha256 = backupSha,
            ),
        )
        assertEquals(
            E01GocFirmwareKind.ORIGINAL,
            E01GocFirmwareManager.classifySystemSha(
                systemSha256 = E01GocFirmwareManager.GEEKPLAY_SHA256,
                backupExists = true,
                backupSha256 = E01GocFirmwareManager.GEEKPLAY_SHA256,
            ),
        )
        assertEquals(
            E01GocFirmwareKind.REPLACED,
            E01GocFirmwareManager.classifySystemSha(
                systemSha256 = "c".repeat(64),
                backupExists = true,
                backupSha256 = backupSha,
            ),
        )
        assertEquals(
            E01GocFirmwareKind.UNKNOWN,
            E01GocFirmwareManager.classifySystemSha(
                systemSha256 = "c".repeat(64),
                backupExists = true,
                backupSha256 = null,
            ),
        )
    }

    @Test
    fun parsesMountOptionsWithoutTreatingRwAsReadOnly() {
        assertEquals(true, E01GocFirmwareManager.mountReadOnly("ro,seclabel,relatime"))
        assertEquals(false, E01GocFirmwareManager.mountReadOnly("rw,seclabel,relatime"))
        assertEquals(null, E01GocFirmwareManager.mountReadOnly("seclabel,relatime"))
    }

    @Test
    fun parsesValuesWithoutDroppingEqualsInTheValue() {
        val values = E01GocFirmwareManager.parseKeyValues(
            "mount_source=/dev/block/system\nid=uid=0(root) gid=0(root)\n",
        )
        assertEquals("/dev/block/system", values["mount_source"])
        assertEquals("uid=0(root) gid=0(root)", values["id"])
    }

    @Test
    fun commandFailurePreservesRawShellErrorWhenNoStructuredErrorExists() {
        assertEquals(
            "inspect-rc-127: /system/bin/sh: inspect-goc.sh: not found",
            E01GocFirmwareManager.operationFailureForTest(
                "/system/bin/sh: inspect-goc.sh: not found",
                "inspect-rc-127",
            ),
        )
        assertEquals(
            "candidate-hash-mismatch",
            E01GocFirmwareManager.operationFailureForTest(
                "stage=validating\nerror=candidate-hash-mismatch\n",
                "root-command-rc-1",
            ),
        )
        assertEquals(
            "inspect-rc-127",
            E01GocFirmwareManager.operationFailureForTest("", "inspect-rc-127"),
        )
    }

    @Test
    fun foregroundRootCommandsCaptureStandardErrorBeforeTheResultMarker() {
        assertEquals(
            "{ /system/bin/id; } 2>&1; rc=\$?; echo __GEEKPLAY_ROOT_RC:\$rc",
            E01RootBridge.wrap("/system/bin/id"),
        )
    }

    @Test
    fun firmwareScriptUsesOriginDeviceAndAlwaysDefinesReadOnlyCleanup() {
        val script = E01GocFirmwareManager.firmwareScriptForTest()
        assertTrue(script.contains("done < /proc/mounts"))
        assertTrue(script.contains("mount -o remount,rw \"\$ORIGIN\" /system"))
        assertTrue(script.contains("mount -o remount,ro \"\$ORIGIN\" /system"))
        assertTrue(script.contains("system-mount-entry-not-unique"))
        assertTrue(script.contains("trap cleanup 0 1 2 15"))
        assertTrue(script.contains("> \"\$STATE.new\""))
        assertTrue(script.contains("mv -f \"\$STATE.new\" \"\$STATE\""))
        assertTrue(script.contains("cp -p \"\$TARGET\" \"\$BACKUP.new\""))
        assertTrue(script.contains("mv \"\$BACKUP.new\" \"\$BACKUP\""))
        assertTrue(script.contains("EXPECTED=\"\$BACKUP_SHA\""))
        assertTrue(script.contains("cp -p \"\$TARGET\" \"\$ROLLBACK.new\""))
        assertTrue(script.contains("[ \"\$CURRENT_SHA\" = \"\$EXPECTED_CURRENT_SHA\" ]"))
        assertTrue(script.contains("if [ \"\$STARTED\" -eq 1 ]; then"))
        assertTrue(script.contains("/system/bin/stop gocsdk >/dev/null 2>&1 && wait_stopped"))
        assertTrue(script.contains("rm -f \"\$TARGET.new\" \"\$TARGET.recover\" \"\$BACKUP.new\""))
        listOf(
            "write_state validating current-system",
            "write_state preparing-rollback current-system",
            "write_state remounting-rw system",
            "write_state backing-up original-system",
            "write_state stopping-service gocsdk",
            "write_state copying-target \"\$ACTION\"",
            "write_state verifying-target staging",
            "write_state remounting-ro system",
            "write_state starting-service gocsdk",
            "write_state verifying-service gocsdk",
            "write_state rolling-back \"\$ERROR\"",
            "write_state completed installed",
            "write_state completed restored",
            "write_state failed \"\$ERROR\"",
        ).forEach { stateWrite ->
            assertTrue("Missing firmware progress: $stateWrite", script.contains(stateWrite))
        }
        assertFalse(script.contains("install-source-not-known-original"))
        assertFalse(script.contains("ORIGINAL_SHA"))
        assertFalse(script.contains("gocsdk-original"))
        assertFalse(script.contains("mount -o remount,rw /system"))
    }

    @Test
    fun installedListenerTimeoutKeepsCandidateAndRebootsInsteadOfRollingBack() {
        val script = E01GocFirmwareManager.firmwareScriptForTest()
        val rebootBlock = script.substring(
            script.indexOf("reboot_after_listener_timeout()"),
            script.indexOf("install_file()"),
        )

        assertTrue(script.contains("while [ \"\$attempt\" -lt 20 ]; do"))
        assertTrue(script.contains("wait_spp_listener || reboot_after_listener_timeout"))
        assertFalse(script.contains("fail installed-spp-listener-missing"))
        assertTrue(rebootBlock.contains("write_state completed installed-rebooting"))
        assertTrue(rebootBlock.contains("REPLACED=0"))
        assertTrue(rebootBlock.contains("ROLLBACK_SOURCE="))
        assertTrue(rebootBlock.contains("sync"))
        assertTrue(rebootBlock.contains("trap - 0 1 2 15"))
        assertTrue(rebootBlock.contains("/system/bin/reboot"))
        assertTrue(rebootBlock.contains("/system/bin/setprop sys.powerctl reboot"))
        assertTrue(
            rebootBlock.contains(
                "write_state failed installed-spp-listener-timeout-reboot-failed",
            ),
        )
    }

    @Test
    fun expectedInstallRebootSurvivesTheRootBridgeDisconnect() {
        val progress = E01GocFirmwareManager.firmwareProgressForTest(
            """
            action=install
            stage=completed
            last_stage=completed
            detail=installed-rebooting
            """.trimIndent(),
        )

        assertTrue(
            E01GocFirmwareManager.isExpectedInstallReboot(
                E01GocFirmwareAction.INSTALL,
                progress,
            ),
        )
        assertFalse(
            E01GocFirmwareManager.isExpectedInstallReboot(
                E01GocFirmwareAction.RESTORE,
                progress,
            ),
        )
    }

    @Test
    fun parsesFirmwareProgressAndPreservesTheFailedStep() {
        val progress = E01GocFirmwareManager.firmwareProgressForTest(
            """
            action=install
            stage=failed
            last_stage=verifying-target
            detail=target-final-hash-mismatch
            """.trimIndent(),
        )

        assertEquals(E01GocFirmwareAction.INSTALL, progress.action)
        assertEquals(E01GocFirmwareStage.FAILED, progress.stage)
        assertEquals(E01GocFirmwareStage.VERIFYING_TARGET, progress.lastActiveStage)
        assertEquals("target-final-hash-mismatch", progress.detail)
        assertFalse(progress.inProgress)
    }

    @Test
    fun temporaryScriptNeverRemountsOrWritesTheSystemFile() {
        val script = E01GocFirmwareManager.temporaryScriptForTest()
        assertTrue(script.contains("stop gocsdk"))
        assertTrue(script.contains("start gocsdk"))
        assertTrue(script.contains("trap finish 0 1 2 15"))
        assertTrue(script.contains("HANDOFF_FILE=\"\$BASE/temporary-handoff\""))
        assertTrue(script.contains("INSTALL_CLAIM=\"\$BASE/temporary-install-claim\""))
        assertTrue(script.contains("write_state handoff-ready awaiting-install-claim"))
        assertTrue(script.contains("write_state handed-off candidate-stopped"))
        assertTrue(script.contains("if [ \"\$HANDOFF\" -eq 1 ]; then"))
        assertTrue(script.contains("/system/bin/id 2>/dev/null"))
        assertTrue(script.contains("write_state failed root-required"))
        assertTrue(
            script.indexOf("write_state failed root-required") <
                script.indexOf("trap finish 0 1 2 15"),
        )
        assertTrue(
            script.indexOf("trap finish 0 1 2 15") <
                script.indexOf("write_state starting verifying-candidate"),
        )
        assertTrue(script.contains("CANDIDATE=\"\$BASE/gocsdk-spp-unified-v3\""))
        assertFalse(script.contains("remount"))
        assertFalse(script.contains("cp \"\$CANDIDATE\" \"\$SYSTEM_GOC\""))
        assertFalse(script.contains("mv "))
    }

    @Test
    fun handoffInstallerClaimsOnlyAfterRollbackProtectionIsActive() {
        val script = E01GocFirmwareManager.firmwareScriptForTest()

        assertTrue(script.contains("MODE=\${3:-standard}"))
        assertTrue(script.contains("trap cleanup 0 1 2 15"))
        assertTrue(script.contains("if [ \"\$MODE\" = \"handoff\" ]; then"))
        assertTrue(script.contains("STOPPED=1\n  echo install > \"\$INSTALL_CLAIM\""))
        assertTrue(script.contains("wait_candidate_stopped || fail handoff-candidate-still-running"))
        assertTrue(
            script.indexOf("trap cleanup 0 1 2 15") <
                script.indexOf("echo install > \"\$INSTALL_CLAIM\""),
        )
        assertTrue(
            script.indexOf("STOPPED=1\n  echo install > \"\$INSTALL_CLAIM\"") <
                script.indexOf("install_file \"\$SOURCE\" \"\$EXPECTED\""),
        )
        assertTrue(script.contains("if [ \"\$STOPPED\" -eq 1 ]; then"))
        assertTrue(script.contains("/system/bin/start gocsdk >/dev/null 2>&1"))
    }

    @Test
    fun generatedScriptsAndBackgroundWrapperHaveValidShellSyntax() {
        val scripts = listOf(
            E01GocFirmwareManager.inspectScriptForTest(),
            E01GocFirmwareManager.temporaryScriptForTest(),
            E01GocFirmwareManager.firmwareScriptForTest(),
            E01RootBridge.wrap(
                "/system/bin/sh /data/data/com.shihab.geekplay/no_backup/e01-goc/test.sh " +
                    "123 </dev/null >/dev/null 2>&1 &",
            ),
        )
        scripts.forEach { script ->
            val process = ProcessBuilder("/bin/sh", "-n").start()
            process.outputStream.bufferedWriter().use { it.write(script) }
            val error = process.errorStream.bufferedReader().use { it.readText() }
            assertEquals(error, 0, process.waitFor())
        }
    }

    @Test
    fun generatedGocScriptsDoNotRequirePrintf() {
        val scripts = listOf(
            E01GocFirmwareManager.inspectScriptForTest(),
            E01GocFirmwareManager.temporaryScriptForTest(),
            E01GocFirmwareManager.firmwareScriptForTest(),
        )
        val forbiddenCommands = listOf(
            "printf",
            "cat",
            "sed",
            "awk",
            "touch",
            "head",
            "tail",
            "cut",
            "tr",
            "xargs",
        )
        scripts.forEach { script ->
            forbiddenCommands.forEach { command ->
                assertFalse(
                    "Generated script must not use $command",
                    Regex("""(^|[\s;|&])${Regex.escape(command)}([\s;|&]|$)""")
                        .containsMatchIn(script),
                )
            }
            Regex("""/system/bin/[A-Za-z0-9_.-]+""")
                .findAll(script)
                .map { it.value }
                .toSet()
                .forEach { command ->
                    assertTrue(
                        "Unexpected absolute system command: $command",
                        command in setOf(
                            "/system/bin/sh",
                            "/system/bin/id",
                            "/system/bin/getprop",
                            "/system/bin/start",
                            "/system/bin/stop",
                            "/system/bin/reboot",
                            "/system/bin/setprop",
                            "/system/bin/gocsdk",
                            "/system/bin/gocsdk.original",
                        ),
                    )
                }
        }
    }

    @Test
    fun operationGatesRequireTestBeforeInstallAndBackupBeforeRestore() {
        val original = snapshot(
            systemKind = E01GocFirmwareKind.ORIGINAL,
            backupKind = E01GocFirmwareKind.UNREADABLE,
            testPassed = false,
        )
        assertTrue(original.canStartTemporaryTest)
        assertFalse(original.canInstall)
        assertFalse(original.canRestore)
        assertTrue(original.copy(testPassed = true).canInstall)

        val upgraded = snapshot(
            systemKind = E01GocFirmwareKind.REPLACED,
            backupKind = E01GocFirmwareKind.ORIGINAL,
            testPassed = true,
        )
        assertTrue(upgraded.canInstall)
        assertTrue(upgraded.canRestore)

        val installed = snapshot(
            systemKind = E01GocFirmwareKind.GEEKPLAY,
            backupKind = E01GocFirmwareKind.ORIGINAL,
            testPassed = true,
        )
        assertFalse(installed.canInstall)
        assertTrue(installed.canRestore)
        assertFalse(
            installed.copy(
                backupExists = false,
                backupSha256 = null,
                backupKind = E01GocFirmwareKind.UNREADABLE,
            ).canRestore,
        )
        assertTrue(installed.copy(payloadReady = false).canRestore)
    }

    @Test
    fun identifiesOnlyRuntimeSppUuidFailuresAndMapsTestStages() {
        val sppFailure = CarPlayStatus.Failed("wireless spp-connect: socket unavailable")
        assertTrue(E01GocFirmwareManager.isSppUuidFailure(sppFailure.message))
        assertFalse(
            E01GocFirmwareManager.isSppUuidFailure(
                "wireless hotspot-start: access point unavailable",
            ),
        )
        assertEquals(
            E01GocTestStage.SPP_CONNECTING,
            E01GocFirmwareManager.testStageForStatus(CarPlayStatus.WaitingForWirelessSpp),
        )
        assertEquals(
            E01GocTestStage.SPP_CONNECTED,
            E01GocFirmwareManager.testStageForStatus(CarPlayStatus.AttachingNetwork),
        )
        assertEquals(
            E01GocTestStage.FAILED,
            E01GocFirmwareManager.testStageForStatus(sppFailure),
        )
        assertEquals(
            E01GocTestStage.SPP_CONNECTING,
            E01GocFirmwareManager.testStageForCarLifeStatus(
                CarLifeStatus.WaitingForWirelessSpp,
            ),
        )
        assertEquals(
            E01GocTestStage.SPP_CONNECTED,
            E01GocFirmwareManager.testStageForCarLifeStatus(CarLifeStatus.SppConnected),
        )
        assertEquals(
            E01GocTestStage.FAILED,
            E01GocFirmwareManager.testStageForCarLifeStatus(
                CarLifeStatus.Failed(
                    CarLifeFailure(CarLifeFailureKind.GOC_SPP_UNAVAILABLE, "SPP unavailable"),
                ),
            ),
        )
    }

    @Test
    fun temporaryTestPassRequiresSppEvidenceAndAnUnchangedSystemFile() {
        val systemSha = "d".repeat(64)
        val passed = E01GocFirmwareManager.isTemporaryTestPassed(
            currentSystemSha = systemSha,
            temporaryState = E01GocTemporaryState.RESTORED,
            testedCandidateSha = E01GocFirmwareManager.GEEKPLAY_SHA256,
            testedSystemSha = systemSha,
            pendingSystemSha = null,
        )

        assertTrue(passed)
        assertTrue(
            E01GocFirmwareManager.isTemporaryTestPassed(
                currentSystemSha = systemSha,
                temporaryState = E01GocTemporaryState.READY,
                testedCandidateSha = E01GocFirmwareManager.GEEKPLAY_SHA256,
                testedSystemSha = systemSha,
                pendingSystemSha = null,
            ),
        )
        assertFalse(
            E01GocFirmwareManager.isTemporaryTestPassed(
                currentSystemSha = systemSha,
                temporaryState = E01GocTemporaryState.RESTORED,
                testedCandidateSha = E01GocFirmwareManager.GEEKPLAY_SHA256,
                testedSystemSha = systemSha,
                pendingSystemSha = systemSha,
            ),
        )
    }

    private fun snapshot(
        systemKind: E01GocFirmwareKind,
        backupKind: E01GocFirmwareKind,
        testPassed: Boolean,
    ) = E01GocFirmwareSnapshot(
        rootAvailable = true,
        systemMountSource = "/dev/block/system",
        systemMountReadOnly = true,
        serviceState = "running",
        systemSha256 = when (systemKind) {
            E01GocFirmwareKind.ORIGINAL -> "d".repeat(64)
            E01GocFirmwareKind.GEEKPLAY -> E01GocFirmwareManager.GEEKPLAY_SHA256
            E01GocFirmwareKind.REPLACED -> "b".repeat(64)
            E01GocFirmwareKind.UNKNOWN -> "a".repeat(64)
            E01GocFirmwareKind.UNREADABLE -> null
        },
        systemKind = systemKind,
        backupExists = backupKind != E01GocFirmwareKind.UNREADABLE,
        backupSha256 = when (backupKind) {
            E01GocFirmwareKind.ORIGINAL -> "d".repeat(64)
            E01GocFirmwareKind.GEEKPLAY -> E01GocFirmwareManager.GEEKPLAY_SHA256
            E01GocFirmwareKind.REPLACED -> "b".repeat(64)
            E01GocFirmwareKind.UNKNOWN -> "a".repeat(64)
            E01GocFirmwareKind.UNREADABLE -> null
        },
        backupKind = backupKind,
        payloadReady = true,
        temporaryState = E01GocTemporaryState.IDLE,
        temporaryDetail = null,
        testStage = E01GocTestStage.NOT_STARTED,
        testDetail = null,
        testFailure = null,
        testPassed = testPassed,
    )
}
