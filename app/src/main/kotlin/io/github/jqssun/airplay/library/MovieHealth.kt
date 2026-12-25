// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

/** Main thread only. Retain totals for the current movie, never a growing event log. */
internal class MovieHealth {
    private var playbackStarted = false
    private var adjusting = false
    private var waitingSince: Long? = null
    private var stalls = 0
    private var counted = false
    var droppedFrames = 0L
    var audioUnderruns = 0

    fun adjusted() {
        adjusting = true
        waitingSince = null
    }

    fun sample(now: Long, playing: Boolean, waiting: Boolean) {
        if (playing) {
            playbackStarted = true
            adjusting = false
        }
        if (!playbackStarted || adjusting || !waiting) {
            waitingSince = null
            counted = false
            return
        }
        val since = waitingSince ?: now.also { waitingSince = it }
        if (!counted && now - since >= 1000) {
            stalls++
            counted = true
        }
    }

    fun snapshot(bufferedMs: Long, recovery: MovieRecovery) = MovieStats(
        bufferedMs.coerceAtLeast(0) / 1000, stalls, droppedFrames, audioUnderruns,
        recovery.pending, recovery.restored
    )
}

internal data class MovieStats(
    val bufferSeconds: Long, val stalls: Int, val drops: Long, val underruns: Int,
    val retry: Int, val restored: Int
)
