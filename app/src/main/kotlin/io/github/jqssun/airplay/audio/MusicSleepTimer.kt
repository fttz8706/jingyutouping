// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.audio

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest

/**
 * A snapshot doubles as a single-use token. Even if the same duration is selected
 * twice in the same millisecond, a stale wake-up cannot consume the new timer.
 */
class MusicSleep internal constructor(
    val session: Any = Any(),
    val minutes: Int = 0,
    val deadlineMs: Long = 0L
) {
    fun remainingMs(nowMs: Long) = (deadlineMs - nowMs).coerceAtLeast(0L)
    val armed get() = minutes != 0

    companion object {
        val presets = listOf(15, 30, 60)
    }
}

/** Native stream callbacks can invalidate the timer from a non-UI thread. */
class MusicSleepTimer(private val nowMs: () -> Long) {
    private val current = MutableStateFlow<MusicSleep?>(null)
    val state = current.asStateFlow()

    fun begin() { current.value = MusicSleep() }
    fun end() { current.value = null }

    fun set(expected: MusicSleep, minutes: Int): Boolean {
        if (minutes != 0 && minutes !in MusicSleep.presets) return false
        val deadline = if (minutes == 0) 0L else nowMs() + minutes * 60_000L
        return current.compareAndSet(expected, MusicSleep(expected.session, minutes, deadline))
    }

    internal fun expire(expected: MusicSleep): Boolean =
        expected.armed && expected.remainingMs(nowMs()) == 0L && current.compareAndSet(expected, null)

    /** Runs on the service's main dispatcher. Metadata and play/pause do not restart it. */
    suspend fun watch(onElapsed: () -> Unit) {
        state.collectLatest { timer ->
            if (timer == null || !timer.armed) return@collectLatest
            while (true) {
                val left = timer.remainingMs(nowMs())
                if (left == 0L) break
                // Recheck elapsed time after suspend, even when a device slept during a delay.
                delay(minOf(left, 30_000L))
            }
            if (expire(timer)) onElapsed()
        }
    }
}
