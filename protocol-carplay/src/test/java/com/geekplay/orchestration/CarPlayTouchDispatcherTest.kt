package com.geekplay.orchestration

import com.geekplay.airplay.AirPlayContact
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayTouchDispatcherTest {
    @Test
    fun coordinateUpdatesCollapseButGestureBoundariesStayOrdered() {
        val sent = LinkedBlockingQueue<List<AirPlayContact>>()
        val firstSendStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val dispatcher = CarPlayTouchDispatcher(
            send = { _, contacts ->
                if (firstSendStarted.count == 1L) {
                    firstSendStarted.countDown()
                    assertTrue(releaseFirst.await(5, TimeUnit.SECONDS))
                }
                sent.put(contacts)
            },
        )
        val target = Any()

        assertTrue(dispatcher.submit(target, contacts(0.1, down = true)))
        assertTrue(firstSendStarted.await(5, TimeUnit.SECONDS))
        assertTrue(dispatcher.submit(target, contacts(0.2, down = true)))
        assertTrue(dispatcher.submit(target, contacts(0.3, down = true)))
        assertTrue(dispatcher.submit(target, contacts(0.3, down = false)))
        releaseFirst.countDown()

        assertEquals(0.1, sent.take().single().x, 0.0)
        assertEquals(0.3, sent.take().single().x, 0.0)
        assertFalse(sent.take().single().down)
        dispatcher.close()
    }

    @Test
    fun topologyAndSessionChangesNeverCoalesce() {
        val sent = LinkedBlockingQueue<Pair<Any, List<AirPlayContact>>>()
        val dispatcher = CarPlayTouchDispatcher(
            send = { target, contacts -> sent.put(target to contacts) },
        )
        val first = Any()
        val second = Any()

        assertTrue(dispatcher.submit(first, contacts(0.1, down = true)))
        assertTrue(
            dispatcher.submit(
                first,
                listOf(
                    AirPlayContact(0, 0.2, 0.2, true),
                    AirPlayContact(1, 0.8, 0.8, true),
                ),
            ),
        )
        assertTrue(dispatcher.submit(second, contacts(0.5, down = true)))

        assertTrue(sent.take().first === first)
        assertEquals(2, sent.take().second.size)
        assertTrue(sent.take().first === second)
        dispatcher.close()
        assertFalse(dispatcher.submit(second, contacts(0.6, down = true)))
    }

    @Test
    fun liftedContactsSeparateConsecutiveGesturesWithTheSameTopology() {
        val sent = LinkedBlockingQueue<List<AirPlayContact>>()
        val firstSendStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val dispatcher = CarPlayTouchDispatcher(
            send = { _, contacts ->
                if (firstSendStarted.count == 1L) {
                    firstSendStarted.countDown()
                    assertTrue(releaseFirst.await(5, TimeUnit.SECONDS))
                }
                sent.put(contacts)
            },
        )
        val target = Any()

        assertTrue(dispatcher.submit(target, contacts(0.1, down = true)))
        assertTrue(firstSendStarted.await(5, TimeUnit.SECONDS))
        assertTrue(dispatcher.submit(target, contacts(0.2, down = true)))
        assertTrue(dispatcher.submit(target, contacts(0.2, down = false)))
        assertTrue(dispatcher.submit(target, contacts(0.8, down = true)))
        releaseFirst.countDown()

        assertEquals(0.1, sent.take().single().x, 0.0)
        assertEquals(0.2, sent.take().single().x, 0.0)
        assertFalse(sent.take().single().down)
        assertEquals(0.8, sent.take().single().x, 0.0)
        dispatcher.close()
    }

    private fun contacts(x: Double, down: Boolean): List<AirPlayContact> =
        listOf(AirPlayContact(id = 0, x = x, y = 0.5, down = down))
}
