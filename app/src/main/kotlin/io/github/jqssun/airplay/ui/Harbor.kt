// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.R
import io.github.jqssun.airplay.service.AirPlayService.ServerState
import io.github.jqssun.airplay.ui.theme.*
import io.github.jqssun.airplay.viewmodel.LocalNetworkAccess
import io.github.jqssun.airplay.viewmodel.MainViewModel
import kotlinx.coroutines.delay
import java.net.Inet4Address
import java.util.Date

private enum class Page { HOME, HELP, PHOTO, QUALITY, SETTINGS, NAME, NETWORK }
private data class Link(val ip: String = "", val wired: Boolean = false)
private fun network(context: Context): Link = runCatching {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val net = cm.activeNetwork ?: return Link()
    val ip = cm.getLinkProperties(net)?.linkAddresses
        ?.map { it.address }?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
    Link(ip.orEmpty(), cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true)
}.getOrDefault(Link())

private enum class Quality(val label: String, val size: String, val fps: Int, val cushion: Int, val codec: String, val tip: String) {
    STEADY("省带宽", "1280x720", 30, 4, Prefs.OFF, "网络波动、画面卡顿或老款电视"),
    DAILY("均衡", "1920x1080", 30, 3, Prefs.AUTO, "日常镜像、照片和视频，推荐使用"),
    FAST("高帧率", "1920x1080", 60, 2, Prefs.AUTO, "快速运动画面，建议使用有线网络")
}

@Composable
fun TelevisionFrame(content: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Ink)) {
        val ratio = minOf(constraints.maxWidth / 960f, constraints.maxHeight / 540f)
        CompositionLocalProvider(LocalDensity provides Density(ratio.coerceAtLeast(.5f), 1f)) {
            content()
        }
    }
}

@Composable
fun Bay() {
    Image(painterResource(R.drawable.bay), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
        0f to Color(0x97031228), .65f to Color.Transparent
    )).background(Brush.verticalGradient(
        0f to Color(0x43031127), .23f to Color.Transparent, .68f to Color.Transparent, 1f to Color(0x97031025)
    )))
}

@Composable
fun CastButton(
    title: String, icon: ImageVector, modifier: Modifier = Modifier,
    detail: String? = null, trailing: String? = null, onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(if (detail == null) 30.dp else 14.dp)
    val fore = if (focused) Ink else Color.White
    Row(modifier.onFocusChanged { focused = it.isFocused }
        .clip(shape).background(if (focused) Color.White else Color(0x21ddedff))
        .border(1.dp, Color.White.copy(alpha = .13f), shape)
        .clickable(onClick = onClick)
        .height(if (detail == null) 44.dp else 63.dp)
        .padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = fore)
        if (detail == null) {
            Text(title, color = fore, fontWeight = FontWeight.Medium, fontSize = 15.sp)
        } else {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = fore)
                Text(detail, color = fore.copy(alpha = .73f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (trailing != null) Text(trailing, fontSize = 15.sp, color = if (focused) Ink else Apricot)
            else Icon(Icons.Rounded.ChevronRight, null, tint = fore)
        }
    }
}

