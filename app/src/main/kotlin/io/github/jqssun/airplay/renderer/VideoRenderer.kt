package io.github.jqssun.airplay.renderer

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.util.Log
import android.os.SystemClock
import android.view.Surface
import io.github.jqssun.airplay.renderer.DecoderSelector.Companion.videoCaps

class VideoRenderer(ctx: Context) {

    private val lock = Object()
    private var pipeline = VideoPipeline()
    val selector = DecoderSelector(ctx)
    private var avcDecoder: MediaCodecInfo? = null
    private var hevcDecoder: MediaCodecInfo? = null
    private var maxFps = 0
    private var codec: MediaCodec? = null
    private var displaySurface: Surface? = null
    private var hidden = false
    private val outputSurface get() = if (hidden) null else displaySurface
    private var currentH265 = false
    private var videoWidth = 0
    private var videoHeight = 0
    private var firstFrameQueued = false

    // stats
    @Volatile var codecErrors = 0; private set
    @Volatile var outputFrames = 0L; private set
    @Volatile var decoderSummary = ""; private set
    private var compatibility = false
    @Volatile var fps = 0; private set
    @Volatile private var lastInputMs = 0L
    fun recentFps() = if (SystemClock.elapsedRealtime() - lastInputMs >= 2000) 0 else fps
    @Volatile var bitrateBps = 0L; private set
    @Volatile var frameCount = 0L; private set
    @Volatile var codecName = ""; private set
    @Volatile var droppedFrames = 0L; private set
    @Volatile var caughtUp = 0L; private set
    @Volatile var cushionMs = 0; private set
    @Volatile var sessionNumber = 0L; private set
    @Volatile var protect = true
    private var correctionMs = 0
    private val pacing = MirrorClock()
    private var tail: DrainTail? = null
    private val outputInfo = MediaCodec.BufferInfo()
    @Volatile var framePacingJitterUs = 0L; private set

    var enforceSdr = true
    var keyAllowFrameDrop = true
    var scheduledOutputBufferRelease = true
    var benchmarkLog = false
    var benchmarkLogCallback: ((String) -> Unit)? = null
    private var _framesThisSec = 0
    private var _bytesThisSec = 0L
    private var _lastStatReset = 0L
    private val _frameIntervalsNs = LongArray(120)
    private var _frameIntervalIdx = 0
    private var _frameIntervalCount = 0
    private var _lastOutputFrameNs = 0L

    fun setResolution(w: Int, h: Int) = synchronized(lock) {
        if (w == videoWidth && h == videoHeight) return@synchronized
        videoWidth = w
        videoHeight = h
        pipeline.setVideoSize(w, h)
        stopCodec()
    }

    // doesn't restart codec; decoder renders into pipeline's own persistent surface
    fun setSurface(surface: Surface) = synchronized(lock) {
        if (hidden) return@synchronized
        displaySurface = surface
        pipeline.setDisplaySurface(outputSurface)
    }

    // Keep draining the decoder but detach the display, including during PiP and surface recreation.
    fun hideMirror(enabled: Boolean) = synchronized(lock) {
        hidden = enabled
        if (enabled) displaySurface = null
        pipeline.setDisplaySurface(outputSurface)
    }

    fun clearSurface(surface: Surface) = synchronized(lock) {
        if (displaySurface !== surface) return@synchronized
        displaySurface = null
        pipeline.setDisplaySurface(null)
    }

    fun selectDecoders(w: Int, h: Int, fps: Int, h265: Boolean?): Boolean = synchronized(lock) {
        compatibility = h265 == false && w <= 1280 && h <= 720 && fps <= 30
        avcDecoder = runCatching { selector.avc() }.getOrNull()
            ?: runCatching { selector.software(DecoderSelector.AVC, w, h) }.getOrNull()
        hevcDecoder = if (h265 != false) runCatching {
            selector.hevc(avcDecoder, w, h, fps, force = h265 == true)
        }.getOrNull() else null
        decoderSummary = when {
            avcDecoder == null -> "未找到 H.264 解码器"
            compatibility -> "H.264 · 兼容模式"
            hevcDecoder != null -> "H.264 / H.265"
            else -> "H.264"
        }
        maxFps = fps
        Log.i(TAG, "decoders: avc=${avcDecoder?.name} hevc=${hevcDecoder?.name}")
        hevcDecoder != null
    }

