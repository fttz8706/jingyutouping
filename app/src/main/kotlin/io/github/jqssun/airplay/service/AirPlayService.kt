package io.github.jqssun.airplay.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import android.view.Surface
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.os.ConfigurationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.media.app.NotificationCompat as MediaNotificationCompat
import io.github.jqssun.airplay.MainActivity
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.R
import io.github.jqssun.airplay.changes
import io.github.jqssun.airplay.get
import io.github.jqssun.airplay.hasLocalNetwork
import io.github.jqssun.airplay.observe
import io.github.jqssun.airplay.realDisplaySize
import io.github.jqssun.airplay.audio.DacpController
import io.github.jqssun.airplay.audio.DacpPlayer
import io.github.jqssun.airplay.audio.MusicSleep
import io.github.jqssun.airplay.audio.MusicSleepTimer
import io.github.jqssun.airplay.audio.DmapParser
import io.github.jqssun.airplay.audio.TrackInfo
import io.github.jqssun.airplay.audio.VolumeBroadcast
import io.github.jqssun.airplay.bridge.LogListener
import io.github.jqssun.airplay.bridge.NativeBridge
import io.github.jqssun.airplay.bridge.RaopCallbackHandler
import io.github.jqssun.airplay.discovery.MdnsService
import io.github.jqssun.airplay.discovery.Discovery
import io.github.jqssun.airplay.discovery.MIRROR
import io.github.jqssun.airplay.discovery.MUSIC
import io.github.jqssun.airplay.discovery.NsdServiceManager
import io.github.jqssun.airplay.discovery.UsbMdnsAdvertiser
import io.github.jqssun.airplay.renderer.AirPlayVideoPlayer
import io.github.jqssun.airplay.renderer.videoPositionMs
import io.github.jqssun.airplay.renderer.AudioRenderer
import io.github.jqssun.airplay.renderer.DecoderSelector
import io.github.jqssun.airplay.renderer.decodeTvImage
import io.github.jqssun.airplay.renderer.VideoRenderer
import io.github.jqssun.airplay.renderer.MirrorHealth
import io.github.jqssun.airplay.renderer.MirrorLimit
import io.github.jqssun.airplay.renderer.MirrorQuality
import io.github.jqssun.airplay.renderer.MirrorReport
import io.github.jqssun.airplay.renderer.mirrorSettings
import io.github.jqssun.airplay.viewmodel.DebugInfo
import java.net.NetworkInterface
import java.security.SecureRandom
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// Only this service instance owns the window. A null deadline means the TV hasn't left yet.
internal data class BackgroundWindow(val minutes: Int = 0, val deadlineMs: Long? = null) {
    val started get() = deadlineMs != null
}

data class VideoPlaybackInfo(
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val playing: Boolean = true,
    val speed: Float = 1f,
    val skipSilence: Boolean = false,
    val buffering: Boolean = false,
    val retry: Int = 0,
)

class AirPlayService : LifecycleService(), RaopCallbackHandler, LogListener {

    private var nativeHandle = 0L
    private var listening = false
    private var nsdManager: NsdServiceManager? = null
    private var usbAdvertiser: UsbMdnsAdvertiser? = null
    private var foregroundStarted = false
    private var lastOrientation = Configuration.ORIENTATION_UNDEFINED

    val videoRenderer = VideoRenderer(this)
    val audioRenderer = AudioRenderer()
    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val airPlayVideoPlayer by lazy { AirPlayVideoPlayer(this) }
    private val prefs: SharedPreferences by lazy {
        getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
    }
    private val _serverState = MutableStateFlow(ServerState.STOPPED)
    val serverState = _serverState.asStateFlow()

    private val _connectionCount = MutableStateFlow(0)
    val connectionCount = _connectionCount.asStateFlow()
    @Volatile private var streamEpoch = Any()

    private val _videoAspect = MutableStateFlow(16f / 9f)
    val videoAspect = _videoAspect.asStateFlow()

    private val _videoResolution = MutableStateFlow("")
    val videoResolution = _videoResolution.asStateFlow()

    private val _audioOnly = MutableStateFlow(false)
    val audioOnly = _audioOnly.asStateFlow()

    private val sleepTimer = MusicSleepTimer(SystemClock::elapsedRealtime)
    val musicSleep = sleepTimer.state

    private fun musicOnly() = _serverState.value == ServerState.RUNNING &&
        _connectionCount.value > 0 && _audioOnly.value && !_mirroringActive.value &&
        !_videoPlaybackActive.value && prompt.value == null

    fun setMusicSleep(expected: MusicSleep, minutes: Int) =
        musicOnly() && sleepTimer.set(expected, minutes)

    private val _videoPlaybackActive = MutableStateFlow(false)
    val videoPlaybackActive = _videoPlaybackActive.asStateFlow()

    private val _videoPlaybackInfo = MutableStateFlow(VideoPlaybackInfo())
    val videoPlaybackInfo = _videoPlaybackInfo.asStateFlow()

    // bumped per /play so the ui resets transport state on back-to-back plays too
    private val _videoPlaySeq = MutableStateFlow(0L)
    val videoPlaySeq = _videoPlaySeq.asStateFlow()

    private val _videoPlaybackAspect = MutableStateFlow(16f / 9f)
    val videoPlaybackAspect = _videoPlaybackAspect.asStateFlow()

    private val _videoPlaybackSize = MutableStateFlow<Pair<Int, Int>?>(null)
    val videoPlaybackSize = _videoPlaybackSize.asStateFlow()

    // container/manifest metadata
    private val _videoTitle = MutableStateFlow("")
    val videoTitle = _videoTitle.asStateFlow()

    // recent /playback-info polls with no playback = pending video; polls start ~1s before /play
    private val _videoPollUntil = MutableStateFlow(0L)
    internal val videoPollUntil = _videoPollUntil.asStateFlow()
    @Volatile private var _videoPollSuppressed = false

    fun videoSessionPending(): Boolean =
        !_videoPlaybackActive.value && !_audioOnly.value && !_mirroringActive.value &&
            !_videoPollSuppressed && SystemClock.elapsedRealtime() < _videoPollUntil.value

    // set once mirroring reports a real size; stops with session
    private val _mirroringActive = MutableStateFlow(false)
    val mirroringActive = _mirroringActive.asStateFlow()

    private val _trackInfo = MutableStateFlow(TrackInfo())
    val trackInfo = _trackInfo.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs = _durationMs.asStateFlow()

    private val _playing = MutableStateFlow(true)
    val playing = _playing.asStateFlow()

    @Volatile private var _progressBaseMs = 0L
    @Volatile private var _progressBaseTime = 0L

    fun currentPositionMs(): Long {
        if (_progressBaseTime == 0L || !_playing.value) return _positionMs.value
        val elapsed = SystemClock.elapsedRealtime() - _progressBaseTime
        return (_progressBaseMs + elapsed).coerceIn(0, _durationMs.value)
    }

    var dacpController: DacpController? = null
        private set
    lateinit var dacpPlayer: DacpPlayer
        private set
    private val _mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var _coverArtBytes: ByteArray? = null
    private class Artwork(val epoch: Any, val owner: CastSession?, val data: ByteArray)
    private val pendingArt = MutableStateFlow<Artwork?>(null)
    private var mediaSession: MediaSessionCompat? = null
    private var mediaReceiver: BroadcastReceiver? = null
    private var volumeReceiver: BroadcastReceiver? = null
    @Volatile private var _syncClientVol = Prefs.SYNC_CLIENT_VOLUME.def
    private var _pendingServerVolEchoes = 0
    // senders park volume at -30 as route closes
    private var _serverPreZeroIdx = -1
    @Volatile private var _clientVol: Float? = null
    private var _clientVolTarget = -1f
    private var _clientVolHint = 0
    private var _clientVolDir = 0
    private var _clientVolSteps = 0
    private val _clientVolTimeout = Runnable { _clientVolDriveEnd() }

    var logCallback: ((String) -> Unit)? = null

    private val pairing = PairingRequests()
    val prompt = pairing.prompt
    internal val diagnostics = CastDiagnostics(SystemClock::elapsedRealtime, System::currentTimeMillis)
    // A stream may end before its last socket closes. A fresh identity lets even
    // a connect/disconnect between two UI updates invalidate the previous exit.
    private val _endedCast = MutableStateFlow<Any?>(null)
    internal val endedCast = _endedCast.asStateFlow()
    internal fun dismissEndedCast(expected: Any) = _endedCast.compareAndSet(expected, null)

    internal fun idleAfterCast(expected: Any): Boolean =
        endedCast.value === expected && hostVisible && serverState.value == ServerState.RUNNING &&
            connectionCount.value == 0 && casting.value == null && prompt.value == null &&
            !videoSessionPending() && !mirroringActive.value && !audioOnly.value && !videoPlaybackActive.value &&
            !waitingForNext.value && localOwner == null

