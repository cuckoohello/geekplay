package com.geekplay.usage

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

    @Test
    fun firstOpenReportsTodayAndSecondProtocolWaitsForTheNextDailyBatchEvenAfterRestart() {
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

        driver.onConnectionAttempt("carplay")
        driver.onConnectionAttempt("carlife")
        rig.opportunity()
        driver = rig.statistics()
        driver.setEnabled(true)
        driver.onForeground()
        assertEquals(1, rig.uploads.size)

        rig.date = rig.date.plusDays(1)
        driver.onForeground()
        val next = rig.uploads.last()
        assertEquals(first.installId, next.installId)
        assertEquals(listOf(rig.date.minusDays(1), rig.date), next.days.map(UsageDay::date))
        assertEquals(setOf(UsageProtocol.CARPLAY, UsageProtocol.CARLIFE), next.days.first().protocols)
    }

    @Test
    fun networkRecoveryReportsEarlierAttemptsAndDoesNotContinuouslyRetryAFailedRequest() {
        val rig = Rig()
        val driver = rig.statistics()
        driver.setEnabled(true)
        driver.onForeground()
        driver.onConnectionAttempt("carlife")
        assertTrue(rig.uploads.isEmpty())

        rig.accept = false
        rig.online = true
        rig.opportunity()
        assertEquals(setOf(UsageProtocol.CARLIFE), rig.uploads.single().days.single().protocols)
        driver.onConnectionAttempt("carplay")
        driver.onConnectionAttempt("carplay")
        assertEquals(1, rig.uploads.size)

        rig.accept = true
        rig.opportunity()
        rig.opportunity()
        assertEquals(2, rig.uploads.size)
        assertEquals(setOf(UsageProtocol.CARLIFE, UsageProtocol.CARPLAY), rig.uploads.last().days.single().protocols)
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
        driver.onConnectionAttempt("carplay")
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
        driver.onConnectionAttempt("carplay")

        assertFalse(rig.path.exists())
        assertEquals(null, rig.callback)
    }

    private inner class Rig {
        val path = directory.root.resolve("usage-statistics.json")
        var date: LocalDate = LocalDate.of(2026, 12, 5)
        var online = false
        var accept = true
        var onUpload: (() -> Unit)? = null
        var callback: (() -> Unit)? = null
        val uploads = mutableListOf<UsageBatch>()

        fun opportunity() {
            assertNotNull(callback)
            callback?.invoke()
        }

        fun statistics(worker: Executor = Executor(Runnable::run), configured: Boolean = true) = UsageStatistics(
            journal = UsageJournal(path) {
                UsageDevice(2004, 22, "geely.e01.ge13.gkui", "NEUSOFT", "NEUSOFT", "E01", "GE13QJ", null, 1920, 720, 160)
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
