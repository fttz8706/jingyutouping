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
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.ui.PlayerView
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.theme.*
import kotlinx.coroutines.delay

/** This player belongs only to the visible library. No AirPlay client owns it or its progress. */
@OptIn(UnstableApi::class)
@Composable
internal fun LibraryMovie(
    library: SmbLibrary, folder: Folder, item: Entry, store: LibraryStore, hasNext: Boolean,
    finish: (ended: Boolean, skip: Boolean) -> Unit
) {
    val id = remember { item.identity(folder, library.account) }
    val point = remember { store.point(id) }
    var start by remember { mutableStateOf(if (point == 0L) 0L else null) }
    val focus = remember { FocusRequester() }
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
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
                        CastButton("重新播放", Icons.Rounded.Refresh, Modifier.focusRequester(focus)) {
                            start = store.point(id)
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
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var current by remember { mutableLongStateOf(position) }
    var duration by remember { mutableLongStateOf(0) }
    var paused by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var visible by remember { mutableStateOf(true) }
    var lastInput by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val done by rememberUpdatedState(finish)
    DisposableEffect(attempt) {
        var ready = false
        var ended = false
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) ready = true
                if (state == Player.STATE_ENDED && !ended) {
                    ended = true
                    store.record(id, 0L, 1L)
                    done(true, false)
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                failure = generateSequence<Throwable>(error) { it.cause }.take(8)
                    .filterIsInstance<LibraryFailure>().firstOrNull()?.hint
                    ?: "视频读取或解码失败，请确认 Mac 仍在线，或尝试普通 H.264 视频"
            }
        }
        // A bad login or a replaced file must never trigger a series of silent login attempts.
        val policy = object : DefaultLoadErrorHandlingPolicy(1) {
            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
                if (loadErrorInfo.exception is LibraryFailure) C.TIME_UNSET
                else super.getRetryDelayMsFor(loadErrorInfo)
        }
        val factory = DataSource.Factory { MovieSource(item.size) { library.reader(folder, item) } }
        var instance: ExoPlayer? = null
        try {
            val media = MediaItem.fromUri("jingyu://library/video.${item.extension}")
            val source = ProgressiveMediaSource.Factory(factory).setLoadErrorHandlingPolicy(policy)
                .createMediaSource(media)
            // Keep the compressed queue small on TVs sharing limited memory with the decoder.
            val megabyte = 1024 * 1024
            val target = (Runtime.getRuntime().maxMemory() / 8)
                .coerceIn(8L * megabyte, 32L * megabyte).toInt()
            val bufferingPolicy = DefaultLoadControl.Builder()
                .setBufferDurationsMs(10_000, 30_000, 1_500, 3_000)
                .setTargetBufferBytes(target)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build()
            val p = ExoPlayer.Builder(context).setLoadControl(bufferingPolicy).build()
            instance = p
            player = p
            p.addListener(listener)
            p.setAudioAttributes(AudioAttributes.DEFAULT, true)
            p.setMediaSource(source, position)
            p.playWhenReady = true
            p.prepare()
        } catch (_: RuntimeException) {
            failure = "无法启动播放器，请退出当前媒体库后再试"
        }
        onDispose {
            instance?.let { p ->
                p.removeListener(listener)
                if (!ended && ready) store.record(id, p.currentPosition, p.duration)
                p.release()
            }
            player = null
        }
    }
    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        focus.requestFocusUntilLanded()
        var savedAt = SystemClock.elapsedRealtime()
        while (true) {
            current = p.currentPosition
            duration = p.duration.coerceAtLeast(0)
            paused = !p.playWhenReady
            val now = SystemClock.elapsedRealtime()
            visible = paused || buffering || now - lastInput < 3500
            if (p.isPlaying && now - savedAt >= 10_000L) {
                store.record(id, current, duration)
                savedAt = now
            }
            delay(300)
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(focus).onPreviewKeyEvent { e ->
        val p = player ?: return@onPreviewKeyEvent false
        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        lastInput = SystemClock.elapsedRealtime()
        visible = true
        when (e.nativeKeyEvent.keyCode) {
            Remote.KEYCODE_DPAD_LEFT, Remote.KEYCODE_MEDIA_REWIND -> p.seekTo((p.currentPosition - 15_000).coerceAtLeast(0))
            Remote.KEYCODE_DPAD_RIGHT, Remote.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (duration > 0) p.seekTo(minOf(p.currentPosition + 15_000, duration))
            }
            Remote.KEYCODE_ENTER, Remote.KEYCODE_DPAD_CENTER, Remote.KEYCODE_SPACE,
            Remote.KEYCODE_MEDIA_PLAY_PAUSE -> if (e.nativeKeyEvent.repeatCount == 0) {
                if (p.playWhenReady) p.pause() else p.play()
            }
            Remote.KEYCODE_MEDIA_PLAY -> p.play()
            Remote.KEYCODE_MEDIA_PAUSE -> p.pause()
            Remote.KEYCODE_DPAD_DOWN, Remote.KEYCODE_MEDIA_NEXT ->
                if (hasNext && e.nativeKeyEvent.repeatCount == 0) done(false, true)
            Remote.KEYCODE_DPAD_UP -> Unit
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
            update = { it.player = player }
        )
        if (buffering) CircularProgressIndicator(Modifier.align(Alignment.Center))
        if (visible) {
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
                    (if (hasNext) "     向下播放下一集" else "") + "     返回目录", color = Mist, fontSize = 15.sp)
            }
        }
    }
}
