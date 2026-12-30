// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.service

import kotlin.math.roundToInt

internal const val TREND_WINDOW_MS = 60_000L
internal const val TREND_INTERVAL_MS = 2_000L
internal const val RESOURCE_INTERVAL_MS = 10_000L
internal const val TREND_GAP_MS = 5_000L

internal data class PerformanceTrend(
    val points: List<TrendPoint> = emptyList(),
    val resources: List<ResourcePoint> = emptyList()
)

internal data class TrendPoint(
    val elapsedMs: Long, val inputFps: Int? = null, val drops: Long? = null,
    val pictureBufferMs: Int? = null, val audioBufferMs: Int? = null,
    val waitMs: Long? = null, val paused: Boolean = false,
    val breakBefore: Boolean = false
)

internal data class ResourcePoint(val elapsedMs: Long, val heapMiB: Long, val availableMiB: Long?)

// Owned by one Running under the diagnostics lock. Sampling intervals plus expiry bound
// the two queues to 31 and 7 entries, including both ends of a complete minute.
internal class TrendWindow {
    private val points = ArrayDeque<TrendPoint>()
    private val resources = ArrayDeque<ResourcePoint>()
    private var previousMirror: MirrorCounts? = null
    private var previousSession: CastSession? = null
    private var previousRenderer = 0L
    private var previousWait: Long? = null

    private fun expire(elapsed: Long) {
        val start = elapsed - TREND_WINDOW_MS
        while (points.isNotEmpty() && points.first().elapsedMs < start) points.removeFirst()
        while (resources.isNotEmpty() && resources.first().elapsedMs < start) resources.removeFirst()
    }

    fun snapshot(elapsed: Long): PerformanceTrend {
        expire(elapsed)
        return PerformanceTrend(points.toList(), resources.toList())
    }

    fun resource(elapsed: Long, reading: TvResources) {
        expire(elapsed)
        if (resources.isNotEmpty() && elapsed - resources.last().elapsedMs < RESOURCE_INTERVAL_MS) return
        resources.addLast(ResourcePoint(elapsed, reading.heapMiB, reading.availableMiB))
    }

    fun sample(elapsed: Long, session: CastSession, counts: MirrorCounts?, renderer: Long,
               audioMs: Int?, pictureMs: Int?) {
        if (session.hidden || session.mode == CastMode.VIDEO) return
        expire(elapsed)
        val interval = points.lastOrNull()?.let { elapsed - it.elapsedMs }
        if (interval != null && interval < TREND_INTERVAL_MS) return
        // Privacy toggles replace the session object but keep the report. Rotation can
        // restart the renderer without replacing either. Never join those intervals.
        val restarted = previousSession != null && (previousSession !== session || previousRenderer != renderer)
        val previous = previousMirror
        val current = counts?.takeIf { session.mode == CastMode.MIRROR && it.input >= 0 && it.drops >= 0 }
        val received = current != null && (current.input > 0 || current.firstInput != null)
        val valid = !restarted && previous != null && received && interval != null &&
            interval <= TREND_GAP_MS && current.input >= previous.input && current.drops >= previous.drops
        points.addLast(TrendPoint(elapsed,
            inputFps = if (valid) ((current.input - previous.input) * 1000.0 / interval).roundToInt() else null,
            drops = if (valid) current.drops - previous.drops else null,
            pictureBufferMs = pictureMs?.takeIf { received && it >= 0 },
            audioBufferMs = audioMs?.takeIf { it >= 0 }, breakBefore = restarted))
        previousSession = session
        previousRenderer = renderer
        previousMirror = current
    }

    fun video(elapsed: Long, totalWait: Long, paused: Boolean?) {
        expire(elapsed)
        val interval = points.lastOrNull()?.let { elapsed - it.elapsedMs }
        if (interval != null && interval < TREND_INTERVAL_MS) return
        val wait = previousWait?.takeIf { paused != null && interval != null && interval <= TREND_GAP_MS }
            ?.let { totalWait - it }
        points.addLast(TrendPoint(elapsed, waitMs = wait?.takeUnless { paused == true && it == 0L },
            paused = paused == true))
        previousWait = totalWait
    }
}
