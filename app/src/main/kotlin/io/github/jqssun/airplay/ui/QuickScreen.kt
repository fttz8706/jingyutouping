// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.discovery.QuickGate
import io.github.jqssun.airplay.discovery.QuickTask
import io.github.jqssun.airplay.ui.theme.Apricot
import kotlinx.coroutines.*

internal val LocalQuickGate = staticCompositionLocalOf<QuickGate?> { null }

/** Keep the chooser alive just long enough to pass a single task-specific invitation. */
@Composable
internal fun rememberGate(ip: String, active: Boolean, choose: () -> Unit, expire: () -> Unit): QuickGate? {
    val context = LocalContext.current.applicationContext
    var server by remember(ip) { mutableStateOf<QuickGate?>(null) }
    val expired by rememberUpdatedState(expire)
    WhileToolOpen(ip, active) {
        if (!active || ip.isBlank()) return@WhileToolOpen
        var gate: QuickGate? = null
        try {
            val page = withContext(Dispatchers.IO) { context.assets.open("quick.html").bufferedReader().use { it.readText() } }
            val candidate = QuickGate(ip, page)
            gate = candidate
            withContext(Dispatchers.IO) { candidate.start(4000, true) }
            server = candidate
            delay(120_000)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* let the user try the individual entry */ }
        finally {
            gate?.retire()
            server = null
            withContext(NonCancellable + Dispatchers.IO) { gate?.stop() }
        }
        expired()
    }
    if (active) LeaveWhenHidden(choose)
    return server
}

@Composable
internal fun QuickScreen(gate: QuickGate?, ip: String, close: () -> Unit, open: (QuickTask) -> Unit) {
    val focus = remember { FocusRequester() }
    val task = gate?.requested?.collectAsState()?.value
    val code by produceState<Bitmap?>(null, gate) {
        if (gate != null) value = withContext(Dispatchers.IO) { qr(gate.address) }
    }
    LaunchedEffect(task) { focus.requestFocusUntilLanded() }
    Bay()
    Row(Modifier.fillMaxSize().padding(66.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 30.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("投屏指南    /    手机工具", color = Apricot, fontSize = 17.sp)
            Text(when {
                ip.isBlank() -> "请先连接家庭网络"
                task != null -> "允许「${task.title}」？"
                gate == null -> "正在准备…"
                else -> "扫码选择一项任务"
            }, color = Color.White, fontSize = 28.sp)
            if (task == null) {
                Note("发照片、发短片、检测网络或发送视频直链。两分钟内有效，首次使用需在电视上确认。")
                Note("只能在可信网络使用。镜像请从 iPhone 或 Mac 控制中心发起。")
            } else Note("请核对手机请求。只允许这次任务，不会打开 Mac 目录或影片遥控。")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CastButton("取消", Icons.Rounded.Close, Modifier.focusRequester(focus), onClick = close)
                if (task != null) CastButton("允许", Icons.Rounded.Check) {
                    if (gate.approve(task)) open(task) else close()
                }
            }
        }
        if (task == null) code?.let { QrImage(it, "手机工具二维码", Modifier.size(242.dp)) }
    }
}
