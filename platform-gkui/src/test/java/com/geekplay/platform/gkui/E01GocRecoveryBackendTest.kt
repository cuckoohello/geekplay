package com.geekplay.platform.gkui

import android.content.Context
import com.geekplay.network.WirelessBluetoothBackendType
import com.geekplay.network.WirelessBluetoothDevice
import com.geekplay.projection.ProjectionControllerFailure
import com.geekplay.projection.ProjectionControllerFailurePoint
import com.geekplay.recovery.ProjectionControllerFirmwareKind
import com.geekplay.recovery.ProjectionControllerInspectionResult
import com.geekplay.recovery.ProjectionControllerRepairResult
import com.geekplay.recovery.ProjectionControllerRestoreResult
import com.geekplay.recovery.ProjectionRecoveryActionResult
import com.geekplay.recovery.ProjectionRecoveryCaseId
import com.geekplay.recovery.ProjectionRecoveryEligibility
import com.geekplay.recovery.ProjectionRecoveryInstallResult
import com.geekplay.recovery.ProjectionRecoveryPreflightResult
import com.geekplay.recovery.ProjectionRecoveryChannels
import com.geekplay.recovery.ProjectionRecoveryProtocolSupport
import com.geekplay.recovery.ProjectionRecoveryProtocolSupportCatalog
import com.geekplay.recovery.ProjectionRecoveryReleaseOutcome
import com.geekplay.recovery.ProjectionRecoveryTrigger
import com.geekplay.recovery.ProjectionRecoveryValidationFailure
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.transport.BlockingDuplexByteStream
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class E01GocRecoveryBackendTest {
    private lateinit var context: Context
    private lateinit var payloadDirectory: File

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication().applicationContext
        payloadDirectory = File(context.noBackupFilesDir, "e01-goc")
        payloadDirectory.deleteRecursively()
    }

    @After
    fun tearDown() {
        payloadDirectory.deleteRecursively()
    }

    @Test
    fun classificationIsOwnedByTheE01Backend() {
        val backend = backend(
            root = FakeRootPort(payloadDirectory),
            lookup = FakePhoneLookup(emptyList()),
            candidateLinkValidator = { _, _ -> null },
        )

        assertEquals(
            ProjectionRecoveryEligibility.Eligible,
            backend.classify(
                ProjectionControllerFailure(
                    connectionMethod = ConnectionMethodKey(
                ProtocolId("carplay"),
                ConnectionMethodId("wireless"),
            ),
                    point = ProjectionControllerFailurePoint.TRANSPORT_CONNECT,
                    runtimeBackendId = WirelessBluetoothBackendType.PLATFORM_SPP.runtimeId,
                    code = "transport",
                ),
            ),
        )
        assertTrue(
            backend.classify(
                ProjectionControllerFailure(
                    connectionMethod = ConnectionMethodKey(
                ProtocolId("carlife"),
                ConnectionMethodId("wifi-direct"),
            ),
                    point = ProjectionControllerFailurePoint.TRANSPORT_CONNECT,
                    runtimeBackendId = WirelessBluetoothBackendType.ANDROID_RFCOMM.runtimeId,
                    code = "android-rfcomm",
                ),
            ) is ProjectionRecoveryEligibility.Ineligible,
        )
        assertTrue(
            backend.classify(
                ProjectionControllerFailure(
                    connectionMethod = ConnectionMethodKey(
                ProtocolId("carplay"),
                ConnectionMethodId("wireless"),
            ),
                    point = ProjectionControllerFailurePoint.OTHER,
                    runtimeBackendId = WirelessBluetoothBackendType.PLATFORM_SPP.runtimeId,
                    code = "other",
                ),
            ) is ProjectionRecoveryEligibility.Ineligible,
        )
    }

    @Test
    fun futureProtocolUsesRegisteredRecoverySupportWithoutPlatformBranches() {
        val future = ProtocolId("hicar")
        val support = FakeProtocolSupport(
            protocolId = future,
            channel = ProjectionRecoveryChannels.SERIAL_PORT,
        )
        val validated = mutableListOf<Pair<ProtocolId, String>>()
        val backend = backend(
            root = FakeRootPort(payloadDirectory),
            lookup = FakePhoneLookup(
                listOf(WirelessBluetoothDevice(ADDRESS, "Driver", connected = true)),
            ),
            supports = ProjectionRecoveryProtocolSupportCatalog(listOf(support)),
            candidateLinkValidator = { selected, address ->
                validated += selected.protocolId to address
                null
            },
        )
        val trigger = trigger(future)

        assertEquals(
            ProjectionRecoveryEligibility.Eligible,
            backend.classify(trigger.failure),
        )
        val plan = (
            backend.preflight(ProjectionRecoveryCaseId(11), trigger) as
                ProjectionRecoveryPreflightResult.Ready
            ).plan
        assertEquals(trigger.failure.connectionMethod, plan.sourceMethod)
        assertEquals(
            ProjectionRecoveryActionResult.Succeeded,
            backend.startTemporaryTest(plan),
        )
        assertEquals(listOf(future to ADDRESS), validated)
    }

    @Test
    fun fullRecoveryBackendFlowPersistsAndConsumesRebootContinuation() {
        val root = FakeRootPort(payloadDirectory)
        val lookup = FakePhoneLookup(
            listOf(WirelessBluetoothDevice(ADDRESS, "Driver", connected = true)),
        )
        val validatedAddresses = mutableListOf<String>()
        val backend = backend(
            root = root,
            lookup = lookup,
            candidateLinkValidator = { _, address ->
                validatedAddresses += address
                null
            },
        )

        val preflight = backend.preflight(ProjectionRecoveryCaseId(7), trigger())
        val plan = (preflight as ProjectionRecoveryPreflightResult.Ready).plan

        assertEquals(E01GocRecoveryBackend.BACKEND_ID, plan.backendId)
        assertEquals(E01GocRecoveryBackend.CANDIDATE_SHA256, plan.candidateSha256)
        assertEquals(ADDRESS, plan.target?.stableId)
        assertTrue(lookup.closed)
        assertEquals(
            ProjectionRecoveryActionResult.Succeeded,
            backend.startTemporaryTest(plan),
        )
        assertEquals(listOf(ADDRESS), validatedAddresses)
        assertEquals(
            ProjectionRecoveryActionResult.Succeeded,
            backend.requestHandoff(plan),
        )
        assertEquals(
            ProjectionRecoveryInstallResult.Installed,
            backend.install(plan),
        )
        assertEquals(
            listOf("inspect-goc.sh", "temporary-goc.sh", "firmware-goc.sh"),
            root.executedScripts,
        )
        assertEquals(
            listOf("install", ORIGINAL_SHA, "handoff"),
            root.lastFirmwareArguments,
        )

        val resumedPlan = requireNotNull(backend.pendingResume())
        assertEquals(plan.operationId, resumedPlan.resumeToken)
        assertEquals(
            ProjectionRecoveryActionResult.Succeeded,
            backend.resume(resumedPlan),
        )

        backend.release(resumedPlan, ProjectionRecoveryReleaseOutcome.COMPLETED)

        assertNull(backend.pendingResume())
        assertFalse(File(payloadDirectory, "recovery-state").exists())
    }

    @Test
    fun carLifeRecoveryProtocolSurvivesPersistedResumeWithoutMfiPreflight() {
        val root = FakeRootPort(payloadDirectory)
        val backend = E01GocRecoveryBackend(
            context = context,
            protocolSupports = protocolSupports(),
            recoveryAvailable = { true },
            rootBridgeFactory = { root },
            phoneLookupFactory = {
                FakePhoneLookup(
                    listOf(WirelessBluetoothDevice(ADDRESS, "Driver", connected = true)),
                )
            },
            candidateLinkValidator = { _, _ -> null },
            sleeper = {
                val handoff = File(payloadDirectory, "temporary-handoff")
                if (handoff.isFile) writeState("handoff-ready", "awaiting-install-claim")
            },
        )
        val trigger = ProjectionRecoveryTrigger(
            ProjectionControllerFailure(
                connectionMethod = ConnectionMethodKey(
                ProtocolId("carlife"),
                ConnectionMethodId("wifi-direct"),
            ),
                point = ProjectionControllerFailurePoint.TRANSPORT_CONNECT,
                runtimeBackendId = WirelessBluetoothBackendType.PLATFORM_SPP.runtimeId,
                code = "carlife-spp",
            ),
        )
        val plan = (
            backend.preflight(ProjectionRecoveryCaseId(9), trigger) as
                ProjectionRecoveryPreflightResult.Ready
            ).plan

        assertEquals(trigger.failure.connectionMethod, plan.sourceMethod)
        assertEquals(ProjectionRecoveryActionResult.Succeeded, backend.startTemporaryTest(plan))
        assertEquals(ProjectionRecoveryActionResult.Succeeded, backend.requestHandoff(plan))
        assertEquals(ProjectionRecoveryInstallResult.Installed, backend.install(plan))
        assertEquals(
            trigger.failure.connectionMethod,
            requireNotNull(backend.pendingResume()).sourceMethod,
        )
    }

    @Test
    fun persistedResumeRejectsMissingOrUnsupportedMethodIdentity() {
        val root = FakeRootPort(payloadDirectory)
        val backend = backend(
            root = root,
            lookup = FakePhoneLookup(
                listOf(WirelessBluetoothDevice(ADDRESS, "Driver", connected = true)),
            ),
            candidateLinkValidator = { _, _ -> null },
        )
        val plan = (
            backend.preflight(ProjectionRecoveryCaseId(10), trigger()) as
                ProjectionRecoveryPreflightResult.Ready
            ).plan
        assertEquals(ProjectionRecoveryActionResult.Succeeded, backend.startTemporaryTest(plan))
        assertEquals(ProjectionRecoveryActionResult.Succeeded, backend.requestHandoff(plan))
        assertEquals(ProjectionRecoveryInstallResult.Installed, backend.install(plan))
        val state = File(payloadDirectory, "recovery-state")
        val valid = state.readText()

        state.writeText(
            valid.lineSequence()
                .filterNot { it.startsWith("source_protocol=") }
                .joinToString(separator = "\n", postfix = "\n"),
        )
        assertNull(backend.pendingResume())

        state.writeText(
            valid.replace("source_protocol=carplay", "source_protocol=hicar"),
        )
        assertNull(backend.pendingResume())

        state.writeText(
            valid.lineSequence()
                .filterNot { it.startsWith("source_method=") }
                .joinToString(separator = "\n", postfix = "\n"),
        )
        assertNull(backend.pendingResume())
    }

    @Test
    fun preflightRejectsAnAlreadyInstalledCandidateBeforePhoneLookup() {
        val root = FakeRootPort(payloadDirectory).apply {
            installed = true
        }
        var lookupCreated = false
        val backend = E01GocRecoveryBackend(
            context = context,
            protocolSupports = protocolSupports(),
            recoveryAvailable = { true },
            rootBridgeFactory = { root },
            phoneLookupFactory = {
                lookupCreated = true
                FakePhoneLookup(emptyList())
            },
            candidateLinkValidator = { _, _ -> null },
            sleeper = {},
        )

        val result = backend.preflight(ProjectionRecoveryCaseId(8), trigger())

        assertTrue(result is ProjectionRecoveryPreflightResult.Rejected)
        assertFalse(lookupCreated)
    }

    @Test
    fun maintenanceInspectionClassifiesOriginalAndManagedFirmware() {
        val root = FakeRootPort(payloadDirectory)
        val backend = backend(
            root = root,
            lookup = FakePhoneLookup(emptyList()),
            candidateLinkValidator = { _, _ -> null },
        )

        val original =
            (backend.inspectController() as ProjectionControllerInspectionResult.Ready)
                .snapshot
        root.installed = true
        val managed =
            (backend.inspectController() as ProjectionControllerInspectionResult.Ready)
                .snapshot

        assertEquals(ProjectionControllerFirmwareKind.ORIGINAL, original.firmwareKind)
        assertFalse(original.canRestoreOriginal)
        assertEquals(ProjectionControllerFirmwareKind.MANAGED, managed.firmwareKind)
        assertEquals(ProjectionControllerFirmwareKind.ORIGINAL, managed.backupKind)
        assertTrue(managed.canRestoreOriginal)
    }

    @Test
    fun maintenanceRestoreUsesCurrentHashAndVerifiesTheOriginal() {
        val root = FakeRootPort(payloadDirectory).apply {
            installed = true
        }
        val backend = backend(
            root = root,
            lookup = FakePhoneLookup(emptyList()),
            candidateLinkValidator = { _, _ -> null },
        )

        val result = backend.restoreOriginalController()
        val snapshot = (result as ProjectionControllerRestoreResult.Restored).snapshot

        assertEquals(
            listOf("restore", E01GocRecoveryBackend.CANDIDATE_SHA256),
            root.lastFirmwareArguments,
        )
        assertEquals(ProjectionControllerFirmwareKind.ORIGINAL, snapshot.firmwareKind)
        assertFalse(snapshot.canRestoreOriginal)
    }

    @Test
    fun oneClickRepairRunsTemporaryValidationHandoffInstallAndVerification() {
        val root = FakeRootPort(payloadDirectory)
        val backend = backend(
            root = root,
            lookup = FakePhoneLookup(
                listOf(WirelessBluetoothDevice(ADDRESS, "Driver", connected = true)),
            ),
            candidateLinkValidator = { _, _ -> null },
        )

        val result = backend.repairController(trigger().failure.connectionMethod)
        val snapshot = (result as ProjectionControllerRepairResult.Repaired).snapshot

        assertEquals(ProjectionControllerFirmwareKind.MANAGED, snapshot.firmwareKind)
        assertEquals(
            listOf(
                "inspect-goc.sh",
                "temporary-goc.sh",
                "firmware-goc.sh",
                "inspect-goc.sh",
            ),
            root.executedScripts,
        )
        assertEquals(listOf("install", ORIGINAL_SHA, "handoff"), root.lastFirmwareArguments)
        assertFalse(File(payloadDirectory, "recovery-state").exists())
        assertNull(backend.pendingResume())
    }

    @Test
    fun oneClickRepairRollsBackAfterTemporaryValidationFailure() {
        val root = FakeRootPort(payloadDirectory)
        val backend = backend(
            root = root,
            lookup = FakePhoneLookup(
                listOf(WirelessBluetoothDevice(ADDRESS, "Driver", connected = true)),
            ),
            candidateLinkValidator = { _, _ ->
                ProjectionRecoveryValidationFailure(
                    code = "link-validation",
                    detail = "candidate link failed",
                )
            },
        )

        val result = backend.repairController(trigger().failure.connectionMethod)

        assertTrue(result is ProjectionControllerRepairResult.Failed)
        assertFalse(File(payloadDirectory, "recovery-state").exists())
        assertFalse(root.installed)
        assertEquals("inspect-goc.sh", root.executedScripts.last())
    }

    @Test
    fun payloadAndScriptsMatchTheFrozenRecoveryContract() {
        val candidate = context.assets.open("e01-goc/gocsdk-spp-unified-v3").use {
            it.readBytes()
        }
        assertEquals(2_841_668, candidate.size)
        assertEquals(
            E01GocRecoveryBackend.CANDIDATE_SHA256,
            sha256(candidate),
        )

        val inspect = assetText("inspect-goc.sh")
        val temporary = assetText("temporary-goc.sh")
        val firmware = assetText("firmware-goc.sh")
        listOf(inspect, temporary, firmware).forEach(::assertValidShell)

        assertFalse(temporary.contains("remount"))
        assertFalse(temporary.contains("cp \"${'$'}CANDIDATE\""))
        assertTrue(temporary.contains("trap finish 0 1 2 15"))
        assertTrue(temporary.contains("write_state handoff-ready awaiting-install-claim"))
        assertTrue(firmware.contains("trap cleanup 0 1 2 15"))
        assertTrue(firmware.contains("mount -o remount,rw \"${'$'}ORIGIN\" /system"))
        assertTrue(firmware.contains("mount -o remount,ro \"${'$'}ORIGIN\" /system"))
        assertTrue(firmware.contains("write_state rolling-back \"${'$'}ERROR\""))
        assertTrue(firmware.contains("write_state completed installed-rebooting"))
        assertTrue(inspect.contains("mount_count=${'$'}count"))

        val forbidden = listOf("printf", "cat", "sed", "awk", "touch", "xargs")
        listOf(inspect, temporary, firmware).forEach { script ->
            forbidden.forEach { command ->
                assertFalse(
                    "Generated script must not use $command",
                    Regex("""(^|[\s;|&])${Regex.escape(command)}([\s;|&]|$)""")
                        .containsMatchIn(script),
                )
            }
        }
    }

    @Test
    fun parserPreservesEqualsAndMountMode() {
        val values = E01GocRecoveryBackend.parseKeyValues(
            "id=uid=0(root) gid=0(root)\nmount_source=/dev/block/system\n",
        )

        assertEquals("uid=0(root) gid=0(root)", values["id"])
        assertEquals("/dev/block/system", values["mount_source"])
        assertEquals(true, E01GocRecoveryBackend.mountReadOnly("ro,seclabel"))
        assertEquals(false, E01GocRecoveryBackend.mountReadOnly("rw,seclabel"))
        assertNull(E01GocRecoveryBackend.mountReadOnly("seclabel"))
    }

    private fun backend(
        root: FakeRootPort,
        lookup: FakePhoneLookup,
        supports: ProjectionRecoveryProtocolSupportCatalog = protocolSupports(),
        candidateLinkValidator: (
            ProjectionRecoveryProtocolSupport,
            String,
        ) -> ProjectionRecoveryValidationFailure?,
    ): E01GocRecoveryBackend =
        E01GocRecoveryBackend(
            context = context,
            protocolSupports = supports,
            recoveryAvailable = { true },
            rootBridgeFactory = { root },
            phoneLookupFactory = { lookup },
            candidateLinkValidator = candidateLinkValidator,
            sleeper = {
                root.stopTemporaryIfRequested()
                val handoff = File(payloadDirectory, "temporary-handoff")
                if (handoff.isFile) {
                    writeState("handoff-ready", "awaiting-install-claim")
                }
            },
        )

    private fun protocolSupports() =
        ProjectionRecoveryProtocolSupportCatalog(
            listOf(
                FakeProtocolSupport(
                    ProtocolId("carplay"),
                    ProjectionRecoveryChannels.ACCESSORY_CONTROL,
                ),
                FakeProtocolSupport(
                    ProtocolId("carlife"),
                    ProjectionRecoveryChannels.SERIAL_PORT,
                ),
            ),
        )

    private class FakeProtocolSupport(
        override val protocolId: ProtocolId,
        override val channel: com.geekplay.recovery.ProjectionRecoveryChannelId,
    ) : ProjectionRecoveryProtocolSupport {
        override fun validateCandidateLink(
            stream: BlockingDuplexByteStream,
        ): ProjectionRecoveryValidationFailure? = null
    }

    private fun trigger(
        protocolId: ProtocolId = ProtocolId("carplay"),
    ): ProjectionRecoveryTrigger =
        ProjectionRecoveryTrigger(
            ProjectionControllerFailure(
                connectionMethod = ConnectionMethodKey(
                    protocolId,
                    ConnectionMethodId("test"),
                ),
                point = ProjectionControllerFailurePoint.TRANSPORT_CONNECT,
                runtimeBackendId = WirelessBluetoothBackendType.PLATFORM_SPP.runtimeId,
                code = "transport-connect",
            ),
        )

    private fun assetText(name: String): String =
        context.assets.open("e01-goc/$name").bufferedReader().use { it.readText() }

    private fun assertValidShell(script: String) {
        val process = ProcessBuilder("/bin/sh", "-n").start()
        process.outputStream.bufferedWriter().use { it.write(script) }
        val error = process.errorStream.bufferedReader().use { it.readText() }
        assertEquals(error, 0, process.waitFor())
    }

    private fun writeState(state: String, detail: String) {
        File(payloadDirectory, "temporary-state").writeText(
            "state=$state\ndetail=$detail\n",
        )
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(Locale.US, it.toInt() and 0xff) }

    private inner class FakeRootPort(
        private val directory: File,
    ) : E01RootCommandPort {
        var installed = false
        private var backupRetained = false
        private var temporaryActive = false
        val executedScripts = mutableListOf<String>()
        var lastFirmwareArguments: List<String> = emptyList()

        override fun probeRoot(): E01RootBridge.Result =
            E01RootBridge.Result.Success("uid=0(root) gid=0(root)")

        override fun executeScript(
            script: File,
            arguments: List<String>,
            background: Boolean,
        ): E01RootBridge.Result {
            executedScripts += script.name
            return when (script.name) {
                "inspect-goc.sh" -> E01RootBridge.Result.Success(inspectOutput())
                "temporary-goc.sh" -> {
                    temporaryActive = true
                    writeState("ready", "candidate-listening")
                    E01RootBridge.Result.Success("")
                }
                "firmware-goc.sh" -> {
                    lastFirmwareArguments = arguments
                    if (arguments.firstOrNull() == "install") {
                        backupRetained = true
                    }
                    installed = arguments.firstOrNull() == "install"
                    File(directory, "firmware-state").writeText(
                        "action=${arguments.first()}\n" +
                            "stage=completed\n" +
                            "last_stage=completed\n" +
                            "detail=${if (installed) "installed" else "restored"}\n",
                    )
                    writeState("handed-off", "candidate-stopped")
                    E01RootBridge.Result.Success(
                        if (installed) "result=installed" else "result=restored",
                    )
                }
                else -> E01RootBridge.Result.CommandFailed(2, "unknown-script")
            }
        }

        private fun inspectOutput(): String =
            """
            id=uid=0(root) gid=0(root)
            mount_count=1
            mount_source=/dev/block/system
            mount_options=ro,seclabel,relatime
            service=running
            system_sha=${if (installed) E01GocRecoveryBackend.CANDIDATE_SHA256 else ORIGINAL_SHA}
            backup_exists=${if (installed || backupRetained) "yes" else "no"}
            backup_sha=${if (installed || backupRetained) ORIGINAL_SHA else ""}
            candidate_sha=${E01GocRecoveryBackend.CANDIDATE_SHA256}
            spp_listener=yes
            """.trimIndent()

        fun stopTemporaryIfRequested() {
            if (
                temporaryActive &&
                File(directory, "temporary-stop").isFile
            ) {
                temporaryActive = false
                writeState("restored", "system-restored")
            }
        }
    }

    private class FakePhoneLookup(
        private val devices: List<WirelessBluetoothDevice>,
    ) : GkuiConnectedPhoneLookup {
        var closed = false

        override fun connectedDevices(
            timeoutMillis: Long,
            requirement: GkuiConnectedPhoneRequirement,
        ): List<WirelessBluetoothDevice> = devices

        override fun connectedAudioProfiles(timeoutMillis: Long): GkuiAudioProfileSnapshot =
            GkuiAudioProfileSnapshot(emptySet(), emptySet())

        override fun close() {
            closed = true
        }
    }

    private companion object {
        const val ADDRESS = "AA:BB:CC:DD:EE:01"
        val ORIGINAL_SHA = "1".repeat(64)
    }
}
