// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.service

// Two report refreshes are enough to distinguish a brief wait from a sustained one.
// This is a display threshold only. It never triggers a retry or a quality change.
private const val SUSTAINED_MS = 4_000L

internal data class NetworkQuality(
    val online: Boolean? = null,
    val changes: Int = 0,
    val losses: Int = 0,
    val restored: Int = 0,
    val offlineMs: Long? = null,
    val longestLossMs: Long = 0,
    val briefWaits: Int = 0,
    val sustainedWaits: Int = 0,
    val recoveries: Int = 0,
    val waitingMs: Long? = null,
    val longestWaitMs: Long = 0
) {
    val linkSummary: String get() = when {
        online == null -> "电视网络暂无记录"
        !online && losses == 0 -> "电视未检测到可用的默认 IPv4 地址"
        else -> buildString {
            append("电视网络变更 $changes 次，网络中断 $losses 次，恢复 $restored 次")
            if (losses > 0) append("，最长约 $longestLossMs ms")
        }
    }

    val waitSummary: String? get() = if (briefWaits + sustainedWaits == 0) null else
        "播放中短暂缓冲 $briefWaits 次，持续缓冲 $sustainedWaits 次，恢复播放 $recoveries 次，最长 $longestWaitMs ms"

    val currentWait: String? get() = when {
        waitingMs == null || waitingMs <= 0 -> null
        waitingMs < SUSTAINED_MS -> "直投正在缓冲"
        else -> "直投持续缓冲 · ${waitingMs / 1000} 秒"
    }
}

/** One cast, under the diagnostics lock. Network availability and media progress
 * are independent observations. Never infer either from the other. */
internal class QualityMonitor(online: Boolean?) {
    private var totals = NetworkQuality(online = online)
    private var lostAt: Long? = null
    private var waitingAt: Long? = null
    private var wasPlaying = false

    fun network(now: Long, connected: Boolean, changed: Boolean) {
        val lost = lostAt
        totals = when {
            !connected && totals.online == true -> {
                lostAt = now
                totals.copy(online = false, losses = totals.losses + 1)
            }
            connected && lost != null -> {
                lostAt = null
                totals.copy(online = true, restored = totals.restored + 1,
                    longestLossMs = maxOf(totals.longestLossMs, now - lost))
            }
            connected && changed && totals.online == true -> totals.copy(changes = totals.changes + 1)
            else -> totals.copy(online = connected)
        }
    }

    fun video(now: Long, waiting: Boolean, playing: Boolean, interrupted: Boolean) {
        if (!interrupted && waiting && !playing) {
            if (wasPlaying && waitingAt == null) waitingAt = now
            return
        }
        wasPlaying = playing && !interrupted
        val start = waitingAt ?: return
        waitingAt = null
        totals = withWait(now - start, recovered = wasPlaying)
    }

    // Only completed intervals enter totals. Repeated live reads never count the
    // same interval twice, even when it crosses the sustained threshold.
    private fun withWait(ms: Long, recovered: Boolean): NetworkQuality {
        if (ms <= 0) return totals
        return totals.copy(
            briefWaits = totals.briefWaits + if (ms < SUSTAINED_MS) 1 else 0,
            sustainedWaits = totals.sustainedWaits + if (ms >= SUSTAINED_MS) 1 else 0,
            recoveries = totals.recoveries + if (recovered) 1 else 0,
            longestWaitMs = maxOf(totals.longestWaitMs, ms))
    }

    fun snapshot(now: Long): NetworkQuality {
        val offline = lostAt?.let { (now - it).coerceAtLeast(0) }
        val waiting = waitingAt?.let { (now - it).coerceAtLeast(0) }
        if (waiting == null && offline == null) return totals
        return withWait(waiting ?: 0, recovered = false).copy(
            offlineMs = offline, waitingMs = waiting, longestLossMs = maxOf(totals.longestLossMs, offline ?: 0))
    }
}
