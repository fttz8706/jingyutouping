// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.net.Uri
import android.view.KeyEvent as Remote
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.FileDataSource
import io.github.jqssun.airplay.renderer.tvPlayer
import io.github.jqssun.airplay.renderer.tvPositionMs
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import io.github.jqssun.airplay.clip.ClipServer
import io.github.jqssun.airplay.library.clockTime
import java.io.File
import kotlinx.coroutines.delay

/** The only data source here is the local file delivered by ClipServer. */
@OptIn(UnstableApi::class)
@Composable
internal fun ClipPlayback(file: File, restart: () -> Unit) {
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var failure by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0) }
    var duration by remember { mutableLongStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var ended by remember { mutableStateOf(false) }
    var input by remember { mutableIntStateOf(0) }
    var hint by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { focus.requestFocusUntilLanded() }
    LaunchedEffect(input, playing) {
        hint = true
        if (playing) {
            delay(3500)
            hint = false
        }
    }
    if (!failure) DisposableEffect(file) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) { failure = true }
            override fun onPlaybackStateChanged(playbackState: Int) {
                buffering = playbackState == Player.STATE_BUFFERING
                ended = playbackState == Player.STATE_ENDED
                if (playbackState == Player.STATE_READY) {
                    val p = player ?: return
                    if (!p.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO) ||
                        p.duration > ClipServer.MAX_SECONDS * 1000L) {
                        p.pause()
                        failure = true
                    }
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onEvents(player: Player, events: Player.Events) {
                duration = player.duration.coerceAtLeast(0)
                position = player.tvPositionMs(duration)
            }
        }
        var owner: ExoPlayer? = null
        try {
            val p = tvPlayer(context, local = true)
            owner = p
            player = p
            p.addListener(listener)
            p.setAudioAttributes(AudioAttributes.DEFAULT, true)
            p.setMediaSource(ProgressiveMediaSource.Factory(FileDataSource.Factory())
                .createMediaSource(MediaItem.fromUri(Uri.fromFile(file))))
            p.prepare()
            p.play()
        } catch (_: RuntimeException) {
            failure = true
        }
        onDispose {
            owner?.let { it.removeListener(listener); it.release() }
            player = null
        }
    }
    LaunchedEffect(player, hint, playing) {
        val p = player ?: return@LaunchedEffect
        if (!hint || !playing) return@LaunchedEffect
        while (true) {
            duration = p.duration.coerceAtLeast(0)
            position = p.tvPositionMs(duration)
            delay(500)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(focus)
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val key = event.nativeKeyEvent.keyCode
            if (key == Remote.KEYCODE_DPAD_UP) {
                if (event.nativeKeyEvent.repeatCount == 0) restart()
                return@onPreviewKeyEvent true
            }
            val p = player ?: return@onPreviewKeyEvent false
            when (key) {
                Remote.KEYCODE_DPAD_LEFT, Remote.KEYCODE_MEDIA_REWIND ->
                    p.seekTo(p.tvPositionMs(offsetMs = -10_000))
                Remote.KEYCODE_DPAD_RIGHT, Remote.KEYCODE_MEDIA_FAST_FORWARD ->
                    if (duration > 0) p.seekTo(p.tvPositionMs(duration, offsetMs = 10_000))
                Remote.KEYCODE_DPAD_CENTER, Remote.KEYCODE_ENTER, Remote.KEYCODE_MEDIA_PLAY_PAUSE,
                Remote.KEYCODE_MEDIA_PLAY, Remote.KEYCODE_MEDIA_PAUSE -> if (event.nativeKeyEvent.repeatCount == 0) {
                    when {
                        key == Remote.KEYCODE_MEDIA_PAUSE -> p.pause()
                        ended -> { p.seekTo(0); p.play() }
                        key == Remote.KEYCODE_MEDIA_PLAY || !p.playWhenReady -> p.play()
                        else -> p.pause()
                    }
                }
                else -> return@onPreviewKeyEvent false
            }
            input++
            true
        }.focusable(), contentAlignment = Alignment.Center) {
        if (failure) {
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Text("电视无法播放这段视频", fontSize = 28.sp, color = Color.White)
                Note("请尝试普通 H.264 / AAC 的 MP4 文件。按上键重新配对，返回退出。")
            }
        } else {
            AndroidView(factory = { ctx -> PlayerView(ctx).apply {
                useController = false
                isFocusable = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            } }, modifier = Modifier.fillMaxSize(), onRelease = { it.player = null },
                update = { it.player = player })
            if (buffering) CircularProgressIndicator()
            if (hint || !playing) {
                val action = when {
                    ended -> "确认重播"
                    playing -> "确认暂停"
                    buffering -> "正在准备"
                    else -> "确认继续"
                }
                Text("${clockTime(position)} / ${clockTime(duration)}     $action     左右跳转 10 秒     上键换片     返回清理",
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 25.dp)
                        .background(Color(0xde08162d), RoundedCornerShape(22.dp))
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    fontSize = 15.sp, color = Color.White)
            }
        }
    }
}
