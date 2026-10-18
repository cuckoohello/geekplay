package com.geekplay.projection.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SingleSessionOwnerTest {
    @Test
    fun installsExactlyOneRunningSession() {
        val owner = SingleSessionOwner<Any>()
        val first = Any()

        assertTrue(owner.installIfIdle(first))
        assertSame(first, owner.current())
        assertEquals(SingleSessionOwner.Phase.RUNNING, owner.phase)
        assertFalse(owner.installIfIdle(Any()))
        assertSame(first, owner.current())
    }

    @Test
    fun stoppingHidesTheSessionAndBlocksReplacement() {
        val owner = SingleSessionOwner<Any>()
        val session = Any()
        owner.installIfIdle(session)

        val lease = owner.beginStop(session)

        assertSame(session, lease?.session)
        assertNull(owner.current())
        assertEquals(SingleSessionOwner.Phase.STOPPING, owner.phase)
        assertFalse(owner.installIfIdle(Any()))
        assertTrue(owner.finishStop(requireNotNull(lease)))
        assertEquals(SingleSessionOwner.Phase.IDLE, owner.phase)
    }

    @Test
    fun expectedSessionUsesIdentity() {
        data class EqualSession(val value: Int)

        val owner = SingleSessionOwner<EqualSession>()
        val installed = EqualSession(1)
        owner.installIfIdle(installed)

        assertNull(owner.beginStop(EqualSession(1)))
        assertSame(installed, owner.current())
        assertSame(installed, owner.beginStop(installed)?.session)
    }

    @Test
    fun runningOperationCanBeReplacedAtomicallyByIdentity() {
        data class EqualOperation(val value: Int)

        val owner = SingleSessionOwner<EqualOperation>()
        val installed = EqualOperation(1)
        val replacement = EqualOperation(2)
        owner.installIfIdle(installed)

        assertFalse(owner.replaceRunning(EqualOperation(1), replacement))
        assertSame(installed, owner.current())
        assertTrue(owner.replaceRunning(installed, replacement))
        assertSame(replacement, owner.current())
        assertEquals(SingleSessionOwner.Phase.RUNNING, owner.phase)
    }

    @Test
    fun runningReservationCanBeRelinquishedOnlyByIdentity() {
        data class EqualOperation(val value: Int)

        val owner = SingleSessionOwner<EqualOperation>()
        val reservation = EqualOperation(1)
        owner.installIfIdle(reservation)

        assertFalse(owner.relinquishRunning(EqualOperation(1)))
        assertSame(reservation, owner.current())
        assertTrue(owner.relinquishRunning(reservation))
        assertEquals(SingleSessionOwner.Phase.IDLE, owner.phase)
    }

    @Test
    fun staleLeaseCannotFinishANewerStop() {
        val owner = SingleSessionOwner<Any>()
        owner.installIfIdle(Any())
        val stale = requireNotNull(owner.beginStop())
        assertTrue(owner.finishStop(stale))

        owner.installIfIdle(Any())
        val current = requireNotNull(owner.beginStop())

        assertFalse(owner.finishStop(stale))
        assertEquals(SingleSessionOwner.Phase.STOPPING, owner.phase)
        assertTrue(owner.finishStop(current))
        assertEquals(SingleSessionOwner.Phase.IDLE, owner.phase)
    }

    @Test
    fun leaseCannotFinishAnotherOwner() {
        val sharedSession = Any()
        val first = SingleSessionOwner<Any>()
        val second = SingleSessionOwner<Any>()
        first.installIfIdle(sharedSession)
        second.installIfIdle(sharedSession)

        val firstLease = requireNotNull(first.beginStop())
        val secondLease = requireNotNull(second.beginStop())

        assertFalse(second.finishStop(firstLease))
        assertEquals(SingleSessionOwner.Phase.STOPPING, second.phase)
        assertTrue(second.finishStop(secondLease))
    }
}