    // unknown limits default to 1080p
    fun maxResolution(): Pair<Int, Int> =
        listOfNotNull(avcDecoder?.let { it to DecoderSelector.AVC }, hevcDecoder?.let { it to DecoderSelector.HEVC })
            .map { (info, mime) ->
                runCatching { info.videoCaps(mime).let { it.supportedWidths.upper to it.supportedHeights.upper } }
                    .getOrDefault(1920 to 1080)
            }
            .reduceOrNull { (w1, h1), (w2, h2) -> minOf(w1, w2) to minOf(h1, h2) } ?: (1920 to 1080)

    fun startSession() = synchronized(lock) {
        sessionNumber++
        tail?.cancel()
        pacing.reset()
        correctionMs = 0
        _resetStats()
    }

    fun stopSession() = synchronized(lock) {
        stopCodec()
        // Do not paint the previous sender's final frame on a subsequent connection.
        pipeline.release()
        pipeline = VideoPipeline().also { it.setDisplaySurface(outputSurface) }
    }

    private fun _resetStats() {
        caughtUp = 0; cushionMs = 0
        fps = 0; bitrateBps = 0; frameCount = 0; codecName = ""
        droppedFrames = 0; framePacingJitterUs = 0
        codecErrors = 0; outputFrames = 0; _lastStatReset = SystemClock.elapsedRealtime()
        _framesThisSec = 0; _bytesThisSec = 0
    }

    private fun _updateStats(size: Int) {
        val now = SystemClock.elapsedRealtime()
        lastInputMs = now
        val elapsed = now - _lastStatReset
        if (elapsed >= 1000) {
            fps = (_framesThisSec * 1000L / elapsed).toInt()
            bitrateBps = _bytesThisSec * 8000L / elapsed
            framePacingJitterUs = _computeFramePacingJitterUs()
            _framesThisSec = 0
            _bytesThisSec = 0
            _lastStatReset = now
            if (benchmarkLog) _emitBenchmarkLine()
        }
        _framesThisSec++
        _bytesThisSec += size
        frameCount++
    }

    private fun _emitBenchmarkLine() {
        val msg = "fps=$fps bitrate=${bitrateBps / 1000}kbps " +
            "jitter=${framePacingJitterUs}us frames=$frameCount " +
            "dropped=$droppedFrames codec=$codecName " +
            "res=${videoWidth}x${videoHeight}"
        Log.i(BENCH_TAG, msg)
        benchmarkLogCallback?.invoke(msg)
    }

    fun feedFrame(data: ByteArray, ntpTimeNs: Long, isH265: Boolean, delayMs: Int = 0) {
        synchronized(lock) {
            correctionMs = delayMs.coerceIn(0, MirrorClock.MAX_CORRECTION_MS)
            _updateStats(data.size)
            if (videoWidth == 0 || videoHeight == 0) return

            if (pipeline.failed) {
                stopCodec()
                pipeline = VideoPipeline().also { it.setDisplaySurface(outputSurface) }
            }
            if (codec == null || isH265 != currentH265) {
                // a stale reference frame decodes to corruption, so wait for a keyframe to (re)start
                if (!_isKeyframe(data, isH265)) {
                    if (codec != null) stopCodec()
                    return
                }
                stopCodec()
            }

            try {
                if (codec == null) startCodec(isH265)
                _feedToCodec(data, ntpTimeNs)
                drainOutput()
                tail?.fed(SystemClock.elapsedRealtime())
            } catch (e: Exception) {
                codecErrors++
                Log.w(TAG, "Codec error, resetting", e)
                stopCodec()
            }
        }
    }

