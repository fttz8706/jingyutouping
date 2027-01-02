// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.os.SystemClock
import android.view.KeyEvent as Remote
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import io.github.jqssun.airplay.renderer.tvPlayer
import io.github.jqssun.airplay.renderer.tvPositionMs
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.ui.PlayerView
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.theme.*
import io.github.jqssun.airplay.service.LocalProblem
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.util.UUID

/** This player belongs only to the visible library. No AirPlay client owns it or its progress. */
@OptIn(UnstableApi::class)
@Composable
internal fun LibraryMovie(
    files: MovieFiles, item: Entry, store: LibraryStore, next: Entry?,
    sidecars: List<CaptionFile>, remote: RemoteLink, queue: MovieQueue, playback: MoviePlayback,
    autoplay: Boolean, speed: Float, updateSpeed: (Float) -> Unit, localIp: String, select: (Entry) -> Unit,
    onRefresh: () -> Unit, onLogin: () -> Unit, finish: (advance: Boolean) -> Unit
) {
    val hasNext = next != null
    val sleep = playback.sleep
    val viewing = remember { ViewingControls(speed, autoplay, updateSpeed) }
    val timeline = remember { EpisodeTimeline() }
    var skip by remember { mutableStateOf(store.skipSettings(files.directoryKey)) }
    var skipDisabled by remember { mutableStateOf(false) }
    val checks = LocalCheckHistory.current
    val id = files.movieKey
    val point = remember { store.point(id) }
    var start by remember { mutableStateOf(if (point == 0L || playback.fromRemote) point else null) }
    val choices = remember(queue, item) { queue.choices(item) }
    val onSelect by rememberUpdatedState(select)
    val focus = remember { FocusRequester() }
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    var resumePlaying by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<String?>(null) }
    var remedy by remember { mutableStateOf(LibraryAction.RETRY) }
    var alternative by remember { mutableStateOf<MovieTrack?>(null) }
    var retryAudio by remember { mutableStateOf<MovieTrack?>(null) }
    var audioPreference by remember { mutableStateOf(store.preferredAudio) }
    var textPreference by remember { mutableStateOf(store.preferredText) }
    val message = failure
    val position = start
    if (position == null || message != null) {
        LaunchedEffect(message) { focus.requestFocusUntilLanded() }
        Box(Modifier.fillMaxSize().background(Ink), contentAlignment = Alignment.Center) {
            Column(Modifier.width(650.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                Text("家庭媒体库", color = Apricot, fontSize = 17.sp)
                Text(item.name, color = Color.White, fontSize = 28.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (message != null) {
                    Note(message)
                    alternative?.let { track ->
                        CastButton("改用兼容音轨", Icons.Rounded.Tune, Modifier.fillMaxWidth(),
                            detail = track.name) {
                            retryAudio = track
                            alternative = null
                            attempt++
                            failure = null
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (message == null) {
                        CastButton("继续观看  ${clockTime(point)}", Icons.Rounded.PlayArrow,
                            Modifier.focusRequester(focus)) { start = point }
                        CastButton("从头播放", Icons.Rounded.Refresh) { start = 0L }
                    } else if (remedy == LibraryAction.LOGIN) {
                        CastButton("重新登录", Icons.Rounded.Tune, Modifier.focusRequester(focus), onClick = onLogin)
                    } else if (remedy == LibraryAction.REFRESH) {
                        CastButton(if (files.local) "重新选择目录" else "刷新目录", Icons.Rounded.Refresh, Modifier.focusRequester(focus), onClick = onRefresh)
                    } else {
                        val retryAt = if (position != null && position > 0) "从 ${clockTime(position)} 重试" else "重新播放"
                        CastButton(retryAt, Icons.Rounded.Refresh, Modifier.focusRequester(focus)) {
                            alternative = null
                            attempt++
                            failure = null
                        }
                    }
                    CastButton("返回目录", Icons.Rounded.Movie) { finish(false) }
                }
            }
        }
        return
    }
    var menu by remember { mutableStateOf(false) }
    val recovery = remember(attempt) { MovieRecovery() }
    val health = remember(attempt) { MovieHealth() }
    var retry by remember { mutableIntStateOf(0) }
    var stats by remember { mutableStateOf(health.snapshot(0, recovery)) }
    var tracks by remember { mutableStateOf(Tracks.EMPTY) }
    val secondary = remember { SecondarySubtitle(sidecars, playback, item) }
    var subtitle by remember { mutableStateOf(SubtitleSelection.preferred(sidecars, textPreference, secondary.index)) }
    val mode = subtitle.mode
    val fileIndex = subtitle.fileIndex
    val sidecar = sidecars.getOrNull(fileIndex)
    val primaryRead = rememberSubtitleRead(sidecar) { files.subtitles(it) }
    val captions = primaryRead.captions
    var style by remember(store) { mutableStateOf(store.subtitleStyle) }
    fun saveStyle(value: SubtitleStyle) {
        store.subtitleStyle = value
        style = value
    }
    LaunchedEffect(sidecar) { viewing.offset = 0 }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    LeaveWhenHidden { player?.pause() }
    var current by remember { mutableLongStateOf(position) }
    var duration by remember { mutableLongStateOf(0) }
    var paused by remember { mutableStateOf(!resumePlaying) }
    var buffering by remember { mutableStateOf(true) }
    var visible by remember { mutableStateOf(true) }
    var undoIntro by remember { mutableStateOf(false) }
    LaunchedEffect(undoIntro) {
        if (undoIntro) {
            delay(5_000L)
            undoIntro = false
        }
    }
    var lastInput by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val done by rememberUpdatedState(finish)
    val audioTracks = remember(tracks) { tracksOf(tracks, C.TRACK_TYPE_AUDIO) }
    val textTracks = remember(tracks) { tracksOf(tracks, C.TRACK_TYPE_TEXT) }
    LaunchedEffect(mode, textPreference, tracks) {
        if (mode == CaptionMode.AUTO && tracks != Tracks.EMPTY && fileIndex < 0 && sidecars.isNotEmpty() &&
            textPreference != "off" && textTracks.none { it.selected ||
                it.language?.substringBefore('-') == textPreference?.substringBefore('-') }) {
            // Missing language this episode. Allow automatic sidecar choice without changing the preference.
            subtitle = SubtitleSelection.preferred(sidecars, null, secondary.index)
        }
    }
    val useFile = mode == CaptionMode.FILE || mode == CaptionMode.AUTO && captions != null
    LaunchedEffect(useFile, captions) { viewing.canAdjust = useFile && captions != null }
    val audioName by rememberUpdatedState(audioTracks.firstOrNull { it.selected }?.name
        ?: if (audioTracks.isEmpty()) "暂无可用音轨" else "自动")
    fun fileName(index: Int) = sidecars.getOrNull(index)?.label?.let {
        if (sidecars.size > 1) "$it  ${index + 1}/${sidecars.size}" else it
    }
    val fileLabel = fileName(fileIndex)
    val embeddedLabel = textTracks.firstOrNull { it.selected }?.let { "内嵌 " + it.name }
    val captionName by rememberUpdatedState(when {
        mode == CaptionMode.OFF -> "关闭"
        fileLabel != null && primaryRead.loading -> "正在读取$fileLabel"
        fileLabel != null && captions != null -> fileLabel
        fileLabel != null && mode == CaptionMode.AUTO && embeddedLabel != null ->
            "$fileLabel 不可用 · $embeddedLabel"
        fileLabel != null -> "$fileLabel 不可用 · 确认键切换"
        embeddedLabel != null -> embeddedLabel
        textTracks.isNotEmpty() -> "关闭 · 确认键切换"
        else -> "暂无字幕"
    })
    // Embedded cues are positioned by Media3. Keep the secondary choice but never stack over that view.
    val embeddedActive = mode == CaptionMode.EMBEDDED ||
        (mode == CaptionMode.AUTO && !useFile && embeddedLabel != null)
    val secondaryRead = rememberSubtitleRead(secondary.file?.takeUnless { embeddedActive }) {
        files.subtitles(it)
    }
    val secondaryLabel = fileName(secondary.index)
    val secondaryName = when {
        secondary.missing -> "本集未匹配 · 确认键关闭"
        sidecars.isEmpty() -> "本集暂无外挂字幕"
        secondaryLabel == null && sidecars.size == 1 && sidecar != null -> "仅有一份外挂，主字幕正在使用"
        secondaryLabel == null -> "关闭"
        embeddedActive -> "内嵌时暂停 · $secondaryLabel"
        secondaryRead.loading -> "正在读取$secondaryLabel"
        secondaryRead.captions == null -> "$secondaryLabel 不可用 · 确认键切换"
        else -> secondaryLabel
    }
    val hasSidecarText by rememberUpdatedState(captions != null || secondaryRead.captions != null)
    fun changeAudio() {
        nextAudio(audioTracks)?.let {
            health.adjusted()
            retryAudio = null
            it.language?.let { tag -> audioPreference = tag; store.preferredAudio = tag }
            player?.selectMovieTrack(C.TRACK_TYPE_AUDIO, it)
        }
    }
    fun prefer(audio: Boolean, tag: String?) {
        val p = player ?: return
        val type = if (audio) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
        val builder = p.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
        if (audio) {
            retryAudio = null
            audioPreference = tag
            store.preferredAudio = tag
            builder.setPreferredAudioLanguage(tag)
        } else {
            textPreference = tag
            store.preferredText = tag
            subtitle = SubtitleSelection.preferred(sidecars, tag, secondary.index)
            builder.setTrackTypeDisabled(type, tag == "off").setPreferredTextLanguage(tag?.takeUnless { it == "off" })
        }
        p.trackSelectionParameters = builder.build()
    }
    fun changeSubtitle() {
        val choice = subtitle.next(sidecars.size, textTracks.size, textTracks.indexOfFirst { it.selected }, secondary.index)
        val target = if (choice.mode == CaptionMode.EMBEDDED) textTracks[choice.index] else null
        subtitle = choice
        textPreference = when (choice.mode) {
            CaptionMode.OFF -> "off"
            CaptionMode.FILE -> sidecars[choice.index].language
            else -> target?.language
        }
        store.preferredText = textPreference
        health.adjusted()
        player?.selectMovieTrack(C.TRACK_TYPE_TEXT, target)
    }
    fun extra(action: String) {
        viewing.apply(action, player?.tvPositionMs() ?: current)
        if (action == "speed") player?.setPlaybackSpeed(viewing.speed)
    }
    val onExtra by rememberUpdatedState(::extra)
    val onAudio by rememberUpdatedState(::changeAudio)
    val onSubtitle by rememberUpdatedState(::changeSubtitle)
    val server = remote.server
    fun endEpisode(reason: EpisodeEnd) {
        if (failure != null || !timeline.finish(reason)) return
        if (reason == EpisodeEnd.SKIPPED_CREDITS) player?.pause()
        store.finishEpisode(id, reason)
        if (sleep.alarm?.remainingMs() != 0L && shouldCountDown(autoplay, hasNext, viewing.stopAfter)) {
            menu = false
            if (!remote.connected) remote.disable()
            viewing.countdown = NEXT_SECONDS
        } else done(false)
    }
    val counting = viewing.countdown > 0
    val countdownIp = remember(counting) { localIp }
    LaunchedEffect(counting, localIp, next) {
        if (!counting) return@LaunchedEffect
        if (next == null || (!files.local && (localIp != countdownIp || !Folder.isPrivateIp(localIp)))) {
            done(false)
            return@LaunchedEffect
        }
        val reader = server?.takeIf { it.hasReader() }
        for (second in NEXT_SECONDS downTo 1) {
            viewing.countdown = second
            delay(1_000)
            if (reader != null && !reader.hasReader()) {
                done(false)
                return@LaunchedEffect
            }
        }
        done(true)
    }
    LaunchedEffect(server, player, choices) {
        val p = player ?: return@LaunchedEffect
        if (server == null) return@LaunchedEffect
        val episode = UUID.randomUUID().toString()
        try {
            var first = true
            while (isActive && !server.expired()) {
                val revision = server.revision
                if (!first && !server.hasReader()) {
                    server.awaitChange(revision)
                    continue
                }
                first = false
                // Drain at most one queue. A later command changes revision and wakes us again.
                for (i in 0 until MovieRemote.COMMAND_LIMIT) {
                    val action = server.take(episode) ?: break
                    if (viewing.countdown > 0) {
                        when (action) {
                            "finish", "stopAfter", "pause" -> { done(false); return@LaunchedEffect }
                            "next", "play" -> { done(true); return@LaunchedEffect }
                        }
                        continue
                    }
                    when (action) {
                        "next" -> if (hasNext) { done(true); return@LaunchedEffect }
                        "play" -> p.play()
                        "pause" -> p.pause()
                        "back" -> p.seekTo(p.tvPositionMs(offsetMs = -15_000))
                        "forward" -> if (p.duration > 0) p.seekTo(p.tvPositionMs(offsetMs = 15_000))
                        "subtitle" -> onSubtitle()
                        "audio" -> onAudio()
                        "stopAfter", "keepPlaying", "speed", "earlier", "later", "resetOffset", "repeat" -> onExtra(action)
                        else -> if (action.startsWith("seek:") && p.duration > 0) {
                            p.seekTo(action.substringAfter(':').toLong().coerceIn(0, p.duration))
                        } else {
                            val index = choices?.target(action)
                            if (index != null) {
                                onSelect(queue.entries[index])
                                return@LaunchedEffect
                            }
                        }
                    }
                }
                val length = p.duration.coerceAtLeast(0)
                server.publish(episode, viewing.publish(JSONObject()).put("episode", episode).put("title", item.name)
                    .put("skippedCredits", timeline.end == EpisodeEnd.SKIPPED_CREDITS)
                    .put("duration", length).put("position", p.tvPositionMs(length))
                    .put("playing", p.playWhenReady && p.playbackState != Player.STATE_ENDED)
                    .put("buffering", buffering).put("next", hasNext)
                    .put("upNext", if (viewing.countdown > 0 && choices != null) next?.name.orEmpty() else "")
                    .put("reconnecting", recovery.pending)
                    .put("queueSize", choices?.size ?: 0).put("queueIndex", choices?.current ?: -1)
                    .put("audio", audioName).put("subtitle", captionName).toString(), choices)
                server.awaitChange(revision, if (server.hasReader()) 400L else Long.MAX_VALUE)
            }
        } finally { server.unbind(episode) }
    }
    DisposableEffect(attempt) {
        var ready = false
        val analytics = object : AnalyticsListener {
            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                health.droppedFrames += droppedFrames
            }
            override fun onAudioUnderrun(eventTime: AnalyticsListener.EventTime, bufferSize: Int,
                bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) {
                health.audioUnderruns++
            }
        }
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                // Transport controls and scrubs update immediately, including during a pause.
                paused = !player.playWhenReady
                duration = player.duration.coerceAtLeast(0)
                current = player.tvPositionMs(duration)
                if (paused || buffering) visible = true
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                recovery.playing(SystemClock.elapsedRealtime(), isPlaying)
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    health.adjusted()
                    current = newPosition.positionMs.coerceAtLeast(0)
                    timeline.seek(current)
                    if (current != skip.introMs) undoIntro = false
                    viewing.range = viewing.range.seek(current)
                }
            }
            override fun onTracksChanged(updated: Tracks) { tracks = updated }
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) ready = true
                if (state == Player.STATE_ENDED && timeline.end == null && failure == null) {
                    val startAt = viewing.range.start
                    if (startAt != null && viewing.range.end != null) {
                        player?.seekTo(startAt)
                        return
                    }
                    endEpisode(EpisodeEnd.NATURAL)
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                if (timeline.end != null) return
                player?.let { p ->
                    // Keep an exact in-session retry point even in the first and final seconds.
                    if (ready) start = p.tvPositionMs()
                    resumePlaying = p.playWhenReady
                }
                val readError = generateSequence<Throwable>(error) { it.cause }.take(8)
                    .filterIsInstance<LibraryFailure>().firstOrNull()
                if (files.local && readError != null) {
                    remedy = LibraryAction.REFRESH
                    failure = readError.hint
                    return
                }
                remedy = readError?.action ?: LibraryAction.RETRY
                val problem = when {
                    readError == null -> LocalProblem.playback(error)
                    remedy == LibraryAction.LOGIN -> LocalProblem.SMB_LOGIN
                    else -> LocalProblem.SMB_READ
                }
                if (problem == LocalProblem.AUDIO)
                    alternative = alternativeAudio(tracks)
                failure = readError?.hint ?: problem.hint
                checks?.record(io.github.jqssun.airplay.service.Source.LIBRARY, problem)
            }
        }
        // Retries happen at the byte range, never again at the extractor layer.
        val policy = object : DefaultLoadErrorHandlingPolicy(0) {
            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo) = C.TIME_UNSET
        }
        val factory = DataSource.Factory { MovieSource(item.size, recovery, files.reader) }
        var instance: ExoPlayer? = null
        try {
            val media = MediaItem.fromUri("jingyu://library/video.${item.extension}")
            val source = ProgressiveMediaSource.Factory(factory).setLoadErrorHandlingPolicy(policy)
                .createMediaSource(media)
            val p = tvPlayer(context)
            instance = p
            player = p
            p.addListener(listener)
            p.addAnalyticsListener(analytics)
            p.setAudioAttributes(AudioAttributes.DEFAULT, true)
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguage(audioPreference)
                .setPreferredTextLanguage(textPreference?.takeUnless { it == "off" })
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, textPreference == "off").build()
            retryAudio?.let { p.selectMovieTrack(C.TRACK_TYPE_AUDIO, it) }
            p.setPlaybackSpeed(viewing.speed)
            if (position > 0L) timeline.seek(position)
            p.setMediaSource(source, position)
            p.playWhenReady = resumePlaying
            p.prepare()
        } catch (_: RuntimeException) {
            failure = "无法启动播放器，请退出当前媒体库后再试"
        }
        onDispose {
            recovery.cancel()
            instance?.let { p ->
                p.removeListener(listener)
                p.removeAnalyticsListener(analytics)
                if (timeline.end == null && ready) {
                    val length = p.duration
                    store.record(id, p.tvPositionMs(length), length)
                }
                p.release()
            }
            player = null
        }
    }
    VideoScreenOn(player)
    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        var savedAt = SystemClock.elapsedRealtime()
        var reportedAt = 0L
        while (timeline.end == null) {
            duration = p.duration.coerceAtLeast(0)
            current = p.tvPositionMs(duration)
            paused = !p.playWhenReady
            val endAt = viewing.range.end
            val blocked = skipDisabled || menu || viewing.range.start != null
            if (p.isPlaying && endAt != null && current >= endAt) {
                p.seekTo(requireNotNull(viewing.range.start))
            } else if (p.isPlaying && failure == null && sleep.alarm?.remainingMs() != 0L) {
                when (timeline.sample(skip, current, duration, blocked)) {
                    SkipAction.INTRO -> {
                        p.seekTo(skip.introMs)
                        undoIntro = true
                    }
                    SkipAction.CREDITS -> {
                        endEpisode(EpisodeEnd.SKIPPED_CREDITS)
                        return@LaunchedEffect
                    }
                    SkipAction.NONE -> Unit
                }
            }
            val now = SystemClock.elapsedRealtime()
            retry = recovery.pending
            recovery.playing(now, p.isPlaying)
            health.sample(now, p.isPlaying, buffering && !paused)
            if (menu && now - reportedAt >= 1000) {
                stats = health.snapshot(p.totalBufferedDuration, recovery)
                reportedAt = now
            }
            visible = paused || buffering || now - lastInput < 3500
            if (p.isPlaying && timeline.end == null && now - savedAt >= 10_000L) {
                store.record(id, current, duration)
                savedAt = now
            }
            // Wake on resume: at 2x a short cue or outro can end within one idle interval.
            if (paused && !buffering) {
                withTimeoutOrNull(1_000L) { snapshotFlow { paused }.first { !it } }
                continue
            }
            val interval = when {
                buffering -> 300L
                viewing.range.end != null -> 60L
                !blocked && skip.creditsSeconds > 0 && skip.creditsAt(duration) - current in 1L..2_000L -> 100L
                visible || menu -> 300L
                else -> 750L
            }
            delay(if (hasSidecarText && !buffering) minOf(interval, subtitlePollMs(viewing.speed)) else interval)
        }
    }
    LaunchedEffect(menu, player) {
        if (!menu && !counting) focus.requestFocusUntilLanded()
    }
    fun closeMenu() {
        lastInput = SystemClock.elapsedRealtime()
        visible = true
        menu = false
    }
    fun menuPlayer(): Player? = player?.takeIf {
        menu && failure == null && timeline.end == null && sleep.alarm?.remainingMs() != 0L
    }
    fun jumpToPosition(ms: Long): Boolean {
        val p = menuPlayer() ?: return false
        // The usual seek listener updates subtitles, skip detection and the A–B range.
        if (!p.seekToMoviePosition(ms)) return false
        undoIntro = false
        if (!remote.connected) remote.disable()
        closeMenu()
        return true
    }
    val captionStyle = remember(style) { style.embeddedStyle() }
    val cues by remember(captions, secondaryRead.captions) {
        derivedStateOf { subtitlePairAt(captions, secondaryRead.captions, current, viewing.offset, secondary.offset) }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(focus).onPreviewKeyEvent { e ->
        val p = player ?: return@onPreviewKeyEvent false
        if (counting || menu || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        lastInput = SystemClock.elapsedRealtime()
        visible = true
        when (e.nativeKeyEvent.keyCode) {
            Remote.KEYCODE_DPAD_LEFT, Remote.KEYCODE_MEDIA_REWIND -> {
                p.seekTo(if (undoIntro) 0L else p.tvPositionMs(offsetMs = -15_000))
                undoIntro = false
            }
            Remote.KEYCODE_DPAD_RIGHT, Remote.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (duration > 0) p.seekTo(p.tvPositionMs(duration, offsetMs = 15_000))
            }
            Remote.KEYCODE_ENTER, Remote.KEYCODE_DPAD_CENTER, Remote.KEYCODE_SPACE,
            Remote.KEYCODE_MEDIA_PLAY_PAUSE -> if (e.nativeKeyEvent.repeatCount == 0) {
                if (p.playWhenReady) p.pause() else p.play()
            }
            Remote.KEYCODE_MEDIA_PLAY -> p.play()
            Remote.KEYCODE_MEDIA_PAUSE -> p.pause()
            Remote.KEYCODE_DPAD_DOWN, Remote.KEYCODE_MEDIA_NEXT ->
                if (hasNext && e.nativeKeyEvent.repeatCount == 0) done(true)
            Remote.KEYCODE_DPAD_UP, Remote.KEYCODE_MENU -> if (e.nativeKeyEvent.repeatCount == 0) menu = true
            else -> return@onPreviewKeyEvent false
        }
        true
    }.focusable()) {
        AndroidView(
            factory = { ctx -> PlayerView(ctx).apply {
                useController = false
                isFocusable = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            } },
            modifier = Modifier.fillMaxSize(),
            onRelease = { it.player = null },
            update = { view ->
                view.player = player
                view.subtitleView?.apply {
                    visibility = if (menu || counting || useFile || mode == CaptionMode.OFF) {
                        android.view.View.GONE
                    } else android.view.View.VISIBLE
                    setApplyEmbeddedStyles(false)
                    setFractionalTextSize(style.textSize / 540f)
                    // Media3 uses the bottom margin only for cues without an explicit line.
                    setBottomPaddingFraction(style.bottomInset(visible) / 540f)
                    setStyle(captionStyle)
                }
            }
        )
        if (buffering) CircularProgressIndicator(Modifier.align(Alignment.Center))
        if (retry > 0 && !menu) {
            Text("正在重新连接 Mac    $retry / 2", Modifier.align(Alignment.TopCenter).padding(top = 30.dp)
                .background(Ink).padding(horizontal = 18.dp, vertical = 8.dp), color = Apricot, fontSize = 16.sp)
        } else if (undoIntro && !menu && !counting) {
            Text("已跳过片头    ·    按左键从头播放", Modifier.align(Alignment.TopCenter).padding(top = 30.dp)
                .background(Ink).padding(horizontal = 18.dp, vertical = 8.dp), color = Apricot, fontSize = 16.sp)
        }
        if (!menu && !counting && !embeddedActive) {
            SubtitleOverlay(cues.primary, cues.secondary, style, visible)
        }
        if (counting && next != null) {
            NextEpisode(next.name, viewing.countdown, { done(true) }, { done(false) },
                skippedCredits = timeline.end == EpisodeEnd.SKIPPED_CREDITS)
        } else if (menu) {
            MovieMenu(remote, audioName, captionName, style.size, style.background, stats = stats,
                onAudio = onAudio, onSubtitle = onSubtitle,
                onSize = { saveStyle(style.copy(size = (style.size + 1) % 3)) },
                onBackdrop = { saveStyle(style.copy(background = !style.background)) },
                extras = {
                    if (secondary.showOption) {
                        SecondarySubtitleOption(secondaryName, secondary.offset, secondaryRead.captions != null,
                            onNext = { secondary.next(subtitle.fileIndex) },
                            onOffset = { secondary.offset = it })
                    }
                    SubtitleStyleOption(style, ::saveStyle)
                    MovieBookmarkOption(id, { menuPlayer()?.bookmarkPosition() }, store.profile, ::jumpToPosition)
                    MovieTimeOption(current, duration, viewing.range, ::jumpToPosition)
                    ViewingOptions(viewing, sleep, skip, skipDisabled, { settings ->
                        store.setSkipSettings(files.directoryKey, settings)
                        skip = settings
                        skipDisabled = false
                    }, { skipDisabled = true }, audioPreference, textPreference, ::extra, ::prefer)
                }, close = ::closeMenu)
        } else if (visible) {
            Column(Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xf2030b1a))))
                .padding(horizontal = 52.dp, vertical = 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(item.name, color = Color.White, fontSize = 20.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    sleep.alarm?.let { Text("定时${movieSleepRemaining(it)}    ", color = Apricot, fontSize = 15.sp) }
                    if (viewing.stopAfter) Text("本集播完停    ", color = Apricot, fontSize = 15.sp)
                    if (viewing.speed != 1f) Text("${speedText(viewing.speed)}    ", color = Apricot, fontSize = 15.sp)
                    Text("${clockTime(current)}   /   ${clockTime(duration)}", color = Color.White, fontSize = 15.sp)
                }
                LinearProgressIndicator(progress = {
                    if (duration == 0L) 0f else (current.toFloat() / duration).coerceIn(0f, 1f)
                }, modifier = Modifier.fillMaxWidth(), color = Apricot)
                val seekHint = if (undoIntro) "左键从头播，右键快进" else "左右跳转 15 秒"
                Text("确认键${if (paused) "播放" else "暂停"}     $seekHint" +
                    (if (hasNext) "     向下播放下一集" else "") + "     向上设置与手机遥控     返回目录", color = Mist, fontSize = 15.sp)
            }
        }
    }
}
