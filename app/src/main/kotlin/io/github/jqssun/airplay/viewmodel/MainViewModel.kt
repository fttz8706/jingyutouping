package io.github.jqssun.airplay.viewmodel

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import io.github.jqssun.airplay.Pref
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.audio.TrackInfo
import io.github.jqssun.airplay.audio.MusicSleep
import io.github.jqssun.airplay.discovery.Discovery
import io.github.jqssun.airplay.renderer.MirrorPreset
import io.github.jqssun.airplay.renderer.MirrorReport
import io.github.jqssun.airplay.get
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.service.BackgroundWindow
import io.github.jqssun.airplay.service.CastSession
import io.github.jqssun.airplay.service.CastReport
import io.github.jqssun.airplay.service.PairingPrompt
import io.github.jqssun.airplay.service.AirPlayService.ServerState
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlin.math.abs

enum class LocalNetworkAccess { GRANTED, ASK, SETTINGS }

data class AudioDebug(
    val backlogMs: Int,
    val tunedCushionMs: Int,
    val trims: Int,
    val drops: Int,
    val silences: Int,
    val underruns: Int,
    val xrun: Int,
    val decodeMeanUs: Int,
    val decodeMaxUs: Int,
    val decodeHeld: Int,
    val decodeErrors: Int,
)

