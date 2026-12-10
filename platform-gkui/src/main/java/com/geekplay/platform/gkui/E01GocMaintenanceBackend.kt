package com.geekplay.platform.gkui

import android.content.Context
import android.os.Process
import com.geekplay.network.WirelessBluetoothDevice
import com.geekplay.network.normalizeWirelessBluetoothAddress
import com.geekplay.maintenance.ProjectionControllerOperationActionResult
import com.geekplay.maintenance.ProjectionControllerChannelId
import com.geekplay.maintenance.ProjectionControllerChannels
import com.geekplay.maintenance.ProjectionControllerFirmwareKind
import com.geekplay.maintenance.ProjectionControllerInspectionResult
import com.geekplay.maintenance.ProjectionControllerMaintenanceBackend
import com.geekplay.maintenance.ProjectionControllerMaintenanceFailure
import com.geekplay.maintenance.ProjectionControllerMaintenanceSnapshot
import com.geekplay.maintenance.ProjectionControllerRepairResult
import com.geekplay.maintenance.ProjectionControllerRepairStage
import com.geekplay.maintenance.ProjectionControllerRestoreResult
import com.geekplay.maintenance.ProjectionControllerServiceState
import com.geekplay.maintenance.ProjectionControllerOperationFailure
import com.geekplay.maintenance.ProjectionControllerOperationFailureDisposition
import com.geekplay.maintenance.ProjectionControllerOperationInstallResult
import com.geekplay.maintenance.ProjectionControllerOperationPlan
import com.geekplay.maintenance.ProjectionControllerProtocolSupport
import com.geekplay.maintenance.ProjectionControllerProtocolSupportCatalog
import com.geekplay.maintenance.ProjectionControllerOperationTarget
import com.geekplay.maintenance.ProjectionControllerValidationFailure
import com.geekplay.projection.ProtocolId
import com.geekplay.transport.BlockingDuplexByteStream
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

data class E01GocMaintenanceServices(
    val maintenanceBackend: ProjectionControllerMaintenanceBackend,
)

object E01GocMaintenanceBackendFactory {
    fun create(
        context: Context,
        protocolSupports: ProjectionControllerProtocolSupportCatalog,
    ): E01GocMaintenanceServices {
        val backend = E01GocMaintenanceBackend(
            context = context.applicationContext,
            protocolSupports = protocolSupports,
        )
        return E01GocMaintenanceServices(
            maintenanceBackend = backend,
        )
    }
}

