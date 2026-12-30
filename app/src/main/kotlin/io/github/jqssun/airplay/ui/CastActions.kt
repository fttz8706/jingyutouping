// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.jqssun.airplay.service.TREND_INTERVAL_MS
import io.github.jqssun.airplay.service.CastMode
import io.github.jqssun.airplay.service.CastSession
import io.github.jqssun.airplay.service.CastReport
import io.github.jqssun.airplay.renderer.MirrorReport
import io.github.jqssun.airplay.service.PairingPrompt
import io.github.jqssun.airplay.ui.theme.Apricot
import kotlinx.coroutines.delay

@Composable
internal fun MirrorViewport(
    session: CastSession, toggle: () -> Unit, menu: () -> Unit,
    report: MirrorReport = MirrorReport(), content: @Composable () -> Unit
) {
    val focus = remember { FocusRequester() }
    var hint by remember(session.adjustment) { mutableStateOf(true) }
    var tuning by remember(session) { mutableStateOf(false) }
    BackHandler(tuning) { tuning = false }
    LaunchedEffect(session.adjustment) {
        focus.requestFocusUntilLanded()
        delay(4500)
        hint = false
    }
    Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(focus)
        .onPreviewKeyEvent { event ->
            val action: () -> Unit = when (event.key) {
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> if (tuning) ({ tuning = false }) else toggle
                Key.DirectionUp, Key.Menu -> ({ tuning = false; menu() })
                Key.DirectionDown -> if (!session.hidden) ({ tuning = true; hint = false })
                    else return@onPreviewKeyEvent false
                Key.DirectionLeft, Key.DirectionRight -> if (tuning)
                    ({ session.adjustment.nudge(event.key == Key.DirectionRight) })
                    else return@onPreviewKeyEvent false
                else -> return@onPreviewKeyEvent false
            }
            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) action()
            true
        }.focusable(), contentAlignment = Alignment.Center) {
        if (session.hidden) {
            Column(horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.Lock, null, Modifier.size(36.dp), tint = Apricot)
                Text("画面已遮挡，声音已静音", fontSize = 24.sp, color = Color.White)
                Note("镜像仍在传输。按确认键恢复，按上键换设备。")
            }
        } else {
            content()
            if (tuning) {
                val offset by session.adjustment.delayMs.collectAsState()
                Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 26.dp)
                    .background(Color(0xf409192e), RoundedCornerShape(22.dp))
                    .padding(horizontal = 28.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("本次画面延时    ‹    $offset ms    ›", color = Apricot,
                        fontWeight = FontWeight.SemiBold, fontSize = 22.sp)
                    Text("声音慢，按右键延后画面    ·    左键减少    ·    确认键收起",
                        color = Color.White, fontSize = 15.sp)
                    Text(buildString {
                        append(report.resolution.ifEmpty { "镜像" })
                        append("    ${report.fps} 帧/秒    ·    丢帧 ${report.drops}    ·    追帧 ${report.caughtUp}")
                        append("    ·    画面缓冲 ${report.cushionMs} ms")
                        report.audioMs?.let { append("    ·    音频缓冲 $it ms") }
                    }, color = Color(0xffb6c6da), fontSize = 14.sp)
                    if (report.next != null && report.next != report.limit)
                        Text("下次连接拟调整到 ${report.next.label}", color = Apricot, fontSize = 14.sp)
                }
            } else if (hint) Text("确认键遮挡并静音     ·     上键换设备     ·     下键调音画",
                Modifier.align(Alignment.BottomCenter).padding(bottom = 34.dp)
                    .background(Color(0xd008162e), RoundedCornerShape(28.dp))
                    .padding(horizontal = 22.dp, vertical = 12.dp),
                fontSize = 15.sp, color = Color.White)
        }
    }
}

@Composable
internal fun DevicePanel(title: String, close: () -> Unit, content: @Composable ColumnScope.(Modifier) -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        TelevisionFrame {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocusUntilLanded() }
            Column(Modifier.width(492.dp).align(Alignment.Center),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(Icons.Rounded.Devices, null, Modifier.size(34.dp), tint = Apricot)
                Text(title, fontWeight = FontWeight.SemiBold, color = Color.White, fontSize = 28.sp)
                content(Modifier.fillMaxWidth().focusRequester(focus))
            }
        }
    }
}

@Composable
internal fun CastActions(
    session: CastSession, receiver: String, close: () -> Unit,
    switch: () -> Unit, togglePrivacy: () -> Unit, liveReport: (() -> CastReport?)? = null
) {
    var inspecting by remember(session) { mutableStateOf(false) }
    if (inspecting && liveReport != null) {
        var trends by remember(session) { mutableStateOf(false) }
        var report by remember(session) { mutableStateOf(liveReport()) }
        val readReport by rememberUpdatedState(liveReport)
        WhileVisible(session) {
            while (true) {
                delay(TREND_INTERVAL_MS)
                report = readReport()
            }
        }
        if (trends) {
            PerformanceTrendDialog(report) { trends = false }
        } else DevicePanel("实时投屏报告", { inspecting = false }) { first ->
            report?.let { ReportDetailsPane(it, Modifier.fillMaxWidth().heightIn(max = 326.dp)) }
                ?: Note("当前没有可用的投屏统计。")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CastButton("返回本次投屏", Icons.Rounded.ChevronRight, first.weight(1f)) { inspecting = false }
                if (report != null) CastButton("性能趋势", Icons.Rounded.Speed, Modifier.weight(1f)) { trends = true }
            }
        }
        return
    }
    DevicePanel("本次投屏", close) { first ->
        var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
        WhileVisible(session) {
            while (true) {
                delay(1000L)
                now = SystemClock.elapsedRealtime()
            }
        }
        val time = formatVideoTime((now - session.startedMs).coerceAtLeast(0L))
        Text("接收端   $receiver    ·    ${session.mode.label}    ·    $time",
            color = Apricot, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        CastButton(if (session.hidden) "保持遮挡" else "继续投屏", Icons.Rounded.Check, first, onClick = close)
        CastButton("结束投屏，换设备", Icons.Rounded.Devices,
            detail = "断开当前投屏，再从下一台 iPhone 或 Mac 选择电视", onClick = switch)
        if (session.mode == CastMode.MIRROR) {
            CastButton(if (session.hidden) "恢复画面和声音" else "遮挡画面并静音", Icons.Rounded.Lock,
                detail = "遮挡期间仍在传输，处理敏感信息前请断开", onClick = togglePrivacy)
        }
        if (liveReport != null) CastButton("实时投屏报告", Icons.Rounded.Speed) { inspecting = true }
    }
}

@Composable
internal fun PairingPanel(request: PairingPrompt, reply: (Boolean) -> Unit) {
    val digits = request.digits
    key(request) {
        DevicePanel(if (digits == null) "显示本次连接验证码？" else "连接验证码", { reply(false) }) { first ->
            if (digits == null) {
                Note("仅在你正在用 iPhone 或 Mac 连接电视时允许显示。")
                CastButton("取消请求", Icons.Rounded.Close, first) { reply(false) }
                CastButton("允许显示", Icons.Rounded.Check, Modifier.fillMaxWidth()) { reply(true) }
            } else {
                Text(digits, fontSize = 52.sp, letterSpacing = 9.sp, color = Apricot)
                Note("请在正在连接的设备上输入这组数字。")
                CastButton("收起", Icons.Rounded.Check, first) { reply(false) }
            }
        }
    }
}
