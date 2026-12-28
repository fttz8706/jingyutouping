// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.jqssun.airplay.clip.ClipServer
import io.github.jqssun.airplay.clip.ClipState
import io.github.jqssun.airplay.ui.theme.Apricot
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge

@Composable
internal fun ClipScreen(ip: String, receiver: String, leave: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    key(attempt) { ClipSession(ip, receiver, leave) { attempt++ } }
}

@Composable
private fun ClipSession(ip: String, receiver: String, leave: () -> Unit, restart: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val gate = LocalQuickGate.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = LocalView.current
    val latestIp by rememberUpdatedState(ip)
    var server by remember { mutableStateOf<ClipServer?>(null) }
    var code by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    DisposableEffect(lifecycle, view) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                server?.revoke()
                leave()
            }
        }
        val original = view.keepScreenOn
        lifecycle.addObserver(observer)
        view.keepScreenOn = true
        onDispose {
            server?.revoke()
            lifecycle.removeObserver(observer)
            view.keepScreenOn = original
        }
    }
    WhileToolOpen(Unit) {
        val host = latestIp
        if (host.isEmpty()) {
            error = "请先将电视接入局域网，联网后按确认键重试。"
            return@WhileToolOpen
        }
        var owner: ClipServer? = null
        try {
            val page = withContext(Dispatchers.IO) {
                context.assets.open("clip.html").bufferedReader().use { it.readText() }
            }
            val channel = ClipServer(host, context.cacheDir, page)
            owner = channel
            code = withContext(Dispatchers.IO) {
                channel.start(15_000, true)
                qr(channel.address + "/#" + channel.code)
            }
            gate?.handOff(io.github.jqssun.airplay.discovery.QuickTask.CLIP, channel.address + "/#" + channel.code)
            server = channel
            val finished = channel.state.filter { it.ready != null }
            val moved = snapshotFlow { latestIp }.filter { it.isNotEmpty() && it != host }
            while (true) {
                if (channel.state.value.ready != null) {
                    // Allow a lost completion response to be recovered. Playback needs no network.
                    delay(30_000)
                    channel.revoke()
                    withContext(Dispatchers.IO) { channel.stop() }
                    awaitCancellation()
                }
                if (latestIp.isNotEmpty() && latestIp != host) {
                    error = "电视网络地址已变化，请重新配对。"
                    break
                }
                val remaining = withContext(Dispatchers.IO) { channel.remainingMs() }
                if (remaining == 0L) {
                    error = "连接已过期，按确认键生成新的配对码。"
                    break
                }
                withTimeoutOrNull(remaining) { merge<Any>(finished, moved).first() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "暂时无法接收视频，请检查网络后重试。"
        } finally {
            owner?.let { channel ->
                channel.revoke()
                withContext(NonCancellable + Dispatchers.IO) {
                    try { channel.stop() } finally { channel.retire() }
                }
            }
        }
    }

    val channel = server
    val state = channel?.state?.collectAsState()?.value ?: ClipState()
    val checks = LocalCheckHistory.current
    LaunchedEffect(error, state.error) {
        if (error != null || !state.error.isNullOrEmpty()) {
            val issue = when (state.error) {
                "duration" -> io.github.jqssun.airplay.service.LocalProblem.CLIP_LIMIT
                "format" -> io.github.jqssun.airplay.service.LocalProblem.FORMAT
                else -> io.github.jqssun.airplay.service.LocalProblem.CLIP_SEND
            }
            checks?.record(io.github.jqssun.airplay.service.Source.CLIP, issue)
        }
    }
    val ready = state.ready
    if (ready != null && error == null) {
        ClipPlayback(ready, restart)
        return
    }
    val failure = error
    Bay()
    Row(Modifier.fillMaxSize().padding(horizontal = 72.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 36.dp), verticalArrangement = Arrangement.spacedBy(15.dp)) {
            Text("扫码发视频   /   $receiver", color = Apricot, fontSize = 18.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val title = when {
                failure != null -> "等待重新连接"
                !state.paired -> "将短片送到电视"
                state.total == 0L -> "已配对，等待选择视频"
                state.received == state.total -> "正在检查视频"
                else -> "正在接收视频"
            }
            Text(title, color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.SemiBold)
            when {
                failure != null -> {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { focus.requestFocusUntilLanded() }
                    Note(failure)
                    CastButton("重新连接", Icons.Rounded.Refresh, Modifier.focusRequester(focus), onClick = restart)
                }
                channel == null -> Note("正在准备接收…")
                !state.paired -> {
                    Note("用同一局域网的 iPhone 扫码，或在 Mac 浏览器打开下方地址并输入配对码。")
                    Text(channel.address, fontSize = 22.sp, color = Color.White)
                    Text("配对码   " + channel.code.chunked(3).joinToString(" ") + "    ·    2 分钟内有效",
                        fontSize = 20.sp, color = Apricot)
                    Note("一次一台设备。仅在可信网络使用，返回退出并清理缓存。")
                }
                else -> {
                    ClipProgress(state)
                    Note("发送时保持浏览器在前台。传完后电视自动播放，手机可以锁屏。")
                    Note("按返回键断开并清理。连续 5 分钟未发送将关闭接收。")
                }
            }
        }
        if (failure == null && !state.paired) code?.let {
            QrImage(it, "短片配对二维码", Modifier.size(232.dp).clip(RoundedCornerShape(16.dp)))
        }
    }
}

@Composable
internal fun ClipProgress(state: ClipState) {
    if (state.total == 0L) {
        Note(when (state.error) {
            "space", "disk" -> "电视可用空间不足或无法写入，请清理空间后重试。"
            "duration" -> "视频超过 10 分钟，请选择更短的视频。"
            "format" -> "无法识别视频，请选择普通 MP4、MOV 或 M4V 文件。"
            "missing" -> "临时文件已被系统清理，请重新发送。"
            else -> "可发送 MP4、MOV、M4V 视频，单个最多 256 MiB、10 分钟。"
        })
    } else {
        val percent = state.received * 100 / state.total
        val totalKiB = (state.total + 1023) / 1024
        val receivedKiB = if (state.received == state.total) totalKiB else state.received / 1024
        Text("$percent%    ·    $receivedKiB / $totalKiB KiB",
            fontSize = 20.sp, color = Apricot)
        LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth(),
            color = Apricot, trackColor = Color.White.copy(alpha = .2f))
    }
}