internal class E01GocMaintenanceBackend(
    context: Context,
    private val protocolSupports: ProjectionControllerProtocolSupportCatalog,
    private val maintenanceAvailable: () -> Boolean = E01RootBridge::serviceAvailable,
    private val rootBridgeFactory: (File) -> E01RootCommandPort = { directory ->
        E01RootBridge(directory)
    },
    private val phoneLookupFactory: () -> GkuiConnectedPhoneLookup = {
        EcarxConnectedPhoneLookup(context.applicationContext)
    },
    private val connectChannel: (
        ProjectionControllerChannelId,
        String,
    ) -> BlockingDuplexByteStream = { channel, address ->
        val service = when (channel) {
            ProjectionControllerChannels.ACCESSORY_CONTROL -> GocRfcommService.IAP2
            ProjectionControllerChannels.SERIAL_PORT -> GocRfcommService.SERIAL_PORT
            else -> error("GOC SPP does not support maintenance channel ${channel.value}")
        }
        GocSppTransport.connect(address, service)
    },
    private val candidateLinkValidator: ((
        ProjectionControllerProtocolSupport,
        String,
    ) -> ProjectionControllerValidationFailure?)? = null,
    private val sleeper: (Long) -> Unit = Thread::sleep,
    private val nanoTime: () -> Long = System::nanoTime,
) : ProjectionControllerMaintenanceBackend {
    private val appContext = context.applicationContext

    override val backendId = BACKEND_ID

    @Synchronized
    override fun inspectController(): ProjectionControllerInspectionResult {
        if (!maintenanceAvailable()) {
            return maintenanceInspectionFailure(
                code = "platform-unsupported",
                detail = "E01 GOC maintenance capability is unavailable",
            )
        }
        val paths = runCatching { preparePayloads() }.getOrElse { error ->
            return maintenanceInspectionFailure(
                code = "payload-unavailable",
                detail = error.message ?: error.javaClass.simpleName,
            )
        }
        return when (val result = inspect(paths, rootBridgeFactory(paths.directory))) {
            is InspectResult.Ready -> {
                clearStaleOperationIfStable(paths, result.snapshot)
                ProjectionControllerInspectionResult.Ready(
                    result.snapshot.toMaintenanceSnapshot(
                        operationPending = readOperation(paths.operationState) != null,
                    ),
                )
            }
            is InspectResult.Failed ->
                maintenanceInspectionFailure(
                    code = "inspection-failed",
                    detail = result.detail,
                )
        }
    }

    @Synchronized
    override fun restoreOriginalController(): ProjectionControllerRestoreResult {
        if (!maintenanceAvailable()) {
            return maintenanceRestoreFailure(
                code = "platform-unsupported",
                detail = "E01 GOC maintenance capability is unavailable",
            )
        }
        val paths = runCatching { preparePayloads() }.getOrElse { error ->
            return maintenanceRestoreFailure(
                code = "payload-unavailable",
                detail = error.message ?: error.javaClass.simpleName,
            )
        }
        val beforeResult = inspect(paths, rootBridgeFactory(paths.directory))
        val before = (beforeResult as? InspectResult.Ready)?.snapshot
            ?: return maintenanceRestoreFailure(
                code = "inspection-failed",
                detail = (beforeResult as InspectResult.Failed).detail,
            )
        val operationPending = readOperation(paths.operationState) != null
        val maintenance = before.toMaintenanceSnapshot(operationPending)
        if (!maintenance.canRestoreOriginal) {
            return maintenanceRestoreFailure(
                code = "restore-preflight-rejected",
                detail =
                    "kind=${maintenance.firmwareKind} " +
                        "backup=${maintenance.backupKind} " +
                        "operationPending=$operationPending",
            )
        }
        val currentSha = requireNotNull(before.systemSha256)
        val expectedOriginalSha = requireNotNull(before.backupSha256)
        val restore = rootBridgeFactory(paths.directory).executeScript(
            script = paths.firmwareScript,
            arguments = listOf("restore", currentSha),
        )
        val firmware = readFirmwareState(paths.firmwareState)
        if (restore !is E01RootBridge.Result.Success ||
            firmware.stage != FirmwareStage.COMPLETED ||
            firmware.detail != "restored"
        ) {
            return maintenanceRestoreFailure(
                code = "firmware-restore-failed",
                detail = firmware.detail ?: rootFailure(restore),
            )
        }
        val afterResult = inspect(paths, rootBridgeFactory(paths.directory))
        val after = (afterResult as? InspectResult.Ready)?.snapshot
            ?: return maintenanceRestoreFailure(
                code = "restore-verification-inspection-failed",
                detail = (afterResult as InspectResult.Failed).detail,
            )
        val restored = after.toMaintenanceSnapshot(operationPending = false)
        val verified =
            after.systemSha256 == expectedOriginalSha &&
                after.systemMountReadOnly == true &&
                after.serviceState == "running" &&
                restored.firmwareKind == ProjectionControllerFirmwareKind.ORIGINAL
        if (!verified) {
            return maintenanceRestoreFailure(
                code = "restore-verification-failed",
                detail =
                    "kind=${restored.firmwareKind} " +
                        "mountRo=${after.systemMountReadOnly} " +
                        "service=${after.serviceState}",
            )
        }
        paths.operationState.delete()
        return ProjectionControllerRestoreResult.Restored(restored)
    }

    @Synchronized
    override fun repairController(
        sourceMethod: com.geekplay.projection.ConnectionMethodKey,
        onProgress: (ProjectionControllerRepairStage) -> Unit,
    ): ProjectionControllerRepairResult {
        val progress = FirmwareProgressReporter(onProgress)
        return try {
            repairControllerLocked(sourceMethod, progress)
        } finally {
            progress.close()
        }
    }

    private fun repairControllerLocked(
        sourceMethod: com.geekplay.projection.ConnectionMethodKey,
        progress: FirmwareProgressReporter,
    ): ProjectionControllerRepairResult {
        progress.report(ProjectionControllerRepairStage.PREPARING)
        if (!maintenanceAvailable()) {
            return repairFailure(
                code = "platform-unsupported",
                detail = "E01 GOC maintenance capability is unavailable",
            )
        }
        val paths = runCatching { preparePayloads() }.getOrElse { error ->
            return repairFailure(
                code = "payload-unavailable",
                detail = error.message ?: error.javaClass.simpleName,
            )
        }
        // A previous attempt leaves its last step behind; without this the ladder would jump
        // straight to that step before this run writes its own first milestone.
        runCatching { paths.firmwareState.delete() }
        progress.watch(paths.firmwareState, ::e01FirmwareRepairStage)
        val beforeResult = inspect(paths, rootBridgeFactory(paths.directory))
        val before = (beforeResult as? InspectResult.Ready)?.snapshot
            ?: return repairFailure(
                code = "inspection-failed",
                detail = (beforeResult as InspectResult.Failed).detail,
            )
        val maintenance = before.toMaintenanceSnapshot(
            operationPending = readOperation(paths.operationState) != null,
        )
        if (
            !maintenance.rootAvailable ||
            maintenance.candidateSha256 != CANDIDATE_SHA256 ||
            maintenance.operationPending ||
            maintenance.firmwareKind == ProjectionControllerFirmwareKind.MANAGED
        ) {
            return repairFailure(
                code = "repair-preflight-rejected",
                detail =
                    "kind=${maintenance.firmwareKind} " +
                        "candidate=${maintenance.candidateSha256 != null} " +
                        "operationPending=${maintenance.operationPending}",
            )
        }
        val protocolSupport = protocolSupports.find(sourceMethod.protocol)
            ?: return repairFailure(
                code = "protocol-unsupported",
                detail =
                    "No E01 maintenance support is registered for ${sourceMethod.protocol.value}",
            )
        protocolSupport.preflight()?.let { failure ->
            return repairFailure(failure.code, failure.detail)
        }
        val devices = runCatching {
            phoneLookupFactory().useLookup {
                connectedDevices(
                    PHONE_LOOKUP_TIMEOUT_MILLIS,
                    GkuiConnectedPhoneRequirement.ALL_AUDIO_PROFILES,
                )
            }
        }.getOrElse { error ->
            return repairFailure(
                "phone-lookup",
                error.message ?: error.javaClass.simpleName,
            )
        }
        if (devices.size != 1) {
            return repairFailure(
                "phone-selection",
                "Exactly one HFP+A2DP phone is required; found ${devices.size}",
            )
        }
        val target = devices.single()
        val normalizedAddress = normalizeWirelessBluetoothAddress(target.address)
            ?: return repairFailure("phone-address", "Connected phone address is invalid")
        val plan = ProjectionControllerOperationPlan(
            operationId = UUID.randomUUID().toString().lowercase(Locale.US),
            backendId = backendId,
            candidateSha256 = CANDIDATE_SHA256,
            target = ProjectionControllerOperationTarget(normalizedAddress, target.name.ifBlank { null }),
            sourceMethod = sourceMethod,
        )
        writeOperation(
            paths.operationState,
            OperationRecord(
                operationId = plan.operationId,
                targetAddress = normalizedAddress,
                expectedSystemSha256 = requireNotNull(before.systemSha256),
                stage = OperationStage.PREFLIGHT,
                sourceMethod = sourceMethod,
            ),
        )
        val stages = listOf<() -> ProjectionControllerOperationActionResult>(
            { startTemporaryTest(plan, progress::report) },
            { requestHandoff(plan) },
        )
        for (stage in stages) {
            when (val result = stage()) {
                ProjectionControllerOperationActionResult.Succeeded -> Unit
                is ProjectionControllerOperationActionResult.Failed ->
                    return repairFailureAfterOperationFailure(plan, result.failure)
            }
        }
        when (val result = install(plan)) {
            ProjectionControllerOperationInstallResult.Installed -> Unit
            is ProjectionControllerOperationInstallResult.RebootRequired ->
                return repairFailure(
                    "reboot-required",
                    "Repair installed successfully; restart the head unit to complete it",
                )
            is ProjectionControllerOperationInstallResult.Failed ->
                return repairFailureAfterOperationFailure(plan, result.failure)
        }
        val afterResult = inspect(paths, rootBridgeFactory(paths.directory))
        val after = (afterResult as? InspectResult.Ready)?.snapshot
            ?: return repairFailure(
                code = "repair-verification-inspection-failed",
                detail = (afterResult as InspectResult.Failed).detail,
            )
        val repaired = after.toMaintenanceSnapshot(operationPending = false)
        if (
            after.systemSha256 != CANDIDATE_SHA256 ||
            after.systemMountReadOnly != true ||
            after.serviceState != "running"
        ) {
            return repairFailure(
                code = "repair-verification-failed",
                detail =
                    "kind=${repaired.firmwareKind} " +
                        "mountRo=${after.systemMountReadOnly} " +
                        "service=${after.serviceState}",
            )
        }
        release(plan)
        progress.report(ProjectionControllerRepairStage.COMPLETED)
        return ProjectionControllerRepairResult.Repaired(repaired)
    }

    /**
     * Replaces the controller without a phone link validation.
     *
     * This is the settings-page path: the bundled candidate has a fixed hash, the firmware
     * script backs up the original and rolls back on failure, and gocsdk is restarted by the
     * script. It intentionally does not require HFP+A2DP or a temporary handoff.
     */
    @Synchronized
    override fun replaceControllerDirectly(
        onProgress: (ProjectionControllerRepairStage) -> Unit,
    ): ProjectionControllerRepairResult {
        val progress = FirmwareProgressReporter(onProgress)
        return try {
            replaceControllerDirectlyLocked(progress)
        } finally {
            progress.close()
        }
    }

    private fun replaceControllerDirectlyLocked(
        progress: FirmwareProgressReporter,
    ): ProjectionControllerRepairResult {
        progress.report(ProjectionControllerRepairStage.PREPARING)
        if (!maintenanceAvailable()) {
            return repairFailure(
                code = "platform-unsupported",
                detail = "E01 GOC maintenance capability is unavailable",
            )
        }
        val paths = runCatching { preparePayloads() }.getOrElse { error ->
            return repairFailure(
                code = "payload-unavailable",
                detail = error.message ?: error.javaClass.simpleName,
            )
        }
        runCatching { paths.firmwareState.delete() }
        progress.watch(paths.firmwareState, ::e01FirmwareRepairStage)
        val beforeResult = inspect(paths, rootBridgeFactory(paths.directory))
        val before = (beforeResult as? InspectResult.Ready)?.snapshot
            ?: return repairFailure(
                code = "inspection-failed",
                detail = (beforeResult as InspectResult.Failed).detail,
            )
        val maintenance = before.toMaintenanceSnapshot(
            operationPending = readOperation(paths.operationState) != null,
        )
        if (
            !maintenance.rootAvailable ||
            maintenance.candidateSha256 != CANDIDATE_SHA256 ||
            maintenance.operationPending ||
            maintenance.firmwareKind == ProjectionControllerFirmwareKind.MANAGED
        ) {
            return repairFailure(
                code = "replace-preflight-rejected",
                detail =
                    "kind=${maintenance.firmwareKind} " +
                        "candidate=${maintenance.candidateSha256 != null} " +
                        "operationPending=${maintenance.operationPending}",
            )
        }
        val currentSha = requireNotNull(before.systemSha256)
        val bridgeResult = rootBridgeFactory(paths.directory).executeScript(
            script = paths.firmwareScript,
            arguments = listOf("install", currentSha, "standard"),
        )
        val firmware = readFirmwareState(paths.firmwareState)
        if (firmware.stage != FirmwareStage.COMPLETED) {
            return repairFailure(
                code = "install-failed",
                detail = firmware.detail ?: rootFailure(bridgeResult),
            )
        }
        when (firmware.detail) {
            "installed" -> Unit
            "installed-rebooting" ->
                return repairFailure(
                    code = "reboot-required",
                    detail = "Repair installed successfully; restart the head unit to complete it",
                )
            else -> return repairFailure(
                code = "install-state-invalid",
                detail = "Unexpected completed firmware detail: ${firmware.detail.orEmpty()}",
            )
        }
        val afterResult = inspect(paths, rootBridgeFactory(paths.directory))
        val after = (afterResult as? InspectResult.Ready)?.snapshot
            ?: return repairFailure(
                code = "replace-verification-inspection-failed",
                detail = (afterResult as InspectResult.Failed).detail,
            )
        val replaced = after.toMaintenanceSnapshot(operationPending = false)
        if (
            after.systemSha256 != CANDIDATE_SHA256 ||
            after.systemMountReadOnly != true ||
            after.serviceState != "running"
        ) {
            return repairFailure(
                code = "replace-verification-failed",
                detail =
                    "kind=${replaced.firmwareKind} " +
                        "mountRo=${after.systemMountReadOnly} " +
                        "service=${after.serviceState}",
            )
        }
        progress.report(ProjectionControllerRepairStage.COMPLETED)
        return ProjectionControllerRepairResult.Repaired(replaced)
    }

    @Synchronized
    private fun startTemporaryTest(
        plan: ProjectionControllerOperationPlan,
        onStage: (ProjectionControllerRepairStage) -> Unit,
    ): ProjectionControllerOperationActionResult {
        val prepared = prepareOperation(plan)
            ?: return noRollbackFailure(
                "operation-state-invalid",
                "Maintenance operation does not match persisted preflight",
            )
        val (paths, operation) = prepared
        val protocolSupport = protocolSupports.find(operation.sourceMethod.protocol)
            ?: return noRollbackFailure(
                "protocol-unsupported",
                "E01 maintenance has no registered support for " +
                    operation.sourceMethod.protocol.value,
            )
        protocolSupport.preflight()?.let { failure ->
            return noRollbackFailure(failure.code, failure.detail)
        }
        paths.stopFile.delete()
        paths.handoffFile.delete()
        paths.installClaimFile.delete()
        writeKeyValues(
            paths.temporaryState,
            mapOf("state" to "starting", "detail" to "preflight"),
        )
        val launch = rootBridgeFactory(paths.directory).executeScript(
            script = paths.temporaryScript,
            arguments = listOf(Process.myPid().toString()),
            background = true,
        )
        if (launch !is E01RootBridge.Result.Success) {
            return automaticRollbackFailure(
                "temporary-launch-failed",
                rootFailure(launch),
            )
        }
        when (
            val ready = waitForTemporaryState(
                paths,
                expected = setOf(TemporaryState.READY),
                timeoutMillis = TEMPORARY_READY_TIMEOUT_MILLIS,
            )
        ) {
            is TemporaryWait.Reached -> Unit
            is TemporaryWait.Failed ->
                return automaticRollbackFailure("temporary-not-ready", ready.detail)
        }
        onStage(ProjectionControllerRepairStage.WAITING_FOR_PHONE)
        val validation = awaitPhoneReconnected(
            targetAddress = operation.targetAddress,
            timeoutMillis = PHONE_RECONNECT_TIMEOUT_MILLIS,
        ) {
            onStage(ProjectionControllerRepairStage.VERIFYING)
            if (candidateLinkValidator != null) {
                candidateLinkValidator.invoke(protocolSupport, operation.targetAddress)
            } else {
                validateCandidateLink(protocolSupport, operation.targetAddress)
            }
        }
        if (validation != null) {
            return automaticRollbackFailure(validation.code, validation.detail)
        }
        writeOperation(
            paths.operationState,
            operation.copy(stage = OperationStage.TEMPORARY_TESTED),
        )
        return ProjectionControllerOperationActionResult.Succeeded
    }

    @Synchronized
    private fun requestHandoff(
        plan: ProjectionControllerOperationPlan,
    ): ProjectionControllerOperationActionResult {
        val prepared = prepareOperation(plan)
            ?: return noRollbackFailure(
                "operation-state-invalid",
                "Maintenance operation does not match persisted temporary test",
            )
        val (paths, operation) = prepared
        if (operation.stage != OperationStage.TEMPORARY_TESTED) {
            return automaticRollbackFailure(
                "temporary-test-missing",
                "Candidate iAP2 readiness was not validated",
            )
        }
        val temporary = readTemporaryState(paths.temporaryState)
        if (temporary.state != TemporaryState.READY) {
            return automaticRollbackFailure(
                "temporary-state-invalid",
                "Candidate supervisor is ${temporary.state.wireValue}",
            )
        }
        paths.stopFile.delete()
        paths.installClaimFile.delete()
        paths.handoffFile.writeText("handoff\n")
        return when (
            val handoff = waitForTemporaryState(
                paths,
                expected = setOf(TemporaryState.HANDOFF_READY),
                timeoutMillis = HANDOFF_READY_TIMEOUT_MILLIS,
            )
        ) {
            is TemporaryWait.Reached -> {
                writeOperation(
                    paths.operationState,
                    operation.copy(stage = OperationStage.HANDOFF_READY),
                )
                ProjectionControllerOperationActionResult.Succeeded
            }
            is TemporaryWait.Failed ->
                automaticRollbackFailure("handoff-failed", handoff.detail)
        }
    }

    @Synchronized
    private fun install(
        plan: ProjectionControllerOperationPlan,
    ): ProjectionControllerOperationInstallResult {
        val prepared = prepareOperation(plan)
            ?: return installFailure(
                "operation-state-invalid",
                "Maintenance operation does not match persisted handoff",
                ProjectionControllerOperationFailureDisposition.NO_ROLLBACK,
            )
        val (paths, operation) = prepared
        if (operation.stage != OperationStage.HANDOFF_READY) {
            return installFailure(
                "handoff-missing",
                "Candidate handoff was not completed",
                ProjectionControllerOperationFailureDisposition.AUTOMATIC_ROLLBACK,
            )
        }
        writeKeyValues(
            paths.firmwareState,
            mapOf(
                "action" to "install",
                "stage" to "validating",
                "last_stage" to "validating",
                "detail" to "maintenance-handoff",
            ),
        )
        val bridgeResult = rootBridgeFactory(paths.directory).executeScript(
            script = paths.firmwareScript,
            arguments = listOf("install", operation.expectedSystemSha256, "handoff"),
        )
        val firmware = readFirmwareState(paths.firmwareState)
        if (firmware.stage == FirmwareStage.COMPLETED) {
            return when (firmware.detail) {
                "installed-rebooting" -> {
                    // The script reboots the head unit right after this marker. Nothing can
                    // resume the host-side operation after the reboot, so drop it instead of
                    // leaving a pending flag that would disable repair and restore forever.
                    paths.operationState.delete()
                    ProjectionControllerOperationInstallResult.RebootRequired
                }
                "installed" -> ProjectionControllerOperationInstallResult.Installed
                else -> installFailure(
                    "install-state-invalid",
                    "Unexpected completed firmware detail: ${firmware.detail.orEmpty()}",
                    ProjectionControllerOperationFailureDisposition.MANUAL_INTERVENTION_REQUIRED,
                )
            }
        }
        val detail = firmware.detail
            ?: rootFailure(bridgeResult)
        return installFailure(
            code = "install-failed",
            detail = detail,
            disposition =
                if (detail in MANUAL_INTERVENTION_CODES) {
                    ProjectionControllerOperationFailureDisposition.MANUAL_INTERVENTION_REQUIRED
                } else {
                    ProjectionControllerOperationFailureDisposition.AUTOMATIC_ROLLBACK
                },
        )
    }

    @Synchronized
    private fun rollback(
        plan: ProjectionControllerOperationPlan,
    ): ProjectionControllerOperationActionResult {
        val prepared = prepareOperation(plan)
            ?: return manualInterventionFailure(
                "rollback-state-missing",
                "Persisted maintenance operation is unavailable",
            )
        val (paths, operation) = prepared
        val temporary = readTemporaryState(paths.temporaryState)
        if (temporary.state in TEMPORARY_ACTIVE_STATES) {
            paths.handoffFile.delete()
            paths.installClaimFile.delete()
            paths.stopFile.writeText("stop\n")
            when (
                val stopped = waitForTemporaryState(
                    paths,
                    expected = setOf(
                        TemporaryState.RESTORED,
                        TemporaryState.HANDED_OFF,
                    ),
                    timeoutMillis = TEMPORARY_STOP_TIMEOUT_MILLIS,
                )
            ) {
                is TemporaryWait.Reached -> Unit
                is TemporaryWait.Failed ->
                    return manualInterventionFailure("temporary-rollback-failed", stopped.detail)
            }
        }
        var inspection = inspect(paths, rootBridgeFactory(paths.directory))
        if (inspection is InspectResult.Ready &&
            inspection.snapshot.systemSha256 == CANDIDATE_SHA256
        ) {
            val restore = rootBridgeFactory(paths.directory).executeScript(
                script = paths.firmwareScript,
                arguments = listOf("restore", CANDIDATE_SHA256),
            )
            val firmware = readFirmwareState(paths.firmwareState)
            if (restore !is E01RootBridge.Result.Success ||
                firmware.stage != FirmwareStage.COMPLETED ||
                firmware.detail != "restored"
            ) {
                return manualInterventionFailure(
                    "firmware-restore-failed",
                    firmware.detail ?: rootFailure(restore),
                )
            }
            inspection = inspect(paths, rootBridgeFactory(paths.directory))
        }
        val snapshot = (inspection as? InspectResult.Ready)?.snapshot
            ?: return manualInterventionFailure(
                "rollback-inspection-failed",
                (inspection as InspectResult.Failed).detail,
            )
        val safe = snapshot.systemSha256 == operation.expectedSystemSha256 &&
            snapshot.systemMountReadOnly == true &&
            snapshot.serviceState == "running"
        if (!safe) {
            return manualInterventionFailure(
                "rollback-verification-failed",
                "system=${snapshot.systemSha256.orEmpty()} " +
                    "mountRo=${snapshot.systemMountReadOnly} service=${snapshot.serviceState}",
            )
        }
        paths.operationState.delete()
        return ProjectionControllerOperationActionResult.Succeeded
    }

    @Synchronized
    private fun release(plan: ProjectionControllerOperationPlan) {
        val paths = runCatching { preparePayloads() }.getOrNull() ?: return
        val operation = readOperation(paths.operationState) ?: return
        if (operation.operationId == plan.operationId) {
            paths.operationState.delete()
        }
    }

    private fun validateCandidateLink(
        support: ProjectionControllerProtocolSupport,
        address: String,
    ): ProjectionControllerValidationFailure? {
        val stream = try {
            connectChannel(support.channel, address)
        } catch (error: Throwable) {
            if (error is Error) throw error
            return ProjectionControllerValidationFailure(
                code = "goc-validation-failed",
                detail = error.message ?: error.javaClass.simpleName,
            )
        }
        return try {
            support.validateCandidateLink(stream)
        } catch (error: Throwable) {
            if (error is Error) throw error
            ProjectionControllerValidationFailure(
                code = "protocol-validation-failed",
                detail = error.message ?: error.javaClass.simpleName,
            )
        } finally {
            runCatching { stream.close() }
        }
    }

    /**
     * Waits for the phone to rejoin HFP and A2DP after the temporary GOC replaces the system
     * Bluetooth stack, then validates the candidate link as soon as the phone is visible.
     *
     * The GOC daemon retries the last phone after roughly 30 seconds, so an early validation can
     * fail even though the phone is already connected. Failures are therefore retried until the
     * deadline; the last validation failure is reported only when the deadline expires.
     */
    private fun awaitPhoneReconnected(
        targetAddress: String,
        timeoutMillis: Long,
        onPhoneConnected: () -> ProjectionControllerValidationFailure?,
    ): ProjectionControllerValidationFailure? {
        val started = nanoTime()
        val deadline = started + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        var nextValidationAt = started
        return phoneLookupFactory().useLookup {
            var lastValidationFailure: ProjectionControllerValidationFailure? = null
            var failure: ProjectionControllerValidationFailure? = null
            while (true) {
                val now = nanoTime()
                val devices = runCatching {
                    connectedDevices(
                        PHONE_LOOKUP_TIMEOUT_MILLIS,
                        GkuiConnectedPhoneRequirement.ALL_AUDIO_PROFILES,
                    )
                }.getOrElse { emptyList() }
                val phoneVisible = devices.any { device ->
                    normalizeWirelessBluetoothAddress(device.address) == targetAddress
                }
                if (phoneVisible && now >= nextValidationAt) {
                    val validation = onPhoneConnected()
                    if (validation == null) {
                        failure = null
                        break
                    }
                    lastValidationFailure = validation
                    nextValidationAt = nanoTime() + TimeUnit.MILLISECONDS.toNanos(
                        PHONE_VALIDATION_RETRY_MILLIS,
                    )
                }
                if (nanoTime() >= deadline) {
                    failure = lastValidationFailure ?: ProjectionControllerValidationFailure(
                        code = "phone-reconnect-timeout",
                        detail =
                            "The paired phone did not reconnect HFP+A2DP within " +
                                "${timeoutMillis}ms",
                    )
                    break
                }
                sleeper(POLL_INTERVAL_MILLIS)
            }
            failure
        }
    }

    private fun inspect(
        paths: PayloadPaths,
        bridge: E01RootCommandPort,
    ): InspectResult {
        val result = bridge.executeScript(paths.inspectScript)
        val output = (result as? E01RootBridge.Result.Success)?.output
            ?: return InspectResult.Failed("inspect:${rootFailure(result)}")
        val values = parseKeyValues(output)
        return InspectResult.Ready(
            FirmwareSnapshot(
                rootAvailable = ROOT_ID.find(values["id"].orEmpty())
                    ?.groupValues
                    ?.get(1) == "0",
                systemMountCount = values["mount_count"]?.toIntOrNull(),
                systemMountSource = values["mount_source"]?.takeIf(String::isNotBlank),
                systemMountReadOnly = mountReadOnly(values["mount_options"]),
                serviceState = values["service"]?.takeIf(String::isNotBlank),
                systemSha256 = values["system_sha"].normalizedSha(),
                backupExists = values["backup_exists"] == "yes",
                backupSha256 = values["backup_sha"].normalizedSha(),
                candidateSha256 = values["candidate_sha"].normalizedSha(),
                sppListener = values["spp_listener"] == "yes",
            ),
        )
    }

    /**
     * A read-only system with a running service cannot be mid-write, so any operation file left
     * behind by a killed process or reboot is stale. Clearing it here is what keeps a terminal
     * operation from disabling repair and restore forever.
     */
    private fun clearStaleOperationIfStable(
        paths: PayloadPaths,
        snapshot: FirmwareSnapshot,
    ) {
        val stable = snapshot.systemMountReadOnly == true &&
            snapshot.serviceState == "running" &&
            snapshot.systemSha256 != null
        if (stable) paths.operationState.delete()
    }

    private fun prepareOperation(
        plan: ProjectionControllerOperationPlan,
    ): Pair<PayloadPaths, OperationRecord>? {
        if (plan.backendId != backendId ||
            plan.candidateSha256 != CANDIDATE_SHA256
        ) {
            return null
        }
        val paths = runCatching { preparePayloads() }.getOrNull() ?: return null
        val operation = readOperation(paths.operationState) ?: return null
        if (operation.operationId != plan.operationId ||
            operation.targetAddress != plan.target?.stableId ||
            operation.sourceMethod != plan.sourceMethod
        ) {
            return null
        }
        return paths to operation
    }

    private fun preparePayloads(): PayloadPaths {
        val directory = File(appContext.noBackupFilesDir, PAYLOAD_DIRECTORY)
        check(directory.isDirectory || directory.mkdirs()) {
            "Could not create E01 GOC payload directory"
        }
        val candidate = installAsset(
            assetPath = "$ASSET_DIRECTORY/$CANDIDATE_FILE",
            target = File(directory, CANDIDATE_FILE),
            expectedSha256 = CANDIDATE_SHA256,
        )
        val inspect = installAsset(
            "$ASSET_DIRECTORY/$INSPECT_SCRIPT",
            File(directory, INSPECT_SCRIPT),
        )
        val temporary = installAsset(
            "$ASSET_DIRECTORY/$TEMPORARY_SCRIPT",
            File(directory, TEMPORARY_SCRIPT),
        )
        val firmware = installAsset(
            "$ASSET_DIRECTORY/$FIRMWARE_SCRIPT",
            File(directory, FIRMWARE_SCRIPT),
        )
        listOf(candidate, inspect, temporary, firmware).forEach { file ->
            check(file.setReadable(true, true))
            check(file.setWritable(true, true))
            check(file.setExecutable(true, true))
        }
        return PayloadPaths(
            directory = directory,
            candidate = candidate,
            inspectScript = inspect,
            temporaryScript = temporary,
            firmwareScript = firmware,
            temporaryState = File(directory, TEMPORARY_STATE),
            stopFile = File(directory, TEMPORARY_STOP),
            handoffFile = File(directory, TEMPORARY_HANDOFF),
            installClaimFile = File(directory, TEMPORARY_INSTALL_CLAIM),
            firmwareState = File(directory, FIRMWARE_STATE),
            operationState = File(directory, OPERATION_STATE),
        )
    }

    private fun installAsset(
        assetPath: String,
        target: File,
        expectedSha256: String? = null,
    ): File {
        if (target.isFile &&
            (expectedSha256 == null || sha256(target) == expectedSha256)
        ) {
            val assetMatches = appContext.assets.open(assetPath).use { input ->
                input.readBytes().contentEquals(target.readBytes())
            }
            if (assetMatches) return target
        }
        val staging = File(target.parentFile, "${target.name}.new")
        staging.delete()
        appContext.assets.open(assetPath).use { input ->
            staging.outputStream().use(input::copyTo)
        }
        if (expectedSha256 != null) {
            check(sha256(staging) == expectedSha256) {
                "E01 GOC candidate hash mismatch"
            }
        }
        target.delete()
        check(staging.renameTo(target)) {
            "Could not install E01 GOC payload ${target.name}"
        }
        return target
    }

    private fun waitForTemporaryState(
        paths: PayloadPaths,
        expected: Set<TemporaryState>,
        timeoutMillis: Long,
    ): TemporaryWait {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            val state = readTemporaryState(paths.temporaryState)
            if (state.state in expected) return TemporaryWait.Reached(state)
            if (state.state == TemporaryState.FAILED ||
                state.state == TemporaryState.RESTORED
            ) {
                return TemporaryWait.Failed(state.detail ?: state.state.wireValue)
            }
            sleeper(POLL_INTERVAL_MILLIS)
        }
        return TemporaryWait.Failed("timeout waiting for ${expected.joinToString { it.wireValue }}")
    }

    private fun readTemporaryState(file: File): TemporarySnapshot {
        val values = readKeyValues(file)
        return TemporarySnapshot(
            state = TemporaryState.fromWire(values["state"]),
            detail = values["detail"]?.takeIf(String::isNotBlank),
        )
    }

    private fun readFirmwareState(file: File): FirmwareOperationSnapshot {
        val values = readKeyValues(file)
        return FirmwareOperationSnapshot(
            stage = FirmwareStage.fromWire(values["stage"]),
            lastStage = FirmwareStage.fromWire(values["last_stage"]),
            detail = values["detail"]?.takeIf(String::isNotBlank),
        )
    }

    private fun readOperation(file: File): OperationRecord? {
        val values = readKeyValues(file)
        val operationId = values["operation_id"]?.takeIf(SAFE_TOKEN::matches) ?: return null
        val address = normalizeWirelessBluetoothAddress(values["target_address"].orEmpty())
            ?: return null
        val expectedSha = values["expected_system_sha"].normalizedSha() ?: return null
        val stage = OperationStage.fromWire(values["stage"]) ?: return null
        val sourceProtocol = values["source_protocol"]
            ?.let { value -> runCatching { ProtocolId(value) }.getOrNull() }
            ?.takeIf { protocolSupports.find(it) != null }
            ?: return null
        val sourceMethod = values["source_method"]
            ?.let { value ->
                runCatching {
                    com.geekplay.projection.ConnectionMethodKey(
                        sourceProtocol,
                        com.geekplay.projection.ConnectionMethodId(value),
                    )
                }.getOrNull()
            }
            ?: return null
        return OperationRecord(
            operationId = operationId,
            targetAddress = address,
            expectedSystemSha256 = expectedSha,
            stage = stage,
            sourceMethod = sourceMethod,
        )
    }

    private fun writeOperation(file: File, operation: OperationRecord) {
        writeKeyValues(
            file,
            mapOf(
                "operation_id" to operation.operationId,
                "target_address" to operation.targetAddress,
                "expected_system_sha" to operation.expectedSystemSha256,
                "stage" to operation.stage.wireValue,
                "source_protocol" to operation.sourceMethod.protocol.value,
                "source_method" to operation.sourceMethod.method.value,
            ),
        )
    }

    private fun readKeyValues(file: File): Map<String, String> =
        if (file.isFile) {
            runCatching { parseKeyValues(file.readText()) }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }

    private fun writeKeyValues(file: File, values: Map<String, String>) {
        val staging = File(file.parentFile, "${file.name}.new")
        staging.writeText(
            values.entries.joinToString(separator = "\n", postfix = "\n") { (key, value) ->
                require(SAFE_KEY.matches(key) && SAFE_VALUE.matches(value)) {
                    "Unsafe E01 maintenance state"
                }
                "$key=$value"
            },
        )
        check(staging.renameTo(file) || run {
            file.delete()
            staging.renameTo(file)
        }) {
            "Could not persist E01 maintenance state"
        }
    }

    private fun FirmwareSnapshot.toMaintenanceSnapshot(
        operationPending: Boolean,
    ): ProjectionControllerMaintenanceSnapshot {
        val systemKind = when {
            systemSha256 == null ->
                ProjectionControllerFirmwareKind.UNREADABLE
            systemSha256 == CANDIDATE_SHA256 ->
                ProjectionControllerFirmwareKind.MANAGED
            !backupExists ->
                ProjectionControllerFirmwareKind.ORIGINAL
            backupExists && backupSha256 != null && systemSha256 == backupSha256 ->
                ProjectionControllerFirmwareKind.ORIGINAL
            else ->
                ProjectionControllerFirmwareKind.REPLACED
        }
        val backupKind = when {
            !backupExists || backupSha256 == null ->
                ProjectionControllerFirmwareKind.UNREADABLE
            backupSha256 == CANDIDATE_SHA256 ->
                ProjectionControllerFirmwareKind.MANAGED
            else ->
                ProjectionControllerFirmwareKind.ORIGINAL
        }
        return ProjectionControllerMaintenanceSnapshot(
            backendId = backendId,
            rootAvailable = rootAvailable,
            systemMountReadOnly = systemMountReadOnly,
            serviceState = when (serviceState) {
                "running" -> ProjectionControllerServiceState.RUNNING
                null -> ProjectionControllerServiceState.UNKNOWN
                else -> ProjectionControllerServiceState.STOPPED
            },
            transportListenerAvailable = sppListener,
            firmwareKind = systemKind,
            backupKind = backupKind,
            systemSha256 = systemSha256,
            backupSha256 = backupSha256,
            candidateSha256 = candidateSha256,
            operationPending = operationPending,
            canRestoreOriginal =
                rootAvailable &&
                    systemKind in setOf(
                        ProjectionControllerFirmwareKind.MANAGED,
                        ProjectionControllerFirmwareKind.REPLACED,
                    ) &&
                    backupKind == ProjectionControllerFirmwareKind.ORIGINAL,
        )
    }

    private fun maintenanceInspectionFailure(
        code: String,
        detail: String,
    ): ProjectionControllerInspectionResult.Failed =
        ProjectionControllerInspectionResult.Failed(
            ProjectionControllerMaintenanceFailure(code, detail),
        )

    private fun maintenanceRestoreFailure(
        code: String,
        detail: String,
    ): ProjectionControllerRestoreResult.Failed =
        ProjectionControllerRestoreResult.Failed(
            ProjectionControllerMaintenanceFailure(code, detail),
        )

    private fun repairFailure(
        code: String,
        detail: String,
    ): ProjectionControllerRepairResult.Failed =
        ProjectionControllerRepairResult.Failed(
            ProjectionControllerMaintenanceFailure(code, detail),
        )

    private fun repairFailureAfterOperationFailure(
        plan: ProjectionControllerOperationPlan,
        failure: ProjectionControllerOperationFailure,
    ): ProjectionControllerRepairResult.Failed =
        when (failure.disposition) {
            ProjectionControllerOperationFailureDisposition.NO_ROLLBACK -> {
                release(plan)
                repairFailure(failure.code, failure.detail)
            }
            ProjectionControllerOperationFailureDisposition.MANUAL_INTERVENTION_REQUIRED ->
                repairFailure(failure.code, failure.detail)
            ProjectionControllerOperationFailureDisposition.AUTOMATIC_ROLLBACK -> {
                val rollbackResult = rollback(plan)
                if (rollbackResult == ProjectionControllerOperationActionResult.Succeeded) {
                    repairFailure(failure.code, failure.detail)
                } else {
                    val rollbackFailure =
                        (rollbackResult as ProjectionControllerOperationActionResult.Failed).failure
                    repairFailure(
                        code = "repair-rollback-failed",
                        detail =
                            "${failure.code}:${failure.detail}; " +
                                "${rollbackFailure.code}:${rollbackFailure.detail}",
                    )
                }
            }
        }

    private fun automaticRollbackFailure(
        code: String,
        detail: String,
    ): ProjectionControllerOperationActionResult.Failed =
        actionFailure(
            code,
            detail,
            ProjectionControllerOperationFailureDisposition.AUTOMATIC_ROLLBACK,
        )

    private fun noRollbackFailure(
        code: String,
        detail: String,
    ): ProjectionControllerOperationActionResult.Failed =
        actionFailure(
            code,
            detail,
            ProjectionControllerOperationFailureDisposition.NO_ROLLBACK,
        )

    private fun manualInterventionFailure(
        code: String,
        detail: String,
    ): ProjectionControllerOperationActionResult.Failed =
        actionFailure(
            code,
            detail,
            ProjectionControllerOperationFailureDisposition.MANUAL_INTERVENTION_REQUIRED,
        )

    private fun actionFailure(
        code: String,
        detail: String,
        disposition: ProjectionControllerOperationFailureDisposition,
    ): ProjectionControllerOperationActionResult.Failed =
        ProjectionControllerOperationActionResult.Failed(
            ProjectionControllerOperationFailure(code, detail, disposition),
        )

    private fun installFailure(
        code: String,
        detail: String,
        disposition: ProjectionControllerOperationFailureDisposition,
    ): ProjectionControllerOperationInstallResult.Failed =
        ProjectionControllerOperationInstallResult.Failed(
            ProjectionControllerOperationFailure(code, detail, disposition),
        )

    private fun rootFailure(result: E01RootBridge.Result): String = when (result) {
        is E01RootBridge.Result.Success -> result.output.ifBlank { "success" }
        E01RootBridge.Result.ServiceUnavailable -> "service-unavailable"
        is E01RootBridge.Result.TransactionFailed -> "transaction-${result.kind}"
        is E01RootBridge.Result.CommandFailed ->
            parseKeyValues(result.output)["error"]
                ?: "command-rc-${result.exitCode}:${result.output}"
        is E01RootBridge.Result.MalformedReply -> "malformed-reply:${result.output}"
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { byte ->
            "%02x".format(Locale.US, byte.toInt() and 0xff)
        }
    }

    internal data class FirmwareSnapshot(
        val rootAvailable: Boolean,
        val systemMountCount: Int?,
        val systemMountSource: String?,
        val systemMountReadOnly: Boolean?,
        val serviceState: String?,
        val systemSha256: String?,
        val backupExists: Boolean,
        val backupSha256: String?,
        val candidateSha256: String?,
        val sppListener: Boolean,
    )

    private sealed interface InspectResult {
        data class Ready(val snapshot: FirmwareSnapshot) : InspectResult
        data class Failed(val detail: String) : InspectResult
    }

    private data class OperationRecord(
        val operationId: String,
        val targetAddress: String,
        val expectedSystemSha256: String,
        val stage: OperationStage,
        val sourceMethod: com.geekplay.projection.ConnectionMethodKey,
    )

    private enum class OperationStage(val wireValue: String) {
        PREFLIGHT("preflight"),
        TEMPORARY_TESTED("temporary-tested"),
        HANDOFF_READY("handoff-ready"),
        ;

        companion object {
            fun fromWire(value: String?): OperationStage? =
                entries.firstOrNull { it.wireValue == value }
        }
    }

    private enum class TemporaryState(val wireValue: String) {
        IDLE("idle"),
        STARTING("starting"),
        READY("ready"),
        HANDOFF_READY("handoff-ready"),
        HANDED_OFF("handed-off"),
        RESTORING("restoring"),
        RESTORED("restored"),
        FAILED("failed"),
        ;

        companion object {
            fun fromWire(value: String?): TemporaryState =
                entries.firstOrNull { it.wireValue == value } ?: IDLE
        }
    }

    private data class TemporarySnapshot(
        val state: TemporaryState,
        val detail: String?,
    )

    private sealed interface TemporaryWait {
        data class Reached(val snapshot: TemporarySnapshot) : TemporaryWait
        data class Failed(val detail: String) : TemporaryWait
    }

    private enum class FirmwareStage(val wireValue: String) {
        IDLE("idle"),
        VALIDATING("validating"),
        PREPARING_ROLLBACK("preparing-rollback"),
        REMOUNTING_RW("remounting-rw"),
        BACKING_UP("backing-up"),
        STOPPING_SERVICE("stopping-service"),
        COPYING_TARGET("copying-target"),
        VERIFYING_TARGET("verifying-target"),
        REMOUNTING_RO("remounting-ro"),
        STARTING_SERVICE("starting-service"),
        VERIFYING_SERVICE("verifying-service"),
        ROLLING_BACK("rolling-back"),
        COMPLETED("completed"),
        FAILED("failed"),
        ;

        companion object {
            fun fromWire(value: String?): FirmwareStage =
                entries.firstOrNull { it.wireValue == value } ?: IDLE
        }
    }

    private data class FirmwareOperationSnapshot(
        val stage: FirmwareStage,
        val lastStage: FirmwareStage,
        val detail: String?,
    )

    private data class PayloadPaths(
        val directory: File,
        val candidate: File,
        val inspectScript: File,
        val temporaryScript: File,
        val firmwareScript: File,
        val temporaryState: File,
        val stopFile: File,
        val handoffFile: File,
        val installClaimFile: File,
        val firmwareState: File,
        val operationState: File,
    )

    private fun <T> GkuiConnectedPhoneLookup.useLookup(
        block: GkuiConnectedPhoneLookup.() -> T,
    ): T = try {
        block()
    } finally {
        close()
    }

    /**
     * Publishes repair milestones while the blocking firmware script runs.
     *
     * The script rewrites `firmware-state` atomically after every step, so a short poll keeps the
     * host ladder current without changing the script or the root bridge.
     */
    private class FirmwareProgressReporter(
        private val onProgress: (ProjectionControllerRepairStage) -> Unit,
    ) : java.io.Closeable {
        private val running = java.util.concurrent.atomic.AtomicBoolean(true)
        @Volatile private var stateFile: File? = null
        @Volatile private var reader: ((File) -> ProjectionControllerRepairStage?)? = null
        @Volatile private var lastReported: ProjectionControllerRepairStage? = null
        private val worker = Thread(::poll, "e01-firmware-progress").apply { isDaemon = true }

        fun watch(file: File, reader: (File) -> ProjectionControllerRepairStage?) {
            if (stateFile != null) return
            this.reader = reader
            stateFile = file
            runCatching { worker.start() }
        }

        @Synchronized
        fun report(stage: ProjectionControllerRepairStage) {
            if (lastReported == stage) return
            lastReported = stage
            runCatching { onProgress(stage) }
        }

        private fun poll() {
            while (running.get()) {
                val file = stateFile
                val read = reader
                if (file != null && read != null) read(file)?.let(::report)
                try {
                    Thread.sleep(PROGRESS_POLL_MILLIS)
                } catch (_: InterruptedException) {
                    return
                }
            }
        }

        override fun close() {
            running.set(false)
            worker.interrupt()
        }
    }

    /** Maps one firmware script step onto the neutral repair milestone the host renders. */
    internal companion object {
        const val BACKEND_ID = "e01-goc"
        const val CANDIDATE_SHA256 =
            "ae95232d38356f335d86250b77a4f7728f4d73164ec3565226cf1b3a3e2a1bd9"

        private const val ASSET_DIRECTORY = "e01-goc"
        private const val PAYLOAD_DIRECTORY = "e01-goc"
        private const val CANDIDATE_FILE = "gocsdk-spp-unified-v3"
        private const val INSPECT_SCRIPT = "inspect-goc.sh"
        private const val TEMPORARY_SCRIPT = "temporary-goc.sh"
        private const val FIRMWARE_SCRIPT = "firmware-goc.sh"
        private const val TEMPORARY_STATE = "temporary-state"
        private const val TEMPORARY_STOP = "temporary-stop"
        private const val TEMPORARY_HANDOFF = "temporary-handoff"
        private const val TEMPORARY_INSTALL_CLAIM = "temporary-install-claim"
        private const val FIRMWARE_STATE = "firmware-state"
        private const val PROGRESS_POLL_MILLIS = 400L
        private const val OPERATION_STATE = "maintenance-state"
        private const val PHONE_LOOKUP_TIMEOUT_MILLIS = 3_000L
        private const val PHONE_RECONNECT_TIMEOUT_MILLIS = 75_000L
        private const val PHONE_VALIDATION_RETRY_MILLIS = 5_000L
        private const val TEMPORARY_READY_TIMEOUT_MILLIS = 25_000L
        private const val TEMPORARY_STOP_TIMEOUT_MILLIS = 20_000L
        private const val HANDOFF_READY_TIMEOUT_MILLIS = 25_000L
        private const val POLL_INTERVAL_MILLIS = 200L

        private val ROOT_ID = Regex("""uid=(\d+)""")
        private val SHA_256 = Regex("^[0-9a-f]{64}$")
        private val SAFE_TOKEN = Regex("^[A-Za-z0-9_.-]+$")
        private val SAFE_KEY = Regex("^[a-z_]+$")
        private val SAFE_VALUE = Regex("^[A-Za-z0-9_./:-]*$")
        private val TEMPORARY_ACTIVE_STATES = setOf(
            TemporaryState.STARTING,
            TemporaryState.READY,
            TemporaryState.HANDOFF_READY,
            TemporaryState.RESTORING,
        )
        private val MANUAL_INTERVENTION_CODES = setOf(
            "cleanup-remount-ro-failed",
            "cleanup-system-restart-failed",
            "rollback-remount-rw-failed",
            "rollback-target-restore-failed",
            "rollback-final-hash-mismatch",
            "rollback-system-stop-failed",
            "installed-spp-listener-timeout-reboot-failed",
        )

        internal fun parseKeyValues(output: String): Map<String, String> =
            output.lineSequence()
                .mapNotNull { line ->
                    val separator = line.indexOf('=')
                    if (separator <= 0) null
                    else line.substring(0, separator) to line.substring(separator + 1)
                }
                .toMap()

        internal fun mountReadOnly(options: String?): Boolean? {
            val entries = options?.split(',') ?: return null
            return when {
                "ro" in entries -> true
                "rw" in entries -> false
                else -> null
            }
        }

        private fun String?.normalizedSha(): String? =
            this?.trim()?.lowercase(Locale.US)?.takeIf(SHA_256::matches)
    }
}