    @Volatile private var musicStream = false
    private val connectionGeneration = java.util.concurrent.atomic.AtomicLong()
    private fun mirrorCounts() = videoRenderer.run {
        val timing = firstFrames
        MirrorCounts(frameCount, outputFrames, droppedFrames, caughtUp, codecErrors,
            timing?.input, timing?.output, timing?.submitted)
    }
    private val control = CastControl(SystemClock::elapsedRealtime) { hidden ->
        audioRenderer.muteMirror(hidden)
        videoRenderer.hideMirror(hidden)
    }.apply {
        onTransition = { next ->
            diagnostics.transition(next, connectionGeneration.get(), mirrorCounts())
            _endedCast.value = if (next == null && hostVisible && prompt.value == null &&
                prefs[Prefs.RETURN_HOME_SECONDS] > 0) Any() else null
        }
    }
    val casting = control.session
    private var mirrorQuality = MirrorQuality(null)
    private val _mirrorReport = MutableStateFlow(MirrorReport())
    internal val mirrorReports = _mirrorReport.asStateFlow()
    var mirrorReport: MirrorReport
        get() = _mirrorReport.value
        private set(value) { _mirrorReport.value = value }
    private val _waitingForNext = MutableStateFlow(false)
    val waitingForNext = _waitingForNext.asStateFlow()

    fun togglePrivacy(expected: CastSession) {
        if (_mirroringActive.value && !_videoPlaybackActive.value && _connectionCount.value > 0) {
            control.toggle(expected)
        }
    }

    fun switchDevice(expected: CastSession) {
        if (_serverState.value != ServerState.RUNNING || casting.value !== expected) return
        // Stops the old sender, revokes its PIN and cancels playback jobs before advertising again.
        diagnostics.ending(expected, CastEnd.SWITCH)
        _restartServer(waitForNext = true)
    }

    fun answerPin(expected: PairingPrompt, show: Boolean) {
        if (show) {
            pairing.reveal(expected)
        } else if (pairing.clear(expected)) {
            _updateMediaNotification()
            // Dismissing visible digits should not interrupt the pending pairing exchange.
            if (expected.digits == null && casting.value == null) _restartServer()
        }
    }

    private fun log(msg: String) {
        Log.i(TAG, msg)
        logCallback?.invoke(msg)
    }

    override fun onLog(msg: String) {
        logCallback?.invoke(msg)
    }

    inner class LocalBinder : Binder() {
        val service: AirPlayService
            get() = this@AirPlayService
    }

