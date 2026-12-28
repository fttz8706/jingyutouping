// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.wifi.WifiManager
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import androidx.media3.common.AudioAttributes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import io.github.jqssun.airplay.discovery.QuickTask
import io.github.jqssun.airplay.library.Folder
import io.github.jqssun.airplay.library.clockTime
import io.github.jqssun.airplay.network.*
import io.github.jqssun.airplay.renderer.tvPlayer
import io.github.jqssun.airplay.renderer.tvPositionMs
import io.github.jqssun.airplay.service.LocalProblem
import io.github.jqssun.airplay.service.Source
import io.github.jqssun.airplay.ui.theme.Apricot
import io.github.jqssun.airplay.ui.theme.Ink
import kotlinx.coroutines.*
import java.util.UUID

private suspend fun runRenderer(context: Context, ip: String, name: String, session: NetworkSession, ready: () -> Unit) =
    withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("renderer", Context.MODE_PRIVATE)
        val identifier = prefs.getString("uuid", null) ?: UUID.randomUUID().toString().also { id ->
            prefs.edit { putString("uuid", id) }
        }
        val manager = context.getSystemService(WifiManager::class.java)
        val wifi = runCatching { manager?.createMulticastLock("jingyu:renderer")?.apply {
            setReferenceCounted(false)
            acquire()
        } }.getOrNull()
        try {
            RendererEvents(ip, session).use { events ->
                val server = RendererServer(ip, name, "uuid:$identifier", events.base, session)
                try {
                    server.start(5000, true)
                    coroutineScope {
                        launch { events.listen() }
                        RendererDiscovery(server.uuid, server.location).advertise(ip) {
                            launch(Dispatchers.Main) { ready() }
                        }
                    }
                } finally { server.stop() }
            }
        } finally { runCatching { wifi?.release() } }
        Unit
    }

@Composable
internal fun NetworkVideo(ip: String, name: String, renderer: Boolean, leave: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    LeaveWhenHidden(leave)
    key(ip, renderer, attempt) {
        NetworkScreen(ip, name, renderer, leave) { attempt++ }
    }
}