/**
 * Maps one E01 firmware script step onto the neutral repair milestone the host renders.
 *
 * A failed step keeps the last completed milestone, which is what the UI needs to mark the step
 * that stopped the repair.
 */
internal fun e01FirmwareRepairStage(file: File): ProjectionControllerRepairStage? {
    if (!file.isFile) return null
    val values = runCatching {
        file.readLines()
            .mapNotNull { line ->
                val index = line.indexOf('=')
                if (index <= 0) null else line.substring(0, index) to line.substring(index + 1)
            }
            .toMap()
    }.getOrNull() ?: return null
    return when (values["last_stage"] ?: values["stage"]) {
        "validating", "preparing-rollback", "remounting-rw" ->
            ProjectionControllerRepairStage.VERIFYING
        "backing-up" -> ProjectionControllerRepairStage.BACKING_UP
        "stopping-service", "remounting-ro" ->
            ProjectionControllerRepairStage.STOPPING_SERVICE
        "copying-target" -> ProjectionControllerRepairStage.WRITING_FIRMWARE
        "verifying-target" -> ProjectionControllerRepairStage.VERIFYING_FIRMWARE
        "starting-service", "verifying-service" ->
            ProjectionControllerRepairStage.STARTING_SERVICE
        "completed" -> ProjectionControllerRepairStage.COMPLETED
        else -> null
    }
}
