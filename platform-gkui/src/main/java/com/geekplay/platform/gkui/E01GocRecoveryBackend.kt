package com.geekplay.platform.gkui

import android.content.Context
import android.os.Process
import com.geekplay.network.WirelessBluetoothDevice
import com.geekplay.network.normalizeWirelessBluetoothAddress
import com.geekplay.recovery.ProjectionRecoveryActionResult
import com.geekplay.recovery.ProjectionRecoveryBackend
import com.geekplay.recovery.ProjectionRecoveryCaseId
import com.geekplay.recovery.ProjectionRecoveryChannelId
import com.geekplay.recovery.ProjectionRecoveryChannels
import com.geekplay.recovery.ProjectionControllerFirmwareKind
import com.geekplay.recovery.ProjectionControllerInspectionResult
import com.geekplay.recovery.ProjectionControllerMaintenanceBackend
import com.geekplay.recovery.ProjectionControllerMaintenanceFailure
import com.geekplay.recovery.ProjectionControllerMaintenanceSnapshot
import com.geekplay.recovery.ProjectionControllerRepairResult
import com.geekplay.recovery.ProjectionControllerRepairStage
import com.geekplay.recovery.ProjectionControllerRestoreResult
import com.geekplay.recovery.ProjectionControllerServiceState
import com.geekplay.recovery.ProjectionRecoveryFailure
import com.geekplay.recovery.ProjectionRecoveryFailureDisposition
import com.geekplay.recovery.ProjectionRecoveryIneligibility
import com.geekplay.recovery.ProjectionRecoveryInstallResult
import com.geekplay.recovery.ProjectionRecoveryPlan
import com.geekplay.recovery.ProjectionRecoveryPreflightResult
import com.geekplay.recovery.ProjectionRecoveryReleaseOutcome
import com.geekplay.recovery.ProjectionRecoveryProtocolSupport
import com.geekplay.recovery.ProjectionRecoveryProtocolSupportCatalog
import com.geekplay.recovery.ProjectionRecoveryTarget
import com.geekplay.recovery.ProjectionRecoveryTrigger
import com.geekplay.recovery.ProjectionRecoveryValidationFailure
import com.geekplay.projection.ProtocolId
import com.geekplay.transport.BlockingDuplexByteStream
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

data class E01GocRecoveryServices(
    val recoveryBackend: ProjectionRecoveryBackend,
    val maintenanceBackend: ProjectionControllerMaintenanceBackend,
)

object E01GocRecoveryBackendFactory {
    fun create(
        context: Context,
        protocolSupports: ProjectionRecoveryProtocolSupportCatalog,
    ): E01GocRecoveryServices {
        val backend = E01GocRecoveryBackend(
            context = context.applicationContext,
            protocolSupports = protocolSupports,
        )
        return E01GocRecoveryServices(
            recoveryBackend = backend,
            maintenanceBackend = backend,
        )
    }
}

