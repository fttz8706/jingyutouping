// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.service

import io.github.jqssun.airplay.renderer.Failure
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class CastEnd(val label: String) {
    FINISHED("播放完成"), STOPPED("已停止"), DISCONNECTED("连接结束"), REPLACED("切换内容"),
    SWITCH("电视端换设备"), TIMER("定时结束"), RECEIVER("接收服务停止"), RESET("镜像连接重置"),
    FAILED("直投失败")
}

internal data class MirrorCounts(
    val input: Long = 0, val output: Long = 0, val drops: Long = 0, val skipped: Long = 0,
    val errors: Int = 0,
    val firstInput: Long? = null, val firstDecoded: Long? = null, val firstSubmitted: Long? = null
) {
    val timing: String get() {
        fun ms(t: Long?) = t?.let { "$it ms" } ?: "未记录"
        return "首帧输入 ${ms(firstInput)}  ·  解码 ${ms(firstDecoded)}  ·  窗口提交 ${ms(firstSubmitted)}"
    }
}

internal data class TvResources(
    val heapMiB: Long, val heapLimitMiB: Long, val availableMiB: Long? = null,
    val lowMemory: Boolean = false, val thermal: Int? = null
) {
    val hot get() = (thermal ?: 0) >= 3
    val thermalLabel get() = when (thermal ?: -1) {
        0 -> "正常"
        1 -> "轻微"
        2 -> "中等"
        in 3..6 -> "较高"
        else -> "未提供"
    }
}

// Store only measurements and typed events. Never retain a media URI, title, IP, PIN or sender.
internal data class CastReport(
    val id: Long, val mode: CastMode, val startedAt: Long, val durationMs: Long = 0,
    val end: CastEnd? = null, val failure: Failure? = null,
    val mirror: MirrorCounts = MirrorCounts(), val underruns: Long = 0, val audioErrors: Long = 0,
    val audioSampled: Boolean = false, val bufferMs: Long = 0, val retries: Int = 0,
    val stalls: Int = 0, val resumed: Int = 0, val quality: NetworkQuality = NetworkQuality(),
    val peakHeap: Long? = null, val minAvailable: Long? = null,
    val memoryWarning: Boolean = false, val heatWarning: Boolean = false,
    val trend: PerformanceTrend = PerformanceTrend()
) {
    val losses get() = quality.losses
    val restored get() = quality.restored

    // Only make a statement about stages for which this stream actually has a clock.
    private val waitingForDecode get() = mode == CastMode.MIRROR && durationMs >= 2000 &&
        mirror.firstInput != null && mirror.firstDecoded == null && mirror.output == 0L
    private val waitingForWindow get() = mode == CastMode.MIRROR && durationMs >= 2000 &&
        mirror.firstDecoded != null && mirror.firstSubmitted == null

    val issue: String? get() = when {
        failure != null -> when (failure) {
            Failure.STALLED -> "视频缓冲停滞"
            Failure.ACCESS -> "片源访问受限"
            Failure.ADDRESS -> "片源地址不可用"
            Failure.FORMAT -> "视频格式不兼容"
            Failure.TRANSIENT -> "视频连接未恢复"
            Failure.OTHER -> "视频播放异常"
        }
        end == CastEnd.RESET -> "镜像连接重置"
        quality.offlineMs != null -> if (end == null) "电视默认网络已中断" else "结束时电视网络未恢复"
        end == null && quality.currentWait != null -> quality.currentWait
        losses > 0 -> "电视网络曾中断并恢复"
        mirror.errors > 0 -> "镜像解码异常"
        waitingForDecode -> "已收到画面数据，未记录到解码输出"
        waitingForWindow -> "已解码，未记录到窗口提交"
        retries > 0 -> if (resumed > 0 && end != CastEnd.FAILED) "直投曾在重试后恢复" else "直投已重试"
        memoryWarning -> "电视曾报告内存不足"
        heatWarning -> "电视曾报告较高热压力"
        mirror.input >= 20 && mirror.drops >= 2 && mirror.drops * 100 >= mirror.input * 3 -> "镜像丢帧偏多"
        mirror.input >= 20 && mirror.skipped >= 3 && mirror.skipped * 100 >= mirror.input * 5 -> "镜像积压偏多"
        audioErrors > 0 || underruns >= 3 -> "音频缓冲或解码异常"
        quality.sustainedWaits > 0 -> "直投曾持续缓冲"
        quality.briefWaits > 0 -> "直投曾短暂缓冲"
        else -> null
    }

    val advice: String get() = when {
        failure != null -> failure.hint
        losses > restored -> "请检查电视的 Wi-Fi 或网线。恢复联网后从发送端重新选择电视。"
        end == CastEnd.RESET -> "接收器检测到重置，具体原因未知。请重新选择电视，反复发生时试用省带宽。"
        mirror.errors > 0 || waitingForDecode -> "结束当前连接后，试用一次 720p 兼容模式，再从发送端重新连接。"
        waitingForWindow -> "遮挡或离开应用时可能没有显示窗口。请回到镜屿，解除遮挡，再用普通桌面画面对比。"
        memoryWarning || heatWarning -> "关闭闲置应用，检查电视散热，必要时降低镜像画质。"
        quality.briefWaits + quality.sustainedWaits > 0 ->
            "缓冲原因未知。若反复发生，可用「连接诊断」测试局域网，再检查片源是否可正常播放。"
        losses > 0 || retries > 0 -> "若仍有卡顿，用「连接诊断」测试局域网，再检查片源是否可正常播放。"
        issue != null -> if (mode == CastMode.MIRROR) "建议先试用省带宽，或将电视接入有线网络。"
            else "检查局域网连接和音频输出设备。"
        end == CastEnd.DISCONNECTED -> "断开原因未知。接收端无法区分主动断开和链路中断。"
        mode == CastMode.MIRROR -> "桌面静止时可能没有新画面。追帧是主动跳过已解码的旧画面。"
        mode == CastMode.MUSIC && !audioSampled -> "尚未取得音频统计。"
        else -> "统计来自电视接收端。短暂缓冲和手动暂停都可能影响播放体验。"
    }
}

