package com.geekplay.platform.gkui

import android.content.Context
import com.geekplay.network.WirelessBluetoothDevice
import com.geekplay.maintenance.ProjectionControllerFirmwareKind
import com.geekplay.maintenance.ProjectionControllerInspectionResult
import com.geekplay.maintenance.ProjectionControllerRepairResult
import com.geekplay.maintenance.ProjectionControllerRestoreResult
import com.geekplay.maintenance.ProjectionControllerChannels
import com.geekplay.maintenance.ProjectionControllerProtocolSupport
import com.geekplay.maintenance.ProjectionControllerProtocolSupportCatalog
import com.geekplay.maintenance.ProjectionControllerValidationFailure
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.transport.BlockingDuplexByteStream
import java.io.File
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.TimeUnit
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
class E01GocMaintenanceBackendTest {
    private lateinit var context: Context
    private lateinit var payloadDirectory: File
    private var nowNanos = 0L

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication().applicationContext
        payloadDirectory = File(context.noBackupFilesDir, "e01-goc")
        payloadDirectory.deleteRecursively()
        nowNanos = 0L
    }

    @After
    fun tearDown() {
        payloadDirectory.deleteRecursively()
    }

    @Test
    fun temporaryTestWaitsForPhoneAudioProfilesBeforeValidatingTheCandidate() {
        val root = FakeRootPort(payloadDirectory)
        val lookup = SequencedPhoneLookup(
            ArrayDeque(
                listOf(
                    listOf(WirelessBluetoothDevice(ADDRESS, "Driver", connected = true)),
                    emptyList(),
                    listOf(WirelessBluetoothDevice(ADDRESS, "Driver", connected = true)),
                ),
            ),
        )
        var phonePresentDuringValidation = false
        val backend = E01GocMaintenanceBackend(
            context = context,
            protocolSupports = protocolSupports(),
            maintenanceAvailable = { true },
            rootBridgeFactory = { root },
            phoneLookupFactory = { lookup },
            candidateLinkValidator = { _, _ ->
                phonePresentDuringValidation = lookup.lastDevices.any {
                    it.address == ADDRESS
                }
                null
            },
            sleeper = { millis ->
                nowNanos += TimeUnit.MILLISECONDS.toNanos(millis)
                root.stopTemporaryIfRequested()
                val handoff = File(payloadDirectory, "temporary-handoff")
                if (handoff.isFile) {
                    writeState("handoff-ready", "awaiting-install-claim")
                }
            },
            nanoTime = { nowNanos },
        )

        assertTrue(backend.repairController(method()) is ProjectionControllerRepairResult.Repaired)
        assertTrue(phonePresentDuringValidation)
    }

    @Test
    fun repairRejectsAnAlreadyInstalledCandidateBeforePhoneLookup() {
        val root = FakeRootPort(payloadDirectory).apply {
            installed = true
        }
        var lookupCreated = false
        val backend = E01GocMaintenanceBackend(
            context = context,
            protocolSupports = protocolSupports(),
            maintenanceAvailable = { true },
            rootBridgeFactory = { root },
            phoneLookupFactory = {
                lookupCreated = true
                FakePhoneLookup(emptyList())
            },
            candidateLinkValidator = { _, _ -> null },
            sleeper = {},
            nanoTime = { nowNanos },
        )

        val result = backend.repairController(method())

        assertTrue(result is ProjectionControllerRepairResult.Failed)
        assertFalse(lookupCreated)
    }

    @Test
    fun temporaryTestValidatesAsSoonAsThePhoneIsVisible() {
        val root = FakeRootPort(payloadDirectory)
        val lookup = SequencedPhoneLookup(
            ArrayDeque(
                listOf(
                    listOf(WirelessBluetoothDevice(ADDRESS, "Driver", connected = true)),
                    emptyList(),
                    listOf(WirelessBluetoothDevice(ADDRESS, "Driver", connected = true)),
                ),
            ),
        )
        var validationAtMillis = -1L
        val backend = backend(
            root = root,
            lookup = lookup,
            candidateLinkValidator = { _, _ ->
                validationAtMillis = TimeUnit.NANOSECONDS.toMillis(nowNanos)
                null
            },
        )

        val result = backend.repairController(method())
        assertTrue(result.toString(), result is ProjectionControllerRepairResult.Repaired)
        assertTrue(validationAtMillis in 0..1_000)
    }

    @Test
    fun temporaryTestRetriesAnEarlyValidationFailureUntilItSucceeds() {
        val root = FakeRootPort(payloadDirectory)
        val lookup = FakePhoneLookup(
            listOf(WirelessBluetoothDevice(ADDRESS, "Driver", connected = true)),
        )
        var attempts = 0
        var firstAttemptAtMillis = -1L
        var secondAttemptAtMillis = -1L
        val backend = backend(
            root = root,
            lookup = lookup,
            candidateLinkValidator = { _, _ ->
                attempts += 1
                if (attempts == 1) {
                    firstAttemptAtMillis = TimeUnit.NANOSECONDS.toMillis(nowNanos)
                    ProjectionControllerValidationFailure(
                        code = "early-link-validation",
                        detail = "the GOC daemon has not retried the phone yet",
                    )
                } else {
                    secondAttemptAtMillis = TimeUnit.NANOSECONDS.toMillis(nowNanos)
                    null
                }
            },
        )

        assertTrue(backend.repairController(method()) is ProjectionControllerRepairResult.Repaired)
        assertEquals(2, attempts)
        assertTrue(firstAttemptAtMillis in 0..1_000)
        assertTrue(secondAttemptAtMillis >= 5_000)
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
            listOf("restore", E01GocMaintenanceBackend.CANDIDATE_SHA256),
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

        val result = backend.repairController(method())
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
        assertFalse(File(payloadDirectory, "maintenance-state").exists())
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
                ProjectionControllerValidationFailure(
                    code = "link-validation",
                    detail = "candidate link failed",
                )
            },
        )

        val result = backend.repairController(method())

        assertTrue(result is ProjectionControllerRepairResult.Failed)
        assertFalse(File(payloadDirectory, "maintenance-state").exists())
        assertFalse(root.installed)
        assertEquals("inspect-goc.sh", root.executedScripts.last())
    }

    @Test
    fun directReplacementDoesNotLookUpThePhone() {
        val root = FakeRootPort(payloadDirectory)
        var lookupCreated = false
        val backend = E01GocMaintenanceBackend(
            context = context,
            protocolSupports = protocolSupports(),
            maintenanceAvailable = { true },
            rootBridgeFactory = { root },
            phoneLookupFactory = {
                lookupCreated = true
                FakePhoneLookup(emptyList())
            },
            candidateLinkValidator = { _, _ ->
                error("Direct replacement must not validate a phone link")
            },
            sleeper = {},
            nanoTime = { nowNanos },
        )

        val result = backend.replaceControllerDirectly()
        val snapshot = (result as ProjectionControllerRepairResult.Repaired).snapshot

        assertFalse(lookupCreated)
        assertEquals(
            listOf("install", ORIGINAL_SHA, "standard"),
            root.lastFirmwareArguments,
        )
        assertEquals(ProjectionControllerFirmwareKind.MANAGED, snapshot.firmwareKind)
        assertFalse(File(payloadDirectory, "maintenance-state").exists())
    }

    @Test
    fun rebootRequiredInstallClearsThePendingOperationSoMaintenanceStaysAvailable() {
        val root = FakeRootPort(payloadDirectory).apply {
            rebootOnInstall = true
        }
        val backend = backend(
            root = root,
            lookup = FakePhoneLookup(
                listOf(WirelessBluetoothDevice(ADDRESS, "Driver", connected = true)),
            ),
            candidateLinkValidator = { _, _ -> null },
        )

        val result = backend.repairController(method())

        assertEquals(
            "reboot-required",
            (result as ProjectionControllerRepairResult.Failed).failure.code,
        )
        assertFalse(File(payloadDirectory, "maintenance-state").exists())
        val snapshot =
            (backend.inspectController() as ProjectionControllerInspectionResult.Ready).snapshot
        assertFalse(snapshot.operationPending)
        assertTrue(snapshot.canRestoreOriginal)
    }

    @Test
    fun inspectionClearsAStaleOperationWhenTheControllerIsStable() {
        val root = FakeRootPort(payloadDirectory).apply {
            installed = true
        }
        val backend = backend(
            root = root,
            lookup = FakePhoneLookup(emptyList()),
            candidateLinkValidator = { _, _ -> null },
        )
        writeOperationState()

        val snapshot =
            (backend.inspectController() as ProjectionControllerInspectionResult.Ready).snapshot

        assertFalse(snapshot.operationPending)
        assertFalse(File(payloadDirectory, "maintenance-state").exists())
    }

    @Test
    fun inspectionKeepsTheOperationWhenTheControllerIsNotStable() {
        val root = FakeRootPort(payloadDirectory).apply {
            installed = true
            serviceState = "stopped"
        }
        val backend = backend(
            root = root,
            lookup = FakePhoneLookup(emptyList()),
            candidateLinkValidator = { _, _ -> null },
        )
        writeOperationState()

        val snapshot =
            (backend.inspectController() as ProjectionControllerInspectionResult.Ready).snapshot

        assertTrue(snapshot.operationPending)
        assertTrue(File(payloadDirectory, "maintenance-state").exists())
    }

    @Test
    fun payloadAndScriptsMatchTheFrozenMaintenanceContract() {
        val candidate = context.assets.open("e01-goc/gocsdk-spp-unified-v3").use {
            it.readBytes()
        }
        assertEquals(2_841_668, candidate.size)
        assertEquals(
            E01GocMaintenanceBackend.CANDIDATE_SHA256,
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
        assertTrue(firmware.contains("rm -f \"${'$'}BASE/maintenance-state\""))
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
        val values = E01GocMaintenanceBackend.parseKeyValues(
            "id=uid=0(root) gid=0(root)\nmount_source=/dev/block/system\n",
        )

        assertEquals("uid=0(root) gid=0(root)", values["id"])
        assertEquals("/dev/block/system", values["mount_source"])
        assertEquals(true, E01GocMaintenanceBackend.mountReadOnly("ro,seclabel"))
        assertEquals(false, E01GocMaintenanceBackend.mountReadOnly("rw,seclabel"))
        assertNull(E01GocMaintenanceBackend.mountReadOnly("seclabel"))
    }

    private fun backend(
        root: FakeRootPort,
        lookup: GkuiConnectedPhoneLookup,
        supports: ProjectionControllerProtocolSupportCatalog = protocolSupports(),
        candidateLinkValidator: (
            ProjectionControllerProtocolSupport,
            String,
        ) -> ProjectionControllerValidationFailure?,
    ): E01GocMaintenanceBackend =
        E01GocMaintenanceBackend(
            context = context,
            protocolSupports = supports,
            maintenanceAvailable = { true },
            rootBridgeFactory = { root },
            phoneLookupFactory = { lookup },
            candidateLinkValidator = candidateLinkValidator,
            sleeper = { millis ->
                nowNanos += TimeUnit.MILLISECONDS.toNanos(millis)
                root.stopTemporaryIfRequested()
                val handoff = File(payloadDirectory, "temporary-handoff")
                if (handoff.isFile) {
                    writeState("handoff-ready", "awaiting-install-claim")
                }
            },
            nanoTime = { nowNanos },
        )

    private fun protocolSupports() =
        ProjectionControllerProtocolSupportCatalog(
            listOf(
                FakeProtocolSupport(
                    ProtocolId("carplay"),
                    ProjectionControllerChannels.ACCESSORY_CONTROL,
                ),
                FakeProtocolSupport(
                    ProtocolId("carlife"),
                    ProjectionControllerChannels.SERIAL_PORT,
                ),
            ),
        )

    private class FakeProtocolSupport(
        override val protocolId: ProtocolId,
        override val channel: com.geekplay.maintenance.ProjectionControllerChannelId,
    ) : ProjectionControllerProtocolSupport {
        override fun validateCandidateLink(
            stream: BlockingDuplexByteStream,
        ): ProjectionControllerValidationFailure? = null
    }

    private fun method(
        protocolId: ProtocolId = ProtocolId("carplay"),
    ): ConnectionMethodKey =
        ConnectionMethodKey(
            protocolId,
            ConnectionMethodId("test"),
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

    private fun writeOperationState() {
        payloadDirectory.mkdirs()
        File(payloadDirectory, "maintenance-state").writeText(
            """
            operation_id=test-operation
            target_address=$ADDRESS
            expected_system_sha=$ORIGINAL_SHA
            stage=handoff-ready
            source_protocol=carplay
            source_method=test
            """.trimIndent() + "\n",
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
        var rebootOnInstall = false
        var serviceState = "running"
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
                    val install = arguments.firstOrNull() == "install"
                    if (install) {
                        backupRetained = true
                    }
                    installed = install
                    val detail = when {
                        install && rebootOnInstall -> "installed-rebooting"
                        install -> "installed"
                        else -> "restored"
                    }
                    File(directory, "firmware-state").writeText(
                        "action=${arguments.first()}\n" +
                            "stage=completed\n" +
                            "last_stage=completed\n" +
                            "detail=$detail\n",
                    )
                    writeState("handed-off", "candidate-stopped")
                    if (install && rebootOnInstall) {
                        E01RootBridge.Result.TransactionFailed("reboot")
                    } else {
                        E01RootBridge.Result.Success(
                            if (install) "result=installed" else "result=restored",
                        )
                    }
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
            service=$serviceState
            system_sha=${if (installed) E01GocMaintenanceBackend.CANDIDATE_SHA256 else ORIGINAL_SHA}
            backup_exists=${if (installed || backupRetained) "yes" else "no"}
            backup_sha=${if (installed || backupRetained) ORIGINAL_SHA else ""}
            candidate_sha=${E01GocMaintenanceBackend.CANDIDATE_SHA256}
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

    private class SequencedPhoneLookup(
        private val responses: ArrayDeque<List<WirelessBluetoothDevice>>,
    ) : GkuiConnectedPhoneLookup {
        var lastDevices: List<WirelessBluetoothDevice> = emptyList()
            private set

        override fun connectedDevices(
            timeoutMillis: Long,
            requirement: GkuiConnectedPhoneRequirement,
        ): List<WirelessBluetoothDevice> {
            if (responses.isNotEmpty()) lastDevices = responses.removeFirst()
            return lastDevices
        }

        override fun connectedAudioProfiles(timeoutMillis: Long): GkuiAudioProfileSnapshot =
            GkuiAudioProfileSnapshot(emptySet(), emptySet())

        override fun close() = Unit
    }

    private companion object {
        const val ADDRESS = "AA:BB:CC:DD:EE:01"
        val ORIGINAL_SHA = "1".repeat(64)
    }
}
