// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.audio.MusicSleep
import io.github.jqssun.airplay.audio.MusicSleepTimer
import org.junit.Assert.*
import org.junit.Test

class MusicSleepTest {
    private var now = 7_654_321L
    private val timer = MusicSleepTimer { now }
    private val current get() = requireNotNull(timer.state.value)

    @Test fun onlyOfferExplicitDurationsAndStartWithNoTimer() {
        assertNull(timer.state.value)
        timer.begin()
        assertFalse(current.armed)
        assertEquals(listOf(15, 30, 60), MusicSleep.presets)
        assertFalse(timer.expire(current))
        assertTrue(timer.set(current, 15))
        val armed = current
        for (invalid in listOf(-1, 1, 14, 16, 90, Int.MAX_VALUE)) {
            assertFalse(timer.set(armed, invalid))
            assertSame(armed, current)
        }
    }

    @Test fun allDurationsFireOnceAndNeverEarly() {
        for (minutes in MusicSleep.presets) {
            timer.begin()
            assertTrue(timer.set(current, minutes))
            val armed = current
            val total = minutes * 60_000L
            assertEquals(total, armed.remainingMs(now))
            now += total - 1
            assertFalse(timer.expire(armed))
            assertEquals(1L, armed.remainingMs(now))
            now++
            assertTrue(timer.expire(armed))
            assertNull(timer.state.value)
            assertFalse(timer.expire(armed))
        }
    }

    @Test fun shorterOrLongerReplacementCountsFromNow() {
        timer.begin()
        assertTrue(timer.set(current, 15))
        val old = current
        now += 13 * 60_000
        assertTrue(timer.set(old, 60))
        val extended = current
        assertSame(old.session, extended.session)
        now = old.deadlineMs
        assertFalse(timer.expire(old))
        assertEquals(58 * 60_000L, extended.remainingMs(now))
        assertTrue(timer.set(current, 30))
        now += 30 * 60_000
        assertTrue(timer.expire(current))
        now = extended.deadlineMs
        assertFalse(timer.expire(extended))
    }

    @Test fun cancellationAndIdenticalRearmInvalidateOutstandingWork() {
        timer.begin()
        assertTrue(timer.set(current, 15))
        val first = current
        assertTrue(timer.set(first, 15))
        val second = current
        assertNotSame(first, second)
        assertEquals(first.deadlineMs, second.deadlineMs)
        now = first.deadlineMs
        assertFalse(timer.expire(first))
        assertFalse(timer.set(first, 0))
        assertTrue(timer.set(second, 0))
        assertFalse(timer.expire(second))
        assertFalse(current.armed)
        assertEquals(0L, current.deadlineMs)
    }

    @Test fun streamChangesRejectOldMenusAndExpiredCallbacks() {
        timer.begin()
        repeat(1_000) {
            val menu = current
            assertTrue(timer.set(menu, 15))
            val old = current
            if (it % 2 == 0) timer.end()
            timer.begin()
            assertNotSame(menu.session, current.session)
            assertFalse(timer.set(menu, 60))
            assertFalse(timer.set(old, 30))
            now += 90 * 60_000
            assertFalse(timer.expire(old))
            assertFalse(current.armed)
        }
    }

    @Test fun delayedWakeAfterSleepConsumesOnlyCurrentDeadline() {
        timer.begin()
        timer.set(current, 15)
        val pending = current
        now += 24 * 60 * 60_000L
        assertEquals(0L, pending.remainingMs(now))
        assertTrue(timer.expire(pending))
        timer.begin()
        assertFalse(timer.expire(pending))
    }
}
