package com.geekplay.usage

import com.geekplay.projection.ConnectionMethodKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.Closeable
import java.time.LocalDate
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28], application = android.app.Application::class)
class UsageStatisticsTest {
    @get:Rule val directory = TemporaryFolder()
    private val user = UsageTrigger.USER
    private val usbMode = UsageNetworkMode.USB
    private val wirelessMode = UsageNetworkMode.LOCAL_ONLY_HOTSPOT
    private val hotspotBackend = UsageBackend.LOCAL_ONLY_HOTSPOT

    @Test
    fun recordsAttemptsResultsMethodsAndFailureCodes() {
        val rig = Rig()
        val driver = rig.statistics()
        driver.setEnabled(true)
        driver.onForeground()
        driver.onConnectionAttempt("carplay", ConnectionMethodKind.USB, user, usbMode)
        driver.onConnectionSuccess("carplay", ConnectionMethodKind.USB, user, usbMode)
        driver.onConnectionAttempt("carlife", ConnectionMethodKind.WIRELESS, user, wirelessMode)
        driver.onConnectionFailure(
            "carlife",
            ConnectionMethodKind.WIRELESS,
            user,
            wirelessMode,
            hotspotBackend,
            "carlife.network.cl-113",
        )
        rig.online = true
        rig.opportunity()

        val day = rig.uploads.single().days.single()
        assertEquals(setOf(UsageProtocol.CARPLAY, UsageProtocol.CARLIFE), day.protocols)
        assertEquals(
            UsageConnection(
                UsageProtocol.CARPLAY,
                UsageMethod.USB,
                trigger = user,
                networkMode = usbMode,
                attempts = 1,
                successes = 1,
            ),
            day.connections.single { it.protocol == UsageProtocol.CARPLAY },
        )
        assertEquals(
            UsageConnection(
                UsageProtocol.CARLIFE,
                UsageMethod.WIRELESS,
                trigger = user,
                networkMode = wirelessMode,
                attempts = 1,
                failures = 1,
                failureCodes = mapOf("carlife.network.cl-113" to 1),
            ),
            day.connections.single { it.protocol == UsageProtocol.CARLIFE },
        )
        assertEquals(
            UsageFailureContext(
                UsageProtocol.CARLIFE,
                UsageMethod.WIRELESS,
                user,
                wirelessMode,
                hotspotBackend,
                "carlife.network.cl-113",
                1,
            ),
            day.failureContexts.single(),
        )
    }

    @Test
    fun recordsCanceledAttemptsSeparatelyFromFailures() {
        val rig = Rig()
        val driver = rig.statistics()
        driver.setEnabled(true)
        driver.onForeground()
        driver.onConnectionAttempt("carlife", ConnectionMethodKind.WIRELESS, user, wirelessMode)
        driver.onConnectionCanceled("carlife", ConnectionMethodKind.WIRELESS, user, wirelessMode)
        rig.online = true
        rig.opportunity()

        val connection = rig.uploads.single().days.single().connections.single()
        assertEquals(1, connection.attempts)
        assertEquals(0, connection.successes)
        assertEquals(0, connection.failures)
        assertEquals(1, connection.canceled)
        assertTrue(connection.failureCodes.isEmpty())
    }

    @Test
    fun terminalWithoutAttemptAddsCapacityInsteadOfProducingAnInvalidBatch() {
        val date = LocalDate.of(2026, 12, 5)
        val journal = UsageJournal(directory.root.resolve("usage.json")) {
            UsageDevice(2004, 22, null, null, null, null, null, null, null, null, null)
        }
        journal.recordActivity(date)
        journal.recordSuccess(date, UsageProtocol.CARLIFE, UsageMethod.WIRELESS, user, wirelessMode)

        val connection = journal.pending(date)!!.days.single().connections.single()
        assertEquals(1, connection.attempts)
        assertEquals(1, connection.successes)
    }

    @Test
    fun sameDayChangesUploadAgainWithoutRepeatingAnUnchangedSnapshot() {
        val rig = Rig()
        rig.online = true
        val driver = rig.statistics()
        driver.setEnabled(true)
        driver.onForeground()
        assertEquals(1, rig.uploads.size)

        driver.onConnectionAttempt("carplay", ConnectionMethodKind.USB, user, usbMode)
        assertEquals(2, rig.uploads.size)
        driver.onConnectionSuccess("carplay", ConnectionMethodKind.USB, user, usbMode)
        assertEquals(3, rig.uploads.size)
        driver.onConnectionAttempt("carlife", ConnectionMethodKind.WIRELESS, user, wirelessMode)
        assertEquals(4, rig.uploads.size)
        driver.onConnectionFailure(
            "carlife",
            ConnectionMethodKind.WIRELESS,
            user,
            wirelessMode,
            hotspotBackend,
            "carlife.network.cl-113",
        )
        assertEquals(5, rig.uploads.size)

        driver.onForeground()
        assertEquals(5, rig.uploads.size)
        val day = rig.uploads.last().days.single()
        assertEquals(
            UsageConnection(
                UsageProtocol.CARLIFE,
                UsageMethod.WIRELESS,
                trigger = user,
                networkMode = wirelessMode,
                attempts = 1,
                failures = 1,
                failureCodes = mapOf("carlife.network.cl-113" to 1),
            ),
            day.connections.single { it.protocol == UsageProtocol.CARLIFE },
        )
    }