internal class E01GocRecoveryBackend(
    context: Context,
    private val protocolSupports: ProjectionRecoveryProtocolSupportCatalog,
    private val recoveryAvailable: () -> Boolean = E01RootBridge::serviceAvailable,
    private val rootBridgeFactory: (File) -> E01RootCommandPort = { directory ->
        E01RootBridge(directory)
    },
    private val phoneLookupFactory: () -> GkuiConnectedPhoneLookup = {
        EcarxConnectedPhoneLookup(context.applicationContext)
    },
    private val connectChannel: (
        ProjectionRecoveryChannelId,
        String,
    ) -> BlockingDuplexByteStream = { channel, address ->
        val service = when (channel) {
            ProjectionRecoveryChannels.ACCESSORY_CONTROL -> GocRfcommService.IAP2
            ProjectionRecoveryChannels.SERIAL_PORT -> GocRfcommService.SERIAL_PORT
            else -> error("GOC SPP does not support recovery channel ${channel.value}")
        }
        GocSppTransport.connect(address, service)
    },
    private val candidateLinkValidator: ((
        ProjectionRecoveryProtocolSupport,
        String,
    ) -> ProjectionRecoveryValidationFailure?)? = null,
    private val sleeper: (Long) -> Unit = Thread::sleep,
) : ProjectionRecoveryBackend, ProjectionControllerMaintenanceBackend {
    private val appContext = context.applicationContext

    override val backendId = BACKEND_ID

    override fun classify(
        failure: com.geekplay.projection.ProjectionControllerFailure,
    ): com.geekplay.recovery.ProjectionRecoveryEligibility {
        if (protocolSupports.find(failure.protocol) == null) {
            return com.geekplay.recovery.ProjectionRecoveryEligibility.Ineligible(
                ProjectionRecoveryIneligibility.BACKEND_UNSUPPORTED,
                "E01 recovery has no registered support for ${failure.protocol.value}",
            )
        }
        if (failure.runtimeBackendId !=
            com.geekplay.network.WirelessBluetoothBackendType.PLATFORM_SPP.runtimeId
        ) {
            return com.geekplay.recovery.ProjectionRecoveryEligibility.Ineligible(
                ProjectionRecoveryIneligibility.BACKEND_UNSUPPORTED,
                "E01 recovery requires the platform SPP backend",
            )
        }
        return when (failure.point) {
            com.geekplay.projection.ProjectionControllerFailurePoint.TRANSPORT_CONNECT,
            com.geekplay.projection.ProjectionControllerFailurePoint.PROTOCOL_READY,
            -> com.geekplay.recovery.ProjectionRecoveryEligibility.Eligible
            com.geekplay.projection.ProjectionControllerFailurePoint.OTHER ->
                com.geekplay.recovery.ProjectionRecoveryEligibility.Ineligible(
                    ProjectionRecoveryIneligibility.FAILURE_POINT_NOT_RECOVERABLE,
                    "E01 recovery only handles transport-connect or protocol-ready failures",
                )
        }
    }

    @Synchronized
    override fun preflight(
        caseId: ProjectionRecoveryCaseId,
        trigger: ProjectionRecoveryTrigger,
    ): ProjectionRecoveryPreflightResult {
        if (protocolSupports.find(trigger.failure.protocol) == null) {
            return rejected(
                "No E01 recovery support is registered for ${trigger.failure.protocol.value}",
            )
        }
        if (!recoveryAvailable()) {
            return rejected("E01 GOC recovery capability is unavailable")
        }
        val paths = runCatching { preparePayloads() }.getOrElse { error ->
            return rejected("payload:${error.message ?: error.javaClass.simpleName}")
        }
        val bridge = rootBridgeFactory(paths.directory)
        when (val probe = bridge.probeRoot()) {
            is E01RootBridge.Result.Success -> {
                if (ROOT_ID.find(probe.output)?.groupValues?.get(1) != "0") {
                    return rejected("ExtraUtilsService did not execute as root")
                }
            }
            else -> return rejected("root:${rootFailure(probe)}")
        }
        val snapshot = when (val result = inspect(paths, bridge)) {
            is InspectResult.Ready -> result.snapshot
            is InspectResult.Failed -> return rejected(result.detail)
        }
        validatePreflight(snapshot)?.let { return rejected(it) }
        val devices = runCatching {
            phoneLookupFactory().useLookup {
                connectedDevices(
                    PHONE_LOOKUP_TIMEOUT_MILLIS,
                    GkuiConnectedPhoneRequirement.ALL_AUDIO_PROFILES,
                )
            }
        }.getOrElse { error ->
            return rejected("phone-lookup:${error.message ?: error.javaClass.simpleName}")
        }
        if (devices.size != 1) {
            return rejected("Exactly one HFP+A2DP phone is required; found ${devices.size}")
        }
        val target = devices.single()
        val normalizedAddress = normalizeWirelessBluetoothAddress(target.address)
            ?: return rejected("Connected phone has an invalid Bluetooth address")
        val operation = OperationRecord(
            operationId = UUID.randomUUID().toString().lowercase(Locale.US),
            targetAddress = normalizedAddress,
            expectedSystemSha256 = requireNotNull(snapshot.systemSha256),
            stage = OperationStage.PREFLIGHT,
            reconnectPending = false,
            sourceMethod = trigger.failure.connectionMethod,
        )
        writeOperation(paths.operationState, operation)
        return ProjectionRecoveryPreflightResult.Ready(
            ProjectionRecoveryPlan(
                operationId = operation.operationId,
                backendId = backendId,
                candidateSha256 = CANDIDATE_SHA256,
                target = ProjectionRecoveryTarget(
                    stableId = normalizedAddress,
                    label = target.name.ifBlank { null },
                ),
                sourceMethod = operation.sourceMethod,
            ),
        )
    }

    @Synchronized
    override fun inspectController(): ProjectionControllerInspectionResult {
        if (!recoveryAvailable()) {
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
            is InspectResult.Ready ->
                ProjectionControllerInspectionResult.Ready(
                    result.snapshot.toMaintenanceSnapshot(
                        recoveryOperationPending = readOperation(paths.operationState) != null,
                    ),
                )
            is InspectResult.Failed ->
                maintenanceInspectionFailure(
                    code = "inspection-failed",
                    detail = result.detail,
                )
        }
    }

    @Synchronized
    override fun restoreOriginalController(): ProjectionControllerRestoreResult {
        if (!recoveryAvailable()) {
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
        val restored = after.toMaintenanceSnapshot(recoveryOperationPending = false)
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
        if (!recoveryAvailable()) {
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
            recoveryOperationPending = readOperation(paths.operationState) != null,
        )
        if (
            !maintenance.rootAvailable ||
            maintenance.candidateSha256 != CANDIDATE_SHA256 ||
            maintenance.recoveryOperationPending ||
            maintenance.firmwareKind == ProjectionControllerFirmwareKind.MANAGED
        ) {
            return repairFailure(
                code = "repair-preflight-rejected",
                detail =
                    "kind=${maintenance.firmwareKind} " +
                        "candidate=${maintenance.candidateSha256 != null} " +
                        "operationPending=${maintenance.recoveryOperationPending}",
            )
        }
        val protocolSupport = protocolSupports.find(sourceMethod.protocol)
            ?: return repairFailure(
                code = "protocol-unsupported",
                detail = "No E01 recovery support is registered for ${sourceMethod.protocol.value}",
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
        val plan = ProjectionRecoveryPlan(
            operationId = UUID.randomUUID().toString().lowercase(Locale.US),
            backendId = backendId,
            candidateSha256 = CANDIDATE_SHA256,
            target = ProjectionRecoveryTarget(normalizedAddress, target.name.ifBlank { null }),
            sourceMethod = sourceMethod,
        )
        writeOperation(
            paths.operationState,
            OperationRecord(
                operationId = plan.operationId,
                targetAddress = normalizedAddress,
                expectedSystemSha256 = requireNotNull(before.systemSha256),
                stage = OperationStage.PREFLIGHT,
                reconnectPending = false,
                sourceMethod = sourceMethod,
            ),
        )
        val stages = listOf(
            ::startTemporaryTest,
            ::requestHandoff,
        )
        for (stage in stages) {
            when (val result = stage(plan)) {
                ProjectionRecoveryActionResult.Succeeded -> Unit
                is ProjectionRecoveryActionResult.Failed ->
                    return repairFailureAfterRecoveryFailure(plan, result.failure)
            }
        }
        when (val result = install(plan)) {
            ProjectionRecoveryInstallResult.Installed -> Unit
            is ProjectionRecoveryInstallResult.RebootRequired ->
                return repairFailure(
                    "reboot-required",
                    "Repair installed successfully; restart the head unit to complete it",
                )
            is ProjectionRecoveryInstallResult.Failed ->
                return repairFailureAfterRecoveryFailure(plan, result.failure)
        }
        val afterResult = inspect(paths, rootBridgeFactory(paths.directory))
        val after = (afterResult as? InspectResult.Ready)?.snapshot
            ?: return repairFailure(
                code = "repair-verification-inspection-failed",
                detail = (afterResult as InspectResult.Failed).detail,
            )
        val repaired = after.toMaintenanceSnapshot(recoveryOperationPending = false)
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
        release(plan, ProjectionRecoveryReleaseOutcome.COMPLETED)
        progress.report(ProjectionControllerRepairStage.COMPLETED)
        return ProjectionControllerRepairResult.Repaired(repaired)
    }

    @Synchronized
    override fun startTemporaryTest(
        plan: ProjectionRecoveryPlan,
    ): ProjectionRecoveryActionResult {
        val prepared = prepareOperation(plan)
            ?: return noRollbackFailure(
                "operation-state-invalid",
                "Recovery operation does not match persisted preflight",
            )
        val (paths, operation) = prepared
        val protocolSupport = protocolSupports.find(operation.sourceMethod.protocol)
            ?: return noRollbackFailure(
                "protocol-unsupported",
                "E01 recovery has no registered support for " +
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

        val validation =
            if (candidateLinkValidator != null) {
                candidateLinkValidator.invoke(protocolSupport, operation.targetAddress)
            } else {
                validateCandidateLink(protocolSupport, operation.targetAddress)
            }
        if (validation != null) {
            return automaticRollbackFailure(validation.code, validation.detail)
        }
        writeOperation(
            paths.operationState,
            operation.copy(stage = OperationStage.TEMPORARY_TESTED),
        )
        return ProjectionRecoveryActionResult.Succeeded
    }

    @Synchronized
    override fun requestHandoff(
        plan: ProjectionRecoveryPlan,
    ): ProjectionRecoveryActionResult {
        val prepared = prepareOperation(plan)
            ?: return noRollbackFailure(
                "operation-state-invalid",
                "Recovery operation does not match persisted temporary test",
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
                ProjectionRecoveryActionResult.Succeeded
            }
            is TemporaryWait.Failed ->
                automaticRollbackFailure("handoff-failed", handoff.detail)
        }
    }

    @Synchronized
    override fun install(
        plan: ProjectionRecoveryPlan,
    ): ProjectionRecoveryInstallResult {
        val prepared = prepareOperation(plan)
            ?: return installFailure(
                "operation-state-invalid",
                "Recovery operation does not match persisted handoff",
                ProjectionRecoveryFailureDisposition.NO_ROLLBACK,
            )
        val (paths, operation) = prepared
        if (operation.stage != OperationStage.HANDOFF_READY) {
            return installFailure(
                "handoff-missing",
                "Candidate handoff was not completed",
                ProjectionRecoveryFailureDisposition.AUTOMATIC_ROLLBACK,
            )
        }
        val pending = operation.copy(
            stage = OperationStage.RECONNECT_PENDING,
            reconnectPending = true,
        )
        writeOperation(paths.operationState, pending)
        writeKeyValues(
            paths.firmwareState,
            mapOf(
                "action" to "install",
                "stage" to "validating",
                "last_stage" to "validating",
                "detail" to "recovery-handoff",
            ),
        )
        val bridgeResult = rootBridgeFactory(paths.directory).executeScript(
            script = paths.firmwareScript,
            arguments = listOf("install", operation.expectedSystemSha256, "handoff"),
        )
        val firmware = readFirmwareState(paths.firmwareState)
        if (firmware.stage == FirmwareStage.COMPLETED) {
            return when (firmware.detail) {
                "installed-rebooting" ->
                    ProjectionRecoveryInstallResult.RebootRequired(operation.operationId)
                "installed" -> ProjectionRecoveryInstallResult.Installed
                else -> installFailure(
                    "install-state-invalid",
                    "Unexpected completed firmware detail: ${firmware.detail.orEmpty()}",
                    ProjectionRecoveryFailureDisposition.MANUAL_RECOVERY_REQUIRED,
                )
            }
        }
        val detail = firmware.detail
            ?: rootFailure(bridgeResult)
        return installFailure(
            code = "install-failed",
            detail = detail,
            disposition =
                if (detail in MANUAL_RECOVERY_CODES) {
                    ProjectionRecoveryFailureDisposition.MANUAL_RECOVERY_REQUIRED
                } else {
                    ProjectionRecoveryFailureDisposition.AUTOMATIC_ROLLBACK
                },
        )
    }

    @Synchronized
    override fun rollback(
        plan: ProjectionRecoveryPlan,
    ): ProjectionRecoveryActionResult {
        val prepared = prepareOperation(plan)
            ?: return manualRecoveryFailure(
                "rollback-state-missing",
                "Persisted recovery operation is unavailable",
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
                    return manualRecoveryFailure("temporary-rollback-failed", stopped.detail)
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
                return manualRecoveryFailure(
                    "firmware-restore-failed",
                    firmware.detail ?: rootFailure(restore),
                )
            }
            inspection = inspect(paths, rootBridgeFactory(paths.directory))
        }
        val snapshot = (inspection as? InspectResult.Ready)?.snapshot
            ?: return manualRecoveryFailure(
                "rollback-inspection-failed",
                (inspection as InspectResult.Failed).detail,
            )
        val safe = snapshot.systemSha256 == operation.expectedSystemSha256 &&
            snapshot.systemMountReadOnly == true &&
            snapshot.serviceState == "running"
        if (!safe) {
            return manualRecoveryFailure(
                "rollback-verification-failed",
                "system=${snapshot.systemSha256.orEmpty()} " +
                    "mountRo=${snapshot.systemMountReadOnly} service=${snapshot.serviceState}",
            )
        }
        paths.operationState.delete()
        return ProjectionRecoveryActionResult.Succeeded
    }

    @Synchronized
    override fun pendingResume(): ProjectionRecoveryPlan? {
        if (!recoveryAvailable()) return null
        val paths = runCatching { preparePayloads() }.getOrNull() ?: return null
        val operation = readOperation(paths.operationState) ?: return null
        if (!operation.reconnectPending ||
            operation.stage != OperationStage.RECONNECT_PENDING
        ) {
            return null
        }
        return operation.plan(resumeToken = operation.operationId)
    }

    @Synchronized
    override fun resume(
        plan: ProjectionRecoveryPlan,
    ): ProjectionRecoveryActionResult {
        val prepared = prepareOperation(plan)
            ?: return manualRecoveryFailure(
                "resume-state-invalid",
                "Persisted reboot continuation is unavailable",
            )
        val (paths, operation) = prepared
        if (!operation.reconnectPending ||
            operation.stage != OperationStage.RECONNECT_PENDING ||
            plan.resumeToken != operation.operationId
        ) {
            return manualRecoveryFailure(
                "resume-token-invalid",
                "Reboot continuation token does not match the pending operation",
            )
        }
        val inspection = inspect(paths, rootBridgeFactory(paths.directory))
        val snapshot = (inspection as? InspectResult.Ready)?.snapshot
            ?: return manualRecoveryFailure(
                "resume-inspection-failed",
                (inspection as InspectResult.Failed).detail,
            )
        val ready = snapshot.systemSha256 == CANDIDATE_SHA256 &&
            snapshot.systemMountReadOnly == true &&
            snapshot.serviceState == "running" &&
            snapshot.sppListener
        return if (ready) {
            ProjectionRecoveryActionResult.Succeeded
        } else {
            manualRecoveryFailure(
                "resume-verification-failed",
                "system=${snapshot.systemSha256.orEmpty()} " +
                    "mountRo=${snapshot.systemMountReadOnly} " +
                    "service=${snapshot.serviceState} listener=${snapshot.sppListener}",
            )
        }
    }

    @Synchronized
    override fun release(
        plan: ProjectionRecoveryPlan,
        outcome: ProjectionRecoveryReleaseOutcome,
    ) {
        val paths = runCatching { preparePayloads() }.getOrNull() ?: return
        val operation = readOperation(paths.operationState) ?: return
        if (operation.operationId == plan.operationId) {
            paths.operationState.delete()
        }
    }

    private fun validateCandidateLink(
        support: ProjectionRecoveryProtocolSupport,
        address: String,
    ): ProjectionRecoveryValidationFailure? {
        val stream = try {
            connectChannel(support.channel, address)
        } catch (error: Throwable) {
            if (error is Error) throw error
            return ProjectionRecoveryValidationFailure(
                code = "goc-validation-failed",
                detail = error.message ?: error.javaClass.simpleName,
            )
        }
        return try {
            support.validateCandidateLink(stream)
        } catch (error: Throwable) {
            if (error is Error) throw error
            ProjectionRecoveryValidationFailure(
                code = "protocol-validation-failed",
                detail = error.message ?: error.javaClass.simpleName,
            )
        } finally {
            runCatching { stream.close() }
        }
    }

    private fun validatePreflight(snapshot: FirmwareSnapshot): String? = when {
        !snapshot.rootAvailable -> "Root execution was not observed"
        snapshot.systemMountCount != 1 -> "Expected exactly one /system mount entry"
        snapshot.systemMountSource?.startsWith("/dev/") != true ->
            "System mount source is not a device path"
        snapshot.systemMountReadOnly != true -> "System partition is not read-only"
        snapshot.systemSha256 == null -> "System gocsdk SHA-256 is unreadable"
        snapshot.candidateSha256 != CANDIDATE_SHA256 -> "Candidate GOC hash mismatch"
        snapshot.systemSha256 == CANDIDATE_SHA256 -> "Candidate GOC is already installed"
        snapshot.backupExists && snapshot.backupSha256 == null ->
            "Existing original GOC backup is unreadable"
        snapshot.backupSha256 == CANDIDATE_SHA256 ->
            "Original GOC backup unexpectedly matches the candidate"
        else -> null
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

    private fun prepareOperation(
        plan: ProjectionRecoveryPlan,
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
            reconnectPending = values["reconnect_pending"] == "yes",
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
                "reconnect_pending" to if (operation.reconnectPending) "yes" else "no",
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
                    "Unsafe E01 recovery state"
                }
                "$key=$value"
            },
        )
        check(staging.renameTo(file) || run {
            file.delete()
            staging.renameTo(file)
        }) {
            "Could not persist E01 recovery state"
        }
    }

    private fun OperationRecord.plan(resumeToken: String?): ProjectionRecoveryPlan =
        ProjectionRecoveryPlan(
            operationId = operationId,
            backendId = backendId,
            candidateSha256 = CANDIDATE_SHA256,
            target = ProjectionRecoveryTarget(targetAddress, null),
            sourceMethod = sourceMethod,
            resumeToken = resumeToken,
        )

    private fun FirmwareSnapshot.toMaintenanceSnapshot(
        recoveryOperationPending: Boolean,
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
            recoveryOperationPending = recoveryOperationPending,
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

    private fun repairFailureAfterRecoveryFailure(
        plan: ProjectionRecoveryPlan,
        failure: ProjectionRecoveryFailure,
    ): ProjectionControllerRepairResult.Failed =
        when (failure.disposition) {
            ProjectionRecoveryFailureDisposition.NO_ROLLBACK -> {
                release(plan, ProjectionRecoveryReleaseOutcome.DECLINED)
                repairFailure(failure.code, failure.detail)
            }
            ProjectionRecoveryFailureDisposition.MANUAL_RECOVERY_REQUIRED ->
                repairFailure(failure.code, failure.detail)
            ProjectionRecoveryFailureDisposition.AUTOMATIC_ROLLBACK -> {
                val rollbackResult = rollback(plan)
                if (rollbackResult == ProjectionRecoveryActionResult.Succeeded) {
                    repairFailure(failure.code, failure.detail)
                } else {
                    val rollbackFailure =
                        (rollbackResult as ProjectionRecoveryActionResult.Failed).failure
                    repairFailure(
                        code = "repair-rollback-failed",
                        detail =
                            "${failure.code}:${failure.detail}; " +
                                "${rollbackFailure.code}:${rollbackFailure.detail}",
                    )
                }
            }
        }

    private fun rejected(detail: String): ProjectionRecoveryPreflightResult.Rejected =
        ProjectionRecoveryPreflightResult.Rejected(
            reason = ProjectionRecoveryIneligibility.PREFLIGHT_REJECTED,
            detail = detail,
        )

    private fun automaticRollbackFailure(
        code: String,
        detail: String,
    ): ProjectionRecoveryActionResult.Failed =
        actionFailure(
            code,
            detail,
            ProjectionRecoveryFailureDisposition.AUTOMATIC_ROLLBACK,
        )

    private fun noRollbackFailure(
        code: String,
        detail: String,
    ): ProjectionRecoveryActionResult.Failed =
        actionFailure(
            code,
            detail,
            ProjectionRecoveryFailureDisposition.NO_ROLLBACK,
        )

    private fun manualRecoveryFailure(
        code: String,
        detail: String,
    ): ProjectionRecoveryActionResult.Failed =
        actionFailure(
            code,
            detail,
            ProjectionRecoveryFailureDisposition.MANUAL_RECOVERY_REQUIRED,
        )

    private fun actionFailure(
        code: String,
        detail: String,
        disposition: ProjectionRecoveryFailureDisposition,
    ): ProjectionRecoveryActionResult.Failed =
        ProjectionRecoveryActionResult.Failed(
            ProjectionRecoveryFailure(code, detail, disposition),
        )

    private fun installFailure(
        code: String,
        detail: String,
        disposition: ProjectionRecoveryFailureDisposition,
    ): ProjectionRecoveryInstallResult.Failed =
        ProjectionRecoveryInstallResult.Failed(
            ProjectionRecoveryFailure(code, detail, disposition),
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
        val reconnectPending: Boolean,
        val sourceMethod: com.geekplay.projection.ConnectionMethodKey,
    )

    private enum class OperationStage(val wireValue: String) {
        PREFLIGHT("preflight"),
        TEMPORARY_TESTED("temporary-tested"),
        HANDOFF_READY("handoff-ready"),
        RECONNECT_PENDING("reconnect-pending"),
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
        private const val OPERATION_STATE = "recovery-state"
        private const val PHONE_LOOKUP_TIMEOUT_MILLIS = 3_000L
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
        private val MANUAL_RECOVERY_CODES = setOf(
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
