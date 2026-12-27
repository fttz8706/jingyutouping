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
import kotlinx.coroutines.*
import androidx.media3.ui.CaptionStyleCompat
import androidx.compose.ui.text.style.TextAlign
import org.json.JSONObject
import java.util.UUID

/** This player belongs only to the visible library. No AirPlay client owns it or its progress. */
@OptIn(UnstableApi::class)
@Composable
internal fun LibraryMovie(
    library: SmbLibrary, folder: Folder, item: Entry, store: LibraryStore, hasNext: Boolean,
    sidecar: Entry?, remote: RemoteLink, queue: MovieQueue, fromRemote: Boolean, select: (Entry) -> Unit,
    finish: (ended: Boolean, skip: Boolean) -> Unit
) {
    val id = remember { item.identity(folder, library.account) }
    val point = remember { store.point(id) }
    var start by remember { mutableStateOf(if (point == 0L || fromRemote) point else null) }
    val choices = remember(queue, item) { queue.choices(item) }
    val onSelect by rememberUpdatedState(select)
    val focus = remember { FocusRequester() }
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    var resumePlaying by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<String?>(null) }
    val message = failure
    val position = start
    if (position == null || message != null) {
        LaunchedEffect(message) { focus.requestFocusUntilLanded() }
        Box(Modifier.fillMaxSize().background(Ink), contentAlignment = Alignment.Center) {
            Column(Modifier.width(650.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                Text("家庭媒体库", color = Apricot, fontSize = 17.sp)
                Text(item.name, color = Color.White, fontSize = 28.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (message != null) Note(message)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (message == null) {
                        CastButton("继续观看  ${clockTime(point)}", Icons.Rounded.PlayArrow,
                            Modifier.focusRequester(focus)) { start = point }
                        CastButton("从头播放", Icons.Rounded.Refresh) { start = 0L }
                    } else {
                        val retryAt = if (position != null && position > 0) "从 ${clockTime(position)} 重试" else "重新播放"
                        CastButton(retryAt, Icons.Rounded.Refresh, Modifier.focusRequester(focus)) {
                            attempt++
                            failure = null
                        }
                    }
                    CastButton("返回目录", Icons.Rounded.Movie) { finish(false, false) }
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
    var captions by remember { mutableStateOf<Subtitles?>(null) }
    var captionRead by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(CaptionMode.AUTO) }
    var size by remember { mutableIntStateOf(store.subtitleSize) }
    var backdrop by remember { mutableStateOf(store.subtitleBackground) }
    LaunchedEffect(sidecar) {
        if (sidecar != null) {
            captions = try {
                withContext(Dispatchers.IO) { library.subtitles(folder, sidecar) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { null }
        }
        captionRead = true
    }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var current by remember { mutableLongStateOf(position) }
    var duration by remember { mutableLongStateOf(0) }
    var paused by remember { mutableStateOf(!resumePlaying) }
    var buffering by remember { mutableStateOf(true) }
    var visible by remember { mutableStateOf(true) }
    var lastInput by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val done by rememberUpdatedState(finish)
    val audioTracks = remember(tracks) { tracksOf(tracks, C.TRACK_TYPE_AUDIO) }
    val textTracks = remember(tracks) { tracksOf(tracks, C.TRACK_TYPE_TEXT) }
    val useFile = mode == CaptionMode.FILE || mode == CaptionMode.AUTO && captions != null
    val audioName by rememberUpdatedState(audioTracks.firstOrNull { it.selected }?.name
        ?: if (audioTracks.isEmpty()) "暂无可用音轨" else "自动")
    val captionName by rememberUpdatedState(when {
        useFile -> "外挂 SRT"
        mode == CaptionMode.OFF -> "关闭"
        else -> textTracks.firstOrNull { it.selected }?.let { "内嵌 " + it.name } ?: when {
            !captionRead && sidecar != null -> "正在读取外挂字幕"
            sidecar != null && captions == null -> "无法读取外挂字幕 · 确认键切换"
            textTracks.isNotEmpty() -> "关闭 · 确认键切换"
            else -> "暂无字幕"
        }
    })
    fun changeAudio() {
        nextAudio(audioTracks)?.let {
            health.adjusted()
            player?.selectMovieTrack(C.TRACK_TYPE_AUDIO, it)
        }
    }
    fun changeSubtitle() {
        val selected = textTracks.indexOfFirst { it.selected }
        val target = when {
            useFile -> textTracks.firstOrNull()
            mode == CaptionMode.OFF || selected < 0 -> if (captions == null) textTracks.firstOrNull() else null
            else -> textTracks.getOrNull(selected + 1)
        }
        mode = when {
            target != null -> CaptionMode.EMBEDDED
            !useFile && captions != null && (mode == CaptionMode.OFF || selected < 0) -> CaptionMode.FILE
            else -> CaptionMode.OFF
        }
        health.adjusted()
        player?.selectMovieTrack(C.TRACK_TYPE_TEXT, target)
    }
    val onAudio by rememberUpdatedState(::changeAudio)
    val onSubtitle by rememberUpdatedState(::changeSubtitle)
    val server = remote.server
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
                    when (action) {
                        "next" -> if (hasNext) { done(false, true); return@LaunchedEffect }
                        "play" -> p.play()
                        "pause" -> p.pause()
                        "back" -> p.seekTo(p.tvPositionMs(offsetMs = -15_000))
                        "forward" -> if (p.duration > 0) p.seekTo(p.tvPositionMs(offsetMs = 15_000))
                        "subtitle" -> onSubtitle()
                        "audio" -> onAudio()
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
                server.publish(episode, JSONObject().put("episode", episode).put("title", item.name)
                    .put("duration", length).put("position", p.tvPositionMs(length))
                    .put("playing", p.playWhenReady && p.playbackState != Player.STATE_ENDED)
                    .put("buffering", buffering).put("next", hasNext)
                    .put("reconnecting", recovery.pending)
                    .put("queueSize", choices?.size ?: 0).put("queueIndex", choices?.current ?: -1)
                    .put("audio", audioName).put("subtitle", captionName).toString(), choices)
                server.awaitChange(revision, if (server.hasReader()) 400L else Long.MAX_VALUE)
            }
        } finally { server.unbind(episode) }
    }
    DisposableEffect(attempt) {
        var ready = false
        var ended = false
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
                if (reason == Player.DISCONTINUITY_REASON_SEEK) health.adjusted()
            }
            override fun onTracksChanged(updated: Tracks) { tracks = updated }
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) ready = true
                if (state == Player.STATE_ENDED && !ended && failure == null) {
                    ended = true
                    store.record(id, 0L, 1L)
                    done(true, false)
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                player?.let { p ->
                    // Keep an exact in-session retry point even in the first and final seconds.
                    if (ready) start = p.tvPositionMs()
                    resumePlaying = p.playWhenReady
                }
                failure = generateSequence<Throwable>(error) { it.cause }.take(8)
                    .filterIsInstance<LibraryFailure>().firstOrNull()?.hint
                    ?: "视频读取或解码失败，请确认 Mac 仍在线，或尝试普通 H.264 视频"
            }
        }
        // Retries happen at the byte range, never again at the extractor layer.
        val policy = object : DefaultLoadErrorHandlingPolicy(0) {
            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo) = C.TIME_UNSET
        }
        val factory = DataSource.Factory { MovieSource(item.size, recovery) { library.reader(folder, item) } }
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
                if (!ended && ready) {
                    val length = p.duration
                    store.record(id, p.tvPositionMs(length), length)
                }
                p.release()
            }
            player = null
        }
    }
    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        var savedAt = SystemClock.elapsedRealtime()
        var reportedAt = 0L
        while (true) {
            duration = p.duration.coerceAtLeast(0)
            current = p.tvPositionMs(duration)
            paused = !p.playWhenReady
            val now = SystemClock.elapsedRealtime()
            retry = recovery.pending
            recovery.playing(now, p.isPlaying)
            health.sample(now, p.isPlaying, buffering && !paused)
            if (menu && now - reportedAt >= 1000) {
                stats = health.snapshot(p.totalBufferedDuration, recovery)
                reportedAt = now
            }
            visible = paused || buffering || now - lastInput < 3500
            if (p.isPlaying && now - savedAt >= 10_000L) {
                store.record(id, current, duration)
                savedAt = now
            }
            delay(when {
                buffering -> 300L
                paused -> 1_000L
                captions != null && mode != CaptionMode.OFF && mode != CaptionMode.EMBEDDED -> 100L
                visible || menu -> 300L
                else -> 750L
            })
        }
    }
    LaunchedEffect(menu, player) {
        if (!menu) focus.requestFocusUntilLanded()
    }
    val spSize = listOf(17, 22, 28)[size]
    val captionStyle = remember(backdrop) {
        CaptionStyleCompat(android.graphics.Color.WHITE, if (backdrop) 0xb3000000.toInt() else 0, 0,
            CaptionStyleCompat.EDGE_TYPE_OUTLINE, android.graphics.Color.BLACK, null)
    }
    val cue by remember { derivedStateOf { captions?.at(current) } }
    Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(focus).onPreviewKeyEvent { e ->
        val p = player ?: return@onPreviewKeyEvent false
        if (menu || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        lastInput = SystemClock.elapsedRealtime()
        visible = true
        when (e.nativeKeyEvent.keyCode) {
            Remote.KEYCODE_DPAD_LEFT, Remote.KEYCODE_MEDIA_REWIND -> p.seekTo(p.tvPositionMs(offsetMs = -15_000))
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
                if (hasNext && e.nativeKeyEvent.repeatCount == 0) done(false, true)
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
                keepScreenOn = true
            } },
            modifier = Modifier.fillMaxSize(),
            onRelease = { it.player = null; it.keepScreenOn = false },
            update = { view ->
                view.player = player
                view.subtitleView?.apply {
                    visibility = if (useFile || mode == CaptionMode.OFF) android.view.View.GONE else android.view.View.VISIBLE
                    setApplyEmbeddedStyles(false)
                    setFractionalTextSize(spSize / 540f)
                    setStyle(captionStyle)
                }
            }
        )
        if (buffering) CircularProgressIndicator(Modifier.align(Alignment.Center))
        if (retry > 0 && !menu) {
            Text("正在重新连接 Mac    $retry / 2", Modifier.align(Alignment.TopCenter).padding(top = 30.dp)
                .background(Ink).padding(horizontal = 18.dp, vertical = 8.dp), color = Apricot, fontSize = 16.sp)
        }
        if (useFile && !menu) cue?.let { line ->
            Text(line, Modifier.align(Alignment.BottomCenter).padding(bottom = if (visible) 130.dp else 36.dp)
                .widthIn(max = 820.dp).background(if (backdrop) Color(0xb3000000) else Color.Transparent)
                .padding(horizontal = 10.dp, vertical = 3.dp), fontSize = spSize.sp, lineHeight = (spSize + 5).sp,
                color = Color.White, textAlign = TextAlign.Center, maxLines = 5, overflow = TextOverflow.Ellipsis)
        }
        if (menu) {
            MovieMenu(remote, audioName, captionName, size, backdrop, stats = stats,
                onAudio = onAudio, onSubtitle = onSubtitle,
                onSize = { size = (size + 1) % 3; store.subtitleSize = size },
                onBackdrop = { backdrop = !backdrop; store.subtitleBackground = backdrop }) {
                lastInput = SystemClock.elapsedRealtime()
                menu = false
            }
        } else if (visible) {
            Column(Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xf2030b1a))))
                .padding(horizontal = 52.dp, vertical = 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(item.name, color = Color.White, fontSize = 20.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text("${clockTime(current)}   /   ${clockTime(duration)}", color = Color.White, fontSize = 15.sp)
                }
                LinearProgressIndicator(progress = {
                    if (duration == 0L) 0f else (current.toFloat() / duration).coerceIn(0f, 1f)
                }, modifier = Modifier.fillMaxWidth(), color = Apricot)
                Text("确认键${if (paused) "播放" else "暂停"}     左右跳转 15 秒" +
                    (if (hasNext) "     向下播放下一集" else "") + "     向上设置与手机遥控     返回目录", color = Mist, fontSize = 15.sp)
            }
        }
    }
}