    @Test
    fun sameDayVersionChangeRefreshesTheSnapshotAndUploadsAgain() {
        val rig = Rig()
        rig.online = true
        val driver = rig.statistics()
        driver.setEnabled(true)
        driver.onForeground()
        driver.onConnectionAttempt("carplay", ConnectionMethodKind.USB, user, usbMode)
        assertEquals(2, rig.uploads.size)

        rig.versionCode = 2010
        driver.onForeground()
        assertEquals(3, rig.uploads.size)
        val day = rig.uploads.last().days.single()
        assertEquals(2010, day.device.versionCode)
        assertEquals(setOf(UsageProtocol.CARPLAY), day.protocols)
        assertEquals(1, day.connections.single().attempts)

        driver.onForeground()
        assertEquals(3, rig.uploads.size)
    }

    @Test
    fun firstOpenReportsTodayAndKeepsTheInstallationIdAcrossRestart() {
        val rig = Rig()
        rig.online = true
        var driver = rig.statistics()
        driver.setEnabled(true)
        driver.onForeground()
        val first = rig.uploads.single()
        UUID.fromString(first.installId)
        assertEquals(rig.date, first.days.single().date)
        assertTrue(first.days.single().protocols.isEmpty())
        val payload = first.toJson().getJSONArray("days").getJSONObject(0)
        assertEquals("geely.e01.ge13.gkui", payload.getString("profileId"))
        assertEquals("E01", payload.getString("model"))
        assertEquals("GE13QJ", payload.getString("device"))

        driver.onConnectionAttempt("carplay", ConnectionMethodKind.USB, user, usbMode)
        driver.onConnectionAttempt("carlife", ConnectionMethodKind.WIRELESS, user, wirelessMode)
        assertEquals(3, rig.uploads.size)
        driver = rig.statistics()
        driver.setEnabled(true)
        driver.onForeground()
        assertEquals(3, rig.uploads.size)

        rig.date = rig.date.plusDays(1)
        driver.onForeground()
        val next = rig.uploads.last()
        assertEquals(first.installId, next.installId)
        assertEquals(4, rig.uploads.size)
        assertEquals(listOf(rig.date), next.days.map(UsageDay::date))
        assertTrue(next.days.single().protocols.isEmpty())
    }

    @Test
    fun networkRecoveryReportsEarlierAttemptsAndDoesNotContinuouslyRetryAFailedRequest() {
        val rig = Rig()
        val driver = rig.statistics()
        driver.setEnabled(true)
        driver.onForeground()
        driver.onConnectionAttempt("carlife", ConnectionMethodKind.WIRELESS, user, wirelessMode)
        assertTrue(rig.uploads.isEmpty())

        rig.accept = false
        rig.online = true
        rig.opportunity()
        assertEquals(
            setOf(UsageProtocol.CARLIFE),
            rig.uploads.single().days.single().protocols,
        )
        driver.onConnectionAttempt("carplay", ConnectionMethodKind.USB, user, usbMode)
        driver.onConnectionAttempt("carplay", ConnectionMethodKind.USB, user, usbMode)
        assertEquals(3, rig.uploads.size)

        rig.accept = true
        rig.opportunity()
        rig.opportunity()
        assertEquals(4, rig.uploads.size)
        assertEquals(
            setOf(UsageProtocol.CARLIFE, UsageProtocol.CARPLAY),
            rig.uploads.last().days.single().protocols,
        )
    }

    @Test
    fun networkRecoveryDuringAnUnsuccessfulUploadIsNotLost() {
        val rig = Rig().apply { online = true; accept = false }
        val driver = rig.statistics()
        rig.onUpload = {
            rig.onUpload = null
            rig.accept = true
            rig.opportunity()
            rig.opportunity()
        }
        driver.setEnabled(true)
        driver.onForeground()
        assertEquals(2, rig.uploads.size)
        assertEquals(rig.uploads.first(), rig.uploads.last())
        rig.opportunity()
        assertEquals(2, rig.uploads.size)
    }