    private fun _feedToCodec(data: ByteArray, ntpTimeNs: Long) {
        val c = codec ?: return
        // dropping a frame desyncs decoder until the next keyframe, but source would only send one on (re)connect
        val retries = if (firstFrameQueued) FEED_RETRIES else FIRST_FEED_RETRIES
        repeat(retries) {
            val idx = c.dequeueInputBuffer(FEED_WAIT_US)
            if (idx >= 0) {
                val buf = c.getInputBuffer(idx) ?: error("Missing decoder input buffer")
                buf.clear()
                buf.put(data)
                c.queueInputBuffer(idx, 0, data.size, ntpTimeNs / 1000, 0)
                firstFrameQueued = true
                return
            }
            drainOutput()
        }
        droppedFrames++
        // Avoid writing a log line per frame while a slow decoder is already overloaded.
        if (droppedFrames == 1L || droppedFrames % 60 == 0L)
            Log.w(TAG, "Decoder input queue full; dropping frame. drops=$droppedFrames")
    }

    private fun _isKeyframe(data: ByteArray, isH265: Boolean): Boolean {
        if (data.size < 5) return false
        var i = 0
        while (i <= data.size - 5) {
            if (data[i] == 0.toByte() && data[i + 1] == 0.toByte() &&
                data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()) {
                val key = if (isH265) {
                    val type = (data[i + 4].toInt() shr 1) and 0x3F
                    type == 19 || type == 20 || type == 21 || type == 32 || type == 33
                } else {
                    val type = data[i + 4].toInt() and 0x1F
                    type == 5 || type == 7
                }
                if (key) return true
            }
            i++
        }
        return false
    }

    private fun startCodec(h265: Boolean) {
        pipeline.start()
        pipeline.setVideoSize(videoWidth, videoHeight)
        val s = pipeline.inputSurface ?: error("No GL input surface")
        currentH265 = h265
        val mime = if (h265) DecoderSelector.HEVC else DecoderSelector.AVC
        val info = (if (h265) hevcDecoder else avcDecoder) ?: error("no decoder selected for $mime")

        firstFrameQueued = false
        try {
            _startWithLadder(info, mime, s, h265)
        } catch (e: Exception) {
            // strict hw decoders reject configs beyond their real limits
            val sw = selector.software(mime, videoWidth, videoHeight) ?: throw e
            Log.w(TAG, "Hardware decoder failed, trying software fallback", e)
            _startWithLadder(sw, mime, s, h265)
        }
        Log.i(TAG, "Video codec started: $mime ${videoWidth}x${videoHeight} ($codecName)")
    }

    private fun _startWithLadder(info: MediaCodecInfo, mime: String, s: Surface, h265: Boolean) {
        var tryNum = 0
        while (true) {
            val format = _format(mime, info)
            val more = !compatibility && selector.lowLatencyOptions(format, info, mime, tryNum)
            try {
                _startDecoder(MediaCodec.createByCodecName(info.name), format, s, h265)
                return
            } catch (e: Exception) {
                if (!more) throw e
                Log.w(TAG, "configure try $tryNum failed: $format", e)
                tryNum++
            }
        }
    }

