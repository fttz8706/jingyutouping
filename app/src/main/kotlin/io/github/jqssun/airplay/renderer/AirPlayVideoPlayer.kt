package io.github.jqssun.airplay.renderer

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicLong
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import android.util.Log
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import io.github.jqssun.airplay.service.CastSession

// Media3 converts milliseconds to microseconds internally.
internal fun videoPositionMs(seconds: Float): Long? {
    if (!seconds.isFinite() || seconds < 0f) return null
    return (seconds * 1000.0).toLong().takeIf { it <= MAX_MEDIA_MS }
}

internal fun videoRate(value: Float): Float? = when {
    !value.isFinite() || value * 1000.0 >= Int.MAX_VALUE -> null
    value <= 0f -> 0f
    else -> value.coerceAtLeast(0.1f)
}

// rate is 0 while buffering; speed is the configured rate regardless of pause state
// native reads the effective rate, overlay reads playWhenReady + speed + skipSilence
data class PlaybackSnapshot(
    val position: Float,
    val duration: Float,
    val rate: Float,
    val ready: Boolean,
    val playWhenReady: Boolean,
    val speed: Float = 1f,
    val skipSilence: Boolean = false,
    val buffering: Boolean = false,
    val retry: Int = 0,
)

// exoplayer calls stay on the main thread; native only reads the onPlaybackInfo snapshot
class AirPlayVideoPlayer(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    // Native callbacks may arrive before the main looper drains a pending retry.
    private val generation = AtomicLong()
    private var current = 0L
    private var recovery: PlaybackRecovery? = null
    private val bufferWatch = BufferWatch()
    private var owner: CastSession? = null
    private var scrubbing = false
    private fun later(delayMs: Long, block: () -> Unit): () -> Unit {
        val task = Runnable(block)
        mainHandler.postDelayed(task, delayMs)
        return { mainHandler.removeCallbacks(task) }
    }
    private var pendingSurface: Surface? = null
    private var clientGain = 1f

    var onPlaybackInfo: ((PlaybackSnapshot) -> Unit)? = null
    var onVideoSize: ((width: Int, height: Int, aspect: Float) -> Unit)? = null
    var onTitle: ((String?) -> Unit)? = null
    var onEnded: ((CastSession, Failure?) -> Unit)? = null
    var onRetry: ((CastSession, Failure) -> Unit)? = null
    var onBuffering: ((session: CastSession, waiting: Boolean, playing: Boolean, interrupted: Boolean) -> Unit)? = null

    private val _reportTick = object : Runnable {
        override fun run() {
            if (current != generation.get() || player == null) return
            val p = player ?: return
            val waiting = p.playbackState == Player.STATE_BUFFERING && p.playWhenReady &&
                !scrubbing && p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
            if (bufferWatch.stalled(SystemClock.elapsedRealtime(), waiting, p.currentPosition, p.bufferedPosition)) {
                retryOrEnd(p, Failure.STALLED, p.isCurrentMediaItemLive)
                if (current != generation.get()) return
            }
            _reportPlaybackInfo()
            scheduleReport(p)
        }
    }

    private fun scheduleReport(p: ExoPlayer) {
        if (p !== player || current != generation.get()) return
        mainHandler.removeCallbacks(_reportTick)
        if (p.playbackState == Player.STATE_ENDED) return
        // A paused, ready player has a stable position. Listener events wake reporting when
        // the sender, seek bar or remote changes it. Keep watching stalls and retries.
        if (p.playWhenReady || scrubbing || (recovery?.indicator ?: 0) > 0 ||
            p.playbackState == Player.STATE_BUFFERING) {
            mainHandler.postDelayed(_reportTick, REPORT_INTERVAL_MS)
        }
    }

    private fun fail(failure: Failure) {
        val session = owner ?: return
        if (current != generation.get()) return
        android.widget.Toast.makeText(context, failure.hint, android.widget.Toast.LENGTH_LONG).show()
        onEnded?.invoke(session, failure)
    }

    private fun retryOrEnd(p: ExoPlayer, failure: Failure, live: Boolean) {
        val epoch = current
        val session = owner ?: return
        if (epoch != generation.get() || p !== player) return
        bufferWatch.reset()
        val position = p.currentPosition
        val buffered = p.bufferedPosition
        val scheduled = recovery?.retry(failure, stillWaiting = {
            // A late packet, user pause or seek during backoff invalidates this intervention.
            epoch == generation.get() && p === player &&
                (failure != Failure.STALLED || (p.playWhenReady && !scrubbing &&
                    p.playbackState == Player.STATE_BUFFERING &&
                    p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
                    p.currentPosition == position && p.bufferedPosition == buffered))
        }) {
            if (epoch == generation.get() && p === player) {
                try {
                    // prepare() alone is a no-op unless the player is idle.
                    if (failure == Failure.STALLED) p.stop()
                    // Keep the current VOD position and playWhenReady, including changes during backoff.
                    onRetry?.invoke(session, failure)
                    if (live) p.seekToDefaultPosition()
                    p.prepare()
                } catch (_: RuntimeException) {
                    fail(Failure.OTHER)
                }
            }
        } == true
        if (!scheduled) fail(failure)
    }

    private val _listener = object : Player.Listener {
        @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
        override fun onPlayerError(error: PlaybackException) {
            val p = player ?: return
            val epoch = current
            if (epoch != generation.get()) return
            val http = generateSequence<Throwable>(error) { it.cause }.take(8)
                .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
            val failure = Failure.classify(error.errorCode, http)
            val live = p.isCurrentMediaItemLive || error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW
            Log.w(TAG, "playback error: ${error.errorCodeName} http=$http")
            retryOrEnd(p, failure, live)
            _reportPlaybackInfo()
        }
        override fun onPlaybackStateChanged(state: Int) {
            if (current != generation.get()) return
            if (state != Player.STATE_BUFFERING) bufferWatch.reset()
            if (state == Player.STATE_READY) recovery?.ready()
            if (state == Player.STATE_ENDED) owner?.let { onEnded?.invoke(it, null) }
        }
        override fun onEvents(player: Player, events: Player.Events) {
            val p = this@AirPlayVideoPlayer.player ?: return
            if (p !== player || current != generation.get()) return
            // Report timeline changes immediately so the sender can release a held HLS /play.
            if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_PLAYBACK_PARAMETERS_CHANGED, Player.EVENT_SKIP_SILENCE_ENABLED_CHANGED,
                    Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED)) {
                _reportPlaybackInfo()
                scheduleReport(p)
            }
        }
        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            if (current != generation.get()) return
            onTitle?.invoke(mediaMetadata.title?.toString())
        }
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (current != generation.get() || videoSize.height == 0) return
            val width = (videoSize.width * videoSize.pixelWidthHeightRatio).toInt()
            onVideoSize?.invoke(width, videoSize.height, width.toFloat() / videoSize.height)
        }
    }

    fun play(location: String, startPositionMs: Long, session: CastSession) {
        val epoch = generation.incrementAndGet()
        mainHandler.post {
            if (epoch != generation.get()) return@post
            _stopInternal(reportStopped = false)
            current = epoch
            owner = session
            recovery = PlaybackRecovery(::later)
            try {
                val p = tvPlayer(context)
                player = p
                p.addListener(_listener)
                pendingSurface?.takeIf { it.isValid }?.let { p.setVideoSurface(it) }
                p.volume = clientGain
                p.setMediaItem(MediaItem.fromUri(location), startPositionMs)
                p.playWhenReady = true
                p.prepare()
                onPlaybackInfo?.invoke(PlaybackSnapshot(startPositionMs / 1000f, 0f, 0f, false, true))
                scheduleReport(p)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Player setup failed: ${e.javaClass.simpleName}")
                if (epoch == generation.get()) fail(Failure.FORMAT)
            }
        }
    }

    // A movie can be replaced while an earlier sender command is still queued.
    private fun command(action: (ExoPlayer) -> Unit): Boolean {
        val epoch = generation.get()
        return mainHandler.post {
            if (epoch == current && epoch == generation.get()) player?.let(action)
        }
    }

    fun scrub(positionSeconds: Float) = command { p ->
        videoPositionMs(positionSeconds)?.let { seek(p, boundedPositionMs(it, p.duration)) }
    }

    private fun seek(p: ExoPlayer, position: Long) {
        // Mark the interruption before seekTo can synchronously report BUFFERING.
        owner?.let { onBuffering?.invoke(it, false, false, true) }
        p.seekTo(position)
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun setScrubbing(enabled: Boolean) = command { p ->
        scrubbing = enabled
        if (enabled) owner?.let { onBuffering?.invoke(it, false, false, true) }
        bufferWatch.reset()
        p.isScrubbingModeEnabled = enabled
        scheduleReport(p)
    }

    fun setRate(rate: Float) = command { p ->
        val speed = videoRate(rate) ?: return@command
        if (speed == 0f) {
            p.playWhenReady = false
        } else {
            p.playbackParameters = PlaybackParameters(speed)
            p.playWhenReady = true
        }
    }

    fun setPlaying(playing: Boolean) = command { p ->
        p.playWhenReady = playing
    }

    // A local speed change must not resume a paused player.
    fun setSpeed(speed: Float) = command { p ->
        videoRate(speed)?.takeIf { it > 0f }?.let { p.playbackParameters = PlaybackParameters(it) }
    }

    // linear, unity unless sender volume isn't synced to receiver
    fun setClientGain(gain: Float) = mainHandler.post {
        clientGain = gain
        player?.volume = gain
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun setSkipSilence(enabled: Boolean) = command { p ->
        p.skipSilenceEnabled = enabled
    }

    fun seekBy(deltaMs: Long) = command { p ->
        seek(p, p.tvPositionMs(offsetMs = deltaMs))
    }

    fun setSurface(surface: Surface) = mainHandler.post {
        if (!surface.isValid) return@post
        pendingSurface = surface
        player?.setVideoSurface(surface)
    }

    // no-op if a newer surface already replaced this one
    fun clearSurface(surface: Surface) = mainHandler.post {
        if (pendingSurface !== surface) return@post
        pendingSurface = null
        player?.setVideoSurface(null)
    }

    fun stop() {
        val epoch = generation.incrementAndGet()
        mainHandler.post { if (epoch == generation.get()) _stopInternal(reportStopped = true) }
    }

    private fun _stopInternal(reportStopped: Boolean) {
        mainHandler.removeCallbacks(_reportTick)
        owner = null
        scrubbing = false
        bufferWatch.reset()
        recovery?.ready()
        recovery = null
        val previous = player
        player = null
        if (previous != null) {
            try {
                previous.removeListener(_listener)
                previous.release()
            } catch (e: RuntimeException) {
                Log.w(TAG, "Player release failed: ${e.javaClass.simpleName}")
            }
        }
        // duration=-1 is the "video finished" sentinel for the playback-info handler
        if (reportStopped) {
            onPlaybackInfo?.invoke(PlaybackSnapshot(0f, -1f, 0f, false, false))
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun _reportPlaybackInfo() {
        val p = player ?: return
        if (current != generation.get()) return
        recovery?.playing(SystemClock.elapsedRealtime(), p.isPlaying)
        val retry = recovery?.indicator ?: 0
        val interrupted = scrubbing || p.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE
        owner?.let { onBuffering?.invoke(it, p.playWhenReady && !interrupted &&
            (retry > 0 || p.playbackState == Player.STATE_BUFFERING), p.isPlaying, interrupted) }
        val durationMs = p.duration
        val position = p.tvPositionMs(durationMs) / 1000f
        // 0 = live/unknown (TIME_UNSET); a real value only exists for vod
        val duration = durationMs.coerceAtLeast(0L) / 1000f
        val rate = if (p.playWhenReady && p.playbackState == Player.STATE_READY) p.playbackParameters.speed else 0f
        // readyToPlay = the timeline is established, NOT exoplayer's buffering state: for vod that means the duration is known; for live there is no duration so being playable is enough. the sender holds its timeline (and /play) until this, so it must not go true early
        val ready = if (p.isCurrentMediaItemLive) p.playbackState == Player.STATE_READY
                    else durationMs != C.TIME_UNSET
        onPlaybackInfo?.invoke(
            PlaybackSnapshot(
                position = position,
                duration = duration,
                rate = rate,
                ready = ready,
                playWhenReady = p.playWhenReady && p.playbackState != Player.STATE_ENDED,
                speed = p.playbackParameters.speed,
                skipSilence = p.skipSilenceEnabled,
                buffering = retry > 0 || p.playbackState == Player.STATE_BUFFERING,
                retry = retry,
            )
        )
    }

    companion object {
        private const val TAG = "AirPlayVideoPlayer"
        private const val REPORT_INTERVAL_MS = 250L
    }
}
