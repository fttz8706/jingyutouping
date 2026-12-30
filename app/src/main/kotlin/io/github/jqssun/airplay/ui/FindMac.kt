// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.discovery.LocalShare
import io.github.jqssun.airplay.discovery.discoverShares
import io.github.jqssun.airplay.ui.theme.Apricot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun FindMac(onClose: () -> Unit, choose: (LocalShare) -> Unit) {
    val focus = remember { FocusRequester() }
    BackHandler(onBack = onClose)
    LaunchedEffect(Unit) { focus.requestFocusUntilLanded() }
    ShareFinder(::discoverShares, choose) { retry ->
        Text("查找 Mac", fontSize = 30.sp, color = Color.White)
        Note("检查电脑名称和地址。只会填入选中的地址，请再次输入共享名称、账户和密码。")
        CastButton("返回手动输入", Icons.Rounded.ChevronRight,
            Modifier.fillMaxWidth().focusRequester(focus), onClick = onClose)
        CastButton("重新查找", Icons.Rounded.Refresh, Modifier.fillMaxWidth(), onClick = retry)
    }
}

@Composable
internal fun ShareFinder(
    discover: (Context) -> Flow<List<LocalShare>>, choose: (LocalShare) -> Unit,
    controls: @Composable (retry: () -> Unit) -> Unit
) {
    val context = LocalContext.current.applicationContext
    var attempt by remember { mutableIntStateOf(0) }
    var results by remember { mutableStateOf(emptyList<LocalShare>()) }
    var status by remember { mutableStateOf("") }
    WhileToolOpen(context, attempt) {
        results = emptyList()
        status = "正在查找已开启文件共享的电脑…"
        try {
            withTimeoutOrNull(15_000) { discover(context).collect { results = it } }
            status = if (results.isEmpty()) "没有找到共享，可手动输入 IP 地址" else "查找完成"
        } catch (e: CancellationException) { throw e }
        catch (_: SecurityException) { status = "请在系统设置中允许访问局域网" }
        catch (_: Exception) { status = "无法自动查找，请手动输入 IP 地址" }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
        Column(Modifier.width(310.dp), verticalArrangement = Arrangement.spacedBy(15.dp)) {
            controls { attempt++ }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text(status, color = Apricot, fontSize = 17.sp)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(results, key = { it.host }) { share ->
                    CastButton(share.name, Icons.Rounded.Lan, Modifier.fillMaxWidth(), detail = share.host) {
                        choose(share)
                    }
                }
            }
        }
    }
}
