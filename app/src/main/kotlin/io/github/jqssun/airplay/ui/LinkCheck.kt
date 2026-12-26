// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.jqssun.airplay.discovery.LinkProbe
import io.github.jqssun.airplay.ui.theme.Apricot
import kotlinx.coroutines.*

@Composable
fun LinkCheck(ip: String, leave: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current.applicationContext
    var bitmap by remember(ip) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(ip) { mutableStateOf(false) }
    var reached by remember(ip) { mutableStateOf(false) }
    LaunchedEffect(ip, lifecycle) {
        if (ip.isEmpty()) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var server: LinkProbe? = null
            failed = false
            reached = false
            try {
                val page = withContext(Dispatchers.IO) {
                    context.assets.open("diagnostics.html").bufferedReader().use { it.readText() }
                }
                val channel = LinkProbe(ip, page)
                server = channel
                bitmap = withContext(Dispatchers.IO) {
                    channel.start(5000, true)
                    qr(channel.address)
                }
                withTimeoutOrNull(120_000) { channel.reachable.collect { reached = it } }
                leave()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } finally {
                bitmap = null
                withContext(NonCancellable + Dispatchers.IO) { server?.stop() }
            }
        }
    }
    Bay()
    Row(Modifier.fillMaxSize().padding(horizontal = 76.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("连接诊断   /   局域网", color = Apricot, fontSize = 18.sp)
            Text(when {
                ip.isEmpty() -> "请先连接家庭网络"
                failed -> "连接测试未能启动"
                reached -> "已收到设备访问"
                else -> "用 iPhone 相机扫码"
            }, color = Color.White, fontSize = 32.sp)
            Note(when {
                failed -> "请检查网络和本地网络权限，返回后重新测试。"
                reached -> "在手机上点「开始检测」，查看局域网请求用时和传输速度。若投屏列表里没有电视，请返回并刷新设备广播。"
                else -> "请在同一家庭网络中测试。若网页打不开，请检查手机是否使用访客网络，以及设备之间是否允许互访。"
            })
            Note("仅测试本地连接，不会开始投屏。按返回键退出，两分钟后自动关闭。")
        }
        bitmap?.let { Image(it.asImageBitmap(), "局域网测试二维码", Modifier.size(244.dp)) }
    }
}