    @Test
    fun aHeadUnitClockThatHasNotYetBeenSetDoesNotPoisonLaterBatches() {
        val rig = Rig()
        val actualDay = rig.date
        rig.date = LocalDate.ofEpochDay(0)
        val driver = rig.statistics()
        driver.setEnabled(true)
        driver.onForeground()
        rig.date = actualDay
        rig.online = true
        driver.onForeground()

        assertEquals(listOf(actualDay), rig.uploads.single().days.map(UsageDay::date))
    }

    @Test
    fun offlineCacheKeepsSevenActiveDatesEvenAcrossSeveralWeeks() {
        val rig = Rig()
        var driver = rig.statistics()
        driver.setEnabled(true)
        val activeDays = (0..7).map { rig.date.plusDays(it * 9L) }
        activeDays.forEach { date ->
            rig.date = date
            driver.onForeground()
        }
        rig.date = rig.date.plusDays(21)
        driver = rig.statistics()
        driver.setEnabled(true)
        driver.onForeground()
        rig.online = true
        rig.opportunity()

        assertEquals(activeDays.takeLast(6) + rig.date, rig.uploads.single().days.map(UsageDay::date))
    }

    @Test
    fun disablingDiscardsQueuedAndUnsentUsageButKeepsTheInstallationId() {
        val rig = Rig()
        val tasks = ArrayDeque<Runnable>()
        val driver = rig.statistics(Executor { tasks.add(it) })
        fun drain() { while (tasks.isNotEmpty()) tasks.removeFirst().run() }
        rig.online = true
        driver.setEnabled(true)
        driver.onForeground()
        drain()
        val firstId = rig.uploads.single().installId
        rig.date = rig.date.plusDays(1)
        rig.online = false
        driver.onForeground()
        driver.onConnectionAttempt("carplay", ConnectionMethodKind.USB, user, usbMode)
        drain()

        val oldObserver = rig.callback
        rig.online = true
        rig.opportunity()
        driver.setEnabled(false)
        assertEquals(null, rig.callback)
        oldObserver?.invoke()
        drain()
        assertEquals(1, rig.uploads.size)

        driver.setEnabled(true)
        driver.onForeground()
        drain()
        assertEquals(firstId, rig.uploads.last().installId)
        assertEquals(listOf(rig.date), rig.uploads.last().days.map(UsageDay::date))
        assertTrue(rig.uploads.last().days.single().protocols.isEmpty())
    }

    @Test
    fun unconfiguredBuildNeitherCollectsNorObservesTheNetwork() {
        val rig = Rig()
        val driver = rig.statistics(configured = false)
        driver.setEnabled(true)
        driver.onForeground()
        driver.onConnectionAttempt("carplay", ConnectionMethodKind.USB, user, usbMode)

        assertFalse(rig.path.exists())
        assertEquals(null, rig.callback)
    }

    @Test
    fun journalFromBeforeConnectionResultsStillUploadsProtocolOnlyDays() {
        val rig = Rig()
        rig.path.writeText(
            """{"installId":"16732465-709b-4aac-b7f9-6d6babcf77df","lastUploadDay":null,"days":[
               {"date":"2026-12-05","protocols":["carplay"],"versionCode":2004,"androidApi":22,"pending":true}
            ]}""".trimIndent(),
        )
        rig.online = true
        val driver = rig.statistics()
        driver.setEnabled(true)
        driver.onForeground()

        val day = rig.uploads.single().days.single()
        assertEquals(setOf(UsageProtocol.CARPLAY), day.protocols)
        assertTrue(day.connections.isEmpty())
    }

    private inner class Rig {
        val path = directory.root.resolve("usage-statistics.json")
        var date: LocalDate = LocalDate.of(2026, 12, 5)
        var online = false
        var accept = true
        var onUpload: (() -> Unit)? = null
        var callback: (() -> Unit)? = null
        var versionCode = 2004
        val uploads = mutableListOf<UsageBatch>()

        fun opportunity() {
            assertNotNull(callback)
            callback?.invoke()
        }

        fun statistics(worker: Executor = Executor(Runnable::run), configured: Boolean = true) = UsageStatistics(
            journal = UsageJournal(path) {
                UsageDevice(versionCode, 22, "geely.e01.ge13.gkui", "NEUSOFT", "NEUSOFT", "E01", "GE13QJ", null, 1920, 720, 160)
            },
            today = { date },
            worker = worker,
            canTryNetwork = { online },
            observeNetwork = { observer ->
                callback = observer
                Closeable { callback = null }
            },
            upload = if (configured) { batch, allowed ->
                assertTrue(allowed())
                uploads += batch
                accept.also { onUpload?.invoke() }
            } else null,
        )
    }
}
