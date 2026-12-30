// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.discovery.LocalShare
import io.github.jqssun.airplay.discovery.discoverShares
import io.github.jqssun.airplay.library.Folder
import io.github.jqssun.airplay.ui.theme.Apricot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Service names are display hints only. Always ask the user to verify the selected IP on the Mac. */
@Composable
internal fun FavoriteAddressPicker(
    original: Folder, favorites: List<Folder>, onClose: () -> Unit,
    discover: (Context) -> Flow<List<LocalShare>> = ::discoverShares,
    onConfirm: (Folder) -> Unit
) = key(original, favorites) {
    val first = remember { FocusRequester() }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<Folder?>(null) }
    val target = pending
    val saved = remember { favorites.filter { it.components == original.components }.map { it.host }.toSet() }

    fun check(host: String) {
        error = when {
            !Folder.isPrivateIp(host) -> "请输入 Mac 的局域网 IPv4 地址"
            host == original.host -> "新地址与原地址相同"
            host in saved -> "新地址的这个目录已收藏"
            else -> null
        }
        if (error == null) pending = original.copy(host = host)
    }
    BackHandler { if (target == null) onClose() else pending = null }
    LaunchedEffect(target) { first.requestFocusUntilLanded() }
    if (target == null) {
        ShareFinder(discover = { context ->
            discover(context).map { shares ->
                shares.filter { Folder.isPrivateIp(it.host) && it.host != original.host && it.host !in saved }
                    .distinctBy { it.host }
            }
        }, choose = { check(it.host) }) { retry ->
            Text("更新 Mac 地址", color = Color.White, fontSize = 30.sp)
            Note("原地址    ${original.host}\n选择右侧电脑，或手动输入新地址。")
            CastButton("返回", Icons.Rounded.ChevronRight, Modifier.fillMaxWidth().focusRequester(first), onClick = onClose)
            CastButton("重新查找", Icons.Rounded.Refresh, Modifier.fillMaxWidth(), onClick = retry)
            OutlinedTextField(input, { if (it.length <= 64) { input = it; error = null } }, Modifier.fillMaxWidth(),
                label = { Text("新 Mac 地址") }, singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { check(input.trim()) }))
            CastButton("核对地址", Icons.Rounded.Lan, Modifier.fillMaxWidth()) { check(input.trim()) }
            error?.let { Text(it, color = Apricot, fontSize = 15.sp) }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("核对 Mac 地址", color = Color.White, fontSize = 30.sp)
            Text(original.label, color = Apricot, fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Note("原地址    ${original.host}")
            Note("新地址    ${target.host}")
            Note("同名电脑可能是不同设备。请在原 Mac 上核对当前 IP，确认无误后再填写账户和密码。")
            Note("成功读取此目录后才会更新收藏。原地址的观看进度不会迁移。")
            CastButton("取消", Icons.Rounded.Close, Modifier.fillMaxWidth().focusRequester(first)) { pending = null }
            CastButton("确认并填写登录信息", Icons.Rounded.Lan, Modifier.fillMaxWidth()) { onConfirm(target) }
        }
    }
}
