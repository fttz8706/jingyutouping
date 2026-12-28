// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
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
import androidx.core.net.toUri
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import io.github.jqssun.airplay.renderer.tvPlayer
import io.github.jqssun.airplay.service.*
import io.github.jqssun.airplay.ui.theme.Apricot
import io.github.jqssun.airplay.ui.theme.Ink

@Composable
internal fun HealthCheck(close: () -> Unit) {
    val focus = remember { FocusRequester() }
    var tracks by remember { mutableStateOf<Boolean?>(null) }
    var result by remember { mutableStateOf("请选择本地样片。两段都保存在电视上，无需联网。") }
    LeaveWhenHidden(close)
    val chosen = tracks
    if (chosen != null) {
        BackHandler { tracks = null }
        SamplePlayer(chosen) { issue ->
            result = issue?.hint ?: "样片已结束。请确认画面、提示音和字幕正常，再从手机投送普通自录视频作对比。"
            tracks = null
        }
        return
    }
    LaunchedEffect(Unit) { focus.requestFocusUntilLanded() }
    Bay()
    Row(Modifier.fillMaxSize().background(Color(0xca07152a)).padding(62.dp),
        horizontalArrangement = Arrangement.spacedBy(52.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("本机音画体检", color = Color.White, fontSize = 30.sp)
            Text(result, color = Apricot, fontSize = 17.sp, lineHeight = 24.sp)
            Note("能看见画面吗？提示音与闪动是否同步？双音轨样片能切换吗？")
            Note("本机试播只检查本地播放。若样片正常但镜像卡顿，请回到连接诊断做双向测速。若只有一个应用失败，请检查片源权限。")
        }
        Column(Modifier.width(328.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
            CastButton("音画与字幕    ·    20 秒", Icons.Rounded.PlayArrow,
                Modifier.fillMaxWidth().focusRequester(focus), detail = "确认暂停或继续，返回结束") { tracks = false }
            CastButton("双音轨试播", Icons.Rounded.Tune, Modifier.fillMaxWidth(),
                detail = "向上切换音轨，听声音变化") { tracks = true }
            CastButton("返回连接诊断", Icons.Rounded.ChevronRight, Modifier.fillMaxWidth(), onClick = close)
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun SamplePlayer(dual: Boolean, finish: (LocalProblem?) -> Unit) {
    val context = LocalContext.current
    val history = LocalCheckHistory.current
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    LeaveWhenHidden { player?.pause() }
    var current by remember { mutableStateOf(Tracks.EMPTY) }
    val focus = remember { FocusRequester() }
    val done by rememberUpdatedState(finish)
    LaunchedEffect(Unit) { focus.requestFocusUntilLanded() }
    DisposableEffect(dual) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) { current = tracks }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) done(null)
            }
            override fun onPlayerError(error: PlaybackException) {
                val issue = LocalProblem.playback(error)
                history?.record(Source.SAMPLE, issue)
                done(issue)
            }
        }
        var instance: ExoPlayer? = null
        try {
            val sample = if (dual) "Tracks" else "Sync"
            val builder = MediaItem.Builder().setUri("asset:///demo/JingyuCast-$sample.mp4")
            if (!dual) {
                val caption = MediaItem.SubtitleConfiguration.Builder("asset:///demo/JingyuCast-Sync.srt".toUri())
                    .setMimeType(MimeTypes.APPLICATION_SUBRIP).setLanguage("zh")
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
                builder.setSubtitleConfigurations(listOf(caption))
            }
            val p = tvPlayer(context, local = true)
            instance = p
            player = p
            p.addListener(listener)
            p.setAudioAttributes(AudioAttributes.DEFAULT, true)
            p.setMediaItem(builder.build())
            p.prepare()
            p.play()
        } catch (_: RuntimeException) {
            history?.record(Source.SAMPLE, LocalProblem.OTHER)
            done(LocalProblem.OTHER)
        }
        onDispose {
            instance?.let { it.removeListener(listener); it.release() }
            player = null
        }
    }
    val choices = remember(current) { tracksOf(current, C.TRACK_TYPE_AUDIO) }
    Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(focus).onPreviewKeyEvent { event ->
        val p = player ?: return@onPreviewKeyEvent false
        if (event.type != KeyEventType.KeyDown || event.nativeKeyEvent.repeatCount != 0) return@onPreviewKeyEvent false
        when (event.key) {
            Key.DirectionCenter, Key.Enter, Key.Spacebar -> if (p.playWhenReady) p.pause() else p.play()
            Key.DirectionUp -> nextAudio(choices)?.let { p.selectMovieTrack(C.TRACK_TYPE_AUDIO, it) }
            else -> return@onPreviewKeyEvent false
        }
        true
    }.focusable()) {
        AndroidView(factory = { ctx -> PlayerView(ctx).apply {
            useController = false
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            keepScreenOn = true
        } }, modifier = Modifier.fillMaxSize(), onRelease = { it.player = null; it.keepScreenOn = false },
            update = { it.player = player })
        val hint = if (dual) "上键切换音轨    " + (choices.firstOrNull { it.selected }?.name ?: "正在读取")
            else "对比闪动与声音"
        Text("本地试播    /    $hint    ·    确认暂停    ·    返回结束",
            Modifier.align(Alignment.TopCenter).padding(16.dp).background(Ink).padding(9.dp), fontSize = 14.sp, color = Color.White)
    }
}

@Composable
internal fun LocalIssues(history: LocalChecks, ip: String, close: () -> Unit) {
    val list by history.issues.collectAsState()
    val first = remember { FocusRequester() }
    var summary by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<LocalResult?>(null) }
    val restore = list.firstOrNull { it == selected }
    if (summary != null) {
        ShareReport(ip, requireNotNull(summary)) { summary = null }
        return
    }
    LaunchedEffect(list) { first.requestFocusUntilLanded() }
    Row(Modifier.fillMaxSize().background(Ink).padding(55.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        Column(Modifier.width(250.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("本地播放问题", fontSize = 27.sp, color = Color.White)
            Note("只记录最近 5 种异常及处理建议。按确认键生成所选摘要的单次二维码。")
            CastButton("返回连接诊断", Icons.Rounded.ChevronRight,
                if (restore == null) Modifier.focusRequester(first) else Modifier, onClick = close)
            if (list.isNotEmpty()) CastButton("清除本地记录", Icons.Rounded.Close) { history.clear() }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (list.isEmpty()) Note("暂无本地播放问题记录。")
            for (item in list) {
                CastButton("${item.source.label}    ·    ${item.problem.stage}", Icons.Rounded.Devices,
                    Modifier.fillMaxWidth().then(if (item == restore) Modifier.focusRequester(first) else Modifier)) {
                    selected = item
                    summary = item.summary()
                }
                Note(item.problem.hint)
            }
        }
    }
}