data class DebugInfo(
    val videoCodec: String = "",
    val videoRes: String = "",
    val videoFps: Int = 0,
    val videoBitrate: Long = 0,
    val videoFrames: Long = 0,
    val droppedFrames: Long = 0,
    val framePacingJitterUs: Long = 0,
    val audioCodec: String = "",
    val serverVolume: Int = 100,
    val clientVolume: Int = 100,
    val audio: AudioDebug? = null,
    val connections: Int = 0,
) {
    val bitrateStr: String get() {
        val kbps = videoBitrate / 1000
        return if (kbps >= 1000) "${"%.1f".format(kbps / 1000.0)} Mbps" else "$kbps Kbps"
    }
    val jitterStr: String get() {
        return if (framePacingJitterUs >= 1000) {
            "${"%.1f".format(framePacingJitterUs / 1000.0)} ms"
        } else {
            "$framePacingJitterUs us"
        }
    }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
    private val receiver = MutableStateFlow<AirPlayService?>(null)
    private val service get() = receiver.value
    val dacpPlayer: Player? get() = service?.dacpPlayer

    fun audioScanBegin(forward: Boolean) {
        service?.dacpController?.let { if (forward) it.beginFastForward() else it.beginRewind() }
    }
    fun audioScanEnd() { service?.dacpController?.playResume() }

    private val _serverState = MutableStateFlow(ServerState.STOPPED)
    val serverState: StateFlow<ServerState> = _serverState.asStateFlow()

    private val _connectionCount = MutableStateFlow(0)
    val connectionCount: StateFlow<Int> = _connectionCount.asStateFlow()

    private val _pin = MutableStateFlow<PairingPrompt?>(null)
    val pin = _pin.asStateFlow()
    private val _casting = MutableStateFlow<CastSession?>(null)
    val casting = _casting.asStateFlow()
    private val _waitingForNext = MutableStateFlow(false)
    val waitingForNext = _waitingForNext.asStateFlow()

    private val _videoAspect = MutableStateFlow(16f / 9f)
    val videoAspect: StateFlow<Float> = _videoAspect.asStateFlow()

    private val _videoResolution = MutableStateFlow("")
    val videoResolution: StateFlow<String> = _videoResolution.asStateFlow()

    // SharedPreferences delivers changes on the main thread. A single listener also handles clear().
    private val _prefStates = mutableMapOf<Pref<*>, MutableStateFlow<*>>()
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null) _prefStates.keys.forEach { refresh(it) }
        else Prefs.all[key]?.let { refresh(it) }
    }
    init { prefs.registerOnSharedPreferenceChangeListener(listener) }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> refresh(p: Pref<T>) {
        (_prefStates[p] as? MutableStateFlow<T>)?.value = prefs[p]
    }

    override fun onCleared() {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
        receiver.value = null
        super.onCleared()
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> pref(p: Pref<T>): StateFlow<T> = _prefStates.getOrPut(p) {
        MutableStateFlow(prefs[p])
    } as StateFlow<T>

    fun <T : Any> set(p: Pref<T>, v: T) { p.write(prefs, v) }

    internal fun debugSnapshot() = service?.collectDebugInfo() ?: DebugInfo()

    private val _localNetwork = MutableStateFlow(LocalNetworkAccess.GRANTED)
    val localNetwork: StateFlow<LocalNetworkAccess> = _localNetwork.asStateFlow()
    fun setLocalNetwork(v: LocalNetworkAccess) { _localNetwork.value = v }

    // audio mode
    private val _audioOnly = MutableStateFlow(false)
    val audioOnly: StateFlow<Boolean> = _audioOnly.asStateFlow()

    private val _musicSleep = MutableStateFlow<MusicSleep?>(null)
    val musicSleep = _musicSleep.asStateFlow()

    fun setMusicSleep(expected: MusicSleep, minutes: Int) {
        service?.setMusicSleep(expected, minutes)
        _musicSleep.value = service?.musicSleep?.value
    }

    private val _videoPlaybackActive = MutableStateFlow(false)
    val videoPlaybackActive: StateFlow<Boolean> = _videoPlaybackActive.asStateFlow()

    // video channel polling but /play not received yet
    private val _videoSessionPending = MutableStateFlow(false)
    val videoSessionPending: StateFlow<Boolean> = _videoSessionPending.asStateFlow()

    // airplay video transport overlay state

    // bumping the tick shows the overlay and restarts its auto-hide timer
    private val _videoOverlayTick = MutableStateFlow(0L)
    val videoOverlayTick: StateFlow<Long> = _videoOverlayTick.asStateFlow()

    private val _videoPositionMs = MutableStateFlow(0L)
    val videoPositionMs: StateFlow<Long> = _videoPositionMs.asStateFlow()

    private val _videoDurationMs = MutableStateFlow(0L)
    val videoDurationMs: StateFlow<Long> = _videoDurationMs.asStateFlow()

    private val _videoPlaybackAspect = MutableStateFlow(16f / 9f)
    val videoPlaybackAspect: StateFlow<Float> = _videoPlaybackAspect.asStateFlow()

    private val _videoPlaybackSize = MutableStateFlow<Pair<Int, Int>?>(null)
    val videoPlaybackSize: StateFlow<Pair<Int, Int>?> = _videoPlaybackSize.asStateFlow()

    private val _videoBuffering = MutableStateFlow(false)
    val videoBuffering: StateFlow<Boolean> = _videoBuffering.asStateFlow()

    private val _videoTitle = MutableStateFlow("")
    val videoTitle: StateFlow<String> = _videoTitle.asStateFlow()


    // optimistic for instant icon feedback, re-synced from the delayed snapshot
    private val _videoPlaying = MutableStateFlow(true)
    val videoPlaying: StateFlow<Boolean> = _videoPlaying.asStateFlow()
    private var _videoActionAt = 0L


    // mirror the player's playback parameters; sender /rate commands reset speed to 1
    private val _videoSpeed = MutableStateFlow(1f)
    val videoSpeed: StateFlow<Float> = _videoSpeed.asStateFlow()
    private val _videoSkipSilence = MutableStateFlow(false)
    val videoSkipSilence: StateFlow<Boolean> = _videoSkipSilence.asStateFlow()
    private var _videoParamsActionAt = 0L

    // non-null while a scrub is in flight; committed once after a debounce
    private val _videoScrubPositionMs = MutableStateFlow<Long?>(null)
    val videoScrubPositionMs: StateFlow<Long?> = _videoScrubPositionMs.asStateFlow()
    private var _scrubJob: Job? = null
    private var actionSync: Job? = null
    private var _lastVideoPlaySeq = 0L

    private val _mirroringActive = MutableStateFlow(false)
    val mirroringActive: StateFlow<Boolean> = _mirroringActive.asStateFlow()

    private val _trackInfo = MutableStateFlow(TrackInfo())
    val trackInfo: StateFlow<TrackInfo> = _trackInfo.asStateFlow()


    private val _discovery = MutableStateFlow(Discovery())
    val discovery = _discovery.asStateFlow()
    private val _startupIssue = MutableStateFlow<String?>(null)
    val startupIssue = _startupIssue.asStateFlow()
    private val _retry = MutableStateFlow(0)
    val retry = _retry.asStateFlow()
    private val _mirrorReport = MutableStateFlow(MirrorReport())
    private val _recentReports = MutableStateFlow(emptyList<CastReport>())
    internal val recentReports = _recentReports.asStateFlow()
    internal fun currentReport(session: CastSession) = service?.diagnostics?.current(session)
    internal fun clearReports() {
        service?.diagnostics?.clear()
        _recentReports.value = emptyList()
    }
    val mirrorReport = _mirrorReport.asStateFlow()
    val decoderSummary get() = service?.videoRenderer?.decoderSummary.orEmpty()
    private val _compatibility = MutableStateFlow(false)
    val compatibility = _compatibility.asStateFlow()
    private val _backgroundWindow = MutableStateFlow(BackgroundWindow())
    internal val backgroundWindow = _backgroundWindow.asStateFlow()
    internal fun temporaryCompatibility(enable: Boolean) = service?.setCompatibilityOnce(enable) == true
    internal fun extendReception(minutes: Int) = service?.setBackgroundWindow(minutes) == true
    internal val receiverBinding = receiver.asStateFlow()
    internal val localChecks = io.github.jqssun.airplay.service.LocalChecks()

    fun refreshDiscovery() { service?.refreshDiscovery() }

    internal fun selectMirrorPreset(preset: MirrorPreset?): Boolean {
        val id = preset?.id.orEmpty()
        if (prefs[Prefs.MIRROR_PRESET] == id) return true
        if (service?.canChangeMirrorSettings() == false) return false
        return Prefs.MIRROR_PRESET.write(prefs, id)
    }

    fun applyProfile(size: String, fps: Int, adaptive: Int, codec: String) {
        prefs.edit().putString(Prefs.RESOLUTION.key, size)
            .putInt(Prefs.MAX_FPS.key, fps).putString(Prefs.H265.key, codec)
            .putInt(Prefs.AUDIO_ADAPTIVE_STEP.key, adaptive).apply()
    }

    fun reconnect() {
        service?.reconnect()
    }

    // service binding
    fun bindService(svc: AirPlayService) {
        if (service !== svc) resetTransport()
        receiver.value = svc
        updateFromService()
    }

    // Owned by the visible Activity. Restarting, replacing or losing the service cancels
    // subscriptions and expiry timers together. Coalesce related native callbacks into a snapshot.
    internal suspend fun observeReceiver() {
        receiver.collectLatest { svc ->
            if (svc == null) return@collectLatest
            coroutineScope {
                launch {
                    svc.videoPollUntil.collectLatest poll@{ until ->
                        if (service !== svc) return@poll
                        _videoSessionPending.value = svc.videoSessionPending()
                        val remaining = until - SystemClock.elapsedRealtime()
                        if (remaining > 0) {
                            delay(remaining)
                            if (service === svc) _videoSessionPending.value = svc.videoSessionPending()
                        }
                    }
                }
                launch {
                    svc.videoPlaybackInfo.collect {
                        if (service === svc && svc.videoPlaybackActive.value) updateVideo(svc)
                    }
                }
                merge<Any?>(
                    svc.compatibility, svc.backgroundWindow, svc.serverState, svc.discovery, svc.startupIssue, svc.mirrorReports,
                    svc.diagnostics.reports, svc.connectionCount, svc.casting, svc.prompt,
                    svc.waitingForNext, svc.videoAspect, svc.videoResolution, svc.audioOnly,
                    svc.musicSleep, svc.mirroringActive, svc.trackInfo, svc.videoPlaySeq,
                    svc.videoPlaybackActive, svc.videoPlaybackAspect, svc.videoPlaybackSize, svc.videoTitle
                ).conflate().collect {
                    if (service === svc) updateFromService()
                }
            }
        }
    }

    fun unbindService() {
        receiver.value = null
        resetTransport()
        _compatibility.value = false
        _backgroundWindow.value = BackgroundWindow()
        _serverState.value = ServerState.STOPPED
        _connectionCount.value = 0
        _discovery.value = Discovery()
        _retry.value = 0
        _startupIssue.value = null
        _pin.value = null
        _casting.value = null
        _waitingForNext.value = false
        _trackInfo.value = TrackInfo()
        _videoPlaybackActive.value = false
        _videoSessionPending.value = false
        _mirroringActive.value = false
        _audioOnly.value = false
        _musicSleep.value = null
        _mirrorReport.value = MirrorReport()
        _recentReports.value = emptyList()
    }

    private fun resetTransport() {
        _scrubJob?.cancel()
        actionSync?.cancel()
        _videoScrubPositionMs.value = null
        _videoActionAt = 0L
        _videoParamsActionAt = 0L
        _videoPlaying.value = true
        _videoSpeed.value = 1f
        _videoSkipSilence.value = false
        _videoOverlayTick.value = 0
        _videoPositionMs.value = 0
        _videoDurationMs.value = 0
        _videoBuffering.value = false
        _videoPlaybackAspect.value = 16f / 9f
        _videoPlaybackSize.value = null
        _videoTitle.value = ""
        _retry.value = 0
    }

    // A paused player can remain silent after a local action. Reconcile even without a new frame.
    private fun syncAfterAction() {
        val owner = service ?: return
        val seq = owner.videoPlaySeq.value
        actionSync?.cancel()
        actionSync = viewModelScope.launch {
            delay(VIDEO_ACTION_SYNC_HOLD_MS)
            if (service === owner && seq == owner.videoPlaySeq.value) updateVideo(owner)
        }
    }

    fun startServer() {
        set(Prefs.AUTO_START, true)
        service?.startServer()
    }

    fun pauseReception() {
        set(Prefs.AUTO_START, false)
        service?.stopServer()
    }

    fun onSurfaceAvailable(surface: Surface) {
        service?.setVideoSurface(surface)
    }

    fun onSurfaceDestroyed(surface: Surface) {
        service?.clearVideoSurface(surface)
    }

    fun onVideoPlaybackSurfaceAvailable(surface: Surface) {
        service?.setVideoPlaybackSurface(surface)
    }

    fun onVideoPlaybackSurfaceDestroyed(surface: Surface) {
        service?.clearVideoPlaybackSurface(surface)
    }

    fun toggleVideoPlayPause(showOverlay: Boolean = true) = setVideoPlaying(!_videoPlaying.value, showOverlay)

    fun setVideoPlaying(playing: Boolean, showOverlay: Boolean = true) {
        // pending session: there is no local media yet, nothing to toggle
        if (!_videoPlaybackActive.value) return
        _videoPlaying.value = playing
        _videoActionAt = SystemClock.elapsedRealtime()
        service?.setVideoPlaying(playing)
        syncAfterAction()
        if (showOverlay) showVideoOverlay()
    }

    // hold the target until the reported position catches up (hls rebuffer)
    private suspend fun _holdScrubUntilSettled(target: Long) {
        val deadline = SystemClock.elapsedRealtime() + SCRUB_SETTLE_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            delay(SCRUB_SETTLE_POLL_MS)
            if (abs(_videoPositionMs.value - target) <= SCRUB_SETTLE_EPSILON_MS) break
        }
        _videoScrubPositionMs.value = null
    }

    // drag-seek: live seeks under scrubbing mode, settle-hold on release
    fun startVideoScrub() {
        _scrubJob?.cancel()
        service?.setVideoScrubbing(true)
    }

    fun scrubVideoTo(positionMs: Long) {
        val duration = _videoDurationMs.value
        if (duration <= 0) return
        val target = positionMs.coerceIn(0L, duration)
        _videoScrubPositionMs.value = target
        service?.seekVideoTo(target)
    }

    fun endVideoScrub() {
        service?.setVideoScrubbing(false)
        _scrubJob?.cancel()
        _scrubJob = viewModelScope.launch {
            _holdScrubUntilSettled(_videoScrubPositionMs.value ?: return@launch)
        }
    }

    fun showVideoOverlay() {
        _videoOverlayTick.value++
    }

    fun stopVideoPlayback() {
        service?.stopVideoPlayback()
    }

    fun setVideoSpeed(speed: Float) {
        val value = speed.coerceIn(0.2f, 4f)
        _videoSpeed.value = value
        _videoParamsActionAt = SystemClock.elapsedRealtime()
        service?.setVideoSpeed(value)
        syncAfterAction()
    }

    fun setVideoSkipSilence(enabled: Boolean) {
        _videoSkipSilence.value = enabled
        _videoParamsActionAt = SystemClock.elapsedRealtime()
        service?.setVideoSkipSilence(enabled)
        syncAfterAction()
    }

    fun seekVideoBy(deltaMs: Long) {
        service?.seekVideoBy(deltaMs)
    }

    fun answerPin(prompt: PairingPrompt, show: Boolean) {
        service?.answerPin(prompt, show)
        updateFromService()
    }

    fun togglePrivacy(session: CastSession) {
        service?.togglePrivacy(session)
        updateFromService()
    }

    fun switchDevice(session: CastSession) {
        service?.switchDevice(session)
        updateFromService()
    }

    fun updateFromService() {
        service?.let {
            _compatibility.value = it.compatibility.value
            _backgroundWindow.value = it.backgroundWindow.value
            _serverState.value = it.serverState.value
            _discovery.value = it.discovery.value
            _startupIssue.value = it.startupIssue.value
            _mirrorReport.value = it.mirrorReport
            _recentReports.value = it.diagnostics.recent()
            _connectionCount.value = it.connectionCount.value
            _casting.value = it.casting.value
            _pin.value = it.prompt.value
            _waitingForNext.value = it.waitingForNext.value
            _videoAspect.value = it.videoAspect.value
            _videoResolution.value = it.videoResolution.value
            _audioOnly.value = it.audioOnly.value
            _musicSleep.value = it.musicSleep.value
            _videoSessionPending.value = it.videoSessionPending()
            _mirroringActive.value = it.mirroringActive.value
            _trackInfo.value = it.trackInfo.value
            updateVideo(it)
        }
    }

    private fun updateVideo(svc: AirPlayService) {
        val active = svc.videoPlaybackActive.value
        val sequence = svc.videoPlaySeq.value
        if (sequence != _lastVideoPlaySeq || !active && _videoPlaybackActive.value) {
            _lastVideoPlaySeq = sequence
            resetTransport()
        }
        _videoPlaybackActive.value = active
        if (!active) return
        val info = svc.videoPlaybackInfo.value
        val now = SystemClock.elapsedRealtime()
        _videoPositionMs.value = info.positionMs
        _videoDurationMs.value = info.durationMs
        if (_videoParamsActionAt == 0L || now - _videoParamsActionAt >= VIDEO_ACTION_SYNC_HOLD_MS) {
            _videoSpeed.value = info.speed
            _videoSkipSilence.value = info.skipSilence
        }
        _videoBuffering.value = info.buffering
        _retry.value = info.retry
        _videoPlaybackAspect.value = svc.videoPlaybackAspect.value
        _videoPlaybackSize.value = svc.videoPlaybackSize.value
        _videoTitle.value = svc.videoTitle.value.ifEmpty { svc.trackInfo.value.title }
        if (_videoActionAt == 0L || now - _videoActionAt >= VIDEO_ACTION_SYNC_HOLD_MS) {
            _videoPlaying.value = info.playing
        }
    }

    private companion object {
        // post-commit: show the target until within epsilon, give up after the timeout
        const val SCRUB_SETTLE_POLL_MS = 100L
        const val SCRUB_SETTLE_EPSILON_MS = 2_000L
        const val SCRUB_SETTLE_TIMEOUT_MS = 3_000L
        // raise if the play/pause icon flickers back right after a local toggle
        const val VIDEO_ACTION_SYNC_HOLD_MS = 700L
    }
}