@Composable
private fun NetworkScreen(ip: String, name: String, renderer: Boolean, leave: () -> Unit, restart: () -> Unit) {
    val session = remember { NetworkSession() }
    val state by session.state.collectAsState()
    val request = state.request
    val context = LocalContext.current.applicationContext
    val history = LocalCheckHistory.current
    val gate = LocalQuickGate.current
    val focus = remember { FocusRequester() }
    var code by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var ready by remember { mutableStateOf(false) }
    var accepted by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    val source = if (renderer) Source.RENDERER else Source.LINK
    LeaveWhenHidden(session::retire)
    DisposableEffect(session) { onDispose { session.retire() } }
    WhileToolOpen(Unit) {
        if (!Folder.isPrivateIp(ip)) {
            error = "请先连接使用家庭 IPv4 地址的局域网。"
            return@WhileToolOpen
        }
        try {
            if (renderer) {
                runRenderer(context, ip, name, session) { ready = true }
            } else {
                val html = withContext(Dispatchers.IO) { context.assets.open("link.html").bufferedReader().use { it.readText() } }
                val server = LinkReceiver(ip, html, session)
                try {
                    code = withContext(Dispatchers.IO) { server.start(5_000, true); qr(server.address) }
                    ready = true
                    gate?.handOff(QuickTask.LINK, server.address)
                    delay(120_000)
                    if (session.state.value.request == null) error = "二维码已过期，请重新开启。"
                } finally {
                    server.retire()
                    code = null
                    withContext(NonCancellable + Dispatchers.IO) { server.stop() }
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            session.retire()
            error = if (renderer) "未能开启 DLNA。请检查局域网权限、网络和电视自带的投屏服务。"
                else "无法开启视频直链服务，请检查局域网权限。"
        }
    }
    fun finish(issue: LocalProblem? = null) {
        request ?: return
        if (issue != null) history?.record(source, issue)
        hint = issue?.hint ?: if (accepted) "播放已结束。" else "已取消本次请求。"
        session.stop(request)
    }
    LaunchedEffect(request) {
        if (request != null) {
            submitted = true
            accepted = false
            hint = null
            delay(30_000)
            if (!session.state.value.accepted) finish()
        }
    }
    if (request != null && state.accepted) {
        BackHandler { finish() }
        NetworkPlayer(request, session, state, ::finish)
        return
    }
    LaunchedEffect(request, error, submitted) { focus.requestFocusUntilLanded() }
    if (request != null) BackHandler { finish() }
    Bay()
    Row(Modifier.fillMaxSize().background(Color(0xd2071429)).padding(64.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(34.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(15.dp)) {
            Text(if (renderer) "DLNA 接收    /    试用" else "视频直链    /    MP4", color = Apricot, fontSize = 18.sp)
            if (request != null) {
                Text("允许播放此来源？", color = Color.White, fontSize = 32.sp)
                Text(request.link.host, color = Apricot, fontSize = 21.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Note("请求设备    ${request.controller}" + if (request.link.local) "    ·    由发送设备提供文件" else "    ·    公网 HTTPS")
                Note("仅确认您认识的来源。30 秒内未确认将取消。")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CastButton("取消", Icons.Rounded.Close, Modifier.focusRequester(focus)) { finish() }
                    CastButton("允许播放", Icons.Rounded.PlayArrow) { accepted = true; session.accept(request) }
                }
            } else {
                Text(when {
                    error != null -> "暂时不可用"
                    !ready -> "正在准备…"
                    renderer -> "$name · DLNA"
                    submitted -> "本次链接已用完"
                    else -> "扫码发送视频直链"
                }, color = Color.White, fontSize = 30.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Note(error ?: hint ?: if (renderer)
                    "在同一网络的播放器里选择上方设备。支持发送端提供的普通 MP4 或公网 HTTPS 视频。不同应用的 TV 按钮可能使用不同协议。"
                    else "iPhone 扫码后粘贴免登录、不跳转的公网 HTTPS MP4 链接，再在电视确认。")
                if (renderer) Note("电视确认后可暂停、拖动和调节播放器音量。离开即关闭 DLNA 并恢复原来的 AirPlay 设置。")
                else Note("仅在可信家庭网络使用。二维码两分钟有效，不支持网页、登录凭据或受保护内容。")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CastButton("返回", Icons.Rounded.ChevronRight, Modifier.focusRequester(focus), onClick = leave)
                    if (error != null || !renderer && submitted)
                        CastButton("重新开启", Icons.Rounded.Refresh, onClick = restart)
                }
            }
        }
        if (!submitted && !renderer && error == null && request == null)
            code?.let { QrImage(it, "视频直链二维码", Modifier.size(238.dp)) }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun NetworkPlayer(request: VideoRequest, session: NetworkSession, state: PlaybackState, finish: (LocalProblem?) -> Unit) {
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    val done by rememberUpdatedState(finish)
    var player by remember(request) { mutableStateOf<ExoPlayer?>(null) }
    LeaveWhenHidden { player?.pause() }
    var show by remember { mutableIntStateOf(0) }
    var visible by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { focus.requestFocusUntilLanded() }
    LaunchedEffect(show, state.paused) {
        visible = true
        if (!state.paused) { delay(3500); visible = false }
    }
    DisposableEffect(request) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) { done(LocalProblem.playback(error)) }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) done(null)
                if (playbackState == Player.STATE_READY &&
                    player?.currentTracks?.isTypeSelected(androidx.media3.common.C.TRACK_TYPE_VIDEO) == false) {
                    player?.pause()
                    done(LocalProblem.VIDEO)
                }
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && reason != Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                    session.control(request, "Pause")
            }
        }
        var instance: ExoPlayer? = null
        try {
            val p = tvPlayer(context)
            instance = p
            player = p
            p.addListener(listener)
            p.setAudioAttributes(AudioAttributes.DEFAULT, true)
            p.setMediaSource(networkSource(request.link))
            p.volume = if (state.mute) 0f else state.volume / 100f
            p.prepare()
        } catch (_: RuntimeException) { done(LocalProblem.OTHER) }
        onDispose {
            instance?.let { it.removeListener(listener); it.release() }
            player = null
        }
    }
    LaunchedEffect(player, state.paused, state.seekTo, state.mute, state.volume) {
        val p = player ?: return@LaunchedEffect
        p.volume = if (state.mute) 0f else state.volume / 100f
        p.playWhenReady = !state.paused
        state.seekTo?.let { p.seekTo(it); session.acknowledgeSeek(request, it) }
        while (isActive) {
            session.snapshot(request, p.tvPositionMs(), p.duration, p.playbackState == Player.STATE_BUFFERING)
            delay(if (state.paused) 1000 else 450)
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(focus)
        .onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val p = player ?: return@onPreviewKeyEvent false
            when (e.key) {
                Key.Enter, Key.DirectionCenter, Key.Spacebar -> if (e.nativeKeyEvent.repeatCount == 0)
                    session.control(request, if (state.paused) "Play" else "Pause")
                Key.DirectionLeft -> p.seekTo(p.tvPositionMs(offsetMs = -15_000))
                Key.DirectionRight -> if (p.duration > 0) p.seekTo(p.tvPositionMs(offsetMs = 15_000))
                else -> return@onPreviewKeyEvent false
            }
            show++
            true
        }.focusable(), contentAlignment = Alignment.Center) {
        AndroidView(factory = { ctx -> PlayerView(ctx).apply {
            useController = false
            keepScreenOn = true
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        } }, modifier = Modifier.fillMaxSize(), onRelease = { it.player = null; it.keepScreenOn = false },
            update = { it.player = player })
        if (state.buffering) CircularProgressIndicator()
        if (visible || state.buffering) {
            val text = if (state.paused) "确认继续" else "确认暂停"
            Text("${clockTime(state.position)} / ${clockTime(state.duration)}    ·    $text    ·    左右跳转 15 秒    ·    返回停止",
                Modifier.align(Alignment.BottomCenter).padding(22.dp).background(Ink).padding(12.dp), color = Color.White,
                fontSize = 15.sp)
        }
    }
}
