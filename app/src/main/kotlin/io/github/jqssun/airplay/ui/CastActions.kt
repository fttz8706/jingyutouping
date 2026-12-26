// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.os.SystemClock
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
import io.github.jqssun.airplay.service.CastMode
import io.github.jqssun.airplay.service.CastSession
import io.github.jqssun.airplay.service.PairingPrompt
import io.github.jqssun.airplay.ui.theme.Apricot
import kotlinx.coroutines.delay

@Composable
internal fun MirrorViewport(
    session: CastSession, toggle: () -> Unit, menu: () -> Unit, content: @Composable () -> Unit
) {
    val focus = remember { FocusRequester() }
    var hint by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        focus.requestFocusUntilLanded()
        delay(4500)
        hint = false
    }
    Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(focus)
        .onPreviewKeyEvent { event ->
            val action = when (event.key) {
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> toggle
                Key.DirectionUp, Key.Menu -> menu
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
            if (hint) Text("确认键遮挡并静音     ·     上键换设备",
                Modifier.align(Alignment.BottomCenter).padding(bottom = 34.dp)
                    .background(Color(0xd008162e), RoundedCornerShape(28.dp))
                    .padding(horizontal = 22.dp, vertical = 12.dp),
                fontSize = 15.sp, color = Color.White)
        }
    }
}

@Composable
private fun DevicePanel(title: String, close: () -> Unit, content: @Composable ColumnScope.(Modifier) -> Unit) {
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
    switch: () -> Unit, togglePrivacy: () -> Unit
) {
    DevicePanel("本次投屏", close) { first ->
        var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
        LaunchedEffect(session) {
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