    override fun onBind(intent: Intent): IBinder {
        super.onBind(intent)
        return LocalBinder()
    }

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        dacpController = DacpController(this)
        dacpPlayer = DacpPlayer(
            mainLooper,
            dacp = { dacpController },
            snapshot = {
                DacpPlayer.Snapshot(
                    track = _trackInfo.value,
                    artworkData = _coverArtBytes,
                    durationMs = _durationMs.value,
                    playing = _playing.value,
                    active = _audioOnly.value && _connectionCount.value > 0,
                )
            },
            positionMs = ::currentPositionMs,
            setPlaying = ::_setPlaying,
        )
        mediaSession = MediaSessionCompat(this, "AirPlay").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    if (_videoPlaybackActive.value) {
                        airPlayVideoPlayer.setPlaying(true)
                        return
                    }
                    _setPlaying(true)
                    dacpController?.play()
                }
                override fun onPause() {
                    if (_videoPlaybackActive.value) {
                        airPlayVideoPlayer.setPlaying(false)
                        return
                    }
                    _setPlaying(false)
                    dacpController?.pause()
                }
                override fun onStop() {
                    if (_videoPlaybackActive.value) stopVideoPlayback()
                }
                override fun onFastForward() {
                    if (_videoPlaybackActive.value) airPlayVideoPlayer.seekBy(VIDEO_SEEK_STEP_MS)
                }
                override fun onRewind() {
                    if (_videoPlaybackActive.value) airPlayVideoPlayer.seekBy(-VIDEO_SEEK_STEP_MS)
                }
                override fun onSeekTo(pos: Long) {
                    if (_videoPlaybackActive.value) airPlayVideoPlayer.scrub(pos / 1000f)
                }
                override fun onSkipToNext() {
                    if (!_videoPlaybackActive.value) dacpController?.nextItem()
                }
                override fun onSkipToPrevious() {
                    if (!_videoPlaybackActive.value) dacpController?.prevItem()
                }
            })
        }
        mediaReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    ACTION_PLAY_PAUSE -> togglePlayPause()
                    ACTION_NEXT -> dacpController?.nextItem()
                    ACTION_PREV -> dacpController?.prevItem()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(ACTION_PLAY_PAUSE)
            addAction(ACTION_NEXT)
            addAction(ACTION_PREV)
        }
        ContextCompat.registerReceiver(this, mediaReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        volumeReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.getIntExtra(VolumeBroadcast.EXTRA_STREAM_TYPE, -1) != AudioManager.STREAM_MUSIC) return
                val idx = intent.getIntExtra(VolumeBroadcast.EXTRA_VALUE, -1)
                val prev = intent.getIntExtra(VolumeBroadcast.EXTRA_PREV_VALUE, -1)
                if (idx < 0 || prev < 0 || idx == prev) return
                if (_pendingServerVolEchoes > 0) { _pendingServerVolEchoes--; return }
                if (!_syncClientVol || _connectionCount.value == 0) return
                val target = idx.toFloat() / _serverVolMax()
                Log.d(TAG, "receiver volume $prev -> $idx, sync sender to $target")
                _serverPreZeroIdx = -1
                _driveClientVol(target, if (idx > prev) 1 else -1)
            }
        }
        ContextCompat.registerReceiver(this, volumeReceiver, IntentFilter(VolumeBroadcast.ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED)

        airPlayVideoPlayer.onVideoSize = { width, height, aspect ->
            _videoPlaybackAspect.value = aspect
            _videoPlaybackSize.value = width to height
        }
        airPlayVideoPlayer.onTitle = { _videoTitle.value = it ?: "" }
        airPlayVideoPlayer.onRetry = diagnostics::retry
        airPlayVideoPlayer.onBuffering = diagnostics::video
        airPlayVideoPlayer.onEnded = { owner, failure ->
            if (casting.value === owner) {
                diagnostics.ending(owner, if (failure == null) CastEnd.FINISHED else CastEnd.FAILED, failure)
                _endVideoPlayback("AirPlay Video stopped (player)")
            }
        }
        airPlayVideoPlayer.onPlaybackInfo = { snapshot ->
            if (nativeHandle != 0L) {
                NativeBridge.nativeUpdatePlaybackInfo(nativeHandle, snapshot.position, snapshot.duration, snapshot.rate, snapshot.ready)
            }
            if (_videoPlaybackActive.value) {
                _updateVideoPlaybackState(snapshot.position, snapshot.rate)
                _videoPlaybackInfo.value = VideoPlaybackInfo(
                    positionMs = (snapshot.position * 1000).toLong(),
                    durationMs = if (snapshot.duration > 0f) (snapshot.duration * 1000).toLong() else 0L,
                    playing = snapshot.playWhenReady,
                    speed = snapshot.speed,
                    skipSilence = snapshot.skipSilence,
                    buffering = snapshot.buffering,
                    retry = snapshot.retry,
                )
            }
        }
        lifecycleScope.launch {
            pendingArt.collectLatest { request ->
                if (request == null) return@collectLatest
                try {
                    val bitmap = withContext(Dispatchers.Default) { decodeCover(request.data) }
                        ?: return@collectLatest
                    fun current() = request.epoch === streamEpoch && request.owner === casting.value &&
                        pendingArt.value === request && _connectionCount.value > 0
                    if (!current()) return@collectLatest
                    _trackInfo.update { if (current()) it.copy(coverArt = bitmap) else it }
                    if (!current()) return@collectLatest
                    _coverArtBytes = request.data.takeIf { it.size <= 512 * 1024 }
                    _updateMediaMetadata()
                    _refreshDacpPlayer()
                } finally {
                    pendingArt.compareAndSet(request, null)
                }
            }
        }
        lifecycleScope.launch {
            prompt.collectLatest { request ->
                if (request != null) {
                    delay(45_000)
                    if (pairing.clear(request)) _updateMediaNotification()
                }
            }
        }
        lifecycleScope.launch {
            sleepTimer.watch {
                // Ending reception is local. A delayed DACP command could reach a different sender.
                if (!musicOnly() || musicSleep.value != null) return@watch
                diagnostics.ending(casting.value, CastEnd.TIMER)
                if (hostVisible || keepInBackground) _restartServer() else stopServer()
            }
        }
        // The TV launcher and an idle foreground screen do not need a CPU lock. Preserve
        // background discovery when requested, and keep an active sender connected if the
        // display turns off. Keep the same lock when the sender opens more connections.
        lifecycleScope.launch {
            combine(_serverState, _connectionCount, prefs.observe { this[Prefs.RUN_IN_BACKGROUND] },
                waitingInBackground) { state, clients, background, temporary ->
                state == ServerState.RUNNING && (clients > 0 || background || temporary)
            }.distinctUntilChanged().collectLatest { needed ->
                if (needed) keepReceiverAwake()
            }
        }
        lifecycleScope.launch {
            prefs.observe { mirrorSettings().protect }.collect { videoRenderer.protect = it }
        }
        lifecycleScope.launch {
            casting.collectLatest { session ->
                if (session?.mode == CastMode.MIRROR && !session.hidden) monitorMirror(session)
            }
        }
        lifecycleScope.launch {
            casting.collectLatest { session ->
                if (session == null || diagnostics.current(session) == null) return@collectLatest
                var nextReading = 0L
                while (session === casting.value) {
                    val now = SystemClock.elapsedRealtime()
                    if (now >= nextReading) {
                        val reading = readTvResources(applicationContext)
                        if (session !== casting.value) return@collectLatest
                        diagnostics.resources(session, reading)
                        nextReading = now + RESOURCE_INTERVAL_MS
                    }
                    when (session.mode) {
                        CastMode.MUSIC -> {
                            val audio = audioRenderer.audioDebug()
                            diagnostics.sample(session, null, audio?.underruns, audio?.decodeErrors,
                                audioBufferMs = audio?.backlogMs)
                        }
                        CastMode.VIDEO -> diagnostics.tickVideo(session)
                        CastMode.MIRROR -> Unit // monitorMirror owns the faster loop.
                    }
                    delay(if (session.mode == CastMode.MIRROR) RESOURCE_INTERVAL_MS else TREND_INTERVAL_MS)
                }
            }
        }
        lifecycleScope.launch {
            prefs.audioConfigFlow()
                .debounce(AUDIO_CONFIG_DEBOUNCE_MS)
                .collect { audioRenderer.updateConfig(it) }
        }
        lifecycleScope.launch {
            prefs.observe { this[Prefs.SYNC_CLIENT_VOLUME] }.collect {
                _syncClientVol = it
                _clientVolDriveEnd()
                _applyClientVol()
            }
        }
        lifecycleScope.launch {
            // A start reads current settings and validates them before publishing. Changes made
            // while stopped, or a delayed request from a previous start, must not restart it again.
            prefs.changes()
                .mapNotNull { key ->
                    if (Prefs.all[key]?.restart == true && _serverState.value == ServerState.RUNNING)
                        startupJob else null
                }
                .debounce(SERVER_RESTART_DEBOUNCE_MS)
                .collect { owner ->
                    if (startupJob !== owner || _serverState.value != ServerState.RUNNING) return@collect
                    pendingSettings = true
                    _mainHandler.removeCallbacks(applyWhenIdle)
                    applyWhenIdle.run()
                }
        }
    }

    // Runs on Main. Ending the last connection, stopping the service or changing the
    // background preference cancels this lease. A stalled receiver cannot hold it forever.
    private suspend fun keepReceiverAwake() {
        try {
            val power = getSystemService(PowerManager::class.java) ?: return
            val lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "airplay:server")
            lock.setReferenceCounted(false)
            try {
                while (true) {
                    lock.acquire(WAKE_TIMEOUT_MS)
                    delay(WAKE_RENEW_MS)
                }
            } finally {
                if (lock.isHeld) lock.release()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            Log.w(TAG, "Receiver CPU lock unavailable", e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_START_SERVER) {
            try {
                promoteToForeground()
            } catch (e: RuntimeException) {
                Log.e(TAG, "Foreground service denied", e)
                startupIssue.value = "请在电视上打开镜屿投屏后启动接收"
                _failStart()
                return START_NOT_STICKY
            }
            _startServer(ensureServiceStarted = false)
        }
        return START_NOT_STICKY
    }

    val discovery = MutableStateFlow(Discovery())
    val startupIssue = MutableStateFlow<String?>(null)
    private var pendingSettings = false

    // These switches never write AUTO_START or the user's display preferences.
    private var localOwner: Any? = null
    private var resumeAfterLocal = false
    private val trial = MutableStateFlow(false)
    internal val compatibility = trial.asStateFlow()
    @Volatile private var trialUsed = false
    private val window = MutableStateFlow(BackgroundWindow())
    internal val backgroundWindow = window.asStateFlow()
    private var backgroundJob: Job? = null
    private val waitingInBackground = MutableStateFlow(false)
    internal val keepInBackground get() = prefs[Prefs.RUN_IN_BACKGROUND] || waitingInBackground.value

    /** Never interrupt an existing sender. A stale screen cannot resume a newer receiver. */
    internal fun suspendForLocal(): Any? {
        if (localOwner != null || _connectionCount.value > 0 || casting.value != null ||
            prompt.value != null || videoSessionPending()) return null
        val token = Any()
        localOwner = token
        resumeAfterLocal = _serverState.value == ServerState.RUNNING || _serverState.value == ServerState.STARTING
        if (resumeAfterLocal) {
            _shutdown()
            if (foregroundStarted && (window.value.minutes > 0 || keepInBackground)) {
                // Keep the already authorised foreground service, with all receiver sockets closed.
                // This avoids starting a new foreground service after the user leaves for the launcher.
                promoteToForeground()
            } else {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                foregroundStarted = false
                stopSelf()
            }
        }
        return token
    }

    internal fun resumeAfterLocal(token: Any) {
        if (localOwner !== token) return
        localOwner = null
        val restore = resumeAfterLocal && prefs[Prefs.AUTO_START]
        resumeAfterLocal = false
        if (restore && hasLocalNetwork() && (hostVisible || keepInBackground && foregroundStarted)) {
            _startServer(ensureServiceStarted = !foregroundStarted)
        } else if (foregroundStarted && _serverState.value == ServerState.STOPPED) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
            stopSelf()
        }
    }

    internal fun canChangeMirrorSettings(): Boolean =
        _connectionCount.value == 0 && localOwner == null && casting.value == null && prompt.value == null &&
            !videoSessionPending() && !videoPlaybackActive.value && !mirroringActive.value && !audioOnly.value

    internal fun setCompatibilityOnce(enable: Boolean): Boolean {
        if (_serverState.value != ServerState.RUNNING || !canChangeMirrorSettings()) return false
        trial.value = enable
        trialUsed = false
        _restartServer()
        return true
    }

    internal fun setBackgroundWindow(minutes: Int): Boolean {
        if (minutes == 0) {
            if (window.value.minutes != 0) endBackgroundWindow()
            return true
        }
        if (minutes !in BACKGROUND_MINUTES || !hostVisible || _serverState.value != ServerState.RUNNING) return false
        // A repeated confirmation must never grant a fresh window after returning to the TV.
        if (window.value.started) return minutes == window.value.minutes
        window.value = BackgroundWindow(minutes)
        return true
    }

    private fun clearBackgroundWindow() {
        backgroundJob?.cancel()
        backgroundJob = null
        waitingInBackground.value = false
        window.value = BackgroundWindow()
    }

    private fun endBackgroundWindow() {
        clearBackgroundWindow()
        stopWhenIdle.run()
    }

    private fun onVisibilityChanged(visible: Boolean) {
        val current = window.value
        if (current.minutes > 0 && (!visible || current.started)) {
            // Elapsed time includes sleep. Recheck the original deadline on every
            // transition, including a return to the foreground before the timer ran.
            val now = SystemClock.elapsedRealtime()
            val deadline = current.deadlineMs ?: (now + current.minutes * 60_000L)
            if (now >= deadline) {
                endBackgroundWindow()
            } else {
                if (!current.started) window.value = current.copy(deadlineMs = deadline)
                backgroundJob?.cancel()
                backgroundJob = lifecycleScope.launch {
                    delay(deadline - now)
                    endBackgroundWindow()
                }
            }
        }
        waitingInBackground.value = !visible && window.value.minutes > 0
        if (!visible && keepInBackground) localOwner?.let { resumeAfterLocal(it) }
    }

    fun refreshDiscovery() { nsdManager?.refreshSoon() }
    fun checkNetwork() { nsdManager?.checkNetwork() }

    private suspend fun monitorMirror(session: CastSession) {
        val connection = connectionGeneration.get()
        val v = videoRenderer
        var number = v.sessionNumber
        var health = MirrorHealth()
        while (session === casting.value && connection == connectionGeneration.get()) {
            if (v.sessionNumber != number) {
                number = v.sessionNumber
                health = MirrorHealth()
            }
            val audio = audioRenderer.audioDebug()
            health.sample(MirrorHealth.Sample(SystemClock.elapsedRealtime(), v.frameCount,
                v.droppedFrames, v.codecErrors, audio?.underruns ?: 0, v.caughtUp))
            if (session !== casting.value || connection != connectionGeneration.get()) return
            diagnostics.sample(session, mirrorCounts(), audio?.underruns, audio?.decodeErrors,
                audioBufferMs = audio?.backlogMs, pictureBufferMs = v.cushionMs, renderer = number)
            mirrorQuality.suggest(connection, health.step)
            val reason = health.reason ?: if (v.codecErrors > 0 && v.outputFrames == 0L)
                "未能解码镜像画面" else null
            mirrorReport = MirrorReport(mirrorQuality.current, mirrorQuality.proposed, reason,
                _videoResolution.value, v.recentFps(), v.droppedFrames, v.caughtUp, v.cushionMs, audio?.backlogMs)
            delay(TREND_INTERVAL_MS)
        }
    }

    private fun applyPendingSettings() {
        // A PIN or video poll may have arrived during the debounce, even before
        // connectionCount changed. Opening a socket cancels this retry until disconnect.
        if (!hostVisible && !keepInBackground) return
        if (canChangeMirrorSettings()) _restartServer()
        else _mainHandler.postDelayed(applyWhenIdle, VIDEO_POLL_PENDING_TIMEOUT_MS)
    }

    private val applyWhenIdle = Runnable {
        if (_connectionCount.value != 0 || _serverState.value != ServerState.RUNNING) return@Runnable
        if (trialUsed) {
            trial.value = false
            trialUsed = false
            // Returning from Home before stopWhenIdle runs must restore the saved profile.
            pendingSettings = true
        }
        if (pendingSettings) {
            applyPendingSettings()
            return@Runnable
        }
        if (nativeHandle == 0L || !receiverMirror.automatic) return@Runnable
        val next = mirrorQuality.idle(connectionGeneration.get()) ?: return@Runnable
        val (w, h) = videoRenderer.maxResolution()
        NativeBridge.nativeSetPlist(nativeHandle, "maxFPS", next.fps)
        NativeBridge.nativeSetDisplaySize(nativeHandle, minOf(w, next.width), minOf(h, next.height), next.fps)
        mirrorReport = mirrorReport.copy(limit = next, next = next)
    }
    @Volatile var hostVisible = false
        set(value) {
            field = value
            if (!value) _endedCast.value = null
            onVisibilityChanged(value)
            if (value && pendingSettings && _connectionCount.value == 0) {
                _mainHandler.removeCallbacks(applyWhenIdle)
                _mainHandler.post(applyWhenIdle)
            }
        }
    private val stopWhenIdle = Runnable {
        if (!hostVisible && !keepInBackground && _connectionCount.value == 0 &&
            (_serverState.value == ServerState.RUNNING || _serverState.value == ServerState.STARTING)) {
            stopServer()
        }
    }

    fun reconnect() {
        if (_serverState.value == ServerState.RUNNING) _restartServer() else startServer()
    }

    fun startServer() {
        _startServer(ensureServiceStarted = true)
    }

    private data class StartSettings(
        val name: String, val allowSwitch: Boolean, val requirePin: Boolean,
        val decoder: DecoderSelector.Request
    )
    private data class Prepared(val handle: Long, val decoders: DecoderSelector.Selection)
    private var startupJob: Job? = null
    private val hardwareAddress by lazy { getHwAddr() }

    private val receiverMirror get() = prefs.mirrorSettings(trial.value)

    private fun startSettings(): StartSettings {
        val mirror = receiverMirror
        val (w, h) = _displaySize(mirror.size, clamp = false)
        return StartSettings(prefs[Prefs.SERVER_NAME], prefs[Prefs.ALLOW_NEW_CONN], prefs[Prefs.REQUIRE_PIN],
            DecoderSelector.Request(w, h, mirror.fps, Prefs.forced(mirror.codec)))
    }

    // No listener, multicast lock or wake lock is acquired on the worker. Only a complete,
    // current result is attached to the service on Main. A stopped Activity cannot revive it.
    private suspend fun prepareReceiver(settings: StartSettings): Prepared {
        val decoders = videoRenderer.selector.probe(settings.decoder)
        currentCoroutineContext().ensureActive()
        val address = hardwareAddress
        val path = filesDir.resolve("airplay.pem").absolutePath
        // Pre-AAudio devices need the AudioManager defaults for the OpenSL ES backend.
        NativeBridge.nativeSetDefaultStreamValues(
            audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 0,
            audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 0
        )
        currentCoroutineContext().ensureActive()
        return Prepared(NativeBridge.nativeInit(this, address, settings.name, path,
            settings.allowSwitch, settings.requirePin), decoders)
    }

    private fun _startServer(ensureServiceStarted: Boolean, waitForNext: Boolean = false) {
        if (localOwner != null || _serverState.value == ServerState.RUNNING ||
            _serverState.value == ServerState.STARTING) return
        _serverState.value = ServerState.STARTING
        startupIssue.value = null
        val task = lifecycleScope.launch(start = CoroutineStart.LAZY) {
            try {
                while (true) {
                    if (!hasLocalNetwork()) {
                        startupIssue.value = "请允许局域网访问后重新启动接收"
                        _failStart()
                        return@launch
                    }
                    val settings = startSettings()
                    val prepared = startup.acquire(
                        prepare = { prepareReceiver(settings) },
                        stillWanted = { hasLocalNetwork() && settings == startSettings() },
                        discard = { if (it.handle != 0L) NativeBridge.nativeDestroy(it.handle) }
                    ) ?: continue
                    nativeHandle = prepared.handle
                    initializeReceiver(ensureServiceStarted, settings.name, prepared.decoders)
                    _waitingForNext.value = waitForNext && _serverState.value == ServerState.RUNNING &&
                        _connectionCount.value == 0
                    return@launch
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                // A blocking worker can still throw after cancellation. Never fail its replacement.
                currentCoroutineContext().ensureActive()
                Log.e(TAG, "Receiver initialization failed", e)
                startupIssue.value = "检查局域网权限及系统对后台服务的限制"
                _failStart()
            } catch (e: LinkageError) {
                currentCoroutineContext().ensureActive()
                Log.e(TAG, "Native library unavailable", e)
                startupIssue.value = "此设备无法加载接收组件，请检查系统和安装包"
                _failStart()
            }
        }
        startupJob = task
        task.start()
    }

    private fun initializeReceiver(
        ensureServiceStarted: Boolean, effectiveName: String, decoders: DecoderSelector.Selection
    ) {
        if (!hasLocalNetwork()) {
            log("Local network permission denied")
            _failStart()
            return
        }
        if (nativeHandle == 0L) {
            startupIssue.value = "接收组件初始化失败，请重新启动接收"
            log("Native init failed")
            _failStart()
            return
        }
        nsdManager = NsdServiceManager(this, diagnostics::network) { discovery.value = it }
        nsdManager?.acquireMulticastLock()
        // Attach with the saved profile even before the debounced audio observer fires.
        audioRenderer.updateConfig(readAudioConfig(prefs))
        audioRenderer.attachEngine(nativeHandle)

        // apply settings from preferences
        val mirror = receiverMirror
        val maxFps = mirror.fps
        mirrorQuality = MirrorQuality(if (mirror.automatic) MirrorLimit.ceiling(mirror.size, maxFps) else null)
        mirrorReport = MirrorReport(mirrorQuality.current)
        videoRenderer.protect = mirror.protect
        val overscanned = prefs[Prefs.OVERSCANNED]
        val audioLatencyMs = prefs[Prefs.AUDIO_LATENCY_MS]
        val h265 = videoRenderer.selectDecoders(decoders)
        val alac = prefs[Prefs.ALAC_ENABLED]
        val aac = prefs[Prefs.AAC_ENABLED]

        videoRenderer.enforceSdr = prefs[Prefs.ENFORCE_SDR]
        videoRenderer.keyAllowFrameDrop = prefs[Prefs.KEY_ALLOW_FRAME_DROP]
        videoRenderer.selector.maxOperatingRate = Prefs.forced(prefs[Prefs.OPERATING_RATE])
        videoRenderer.benchmarkLog = prefs[Prefs.BENCHMARK_LOG]
        videoRenderer.benchmarkLogCallback = { msg -> logCallback?.invoke(msg) }
        videoRenderer.scheduledOutputBufferRelease = prefs[Prefs.SCHEDULED_OUTPUT_BUFFER_RELEASE]
        NativeBridge.nativeSetH265Enabled(nativeHandle, h265)
        NativeBridge.nativeSetCodecs(nativeHandle, alac, aac)
        val advertiseVideo = prefs[Prefs.ADVERTISE_VIDEO]
        val advertiseMirroring = prefs[Prefs.ADVERTISE_MIRRORING]
        val advertiseAudio = prefs[Prefs.ADVERTISE_AUDIO]
        NativeBridge.nativeSetHlsEnabled(nativeHandle, advertiseVideo)
        NativeBridge.nativeSetLang(nativeHandle, ConfigurationCompat.getLocales(resources.configuration).toLanguageTags().replace(',', ':'))
        NativeBridge.nativeSetFeature(nativeHandle, NativeBridge.FT_MIRROR, advertiseMirroring)
        NativeBridge.nativeSetFeature(nativeHandle, NativeBridge.FT_AUDIO, advertiseAudio)
        NativeBridge.nativeSetPlist(nativeHandle, "maxFPS", maxFps)
        NativeBridge.nativeSetPlist(nativeHandle, "overscanned", if (overscanned) 1 else 0)
        if (audioLatencyMs >= 0) {
            NativeBridge.nativeSetPlist(nativeHandle, "audio_delay_micros", audioLatencyMs * 1000)
        }

        // set display params
        lastOrientation = resources.configuration.orientation
        val (w, h) = _displaySize(mirror.size)
        videoRenderer.setResolution(w, h)
        _videoResolution.value = "${w}x${h}"
        _videoAspect.value = w.toFloat() / h
        NativeBridge.nativeSetDisplaySize(nativeHandle, w, h, maxFps)

        val requestedPort = prefs[Prefs.SERVER_PORT]
        val port = NativeBridge.nativeStart(nativeHandle, requestedPort)
        if (port < 0) {
            startupIssue.value = "端口 $requestedPort 启动失败，请退出其他投屏应用后重试"
            log("Failed to start on port $requestedPort")
            _failStart()
            return
        }

        listening = true

        // register mdns services
        val raopTxt = NativeBridge.nativeGetRaopTxtRecords(nativeHandle) ?: emptyMap()
        val airplayTxt = NativeBridge.nativeGetAirplayTxtRecords(nativeHandle) ?: emptyMap()
        val raopName = NativeBridge.nativeGetRaopServiceName(nativeHandle) ?: "AirPlay"
        val resolvedName = NativeBridge.nativeGetServerName(nativeHandle) ?: effectiveName

        val services = buildList {
            if (advertiseAudio) add(MdnsService(raopName, MUSIC, port, raopTxt))
            add(MdnsService(resolvedName, MIRROR, port, airplayTxt))
        }
        if (prefs[Prefs.USB_ONLY]) {
            usbAdvertiser = UsbMdnsAdvertiser(services) { iface, addr ->
                log(if (iface == null) "USB link down" else "USB link up on $iface (${addr?.hostAddress})")
            }.apply { start() }
        } else {
            nsdManager?.register(services)
        }

        _serverState.value = ServerState.RUNNING
        if (ensureServiceStarted) {
            ContextCompat.startForegroundService(this, Intent(this, AirPlayService::class.java))
        }
        promoteToForeground()
        log("Server started on port $port")
    }

    private fun _displaySize(res: String, clamp: Boolean = true): Pair<Int, Int> {
        val portrait = when (res) {
            Prefs.PORTRAIT -> true
            Prefs.LANDSCAPE -> false
            else -> resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        }
        val (w, h) = if (res.contains("x")) {
            res.split("x").let { it[0].toInt() to it[1].toInt() }
        } else {
            val (rawW, rawH) = realDisplaySize()
            if (portrait != rawH >= rawW) rawH to rawW else rawW to rawH
        }
        if (!clamp) return w to h
        // strict decoders black-screen past their limits; advertised size is only upper bound for senders
        val (maxW, maxH) = videoRenderer.maxResolution()
        return w.coerceAtMost(maxW) to h.coerceAtMost(maxH)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.orientation == lastOrientation) return
        lastOrientation = newConfig.orientation
        if (nativeHandle == 0L || _serverState.value != ServerState.RUNNING) return
        val mirror = receiverMirror
        if (mirror.size != Prefs.AUTO) return
        val (w, h) = _displaySize(mirror.size)
        NativeBridge.nativeSetDisplaySize(nativeHandle, w, h, mirror.fps)
        log("Advertising ${w}x${h} from next session")
    }

    private fun clearTemporarySettings() {
        clearBackgroundWindow()
        trialUsed = false
        trial.value = false
        resumeAfterLocal = false
    }

    private fun _failStart() {
        clearTemporarySettings()
        _shutdown()
        _serverState.value = ServerState.ERROR
        if (foregroundStarted) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
        }
        stopSelf()
    }

    fun stopServer() {
        clearTemporarySettings()
        _shutdown()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        foregroundStarted = false
        stopSelf()
    }

    private fun _restartServer(waitForNext: Boolean = false) {
        if (_serverState.value != ServerState.RUNNING) return
        if (trialUsed) {
            trial.value = false
            trialUsed = false
        }
        _shutdown()
        _startServer(ensureServiceStarted = false, waitForNext = waitForNext)
    }

    private fun _shutdown() {
        startupJob?.cancel()
        startupJob = null
        lastNotice = null
        diagnostics.ending(casting.value, CastEnd.RECEIVER)
        musicStream = false
        mirrorQuality = MirrorQuality(null)
        mirrorReport = MirrorReport()
        _waitingForNext.value = false
        sleepTimer.end()
        pendingSettings = false
        _mainHandler.removeCallbacks(applyWhenIdle)
        _mainHandler.removeCallbacks(stopWhenIdle)
        audioRenderer.detachEngine()
        if (nativeHandle != 0L) {
            if (listening) NativeBridge.nativeStop(nativeHandle)
            listening = false
            NativeBridge.nativeDestroy(nativeHandle)
            nativeHandle = 0L
        }
        dacpController?.reset()
        usbAdvertiser?.stop()
        usbAdvertiser = null
        nsdManager?.release()
        nsdManager = null
        discovery.value = Discovery()
        control.end()
        _endedCast.value = null
        diagnostics.resetNetwork()
        streamEpoch = Any()
        videoRenderer.release()
        airPlayVideoPlayer.stop()
        mediaSession?.isActive = false
        mediaSession?.setMetadata(null)
        _audioOnly.value = false
        _videoPlaybackActive.value = false
        _mirroringActive.value = false
        _videoPlaybackInfo.value = VideoPlaybackInfo()
        _videoResolution.value = ""
        _videoTitle.value = ""
        _progressBaseTime = 0L
        _videoPollUntil.value = 0L
        _videoPollSuppressed = false
        pendingArt.value = null
        _coverArtBytes = null
        _trackInfo.value = TrackInfo()
        _positionMs.value = 0
        _durationMs.value = 0
        clearPin()
        _serverState.value = ServerState.STOPPED
        _connectionCount.value = 0
        // Native callbacks may have run during nativeStop.
        sleepTimer.end()
        _clientVol = null
        _clientVolDriveEnd()
        restoreVolume()
        _applyClientVol()
        _refreshDacpPlayer()
        log("Server stopped")
    }

    fun setVideoSurface(surface: Surface) {
        videoRenderer.setSurface(surface)
    }

    fun clearVideoSurface(surface: Surface) {
        videoRenderer.clearSurface(surface)
    }

    fun setVideoPlaybackSurface(surface: Surface) {
        airPlayVideoPlayer.setSurface(surface)
    }

    fun clearVideoPlaybackSurface(surface: Surface) {
        airPlayVideoPlayer.clearSurface(surface)
    }

    fun setVideoPlaying(playing: Boolean) {
        airPlayVideoPlayer.setPlaying(playing)
    }

    fun seekVideoTo(positionMs: Long) {
        airPlayVideoPlayer.scrub(positionMs / 1000f)
    }

    fun setVideoScrubbing(enabled: Boolean) {
        airPlayVideoPlayer.setScrubbing(enabled)
    }

    fun setVideoSpeed(speed: Float) {
        airPlayVideoPlayer.setSpeed(speed)
    }

    fun setVideoSkipSilence(enabled: Boolean) {
        airPlayVideoPlayer.setSkipSilence(enabled)
    }

    fun seekVideoBy(deltaMs: Long) {
        airPlayVideoPlayer.seekBy(deltaMs)
    }

    fun stopVideoPlayback() {
        diagnostics.ending(casting.value?.takeIf { it.mode == CastMode.VIDEO }, CastEnd.STOPPED)
        _endVideoPlayback("AirPlay Video stopped (local)")
    }

    private fun _endVideoPlayback(message: String) {
        if (!_videoPlaybackActive.value && !videoSessionPending()) return
        // Stop pending UI immediately. Lingering polls must not bring it back before /play.
        _videoPollSuppressed = true
        _videoPollUntil.value = 0L
        if (!_videoPlaybackActive.value) return
        _videoPlaybackActive.value = false
        control.end(CastMode.VIDEO)
        restoreUnderlyingSession()
        airPlayVideoPlayer.stop()
        if (!_audioOnly.value) mediaSession?.isActive = false
        log(message)
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) diagnostics.lowMemory()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        diagnostics.lowMemory()
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onDestroy() {
        stopServer()
        diagnostics.clear()
        // This handler belongs only to this service. nativeStop can enqueue idle and UI work
        // during teardown, including a pending request to bring the Activity to the front.
        _mainHandler.removeCallbacksAndMessages(null)
        dacpPlayer.release()
        mediaReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
        }
        mediaReceiver = null
        volumeReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
        }
        volumeReceiver = null
        dacpController?.release()
        dacpController = null
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    // RaopCallbackHandler (called from native threads)

    override fun onVideoData(data: ByteArray, ntpTimeNs: Long, isH265: Boolean) {
        val delayMs = casting.value?.adjustment?.delayMs?.value ?: 0
        videoRenderer.feedFrame(data, ntpTimeNs, isH265, delayMs)
    }

    override fun onVideoSessionPoll() {
        if (!_videoPlaybackActive.value && !_videoPollSuppressed) {
            _endedCast.value = null
            _videoPollUntil.value = SystemClock.elapsedRealtime() + VIDEO_POLL_PENDING_TIMEOUT_MS
        }
    }

    override fun onVideoPlay(location: String, startPositionSeconds: Float) {
        sleepTimer.end()
        // A direct video session can start without a separate audio-format callback.
        if (prompt.value != null) clearPin()
        control.start(CastMode.VIDEO)
        val owner = casting.value?.takeIf { it.mode == CastMode.VIDEO } ?: return
        _videoPlaySeq.value++
        _videoPollSuppressed = false
        val startMs = videoPositionMs(startPositionSeconds) ?: 0L
        _videoPlaybackInfo.value = VideoPlaybackInfo(positionMs = startMs)
        _videoPlaybackAspect.value = 16f / 9f
        _videoPlaybackSize.value = null
        _videoTitle.value = ""
        _videoPlaybackActive.value = true
        airPlayVideoPlayer.play(location, startMs, owner)
        // claim media-button routing for keys that arrive as media-session events
        mediaSession?.isActive = true
        log("AirPlay Video play at ${startMs}ms")
    }

    override fun onVideoScrub(positionSeconds: Float) {
        airPlayVideoPlayer.scrub(positionSeconds)
    }

    override fun onVideoRate(rate: Float) {
        airPlayVideoPlayer.setRate(rate)
    }

    override fun onVideoStop() {
        diagnostics.ending(casting.value?.takeIf { it.mode == CastMode.VIDEO }, CastEnd.STOPPED)
        _endVideoPlayback("AirPlay Video stopped")
    }

    override fun onAudioFormat(ct: Int, spf: Int, usingScreen: Boolean) {
        // This callback corresponds to a new RTP stream, not a track change or a TCP connection.
        musicStream = !usingScreen
        if (usingScreen) sleepTimer.end() else sleepTimer.begin()
        clearPin()
        audioRenderer.start()
        audioRenderer.setFormat(ct, spf)
        if (!usingScreen && !_mirroringActive.value && !_videoPlaybackActive.value) control.start(CastMode.MUSIC)
        if (!usingScreen) _setPlaying(true)
        if (!usingScreen && !_audioOnly.value) {
            // pure music streaming (not screen mirroring audio)
            _setAudioOnly(true)
        }
        log("Audio format: ct=$ct spf=$spf screen=$usingScreen")
    }

    override fun onVideoSize(srcW: Float, srcH: Float, w: Float, h: Float) {
        // Reject corrupt dimensions before they reach SurfaceTexture or a vendor allocation.
        if (!w.isFinite() || !h.isFinite() || w !in 1f..8192f || h !in 1f..8192f ||
            w.toDouble() * h > 8192L * 4320L) return
        sleepTimer.end()
        clearPin()
        _videoAspect.value = w / h
        _videoResolution.value = "${w.toInt()}x${h.toInt()}"
        videoRenderer.setResolution(w.toInt(), h.toInt())
        if (!_videoPlaybackActive.value) control.start(CastMode.MIRROR)
        _mirroringActive.value = true
        log("Video size: ${srcW}x${srcH} -> ${w}x${h}")
    }

    override fun onClientVolume(db: Float) {
        if (!db.isFinite()) return
        val frac = _dbToFrac(db)
        _clientVol = frac
        if (volumePending.compareAndSet(false, true)) _mainHandler.post(applyVolume)
    }

    private val volumePending = java.util.concurrent.atomic.AtomicBoolean()
    private val applyVolume = Runnable {
        volumePending.set(false)
        val driving = _clientVolTarget >= 0f
        if (driving) _clientVolStep()
        if (!driving || !_syncClientVol) _applyClientVol()
    }

    private fun restoreVolume() {
        if (_serverPreZeroIdx >= 0) {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, _serverPreZeroIdx, 0)
            _serverPreZeroIdx = -1
        }
        _pendingServerVolEchoes = 0
    }

    override fun onClientVolumeQuery(): Float {
        val db = _fracToDb(_clientVolExpected())
        Log.d(TAG, "sender volume query -> ${db}dB")
        return db
    }

    private fun _clientVolExpected(): Float = if (_syncClientVol) _serverVolFrac() else _clientVol ?: 1f

    fun clientVolume(): Float = _clientVol ?: _clientVolExpected()

    // synced: receiver volume broadcast then drives sender
    fun setClientVolume(frac: Float) {
        if (frac !in 0f..1f) return
        if (_syncClientVol) {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, _serverVolIdx(frac), 0)
            return
        }
        _driveClientVol(frac, if (frac > clientVolume()) 1 else -1)
    }

    private fun _applyClientVol() {
        val frac = _clientVol
        if (!_syncClientVol) {
            _setClientGain(_clientGain(frac ?: 1f))
            return
        }
        _setClientGain(1f)
        if (frac == null) return
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val idx = _serverVolIdx(frac)
        _serverPreZeroIdx = if (idx == 0) (if (_serverPreZeroIdx < 0) cur else _serverPreZeroIdx) else -1
        if (idx != cur) {
            _pendingServerVolEchoes++
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, idx, 0)
        }
    }

    private fun _setClientGain(gain: Float) {
        if (gain == audioRenderer.clientGain) return
        audioRenderer.setClientGain(gain)
        airPlayVideoPlayer.setClientGain(gain)
    }

    private fun _serverVolMax() = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    private fun _serverVolIdx(frac: Float) = (frac * _serverVolMax()).roundToInt()
    private fun _serverVolFrac() = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / _serverVolMax()

    private fun _driveClientVol(target: Float, hint: Int) {
        val active = _clientVolTarget >= 0f
        _clientVolTarget = target
        _clientVolHint = hint
        _clientVolDir = 0
        _clientVolSteps = 0
        if (!active) _clientVolStep()
    }

    private fun _clientVolStep() {
        _mainHandler.removeCallbacks(_clientVolTimeout)
        val target = _clientVolTarget
        if (target < 0f) return
        val frac = _clientVol
        val want = when {
            frac == null -> _clientVolHint
            abs(target - frac) <= CLIENT_VOL_EPS -> 0
            target > frac -> 1
            else -> -1
        }
        if (want == 0 || (_clientVolDir != 0 && want != _clientVolDir) || _clientVolSteps >= CLIENT_VOL_MAX_STEPS) {
            _clientVolDriveEnd()
            return
        }
        _clientVolDir = want
        _clientVolSteps++
        if (want > 0) dacpController?.volumeUp() else dacpController?.volumeDown()
        _mainHandler.postDelayed(_clientVolTimeout, CLIENT_VOL_TIMEOUT_MS)
    }

    private fun _clientVolDriveEnd() {
        _mainHandler.removeCallbacks(_clientVolTimeout)
        if (_clientVolTarget >= 0f) Log.d(TAG, "sender volume drive done: sender $_clientVol, target $_clientVolTarget")
        _clientVolTarget = -1f
        _clientVolDir = 0
    }

    // UxPlay can deliver the final disconnect and the next accept from different threads.
    // Serialize session ownership, independently of the service's main-thread shutdown path.
    private val connections = Any()
    override fun onConnectionInit() = synchronized(connections) {
        _endedCast.value = null
        _waitingForNext.value = false
        _mainHandler.removeCallbacks(stopWhenIdle)
        _mainHandler.removeCallbacks(applyWhenIdle)
        val firstConnection = _connectionCount.value == 0
        if (firstConnection) {
            streamEpoch = Any()
            connectionGeneration.incrementAndGet()
        }
        _connectionCount.update { it + 1 }
        log("Sender connected (${_connectionCount.value})")
        if (firstConnection && !hostVisible && shouldLaunchOnConnect()) launchMainActivity()
    }

    override fun onConnectionDestroy() = synchronized(connections) {
        if (_connectionCount.value == 0) return@synchronized
        _connectionCount.update { (it - 1).coerceAtLeast(0) }
        if (_connectionCount.value == 0) {
            val ended = Any()
            musicStream = false
            streamEpoch = ended
            sleepTimer.end()
            _mainHandler.removeCallbacks(stopWhenIdle)
            _mainHandler.postDelayed(stopWhenIdle, 3000)
            _mainHandler.removeCallbacks(applyWhenIdle)
            _mainHandler.postDelayed(applyWhenIdle, if (trialUsed) 0L else 600L)
            // clients may drop without POST /stop; must run before the poll-state reset
            _endVideoPlayback("AirPlay Video stopped (disconnect)")
            // last client gone: release audio output devices to save power
            audioRenderer.stop()
            // A new stream may start before the UI thread processes disconnect cleanup.
            // Reset the receiver gain now, without touching the TV's system volume.
            _clientVol = null
            _setClientGain(1f)
            if (_mirroringActive.value) videoRenderer.stopSession()
            _progressBaseTime = 0L
            _audioOnly.value = false
            _mirroringActive.value = false
            control.end()
            _videoResolution.value = ""
            _videoTitle.value = ""
            _videoPollUntil.value = 0L
            _videoPollSuppressed = false
            pendingArt.value = null
            _coverArtBytes = null
            _trackInfo.value = TrackInfo()
            _positionMs.value = 0
            _durationMs.value = 0
            dacpController?.reset()
            _mainHandler.post {
                if (ended !== streamEpoch) return@post
                _clientVolDriveEnd()
                restoreVolume()
                _applyClientVol()
            }
            mediaSession?.isActive = false
            mediaSession?.setMetadata(null)
            _refreshDacpPlayer()
            _updateMediaNotification()
        }
        log("Sender disconnected (${_connectionCount.value})")
    }

    override fun onConnectionReset(reason: Int) {
        if (reason == 1) diagnostics.resetMirror(connectionGeneration.get())
        sleepTimer.end()
        log("Connection reset: $reason")
    }

    override fun onDisplayPin(pin: String) {
        if (casting.value != null && !prefs[Prefs.ALLOW_NEW_CONN]) return
        _endedCast.value = null
        pairing.request(pin, prefs[Prefs.CONFIRM_PIN])
        _updateMediaNotification()
    }

    override fun onMetadata(data: ByteArray) {
        val epoch = streamEpoch
        val map = DmapParser.parse(data)
        val info = TrackInfo.fromDmap(map)
        if (epoch !== streamEpoch || _connectionCount.value == 0) return
        _trackInfo.update {
            if (epoch === streamEpoch && _connectionCount.value > 0) info.copy(coverArt = it.coverArt) else it
        }
        if (epoch !== streamEpoch || _connectionCount.value == 0) return
        if (info.durationMs > 0) _durationMs.value = info.durationMs
        _updateMediaMetadata()
        _refreshDacpPlayer()
        log("Track metadata received")
    }

    override fun onCoverArt(data: ByteArray) {
        // Conflate artwork bursts. Never decode album art on a sender's protocol thread.
        if (data.isEmpty() || data.size > 4 * 1024 * 1024 || _connectionCount.value == 0) return
        pendingArt.value = Artwork(streamEpoch, casting.value, data)
    }

    private fun decodeCover(data: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        } catch (_: RuntimeException) { return null }
        catch (_: OutOfMemoryError) { return null }
        if (bounds.outWidth !in 1..16384 || bounds.outHeight !in 1..16384) return null
        val edge = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (edge > 512 * sample) sample *= 2
        return decodeTvImage(sample, false) { BitmapFactory.decodeByteArray(data, 0, data.size, it) }
    }

    override fun onProgress(start: Long, curr: Long, end: Long) {
        if (_connectionCount.value == 0) return
        val rate = 44100.0
        val posMs = ((curr - start) / rate * 1000).toLong().coerceAtLeast(0)
        val durMs = ((end - start) / rate * 1000).toLong().coerceAtLeast(0)
        // pause/resume transitions emit degenerate progress; keep the last good value
        if (durMs <= 0) return
        _positionMs.value = posMs
        _durationMs.value = durMs
        _progressBaseMs = posMs
        _progressBaseTime = SystemClock.elapsedRealtime()
        _playing.value = true
        _updatePlaybackState()
        _refreshDacpPlayer()
    }

    override fun onAudioTeardown() {
        musicStream = false
        sleepTimer.end()
        _setPlaying(false)
    }

    override fun onDacpId(dacpId: String, activeRemote: String) {
        dacpController?.update(dacpId, activeRemote)
        log("Sender audio control updated")
    }

    override fun onMirrorRunning(running: Boolean) {
        if (running) {
            if (trial.value) trialUsed = true
            musicStream = false
            control.end(CastMode.MUSIC)
            sleepTimer.end()
            videoRenderer.startSession()
        } else {
            videoRenderer.stopSession()
            _mirroringActive.value = false
        }
        _setAudioOnly(!running && musicStream && _connectionCount.value > 0)
        if (!running) {
            control.end(CastMode.MIRROR)
            restoreUnderlyingSession()
        }
    }

    private fun restoreUnderlyingSession() {
        if (casting.value != null || _connectionCount.value == 0) return
        if (_mirroringActive.value) control.start(CastMode.MIRROR)
        else if (_audioOnly.value) control.start(CastMode.MUSIC)
    }

    private fun _setAudioOnly(audioOnly: Boolean) {
        val prev = _audioOnly.value
        _audioOnly.value = audioOnly
        _refreshDacpPlayer()
        if (audioOnly && !prev) {
            mediaSession?.isActive = true
            _updateMediaNotification()
            log("Audio mode")
        } else if (!audioOnly && prev) {
            mediaSession?.isActive = false
            pendingArt.value = null
            _coverArtBytes = null
            _trackInfo.value = TrackInfo()
            _positionMs.value = 0
            _durationMs.value = 0
            _updateMediaNotification()
            log("Mirror mode")
        }
    }

    private fun _updateMediaMetadata() {
        val info = _trackInfo.value
        val builder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, info.title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, info.artist)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, info.album)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, _durationMs.value)
        info.coverArt?.let { builder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it) }
        mediaSession?.setMetadata(builder.build())
        _updateMediaNotification()
    }

    fun togglePlayPause() {
        val nowPlaying = !_playing.value
        _setPlaying(nowPlaying)
        dacpController?.let { if (nowPlaying) it.play() else it.pause() }
    }

    private fun _setPlaying(playing: Boolean) {
        // Freeze the extrapolated position before changing the flag used by currentPositionMs().
        val position = currentPositionMs()
        _positionMs.value = position
        _progressBaseMs = position
        _progressBaseTime = if (playing) SystemClock.elapsedRealtime() else 0L
        _playing.value = playing
        _refreshDacpPlayer()
        _updatePlaybackState()
    }

    private fun _updatePlaybackState() {
        // the sender's silent raop audio session must not overwrite video session state
        if (_videoPlaybackActive.value) return
        val isPlaying = _playing.value
        val pbState = if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        val speed = if (isPlaying) 1f else 0f
        val state = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_PLAY_PAUSE or
                    PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                    PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
            )
            .setState(pbState, _positionMs.value, speed, SystemClock.elapsedRealtime())
            .build()
        mediaSession?.setPlaybackState(state)
        _updateMediaNotification()
    }

    // consumers extrapolate position from (position, speed, updateTime): push only discontinuities
    private fun _updateVideoPlaybackState(positionSeconds: Float, rate: Float) {
        val playing = rate > 0f
        val posMs = (positionSeconds * 1000).toLong()
        val now = SystemClock.elapsedRealtime()
        val expectedMs = _lastVideoStatePosMs +
            if (_lastVideoStateRate > 0f) ((now - _lastVideoStateAtMs) * _lastVideoStateRate).toLong() else 0L
        if (rate == _lastVideoStateRate && abs(posMs - expectedMs) < 1000) return
        _lastVideoStateRate = rate
        _lastVideoStatePosMs = posMs
        _lastVideoStateAtMs = now
        val state = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_PLAY_PAUSE or
                    PlaybackStateCompat.ACTION_STOP or
                    PlaybackStateCompat.ACTION_FAST_FORWARD or
                    PlaybackStateCompat.ACTION_REWIND or
                    PlaybackStateCompat.ACTION_SEEK_TO
            )
            .setState(
                if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                posMs,
                rate,
                now
            )
            .build()
        mediaSession?.setPlaybackState(state)
    }

    private var _lastVideoStateRate = -1f
    private var _lastVideoStatePosMs = 0L
    private var _lastVideoStateAtMs = 0L

    private val refreshPending = java.util.concurrent.atomic.AtomicBoolean()
    private val refreshPlayer = Runnable {
        refreshPending.set(false)
        dacpPlayer.refresh()
    }

    private fun _refreshDacpPlayer() {
        // One pending refresh reads the latest snapshot, even during a burst of progress packets.
        if (refreshPending.compareAndSet(false, true)) _mainHandler.post(refreshPlayer)
    }

    private fun clearPin() {
        pairing.clear()
        _updateMediaNotification()
    }

    fun collectDebugInfo() = DebugInfo(
        videoCodec = videoRenderer.codecName,
        videoRes = _videoResolution.value,
        videoFps = videoRenderer.recentFps(),
        videoBitrate = videoRenderer.bitrateBps,
        videoFrames = videoRenderer.frameCount,
        droppedFrames = videoRenderer.droppedFrames,
        framePacingJitterUs = videoRenderer.framePacingJitterUs,
        audioCodec = audioRenderer.codecLabel,
        serverVolume = 100 * audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) / _serverVolMax(),
        clientVolume = (100 * clientVolume()).roundToInt(),
        audio = audioRenderer.audioDebug(),
        connections = _connectionCount.value,
    )

    // helpers

    private fun getHwAddr(): ByteArray {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            for (iface in interfaces) {
                if (iface.name.startsWith("wlan") || iface.name.startsWith("eth")) {
                    val mac = iface.hardwareAddress
                    if (isUsableMac(mac)) return mac!!
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to get hardware address", e)
        }

        // fall back to stable per-install random address
        return persistedRandomMac()
            ?: byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte(), 0xEE.toByte(), 0xFF.toByte())
    }

    private fun isUsableMac(mac: ByteArray?): Boolean =
        mac != null && mac.size == 6 &&
            mac.any { it != 0.toByte() } &&
            !(mac[0] == 0x02.toByte() && mac.drop(1).all { it == 0.toByte() })

    private fun persistedRandomMac(): ByteArray? {
        macFromString(prefs.getString(Prefs.FALLBACK_MAC_ADDRESS, null))
            ?.takeIf { isUsableMac(it) }?.let { return it }
        repeat(10) {
            val mac = randomAaiMac()
            if (isUsableMac(mac)) {
                prefs.edit().putString(Prefs.FALLBACK_MAC_ADDRESS, macToString(mac)).apply()
                return mac
            }
        }
        return null
    }

    // random locally-administered unicast MAC in AAI SLAP quadrant
    private fun randomAaiMac(): ByteArray {
        val mac = ByteArray(6).also { SecureRandom().nextBytes(it) }
        mac[0] = ((mac[0].toInt() and 0xF0) or 0x0A).toByte()
        return mac
    }

    private fun macToString(mac: ByteArray): String = mac.joinToString(":") { "%02x".format(it) }

    private fun macFromString(s: String?): ByteArray? {
        if (s == null) return null
        return try {
            s.split(":").map { it.toInt(16).toByte() }.toByteArray()
        } catch (e: Exception) { null }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel),
            NotificationManager.IMPORTANCE_LOW
        )
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
    }

    private data class Notice(val track: TrackInfo?, val playing: Boolean, val pin: Boolean)
    private var lastNotice: Notice? = null

    private fun notice() = Notice(
        _trackInfo.value.takeIf { _audioOnly.value && it.title.isNotEmpty() },
        _playing.value, prompt.value != null
    )

    private fun promoteToForeground() {
        val content = notice()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            _buildMediaNotification(content),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        )
        lastNotice = content
        foregroundStarted = true
    }

    private fun shouldLaunchOnConnect(): Boolean {
        return prefs[Prefs.LAUNCH_ON_CONNECT]
    }

    private fun _buildMediaNotification(content: Notice): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val info = content.track

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(pi)
            .setOngoing(true)

        if (info != null) {
            builder.setContentTitle(info.title).setContentText(info.artist).setSubText(info.album)
            info.coverArt?.let { builder.setLargeIcon(it) }
            mediaSession?.sessionToken?.let { token ->
                builder.setStyle(
                    MediaNotificationCompat.MediaStyle()
                        .setMediaSession(token)
                        .setShowActionsInCompactView(0, 1, 2)
                )
                // transport action buttons
                builder.addAction(android.R.drawable.ic_media_previous, "上一首", _mediaAction(ACTION_PREV))
                builder.addAction(if (content.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    if (content.playing) "暂停" else "播放", _mediaAction(ACTION_PLAY_PAUSE))
                builder.addAction(android.R.drawable.ic_media_next, "下一首", _mediaAction(ACTION_NEXT))
            }
        } else {
            if (localOwner != null) {
                builder.setContentTitle("本地播放免打扰").setContentText("已暂停接收新的隔空播放连接")
            } else if (content.pin) {
                builder.setContentTitle(getString(R.string.notification_pin_title))
                    .setContentText("请在电视上查看连接请求")
            } else {
                builder.setContentTitle(getString(R.string.notification_title))
                    .setContentText(getString(R.string.notification_text))
            }
        }
        return builder.build()
    }

    private fun launchMainActivity() {
        val epoch = streamEpoch
        _mainHandler.post {
            if (epoch !== streamEpoch || _connectionCount.value == 0 || hostVisible ||
                _serverState.value != ServerState.RUNNING) return@post
            val launchIntent = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            try {
                startActivity(launchIntent)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to launch activity", e)
            }
        }
    }

    private fun _mediaAction(action: String): PendingIntent {
        val intent = Intent(action).setPackage(packageName)
        return PendingIntent.getBroadcast(
            this,
            action.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private val noticePending = java.util.concurrent.atomic.AtomicBoolean()
    private fun _updateMediaNotification() {
        if (_serverState.value == ServerState.RUNNING && noticePending.compareAndSet(false, true)) {
            _mainHandler.post(refreshNotification)
        }
    }

    // A position update does not change the notification. Avoid rebuilding the artwork and
    // sending it through Binder on every progress callback.
    private val refreshNotification = Runnable {
        noticePending.set(false)
        if (_serverState.value != ServerState.RUNNING) return@Runnable
        val content = notice()
        if (content == lastNotice) return@Runnable
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        try {
            nm.notify(NOTIFICATION_ID, _buildMediaNotification(content))
            lastNotice = content
        } catch (e: RuntimeException) {
            Log.w(TAG, "Media notification could not be updated", e)
        }
    }

    enum class ServerState {
        STOPPED,
        STARTING,
        RUNNING,
        ERROR
    }

    companion object {
        internal val BACKGROUND_MINUTES = listOf(15, 30, 60, 120)
        private val startup = ReceiverStartup()
        private const val WAKE_TIMEOUT_MS = 15 * 60_000L
        private const val WAKE_RENEW_MS = 10 * 60_000L
        private const val TAG = "AirPlayService"
        private const val CLIENT_VOL_EPS = 0.033f
        private const val CLIENT_VOL_MAX_STEPS = 32
        private const val CLIENT_VOL_TIMEOUT_MS = 800L
        private const val CHANNEL_ID = "airplay_service"
        private const val NOTIFICATION_ID = 1
        const val ACTION_PLAY_PAUSE = "io.github.jqssun.airplay.PLAY_PAUSE"
        const val ACTION_NEXT = "io.github.jqssun.airplay.NEXT"
        const val ACTION_PREV = "io.github.jqssun.airplay.PREV"
        const val ACTION_START_SERVER = "io.github.jqssun.airplay.START_SERVER"
        // shared with dpad/double-tap seeks
        const val VIDEO_SEEK_STEP_MS = 10_000L
        const val VIDEO_POLL_PENDING_TIMEOUT_MS = 3_000L

        private const val AUDIO_CONFIG_DEBOUNCE_MS = 500L
        private const val SERVER_RESTART_DEBOUNCE_MS = 500L

        // airplay volume is linear in dB along sender slider
        private fun _dbToFrac(db: Float) = if (db <= -144f) 0f else ((db + 30f) / 30f).coerceIn(0f, 1f)
        private fun _fracToDb(frac: Float) = if (frac <= 0f) -144f else -30f + 30f * frac
        private fun _clientGain(frac: Float) = if (frac <= 0f) 0f else 10f.pow(_fracToDb(frac) / 20f)
    }
}
