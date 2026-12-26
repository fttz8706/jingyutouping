// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.renderer

import androidx.media3.common.PlaybackException as Error

enum class Failure(val hint: String) {
    TRANSIENT("网络未恢复，请检查连接后重新投送"),
    STALLED("视频长时间没有缓冲进展，请检查片源和网络后重新投送"),
    ADDRESS("视频链接无效或已过期，请从原应用重新投送"),
    ACCESS("视频访问受限，请在原应用检查播放权限"),
    FORMAT("电视无法播放此格式，可尝试屏幕镜像"),
    OTHER("视频播放失败，请在原应用重新投送");

    companion object {
        fun classify(code: Int, http: Int? = null): Failure = when {
            http == 401 || http == 403 -> ACCESS
            http == 408 || http == 502 || http == 503 || http == 504 || http == 500 -> TRANSIENT
            http != null -> ADDRESS
            else -> when (code) {
                Error.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, Error.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                Error.ERROR_CODE_BEHIND_LIVE_WINDOW -> TRANSIENT
                Error.ERROR_CODE_IO_BAD_HTTP_STATUS, Error.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
                Error.ERROR_CODE_IO_FILE_NOT_FOUND -> ADDRESS
                Error.ERROR_CODE_DECODER_INIT_FAILED, Error.ERROR_CODE_DECODING_FAILED,
                Error.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES, Error.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                Error.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED, Error.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> FORMAT
                Error.ERROR_CODE_AUTHENTICATION_EXPIRED, Error.ERROR_CODE_PERMISSION_DENIED,
                in Error.ERROR_CODE_DRM_UNSPECIFIED..Error.ERROR_CODE_DRM_LICENSE_EXPIRED -> ACCESS
                else -> OTHER
            }
        }
    }
}

// One instance per movie. Focus, short READY blips and an idle pause never replenish retries.
class PlaybackRecovery(private val later: (Long, () -> Unit) -> (() -> Unit)) {
    private var cancel: () -> Unit = {}
    private var sequence = 0
    private var attempts = 0
    private var stableSince: Long? = null
    var indicator = 0
        private set

    fun playing(nowMs: Long, playing: Boolean) {
        if (!playing) {
            stableSince = null
            return
        }
        val since = stableSince ?: nowMs.also { stableSince = it }
        if (nowMs - since >= 30_000) attempts = 0
    }

    fun ready() {
        sequence++
        cancel()
        cancel = {}
        indicator = 0
    }

    fun retry(failure: Failure, stillWaiting: () -> Boolean = { true }, prepare: () -> Unit): Boolean {
        ready()
        stableSince = null
        if ((failure != Failure.TRANSIENT && failure != Failure.STALLED) || attempts >= 2) return false
        indicator = attempts + 1
        val ticket = sequence
        cancel = later(if (indicator == 1) 1500L else 4000L) {
            if (ticket == sequence) {
                sequence++
                cancel = {}
                if (stillWaiting()) {
                    attempts++
                    prepare()
                } else indicator = 0
            }
        }
        return true
    }
}

/** Observe the existing player tick. No extra timer and no wall-clock assumptions. */
internal class BufferWatch {
    private var since: Long? = null
    private var last = 0L
    private var position = 0L
    private var buffered = 0L

    fun reset() { since = null }

    fun stalled(now: Long, eligible: Boolean, positionMs: Long, bufferedMs: Long): Boolean {
        val start = since
        val gap = now - last
        last = now
        if (!eligible || start == null || gap !in 0L..5000L || positionMs != position || bufferedMs != buffered) {
            since = if (eligible) now else null
            position = positionMs
            buffered = bufferedMs
            return false
        }
        if (now - start < 20_000) return false
        reset()
        return true
    }
}

// Use changes in cumulative counters, not raw FPS: a static desktop may send no frames.
class MirrorHealth {
    private var previous: Sample? = null
    private var lastIssue: String? = null
    private var cleanMs = 0L
    var step = 0
        private set
    var reason: String? = null
        private set
    data class Sample(val ms: Long, val frames: Long, val drops: Long, val errors: Int, val underruns: Int,
                      val caughtUp: Long = 0)

    fun sample(s: Sample) {
        val prev = previous
        if (prev == null || s.ms < prev.ms || s.ms - prev.ms > 5000 || s.frames < prev.frames ||
            s.drops < prev.drops || s.errors < prev.errors || s.underruns < prev.underruns ||
            s.caughtUp < prev.caughtUp) {
            previous = s
            lastIssue = null
            cleanMs = 0
            step = 0
            reason = null
            return
        }
        if (s.ms - prev.ms < 2000) return
        previous = s
        val input = s.frames - prev.frames
        val lost = s.drops - prev.drops
        val skipped = s.caughtUp - prev.caughtUp
        val issue = when {
            s.errors > prev.errors -> "解码器多次重置"
            input >= 20 && lost >= 2 && lost * 100 >= input * 3 -> "镜像持续丢帧"
            input >= 20 && skipped >= 3 && skipped * 100 >= input * 5 -> "镜像画面持续积压"
            input >= 20 && s.underruns - prev.underruns >= 3 -> "音频缓冲多次不足"
            else -> null
        }
        val clean = input >= 20 && lost == 0L && skipped == 0L && s.errors == prev.errors &&
            s.underruns == prev.underruns
        cleanMs = if (clean) cleanMs + (s.ms - prev.ms) else 0L
        if (step > 0 && !clean) step = 0
        if (issue != null && issue == lastIssue) {
            reason = issue
            step = -1
        } else if (cleanMs >= 30_000) {
            // Recover from a transient problem before the session ends.
            if (step < 0) { cleanMs = 0; step = 0 } else step = 1
            reason = null
        }
        lastIssue = issue
    }
}