/** Short synchronized operations only. Native callbacks can finish a stream before the UI ever sees it. */
internal class CastDiagnostics(private val now: () -> Long, private val wall: () -> Long) {
    private class Running(val owner: CastSession, val connection: Long, var data: CastReport, online: Boolean?) {
        val quality = QualityMonitor(online)
        var bufferingSince: Long? = null
        var paused: Boolean? = null
        var window: TrendWindow? = TrendWindow()
        var waitingForPlayback = false
        var audio: Pair<Int, Int>? = null
        var requestedEnd: CastEnd? = null

        fun elapsed(time: Long) = (time - owner.startedMs).coerceAtLeast(0)
        fun buffered(time: Long) = data.bufferMs + (bufferingSince?.let { (time - it).coerceAtLeast(0) } ?: 0)
        fun snapshot(time: Long): CastReport {
            val duration = elapsed(time)
            return data.copy(durationMs = duration, bufferMs = buffered(time), quality = quality.snapshot(time),
                trend = window?.snapshot(duration) ?: PerformanceTrend())
        }
    }

    private var active: Running? = null
    private var sequence = 0L
    private val records = MutableStateFlow(emptyList<CastReport>())
    val reports = records.asStateFlow()
    private var history: List<CastReport>
        get() = records.value
        set(value) { records.value = value }
    private var online: Boolean? = null
    private var lastMirrorConnection = -1L
    private var lastMirrorEnd = 0L

    private fun matching(session: CastSession) = active?.takeIf { it.owner.adjustment === session.adjustment }

    @Synchronized fun transition(next: CastSession?, connection: Long, counts: MirrorCounts? = null) {
        val time = now()
        active?.let { run ->
            val reason = run.requestedEnd ?: if (next != null) CastEnd.REPLACED else CastEnd.DISCONNECTED
            var ended = run.snapshot(time).copy(end = reason)
            if (ended.mode == CastMode.MIRROR) {
                if (counts != null) ended = ended.copy(mirror = counts)
                lastMirrorConnection = run.connection
                lastMirrorEnd = time
            }
            history = listOf(ended) + history.take(4)
        }
        active = next?.let { Running(it, connection, CastReport(++sequence, it.mode, wall()), online) }
    }