@Composable
fun Harbor(vm: MainViewModel, onLocalNetwork: () -> Unit): Unit = TelevisionFrame {
    val state by vm.serverState.collectAsState()
    val access by vm.localNetwork.collectAsState()
    val name by vm.pref(Prefs.SERVER_NAME).collectAsState()
    val announced by vm.broadcast.collectAsState()
    val pin by vm.pref(Prefs.REQUIRE_PIN).collectAsState()
    val debug by vm.pref(Prefs.DEBUG_ENABLED).collectAsState()
    val size by vm.pref(Prefs.RESOLUTION).collectAsState()
    val fps by vm.pref(Prefs.MAX_FPS).collectAsState()
    val conns by vm.connectionCount.collectAsState()
    val current = Quality.entries.firstOrNull { it.size == size && it.fps == fps } ?: Quality.DAILY
    var page by remember { mutableStateOf(Page.HOME) }
    var last by remember { mutableStateOf(Page.HELP) }
    val focus = remember { FocusRequester() }
    val context = LocalContext.current
    var now by remember { mutableStateOf(Date()) }
    var link by remember { mutableStateOf(network(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(3000)
            link = network(context)
            if (System.currentTimeMillis() / 60000 != now.time / 60000) now = Date()
        }
    }
    val display = announced ?: name
    val grant = access != LocalNetworkAccess.GRANTED
    val running = state == ServerState.RUNNING
    val ready = running && link.ip.isNotEmpty() && announced != null
    val status = when {
        grant -> "需要局域网权限"
        state == ServerState.ERROR -> "接收服务启动失败"
        !running -> "已暂停接收"
        link.ip.isEmpty() -> "等待网络连接"
        conns > 0 -> "正在建立连接"
        announced == null -> "正在发布设备名称"
        else -> "已就绪，等待投屏"
    }
    fun open(next: Page) {
        if (page == Page.HOME) last = next
        page = next
    }
    fun back() { page = if (page == Page.NAME) Page.SETTINGS else Page.HOME }
    BackHandler(page != Page.HOME) { back() }
    LaunchedEffect(page, grant, running) {
        if (page != Page.PHOTO) focus.requestFocusUntilLanded()
    }
    if (page == Page.PHOTO) {
        PhotoScreen(link.ip, name) { back() }
        return@TelevisionFrame
    }
    Bay()
    if (page == Page.HOME) Column(Modifier.fillMaxSize().padding(horizontal = 57.dp, vertical = 36.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.mark), null, tint = Color.Unspecified, modifier = Modifier.size(33.dp))
            Spacer(Modifier.width(10.dp))
            Text("镜屿投屏", fontSize = 19.sp, color = Color.White, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
            Spacer(Modifier.weight(1f))
            Icon(if (link.ip.isEmpty()) Icons.Rounded.WifiOff else if (link.wired) Icons.Rounded.Lan else Icons.Rounded.Wifi,
                null, Modifier.size(19.dp), tint = Color.White)
            Spacer(Modifier.width(9.dp))
            Text(link.ip.ifEmpty { "未联网" }, fontSize = 14.sp, color = Color.White)
            Box(Modifier.padding(horizontal = 18.dp).size(1.dp, 15.dp).background(Color.White.copy(.4f)))
            Text(DateFormat.format("HH:mm", now).toString(), fontSize = 18.sp, color = Color.White)
        }
        Spacer(Modifier.weight(.87f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(if (ready) Color(0xff7ce5c4) else Apricot, CircleShape))
            Spacer(Modifier.width(10.dp))
            Text(status, color = Color.White, fontSize = 16.sp)
        }
        Spacer(Modifier.height(7.dp))
        Text(display, Modifier.fillMaxWidth(.76f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontSize = when { display.length > 14 -> 30.sp; display.length > 9 -> 40.sp; else -> 56.sp },
            fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
        Spacer(Modifier.height(14.dp))
        Text(when {
            grant -> "允许访问附近设备，让 iPhone 和 Mac 找到这台电视。"
            !running -> "启动接收后，即可从 iPhone 或 Mac 投屏。"
            link.ip.isEmpty() -> "请将电视和发送设备连接到同一局域网。"
            else -> "在同一局域网的 iPhone 或 Mac 上打开控制中心"
        }, fontSize = 17.sp, color = Color(0xffedf5ff))
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.ScreenShare, null, Modifier.size(20.dp), tint = Mist)
            Spacer(Modifier.width(7.dp))
            Text("选择「屏幕镜像」或「隔空播放」，点选上方名称", color = Mist, fontSize = 16.sp)
        }
        Spacer(Modifier.weight(1.1f))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            fun target(p: Page): Modifier = if (last == p && page == Page.HOME) Modifier.focusRequester(focus) else Modifier
            CastButton(if (grant) "允许访问" else if (!running) "启动接收" else "投屏指南",
                if (!running || grant) Icons.Rounded.PowerSettingsNew else Icons.Rounded.Devices, target(Page.HELP)) {
                when { grant -> onLocalNetwork(); !running -> vm.startServer(); else -> open(Page.HELP) }
            }
            CastButton("照片轮播", Icons.Rounded.PhotoLibrary, target(Page.PHOTO)) { open(Page.PHOTO) }
            CastButton("画质 · ${current.label}", Icons.Rounded.Tune, target(Page.QUALITY)) { open(Page.QUALITY) }
            CastButton("设置", Icons.Rounded.Settings, target(Page.SETTINGS)) { open(Page.SETTINGS) }
        }
    }
    if (page == Page.HOME) return@TelevisionFrame
    Box(Modifier.fillMaxSize().background(Color(0x50031128)))
    Column(Modifier.fillMaxHeight().width(455.dp).align(Alignment.CenterEnd)
        .background(Color(0xfc0c1c34)).padding(30.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val heading = when (page) {
            Page.QUALITY -> "镜像画质"
            Page.SETTINGS -> "投屏设置"
            Page.NAME -> "电视名称"
            Page.NETWORK -> "连接诊断"
            else -> "投屏指南"
        }
        Text(heading, color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(4.dp))
        val first = Modifier.fillMaxWidth().focusRequester(focus)
        when (page) {
            Page.HELP -> {
                Tip(Icons.Rounded.Devices, "整屏镜像", "iPhone 从右上角下拉，Mac 点击菜单栏的控制中心。打开屏幕镜像，选择「$display」。")
                Tip(Icons.Rounded.Movie, "视频和音乐", "播放时轻点隔空播放图标，选择这台电视。没有入口时可尝试屏幕镜像。")
                Tip(Icons.Rounded.PhotoLibrary, "相册与轮播", "在首页选择照片轮播，用 iPhone 扫码或在 Mac 打开电视显示的网址。")
                CastButton("知道了", Icons.Rounded.Check, Modifier.focusRequester(focus)) { back() }
            }
            Page.QUALITY -> {
                Quality.entries.forEach { q ->
                    CastButton(q.label + "    " + q.size.substringAfter('x') + "p · " + q.fps + " 帧",
                        if (q == current) Icons.Rounded.CheckCircle else Icons.Rounded.Tune,
                        if (q == current) first else Modifier.fillMaxWidth(), detail = q.tip,
                        trailing = if (q == current) "当前" else null) {
                        if (q != current) vm.applyProfile(q.size, q.fps, q.cushion, q.codec)
                        back()
                    }
                }
                Note("画质为镜像上限，实际效果由发送设备和电视决定。切换画质后请重新连接。")
            }
            Page.SETTINGS -> {
                CastButton("电视名称", Icons.Rounded.Tv, first, detail = name) { open(Page.NAME) }
                CastButton("连接验证码", Icons.Rounded.Lock, detail = "新设备连接时，在发送端输入电视上的数字", trailing = if (pin) "已开启" else "已关闭") { vm.set(Prefs.REQUIRE_PIN, !pin) }
                CastButton("播放信息", Icons.Rounded.Speed, detail = "镜像时显示帧率、码率和丢帧情况", trailing = if (debug) "已开启" else "已关闭") { vm.set(Prefs.DEBUG_ENABLED, !debug) }
                CastButton("连接诊断", Icons.Rounded.Sensors, detail = "找不到电视或连接失败时查看") { open(Page.NETWORK) }
                CastButton(if (running) "暂停接收" else "启动接收", Icons.Rounded.PowerSettingsNew) {
                    if (running) vm.stopServer() else vm.startServer()
                    last = Page.HELP
                    back()
                }
                Note("镜屿投屏 1.0   ·   基于 UxPlay   ·   GPLv3")
            }
            Page.NAME -> {
                var draft by remember { mutableStateOf(name) }
                OutlinedTextField(value = draft, onValueChange = {
                    if (it.length <= 14 && it.none { ch -> ch.isISOControl() }) draft = it
                }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("设备名称") })
                Note("最多 14 个字符。更名后，发送端需重新选择这台电视。")
                CastButton("保存", Icons.Rounded.Check, Modifier.focusRequester(focus)) {
                    val value = draft.trim()
                    if (Prefs.SERVER_NAME.valid(value)) { vm.set(Prefs.SERVER_NAME, value); back() }
                    else draft = Prefs.SERVER_NAME.def
                }
                for (item in listOf("客厅电视", "卧室电视", "Redmi 电视")) {
                    CastButton(item, Icons.Rounded.Tv) { vm.set(Prefs.SERVER_NAME, item); back() }
                }
            }
            Page.NETWORK -> {
                Tip(Icons.Rounded.Wifi, status, "本机地址  " + link.ip.ifEmpty { "未获取到 IPv4 地址" } +
                    "\n设备广播  " + (announced ?: "尚未发布"))
                Note("确保设备在同一局域网，避开访客网络和开启设备隔离的 Wi-Fi。若电视自带投屏占用端口，请先退出其他接收应用。")
                Note("网络不稳时优先将电视接入网线，或使用 5 GHz Wi-Fi。若画面卡顿，可在首页切换为省带宽。")
                CastButton("重新启动接收", Icons.Rounded.Refresh, Modifier.focusRequester(focus)) {
                    if (grant) onLocalNetwork() else vm.reconnect()
                    last = Page.HELP
                    back()
                }
            }
            else -> Unit
        }
    }
}

@Composable
private fun Tip(icon: ImageVector, title: String, body: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(21.dp), tint = Apricot)
        Spacer(Modifier.width(9.dp))
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = Color.White)
    }
    Note(body)
    Spacer(Modifier.height(3.dp))
}

@Composable
fun Note(text: String) {
    Text(text, fontSize = 15.sp, color = Mist, lineHeight = 23.sp)
}
