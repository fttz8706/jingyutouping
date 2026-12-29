// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.Entry
import io.github.jqssun.airplay.ui.MoviePlayback
import io.github.jqssun.airplay.ui.MovieSleepTimer
import org.junit.Assert.*
import org.junit.Test

class MovieSleepTest {
    private var now = 12_345L
    private val first = Entry("01.mp4", false, 1024, 1)
    private val second = Entry("02.mp4", false, 1024, 1)
    private val playback = MoviePlayback(first) { now }
    private val timer = playback.sleep

    @Test fun onlyTheFivePresetsCanArmTheTimer() {
        assertNull(timer.alarm)
        assertEquals(listOf(15, 30, 45, 60, 90), MovieSleepTimer.presets)
        for (minutes in MovieSleepTimer.presets) {
            timer.set(minutes)
            val alarm = requireNotNull(timer.alarm)
            assertEquals(minutes, alarm.minutes)
            assertEquals(minutes * 60_000L, alarm.remainingMs())
            now += minutes * 60_000L - 1
            assertEquals(1L, alarm.remainingMs())
            assertFalse(playback.expire(alarm))
        }
        for (invalid in listOf(-1, 1, 59, 91, Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { timer.set(invalid) }
        }
        assertEquals(90, timer.alarm?.minutes)
    }

    @Test fun cancellationAndIdenticalRearmRejectOldWakeups() {
        timer.set(15)
        val original = requireNotNull(timer.alarm)
        timer.set(15)
        val replacement = requireNotNull(timer.alarm)
        assertNotSame(original, replacement)
        now += 900_000L
        assertFalse(playback.expire(original))
        timer.set(0)
        assertNull(timer.alarm)
        assertFalse(playback.expire(replacement))
        assertSame(first, playback.current)
    }

    @Test fun pausedTimeCountsAndResetStartsFromNowAcrossEpisodes() {
        timer.set(45)
        val original = requireNotNull(timer.alarm)
        now += 40 * 60_000L
        playback.change(first, second, remote = true)
        assertTrue(playback.fromRemote)
        assertEquals(5 * 60_000L, original.remainingMs())
        timer.set(30)
        val reset = requireNotNull(timer.alarm)
        now += 5 * 60_000L
        assertFalse(playback.expire(original))
        assertSame(second, playback.current)
        assertEquals(25 * 60_000L, reset.remainingMs())
        now += 25 * 60_000L
        assertTrue(playback.expire(reset))
        assertNull(playback.current)
        assertFalse(playback.expire(reset))
    }

    @Test fun deadlineWinsAgainstCountdownAndRemoteSelectionInEitherOrder() {
        for (remote in listOf(true, false)) for (wakeFirst in listOf(true, false)) {
            val session = MoviePlayback(first) { now }
            session.sleep.set(15)
            val alarm = requireNotNull(session.sleep.alarm)
            now += 15 * 60_000L
            if (wakeFirst) assertTrue(session.expire(alarm))
            session.change(first, second, remote)
            assertFalse(session.expire(alarm))
            assertNull(session.current)
            assertFalse(session.fromRemote)
        }
    }

    @Test fun previousEpisodeAndExitedSessionCannotAffectLaterPlayback() {
        timer.set(60)
        val alarm = requireNotNull(timer.alarm)
        playback.change(first, second)
        playback.change(first, null)
        assertSame(second, playback.current)
        assertSame(alarm, timer.alarm)
        playback.change(second, null)
        assertNull(timer.alarm)
        val reopened = MoviePlayback(second) { now }
        now += 24 * 60 * 60_000L
        assertFalse(playback.expire(alarm))
        assertNull(reopened.sleep.alarm)
        assertSame(second, reopened.current)
    }
}