    @Synchronized fun ending(session: CastSession?, reason: CastEnd, failure: Failure? = null) {
        val run = session?.let(::matching) ?: return
        if (run.requestedEnd != null) return
        run.requestedEnd = reason
        run.data = run.data.copy(failure = failure)
    }

    // The native mirror thread reports 'running=false' just BEFORE the connection reset callback.
    @Synchronized fun resetMirror(connection: Long) {
        val last = history.firstOrNull() ?: return
        if (active != null || last.id != sequence || last.mode != CastMode.MIRROR ||
            connection != lastMirrorConnection || now() - lastMirrorEnd !in 0L..3000L ||
            last.end != CastEnd.DISCONNECTED) return
        history = listOf(last.copy(end = CastEnd.RESET)) + history.drop(1)
    }

    @Synchronized fun network(connected: Boolean, changed: Boolean = false) {
        online = connected
        active?.quality?.network(now(), connected, changed)
    }

    @Synchronized fun resetNetwork() { online = null }

    @Synchronized fun sample(session: CastSession, counts: MirrorCounts?, underruns: Int?, errors: Int?,
                             audioBufferMs: Int? = null, pictureBufferMs: Int? = null, renderer: Long = 0L) {
        val run = matching(session) ?: return
        run.window?.sample(run.elapsed(now()), session, counts, renderer, audioBufferMs, pictureBufferMs)
        if (counts != null) run.data = run.data.copy(mirror = counts)
        if (underruns == null || errors == null || underruns < 0 || errors < 0) return
        val previous = run.audio
        run.audio = underruns to errors
        if (previous == null) return
        run.data = run.data.copy(audioSampled = true,
            underruns = run.data.underruns + (underruns - previous.first).coerceAtLeast(0),
            audioErrors = run.data.audioErrors + (errors - previous.second).coerceAtLeast(0))
    }

    @Synchronized fun resources(session: CastSession, reading: TvResources) {
        val run = matching(session) ?: return
        val d = run.data
        run.data = d.copy(peakHeap = maxOf(d.peakHeap ?: 0, reading.heapMiB),
            minAvailable = reading.availableMiB?.let { minOf(d.minAvailable ?: it, it) } ?: d.minAvailable,
            memoryWarning = d.memoryWarning || reading.lowMemory, heatWarning = d.heatWarning || reading.hot)
        if (reading.lowMemory) {
            lowMemory()
            return
        }
        val window = run.window ?: TrendWindow().also { run.window = it }
        window.resource(run.elapsed(now()), reading)
    }

    @Synchronized fun lowMemory() {
        active?.let {
            it.window = null
            if (!it.data.memoryWarning) it.data = it.data.copy(memoryWarning = true)
        }
        if (history.any { it.trend.points.isNotEmpty() || it.trend.resources.isNotEmpty() }) {
            history = history.map { it.copy(trend = PerformanceTrend()) }
        }
    }

    @Synchronized fun retry(session: CastSession, cause: Failure) {
        val run = matching(session) ?: return
        run.waitingForPlayback = true
        run.data = run.data.copy(retries = run.data.retries + 1,
            stalls = run.data.stalls + if (cause == Failure.STALLED) 1 else 0)
    }

    @Synchronized fun video(session: CastSession, waiting: Boolean, playing: Boolean, interrupted: Boolean = false) {
        val run = matching(session) ?: return
        if (session.mode != CastMode.VIDEO) return
        val time = now()
        run.quality.video(time, waiting, playing, interrupted)
        run.paused = !waiting && !playing
        if (waiting && run.bufferingSince == null) run.bufferingSince = time
        if (!waiting && run.bufferingSince != null) {
            run.data = run.data.copy(bufferMs = run.buffered(time))
            run.bufferingSince = null
        }
        if (playing && run.waitingForPlayback) {
            run.waitingForPlayback = false
            run.data = run.data.copy(resumed = run.data.resumed + 1)
        }
    }

    @Synchronized fun tickVideo(session: CastSession) {
        val run = matching(session) ?: return
        if (session.mode != CastMode.VIDEO) return
        val time = now()
        run.window?.video(run.elapsed(time), run.buffered(time), run.paused)
    }

    @Synchronized fun current(session: CastSession): CastReport? = matching(session)?.snapshot(now())
    @Synchronized fun recent(): List<CastReport> = history
    @Synchronized fun clear() { history = emptyList() }
}
