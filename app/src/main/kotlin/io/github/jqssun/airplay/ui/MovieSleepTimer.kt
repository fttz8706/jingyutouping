// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.jqssun.airplay.library.Entry
import kotlinx.coroutines.delay

/** Main-thread state for one visit to the player, including manual and automatic episode changes. */
internal class MoviePlayback(first: Entry, nowMs: () -> Long) {
    val sleep = MovieSleepTimer(nowMs)
    var secondaryPreference by mutableStateOf<SecondaryPreference?>(null)
    var current by mutableStateOf<Entry?>(first)
        private set
    var fromRemote by mutableStateOf(false)
        private set

    fun change(expected: Entry, target: Entry?, remote: Boolean = false) {
        if (current != expected) return
        // A countdown or a remote command can run before the timer coroutine on the same frame.
        current = target?.takeUnless { sleep.alarm?.remainingMs() == 0L }
        fromRemote = current != null && remote
        if (current == null) {
            sleep.set(0)
            secondaryPreference = null
        }
    }

    fun expire(expected: MovieSleepTimer.Alarm): Boolean {
        val playing = current ?: return false
        if (sleep.alarm !== expected || expected.remainingMs() > 0L) return false
        change(playing, null)
        return true
    }
}

internal class MovieSleepTimer(private val nowMs: () -> Long) {
    companion object { val presets = listOf(15, 30, 45, 60, 90) }

    // Identity invalidates pending wakeups even if two settings share a deadline.
    inner class Alarm internal constructor(val minutes: Int) {
        private val deadline = nowMs() + minutes * 60_000L
        fun remainingMs() = (deadline - nowMs()).coerceAtLeast(0L)
    }

    var alarm by mutableStateOf<Alarm?>(null)
        private set

    fun set(minutes: Int) {
        require(minutes == 0 || minutes in presets)
        alarm = if (minutes == 0) null else Alarm(minutes)
    }
}

/** Keep this outside the episode key. A reset or leaving the player cancels the previous job. */
@Composable
internal fun MovieSleepEffect(playback: MoviePlayback) {
    val alarm = playback.sleep.alarm ?: return
    LaunchedEffect(alarm) {
        while (true) {
            val left = alarm.remainingMs()
            if (left == 0L) break
            delay(minOf(left, 30_000L))
        }
        playback.expire(alarm)
    }
}
