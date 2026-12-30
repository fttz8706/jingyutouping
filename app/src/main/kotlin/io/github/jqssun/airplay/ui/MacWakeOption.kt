// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import io.github.jqssun.airplay.library.Folder
import io.github.jqssun.airplay.library.MacWake
import io.github.jqssun.airplay.library.MacWakeResult

/** This experiment runs before login. Neither a stored password nor an SMB session is involved. */
@Composable
internal fun MacWakeOption(
    folder: Folder, onOpen: () -> Unit, use: () -> Unit,
    wake: suspend ((Int) -> Unit) -> MacWakeResult
) {
    var open by remember(folder) { mutableStateOf(false) }
    CastButton("尝试唤醒 Mac", Icons.Rounded.PowerSettingsNew, Modifier.fillMaxWidth(),
        detail = "试用    ·    仅检查这台电脑的共享端口") {
        onOpen()
        open = true
    }
    if (!open) return

    var running by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<MacWakeResult?>(null) }
    fun close() { open = false }
    LeaveWhenHidden(::close)
    if (running) WhileToolOpen(folder) {
        result = wake { attempt = it }
        running = false
    }
    DevicePanel("网络唤醒试用", ::close) { first ->
        val stop = remember { FocusRequester() }
        Note("收藏地址    ${folder.host}    ·    SMB 445")
        Note(when (result) {
            MacWakeResult.RESPONDED -> "共享端口已响应。请核对地址后再登录，端口响应无法确认设备身份或唤醒状态。"
            MacWakeResult.TIMEOUT -> "共享端口没有响应，请手动唤醒 Mac，并检查网络和文件共享设置。"
            MacWakeResult.NOT_SAVED -> "此目录已不在收藏中，请重新选择。"
            MacWakeResult.NO_PERMISSION -> "无法访问本地网络，请在电视系统设置中检查权限。"
            null -> if (running) "正在等待共享端口响应    ·    第 ${attempt.coerceAtLeast(1)} / ${MacWake.ATTEMPTS} 次"
                else "请先确认这是你的 Mac，并开启「唤醒以供网络访问」。电视最多尝试连接 ${MacWake.ATTEMPTS} 次，不发送账号和密码。部分网络仍需手动唤醒。"
        })
        CastButton(when {
            running -> "停止等待"
            result != null -> "返回目录设置"
            else -> "取消"
        }, Icons.Rounded.Close, first.focusRequester(stop), onClick = ::close)
        if (result == MacWakeResult.RESPONDED) {
            CastButton("填写登录信息", Icons.Rounded.Lan, Modifier.fillMaxWidth()) {
                close()
                use()
            }
        } else if (result == null && !running) {
            CastButton("开始尝试", Icons.Rounded.PowerSettingsNew, Modifier.fillMaxWidth()) {
                // The start button disappears during the attempt. Keep the cancel action reachable.
                stop.requestFocus(FocusDirection.Enter)
                running = true
            }
        }
    }
}
