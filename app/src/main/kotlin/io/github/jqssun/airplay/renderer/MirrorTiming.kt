// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.renderer

import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Map *differences* in decoder timestamps to the local monotonic clock. Sender time can
 * start at zero, change epoch, or stop entirely on an idle desktop. Never accumulate a
 * debt across those boundaries. All operations are on the renderer lock.
 */
internal class MirrorClock {
    private var lastUs = 0L
    private var lastNs = 0L
    private var targetNs = 0L
    private var marginNs = 0L
    private var behind = 0
    var late = false
        private set
    val cushionMs get() = (marginNs / MS).toInt()

    fun reset() {
        lastUs = 0
        lastNs = 0
        targetNs = 0
        marginNs = 0
        behind = 0
        late = false
    }

    fun deadline(ptsUs: Long, nowNs: Long, correctionMs: Int): Long {
        val elapsed = nowNs - lastNs
        val delta = ptsUs - lastUs
        val adjust = correctionMs.coerceIn(0, MAX_CORRECTION_MS) * MS
        if (lastUs <= 0 || ptsUs <= 0 || delta !in 1..500_000L || elapsed !in 0..500 * MS) {
            reset()
            targetNs = nowNs
        } else {
            targetNs += delta * 1000
            val lag = nowNs - targetNs
            // Long jumps in either direction are clock changes, not a queue to catch up on.
            if (lag !in -45 * MS..250 * MS) {
                reset()
                targetNs = nowNs
            } else {
                late = lag > 65 * MS
                behind = if (late) behind + 1 else 0
                if (behind >= 4) {
                    // A persistent route change needs a fresh time base.
                    targetNs = nowNs
                    behind = 0
                } else {
                    targetNs += (lag / 32).coerceIn(-300_000L, 300_000L)
                }
                // Absorb short bursts, then shed the extra wait gradually on a clean link.
                marginNs = when {
                    lag > 10 * MS -> minOf(24 * MS, marginNs + 3 * MS)
                    else -> maxOf(0L, marginNs - 100_000L)
                }
            }
        }
        lastUs = ptsUs
        lastNs = nowNs
        return nowNs + (targetNs - nowNs + marginNs + adjust).coerceIn(0L, MAX_WAIT_NS)
    }

    companion object {
        const val MAX_CORRECTION_MS = 80
        private const val MS = 1_000_000L
        const val MAX_WAIT_NS = 110 * MS
    }
}

/**
 * A decoder may finish after the last input callback. Check for trailing output a few
 * times without waking up for every frame. No compressed data or codec is retained here.
 */
internal class DrainTail(private val lock: Any, private val drain: () -> Unit) {
    private val worker = ScheduledThreadPoolExecutor(1) { runnable ->
        Thread(runnable, "MirrorTail").apply { isDaemon = true }
    }.apply {
        setKeepAliveTime(1, TimeUnit.SECONDS)
        allowCoreThreadTimeOut(true)
        removeOnCancelPolicy = true
    }
    private var task: java.util.concurrent.ScheduledFuture<*>? = null
    private var generation = 0L
    private val tail = TailWindow()

    fun fed(now: Long) {
        tail.fed(now)
        if (task == null) schedule(TailWindow.QUIET_MS)
    }

    private fun schedule(delay: Long) {
        val token = generation
        task = worker.schedule({
            synchronized(lock) {
                if (token == generation) {
                    task = null
                    val wait = tail.poll(android.os.SystemClock.elapsedRealtime())
                    if (wait == 0L) drain()
                    if (generation == token && tail.active) schedule(if (wait > 0) wait else TailWindow.QUIET_MS)
                }
            }
        }, delay, TimeUnit.MILLISECONDS)
    }

    fun cancel() {
        generation++
        task?.cancel(false)
        task = null
        tail.cancel()
    }

    fun close() {
        cancel()
        worker.shutdown()
    }
}

internal class TailWindow {
    private var last = 0L
    private var remaining = 0
    val active get() = remaining > 0

    fun fed(now: Long) {
        last = now
        remaining = 3
    }

    fun poll(now: Long): Long {
        if (!active) return -1L
        val elapsed = now - last
        if (elapsed < QUIET_MS) return QUIET_MS - elapsed.coerceAtLeast(0L)
        remaining--
        return 0L
    }

    fun cancel() { remaining = 0 }
    companion object { const val QUIET_MS = 48L }
}
