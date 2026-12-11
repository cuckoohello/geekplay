package com.geekplay

import android.content.Intent
import androidx.activity.ComponentActivity
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProjectionProblem
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.ui.host.HostCommandCallbacks
import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.HostUiCallbacks
import com.geekplay.ui.host.HostUiState
import com.geekplay.ui.host.HostVideoOutput
import com.geekplay.usage.UsageBatch
import com.geekplay.usage.UsageBackend
import com.geekplay.usage.UsageConnection
import com.geekplay.usage.UsageDevice
import com.geekplay.usage.UsageFailureContext
import com.geekplay.usage.UsageJournal
import com.geekplay.usage.UsageMethod
import com.geekplay.usage.UsageNetworkMode
import com.geekplay.usage.UsageProtocol
import com.geekplay.usage.UsageStatistics
import com.geekplay.usage.UsageTrigger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.Closeable
import java.time.LocalDate
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = ProjectionHostApplication::class)
class UsageStatisticsIntegrationTest {
    @get:Rule val directory = TemporaryFolder()

    @Test
    fun hostStoreRecordsConnectedAndFailedAttemptsWithMethodAndFailureCode() {
        val uploads = mutableListOf<UsageBatch>()
        val statistics = UsageStatistics(
            journal = UsageJournal(directory.root.resolve("usage.json")) {
                UsageDevice(2004, 28, null, null, null, null, null, null, null, null, null)
            },
            today = { LocalDate.of(2026, 12, 10) },
            worker = Executor(Runnable::run),
            canTryNetwork = { true },
            observeNetwork = { Closeable {} },
            upload = { batch, _ -> uploads += batch; true },
        )
        statistics.setEnabled(true)

        val lifecycle = Robolectric.buildActivity(ComponentActivity::class.java).create()
        val activity = lifecycle.get()
        val composition = (RuntimeEnvironment.getApplication() as ProjectionHostApplication).hostComposition()
        HostStore(activity, composition.copy(usageStatistics = statistics)).use { store ->
            val protocol = ProtocolId("carlife")
            val method = ConnectionMethodKey(protocol, ConnectionMethodId("wifi-direct"))
            store.mount(object : HostProtocolCoordinator {
                override val protocolId = protocol
                override fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?) = Unit
                override fun onCreate(intent: Intent) = Unit
                override fun canExitApplication() = true
                override fun exitApplication() = Unit
                override fun close() = Unit
            })
            lifecycle.start().resume()
            val settings = HostSettingsUiState(
                productIdentity = store.productIdentity,
                draft = testProductSettings(),
                availableHotspotModes = listOf(WirelessHotspotMode.WIFI_P2P),
                hotspotSummary = "Stopped",
                manualHotspotError = null,
                appVersionName = "test",
                canExitApplication = true,
            )
            val callbacks = HostUiCallbacks(
                onTouch = { _, _ -> false },
                onOpenSettings = {},
                onRetryConnection = {},
                onLayoutSizeChanged = { _, _ -> },
                commands = HostCommandCallbacks({}, {}, {}, {}, {}),
            )
            val ui = store.mountHostUi(settings, HostVideoOutput.TEXTURE, callbacks)
            activity.setContentView(ui.root)
            fun render(
                phase: HostConnectionPhase,
                problem: ProjectionProblem? = null,
                activeMethod: ConnectionMethodKey? = method,
            ) {
                store.renderHostUi {
                    HostUiState(
                        settingsOpen = false,
                        debugLogsEnabled = false,
                        projection = testProductSettings().projection,
                        connection = HostConnectionUiState(
                            phase = phase,
                            activeMethod = activeMethod,
                            failedMethod = method.takeIf { phase == HostConnectionPhase.FAILED },
                            problem = problem,
                            connectEnabled = phase == HostConnectionPhase.IDLE,
                            disconnectEnabled = phase != HostConnectionPhase.IDLE,
                        ),
                    )
                }
            }

            store.recordProjectionAttempt(
                protocol,
                ConnectionMethodKind.WIRELESS,
                UsageTrigger.USER,
                UsageNetworkMode.LOCAL_ONLY_HOTSPOT,
            )
            render(HostConnectionPhase.CONNECTING)
            render(HostConnectionPhase.CONNECTED)
            assertEquals(
                UsageConnection(
                    UsageProtocol.CARLIFE,
                    UsageMethod.WIRELESS,
                    trigger = UsageTrigger.USER,
                    networkMode = UsageNetworkMode.LOCAL_ONLY_HOTSPOT,
                    attempts = 1,
                    successes = 1,
                ),
                uploads.last().days.single().connections.single(),
            )

            store.recordProjectionAttempt(
                protocol,
                ConnectionMethodKind.WIRELESS,
                UsageTrigger.USER,
                UsageNetworkMode.LOCAL_ONLY_HOTSPOT,
            )
            render(HostConnectionPhase.CONNECTING)
            render(
                HostConnectionPhase.FAILED,
                ProjectionProblem(
                    protocol,
                    ProjectionProblemCategory.NETWORK,
                    "network.cl-113",
                    retryable = true,
                ),
            )
            assertEquals(
                UsageConnection(
                    UsageProtocol.CARLIFE,
                    UsageMethod.WIRELESS,
                    trigger = UsageTrigger.USER,
                    networkMode = UsageNetworkMode.LOCAL_ONLY_HOTSPOT,
                    attempts = 2,
                    successes = 1,
                    failures = 1,
                    failureCodes = mapOf("carlife.network.cl-113" to 1),
                ),
                uploads.last().days.single().connections.single(),
            )
            assertEquals(
                UsageFailureContext(
                    UsageProtocol.CARLIFE,
                    UsageMethod.WIRELESS,
                    UsageTrigger.USER,
                    UsageNetworkMode.LOCAL_ONLY_HOTSPOT,
                    UsageBackend.UNSPECIFIED,
                    "carlife.network.cl-113",
                    1,
                ),
                uploads.last().days.single().failureContexts.single(),
            )

            store.recordProjectionAttempt(
                protocol,
                ConnectionMethodKind.WIRELESS,
                UsageTrigger.USER,
                UsageNetworkMode.LOCAL_ONLY_HOTSPOT,
            )
            render(HostConnectionPhase.CONNECTING)
            render(HostConnectionPhase.STOPPING)
            assertEquals(
                UsageConnection(
                    UsageProtocol.CARLIFE,
                    UsageMethod.WIRELESS,
                    trigger = UsageTrigger.USER,
                    networkMode = UsageNetworkMode.LOCAL_ONLY_HOTSPOT,
                    attempts = 3,
                    successes = 1,
                    failures = 1,
                    canceled = 1,
                    failureCodes = mapOf("carlife.network.cl-113" to 1),
                ),
                uploads.last().days.single().connections.single(),
            )

            // A transient idle render during startup must not lose the success.
            store.recordProjectionAttempt(
                protocol,
                ConnectionMethodKind.WIRELESS,
                UsageTrigger.USER,
                UsageNetworkMode.LOCAL_ONLY_HOTSPOT,
            )
            render(HostConnectionPhase.CONNECTING)
            render(HostConnectionPhase.IDLE, activeMethod = null)
            render(HostConnectionPhase.CONNECTED)
            assertEquals(
                UsageConnection(
                    UsageProtocol.CARLIFE,
                    UsageMethod.WIRELESS,
                    trigger = UsageTrigger.USER,
                    networkMode = UsageNetworkMode.LOCAL_ONLY_HOTSPOT,
                    attempts = 4,
                    successes = 2,
                    failures = 1,
                    canceled = 1,
                    failureCodes = mapOf("carlife.network.cl-113" to 1),
                ),
                uploads.last().days.single().connections.single(),
            )
        }
        lifecycle.pause().stop().destroy()
    }
}