    private fun _format(mime: String, info: MediaCodecInfo) = MediaFormat.createVideoFormat(mime, videoWidth, videoHeight).apply {
        setInteger(MediaFormat.KEY_FRAME_RATE, maxFps)
        if (!compatibility && selector.adaptive(info, mime)) {
            setInteger(MediaFormat.KEY_MAX_WIDTH, videoWidth)
            setInteger(MediaFormat.KEY_MAX_HEIGHT, videoHeight)
        }
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(videoWidth * videoHeight * 3 / 4, 1024 * 1024))
        if (enforceSdr) {
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            setInteger(MediaFormat.KEY_ALLOW_FRAME_DROP, if (keyAllowFrameDrop) 1 else 0)
        }
    }

    private fun _startDecoder(c: MediaCodec, format: MediaFormat, surface: Surface, h265: Boolean) {
        try {
            c.configure(format, surface, null, 0)
            c.start()
        } catch (e: Exception) {
            try { c.release() } catch (_: Exception) {}
            throw e
        }
        codec = c
        if (tail == null) tail = DrainTail(lock) {
            try {
                drainOutput()
            } catch (e: Exception) {
                codecErrors++
                Log.w(TAG, "Unable to drain final mirror frame", e)
                stopCodec()
            }
        }
        codecName = (if (h265) "H.265" else "H.264") + " (${c.name})"
    }

    private fun stopCodec() {
        tail?.cancel()
        _frameIntervalIdx = 0
        _frameIntervalCount = 0
        _lastOutputFrameNs = 0L
        pacing.reset()
        cushionMs = 0
        codec?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        codec = null
    }

    private fun drainOutput() {
        val c = codec ?: return
        var idx = c.dequeueOutputBuffer(outputInfo, 0)
        // A format change may precede the only frame of a static slide.
        if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) idx = c.dequeueOutputBuffer(outputInfo, 0)
        var budget = 12
        while (idx >= 0) {
            outputFrames++
            _recordOutputFrameTime()
            val timed = protect || scheduledOutputBufferRelease
            val now = System.nanoTime()
            val target = if (timed) pacing.deadline(outputInfo.presentationTimeUs, now, correctionMs)
                else now + correctionMs * 1_000_000L
            cushionMs = if (timed) pacing.cushionMs else 0
            // Skip only decoded output, only when a replacement is already available.
            // The last frame must still reach the display if the sender goes quiet.
            val checkNext = protect && pacing.late && budget > 1
            val next = if (checkNext) c.dequeueOutputBuffer(outputInfo, 0) else -1
            if (next >= 0) {
                c.releaseOutputBuffer(idx, false)
                caughtUp++
            } else if (target > now) {
                c.releaseOutputBuffer(idx, target)
            } else {
                c.releaseOutputBuffer(idx, true)
            }
            if (--budget == 0) return
            idx = if (checkNext) next else c.dequeueOutputBuffer(outputInfo, 0)
        }
    }

    fun release() = synchronized(lock) {
        stopSession()
        tail?.close()
        tail = null
        _resetStats()
    }

    private fun _recordOutputFrameTime() {
        val now = System.nanoTime()
        val gap = now - _lastOutputFrameNs
        if (_lastOutputFrameNs > 0 && gap in 1..500_000_000L) {
            _frameIntervalsNs[_frameIntervalIdx] = now - _lastOutputFrameNs
            _frameIntervalIdx = (_frameIntervalIdx + 1) % _frameIntervalsNs.size
            if (_frameIntervalCount < _frameIntervalsNs.size) _frameIntervalCount++
        } else {
            _frameIntervalIdx = 0
            _frameIntervalCount = 0
            framePacingJitterUs = 0L
        }
        _lastOutputFrameNs = now
    }

    private fun _computeFramePacingJitterUs(): Long {
        val count = _frameIntervalCount.coerceAtMost(_frameIntervalsNs.size)
        if (count < 2) return 0

        var sum = 0.0
        var sumSq = 0.0
        for (i in 0 until count) {
            val interval = _frameIntervalsNs[i].toDouble()
            sum += interval
            sumSq += interval * interval
        }
        val mean = sum / count
        val variance = (sumSq / count) - (mean * mean)
        return (kotlin.math.sqrt(variance.coerceAtLeast(0.0)) / 1000.0).toLong()
    }

    companion object {
        private const val TAG = "VideoRenderer"
        private const val BENCH_TAG = "BENCHMARK"
        private const val FEED_WAIT_US = 20_000L
        private const val FEED_RETRIES = 10
        private const val FIRST_FEED_RETRIES = 50
    }
}
