// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.content.res.Configuration
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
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
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.jqssun.airplay.BoolPref
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.discovery.QuickTask
import io.github.jqssun.airplay.R
import io.github.jqssun.airplay.renderer.MirrorPreset
import io.github.jqssun.airplay.renderer.Quality
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.service.AirPlayService.ServerState
import io.github.jqssun.airplay.ui.theme.*
import io.github.jqssun.airplay.viewmodel.LocalNetworkAccess
import io.github.jqssun.airplay.viewmodel.MainViewModel
import kotlinx.coroutines.flow.first

private enum class Page { HOME, HELP, PHOTO, QUALITY, PRESETS, SETTINGS, DEVICES, NAME, NETWORK, CHECK, SYNC, LIBRARY, CLIP, SMOOTH, REPORTS, TOOLS, QUICK, HEALTH, LOCAL_ISSUES, LINK, DMR, SCREEN, BACKGROUND }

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
    val bay = rememberBay()
    if (bay != null) Image(bay.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    else Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Ink, Color(0xff244165)))))
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
        0f to Color(0x97031228), .65f to Color.Transparent
    )).background(Brush.verticalGradient(
        0f to Color(0x43031127), .23f to Color.Transparent, .68f to Color.Transparent, 1f to Color(0x97031025)
    )))
}

@Composable
fun CastButton(
    title: String, icon: ImageVector, modifier: Modifier = Modifier,
    detail: String? = null, trailing: String? = null, home: Boolean = false, onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(if (detail == null) 30.dp else 14.dp)
    val fore = if (focused) Ink else Color.White
    val fill = when {
        focused -> Color.White
        home -> Color(0xb019314f)
        else -> Color(0x21ddedff)
    }
    Row(modifier.onFocusChanged { focused = it.isFocused }
        .clip(shape).background(fill)
        .border(1.dp, Color.White.copy(alpha = if (home) .25f else .13f), shape)
        .clickable(onClick = onClick)
        .height(when { home -> 48.dp; detail == null -> 44.dp; else -> 63.dp })
        .padding(horizontal = if (home) 10.dp else 18.dp),
        horizontalArrangement = if (home) Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
            else Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = fore)
        if (detail == null) {
            Text(title, if (trailing != null) Modifier.weight(1f) else Modifier,
                color = fore, fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = fore, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(detail, color = fore.copy(alpha = .73f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (trailing != null) Text(trailing, fontSize = 15.sp, color = if (focused) Ink else Apricot)
        else if (detail != null) Icon(Icons.Rounded.ChevronRight, null, tint = fore)
    }
}

@Composable
fun Harbor(vm: MainViewModel, onLocalNetwork: () -> Unit): Unit = TelevisionFrame {
    val state by vm.serverState.collectAsState()
    val access by vm.localNetwork.collectAsState()
    val name by vm.pref(Prefs.SERVER_NAME).collectAsState()
    val discovery by vm.discovery.collectAsState()
    val issue by vm.startupIssue.collectAsState()
    val report by vm.mirrorReport.collectAsState()
    val advice = report.reason
    val protect by vm.pref(Prefs.MIRROR_PROTECT).collectAsState()
    val customAutomatic by vm.pref(Prefs.AUTO_QUALITY).collectAsState()
    val presetId by vm.pref(Prefs.MIRROR_PRESET).collectAsState()
    val preset = MirrorPreset.from(presetId)
    val automatic = preset?.automatic ?: customAutomatic
    val audioDelay by vm.pref(Prefs.AUDIO_LATENCY_MS).collectAsState()
    val announced = discovery.mirror?.name
    val pin by vm.pref(Prefs.REQUIRE_PIN).collectAsState()
    val confirmPin by vm.pref(Prefs.CONFIRM_PIN).collectAsState()
    val allowSwitch by vm.pref(Prefs.ALLOW_NEW_CONN).collectAsState()
    val waitingForNext by vm.waitingForNext.collectAsState()
    val debug by vm.pref(Prefs.DEBUG_ENABLED).collectAsState()
    val size by vm.pref(Prefs.RESOLUTION).collectAsState()
    val fps by vm.pref(Prefs.MAX_FPS).collectAsState()
    val conns by vm.connectionCount.collectAsState()
    val trial by vm.compatibility.collectAsState()
    val reception by vm.backgroundWindow.collectAsState()
    val extended = reception.minutes > 0
    val quiet by vm.pref(Prefs.QUIET_LOCAL).collectAsState()
    val receiver by vm.receiverBinding.collectAsState()
    var quick by remember { mutableStateOf(false) }
    var viaQuick by remember { mutableStateOf(false) }
    var onceQuiet by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var parents by remember { mutableStateOf(emptyList<Page>()) }
    val custom = Quality.entries.firstOrNull { it.size == size && it.fps == fps }
    val current = preset?.quality ?: custom
    var page by remember { mutableStateOf(Page.HOME) }
    var last by remember { mutableStateOf(Page.HELP) }
    var returningFrom by remember { mutableStateOf<Page?>(null) }
    val focus = remember { FocusRequester() }
    val link = rememberLink(access)
    val display = announced ?: name
    val grant = access != LocalNetworkAccess.GRANTED
    val homeReturn = LocalHomeReturn.current
    val homeVisible = page == Page.HOME && !quick && !grant
    DisposableEffect(homeReturn, homeVisible) {
        homeReturn?.onHomeVisible(homeVisible)
        onDispose { homeReturn?.onHomeVisible(false) }
    }
    val running = state == ServerState.RUNNING
    val starting = state == ServerState.STARTING
    val ready = !grant && running && link.ip.isNotEmpty() && discovery.ready
    val status = when {
        grant -> "需要局域网权限"
        state == ServerState.ERROR -> "接收服务启动失败"
        starting -> "正在启动接收"
        !running -> "已暂停接收"
        !link.checked -> "正在检查网络"
        link.ip.isEmpty() -> "等待网络连接"
        conns > 0 -> "正在建立连接"
        ready && waitingForNext -> "已断开，等待下一台设备"
        else -> discovery.summary
    }
    val localPage = page in listOf(Page.PHOTO, Page.CLIP, Page.LIBRARY, Page.LINK, Page.DMR, Page.HEALTH)
    fun open(next: Page) {
        if (page == Page.HOME) last = next
        if (page != Page.QUICK) parents = parents + page
        if (next == Page.QUICK) {
            quick = true
            viaQuick = true
        }
        notice = null
        returningFrom = null
        page = next
    }
    fun back() {
        returningFrom = if (viaQuick) Page.QUICK else page
        if (localPage) onceQuiet = false
        quick = false
        viaQuick = false
        notice = null
        page = parents.lastOrNull() ?: Page.HOME
        if (parents.isNotEmpty()) parents = parents.dropLast(1)
    }
    fun selectPreset(choice: MirrorPreset?): Boolean {
        val saved = vm.selectMirrorPreset(choice)
        notice = if (saved) null else "请等当前连接或请求结束后再切换。"
        return saved
    }
    BackHandler(page != Page.HOME) { back() }
    val gate = rememberGate(link.ip, quick, choose = {
        if (page == Page.QUICK) back() else quick = false
    }, expire = {
        if (page == Page.QUICK) back() else quick = false
    })
    // The user explicitly enters the dedicated renderer. Keep competing sources out until they leave.
    val protectLocal = localPage && (quiet || onceQuiet || page == Page.DMR)
    DisposableEffect(receiver, protectLocal) {
        val owner = receiver
        val token = if (protectLocal) owner?.suspendForLocal() else null
        onDispose { if (token != null) owner?.resumeAfterLocal(token) }
    }
    // A TV can open in touch mode before the first remote key arrives. Wait for the
    // window once per page, without moving focus when discovery or startup completes.
    val window = LocalWindowInfo.current
    val input = LocalInputModeManager.current
    val remote = LocalConfiguration.current.run {
        (uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION ||
            touchscreen == Configuration.TOUCHSCREEN_NOTOUCH || navigation == Configuration.NAVIGATION_DPAD
    }
    LaunchedEffect(page) {
        if (page in listOf(Page.PHOTO, Page.CHECK, Page.LIBRARY, Page.CLIP, Page.REPORTS,
                Page.HEALTH, Page.QUICK, Page.LOCAL_ISSUES, Page.DMR, Page.LINK)) return@LaunchedEffect
        if (remote) {
            snapshotFlow { window.isWindowFocused }.first { it }
            if (input.inputMode == InputMode.Touch) input.requestInputMode(InputMode.Keyboard)
        }
        focus.requestFocusUntilLanded()
    }
    if (page == Page.REPORTS) {
        val reports by vm.recentReports.collectAsState()
        ReportScreen(reports, vm::clearReports, link.ip, trial, vm::temporaryCompatibility) { back() }
        return@TelevisionFrame
    }
    if (page == Page.HEALTH) {
        HealthCheck { back() }
        return@TelevisionFrame
    }
    if (page == Page.LOCAL_ISSUES) {
        LocalIssues(vm.localChecks, link.ip) { back() }
        return@TelevisionFrame
    }
    if (page == Page.QUICK) {
        QuickScreen(gate, link.ip, ::back) { task ->
            open(when (task) {
                QuickTask.PHOTO -> Page.PHOTO
                QuickTask.CLIP -> Page.CLIP
                QuickTask.CHECK -> Page.CHECK
                QuickTask.LINK -> Page.LINK
            })
        }
        return@TelevisionFrame
    }
    if (page == Page.LINK || page == Page.DMR) {
        CompositionLocalProvider(LocalQuickGate provides gate) {
            NetworkVideo(link.ip, display, page == Page.DMR, ::back)
        }
        return@TelevisionFrame
    }
    if (page == Page.CLIP) {
        CompositionLocalProvider(LocalQuickGate provides gate) { ClipScreen(link.ip, display) { back() } }
        return@TelevisionFrame
    }
    if (page == Page.LIBRARY) {
        if (grant) {
            val app = LocalContext.current.applicationContext
            WatchProfileHost(::back) { profile, _ ->
                val store = remember(profile) { io.github.jqssun.airplay.library.LibraryStore(app, profile) }
                StorageScreen("", store, ::back)
            }
        } else LibraryScreen(link.ip) { back() }
        return@TelevisionFrame
    }
    if (page == Page.CHECK) {
        CompositionLocalProvider(LocalQuickGate provides gate) { LinkCheck(link.ip) { back() } }
        return@TelevisionFrame
    }
    if (page == Page.PHOTO) {
        CompositionLocalProvider(LocalQuickGate provides gate) { PhotoScreen(link.ip, name) { back() } }
        return@TelevisionFrame
    }
    Bay()
    if (page == Page.HOME) Column(Modifier.fillMaxSize().padding(horizontal = 57.dp, vertical = 36.dp)) {
        val now = minuteClock()
        val remaining = if (homeVisible) homeReturn?.remainingSeconds ?: 0 else 0
        val background by vm.pref(Prefs.RUN_IN_BACKGROUND).collectAsState()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.mark), null, tint = Color.Unspecified, modifier = Modifier.size(33.dp))
            Spacer(Modifier.width(10.dp))
            Text("镜屿投屏", fontSize = 20.sp, color = Color.White, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
            Spacer(Modifier.width(10.dp))
            Text("2.2 预览", Modifier.background(Color(0x27c6ddf4), RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp), color = Mist, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Icon(if (link.ip.isEmpty()) Icons.Rounded.WifiOff else if (link.wired) Icons.Rounded.Lan else Icons.Rounded.Wifi,
                null, Modifier.size(19.dp), tint = Color.White)
            Spacer(Modifier.width(9.dp))
            Text(link.ip.ifEmpty { if (link.checked) "未联网" else "正在连接" }, fontSize = 14.sp, color = Color.White)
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
            remaining > 0 -> "$remaining 秒后返回电视桌面，按任意键取消"
            grant -> "允许访问附近设备，让 iPhone 和 Mac 找到这台电视。"
            starting -> "正在准备接收器，您可以先浏览照片或调整画质。"
            !running && issue != null -> issue.orEmpty()
            !running -> "启动接收后，即可从 iPhone 或 Mac 投屏。"
            link.checked && link.ip.isEmpty() -> "请将电视和发送设备连接到同一局域网。"
            waitingForNext -> "在下一台 iPhone 或 Mac 的控制中心选择这台电视"
            trial -> "下次镜像将试用 720p · 30 帧 · H.264，断开后恢复原设置"
            onceQuiet -> "下次本地播放免打扰    ·    退出播放后恢复接收"
            reception.started -> "后台接收计时中    ·    总时长 ${reception.minutes} 分钟，返回应用不续时"
            extended -> "首次离开后保留接收 ${reception.minutes} 分钟    ·    可在「更多工具」关闭"
            automatic && report.limit != null && conns == 0 ->
                "自动画质已开启    ·    当前镜像上限 ${report.limit?.label}"
            advice != null && preset != null -> "上次$advice，可在「画质」中恢复自定义，试用省带宽"
            advice != null && current != Quality.STEADY -> "上次$advice，建议在「画质」中选择省带宽"
            advice != null -> "上次$advice，建议检查网络或改用网线"
            else -> "在同一局域网的 iPhone 或 Mac 上打开控制中心"
        }, fontSize = 17.sp, color = Color(0xffedf5ff))
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            @Suppress("DEPRECATION") // The bundled icon set only includes the original variant.
            Icon(Icons.Rounded.ScreenShare, null, Modifier.size(20.dp), tint = Mist)
            Spacer(Modifier.width(7.dp))
            Text(when {
                remaining > 0 && background -> "返回桌面后继续在后台接收 AirPlay"
                remaining > 0 && extended -> "返回桌面后保留 AirPlay 接收，临时接收到期后停止空闲接收"
                remaining > 0 -> "返回桌面后停止接收，重新打开镜屿可继续投屏"
                grant -> "选择「允许访问」，按电视提示完成授权"
                state == ServerState.ERROR -> "可在「设置」里打开连接诊断，检查网络和接收状态"
                starting -> "准备好后，在设备上选择上方名称"
                !running -> "选择「启动接收」即可恢复，之前的设置会保留"
                link.checked && link.ip.isEmpty() -> "可使用网线或 Wi-Fi，恢复联网后将自动重新广播"
                else -> "选择「屏幕镜像」或「隔空播放」，点选上方名称"
            }, color = Mist, fontSize = 16.sp)
        }
        Spacer(Modifier.weight(1.1f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            fun target(p: Page, share: Float): Modifier {
                val slot = Modifier.weight(share)
                return if (last == p) slot.focusRequester(focus) else slot
            }
            CastButton(if (grant) "允许访问" else if (starting) "取消启动" else if (!running) "启动接收" else "投屏指南",
                if (!running || grant) Icons.Rounded.PowerSettingsNew else Icons.Rounded.Devices, target(Page.HELP, 1f), home = true) {
                when { grant -> onLocalNetwork(); starting -> vm.pauseReception(); !running -> vm.startServer(); else -> open(Page.HELP) }
            }
            CastButton("照片轮播", Icons.Rounded.PhotoLibrary, target(Page.PHOTO, 1f), home = true) {
                if (grant) onLocalNetwork() else open(Page.PHOTO)
            }
            CastButton("画质 · ${preset?.label ?: custom?.label ?: "自定义"}", Icons.Rounded.Tune, target(Page.QUALITY, 1.28f), home = true) { open(Page.QUALITY) }
            CastButton("家庭媒体库", Icons.Rounded.Movie, target(Page.LIBRARY, 1.14f), home = true) {
                open(Page.LIBRARY)
            }
            CastButton("扫码发视频", Icons.Rounded.PlayArrow, target(Page.CLIP, 1.14f), home = true) {
                if (grant) onLocalNetwork() else open(Page.CLIP)
            }
            CastButton("设置", Icons.Rounded.Settings, target(Page.SETTINGS, .76f), home = true) { open(Page.SETTINGS) }
        }
    }
    if (page == Page.HOME) return@TelevisionFrame
    Box(Modifier.fillMaxSize().background(Color(0x50031128)))
    Column(Modifier.fillMaxHeight().width(455.dp).align(Alignment.CenterEnd)
        .background(Color(0xfc0c1c34)).verticalScroll(key(page) { rememberScrollState() }).padding(30.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val heading = when (page) {
            Page.TOOLS -> "更多工具"
            Page.BACKGROUND -> "离开后保留接收"
            Page.SCREEN -> "常亮与画面保护"
            Page.QUALITY -> "镜像画质"
            Page.PRESETS -> "镜像预设"
            Page.SETTINGS -> "投屏设置"
            Page.DEVICES -> "设备切换与配对"
            Page.NAME -> "电视名称"
            Page.NETWORK -> "连接诊断"
            Page.SYNC -> "音画校准"
            Page.SMOOTH -> "镜像优化"
            else -> "投屏指南"
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(heading, Modifier.weight(1f), color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Medium)
            Text("返回键回到上一级", color = Mist, fontSize = 13.sp)
        }
        Spacer(Modifier.height(4.dp))
        val first = Modifier.fillMaxWidth().focusRequester(focus)
        fun child(destination: Page, default: Boolean = false): Modifier =
            if (returningFrom == destination || (default && returningFrom == null)) Modifier.focusRequester(focus)
            else Modifier
        when (page) {
            Page.HELP -> {
                CastButton("手机工具    ·    统一扫码", Icons.Rounded.Devices, child(Page.QUICK, true).fillMaxWidth(),
                    detail = "照片、单部短片、局域网检测、视频直链") { if (grant) onLocalNetwork() else open(Page.QUICK) }
                CastButton("找不到电视？", Icons.Rounded.Wifi, child(Page.NETWORK)) { open(Page.NETWORK) }
                CastButton("更多工具", Icons.Rounded.Tune, child(Page.TOOLS)) { open(Page.TOOLS) }
                Tip(Icons.Rounded.Devices, "整屏镜像", "iPhone 从右上角下拉，Mac 点击菜单栏的控制中心。打开屏幕镜像，选择「$display」。")
                Tip(Icons.Rounded.Movie, "视频和音乐", "播放时轻点隔空播放图标，选择这台电视。没有入口时可尝试屏幕镜像。")
                Tip(Icons.Rounded.PhotoLibrary, "照片和短片", "在首页选择照片轮播或扫码发视频。用 iPhone 扫码，或在 Mac 打开电视显示的网址。")
                CastButton("知道了", Icons.Rounded.Check) { back() }
            }
            Page.QUALITY -> if (preset != null) {
                CastButton("使用预设", Icons.Rounded.Tune, first,
                    detail = preset.parameters(), trailing = preset.label) { open(Page.PRESETS) }
                CastButton("恢复自定义", Icons.Rounded.Refresh, Modifier.fillMaxWidth(),
                    detail = customSummary(size, fps, protect, customAutomatic)) {
                    if (selectPreset(null)) back()
                }
                PresetNotes(audioDelay, trial, notice)
                Note("恢复自定义后可分别调整画质、音画校准和镜像优化。")
            } else {
                Quality.entries.forEach { q ->
                    CastButton(q.label + "    " + q.size.substringAfter('x') + "p · " + q.fps + " 帧",
                        if (q == current) Icons.Rounded.CheckCircle else Icons.Rounded.Tune,
                        if (q == (custom ?: Quality.DAILY) && returningFrom == null) first else Modifier.fillMaxWidth(), detail = q.tip,
                        trailing = if (q != current) null else if (automatic) "上限" else "当前") {
                        if (q != current) vm.applyProfile(q.size, q.fps, q.cushion, q.codec)
                        back()
                    }
                }
                CastButton("音画校准", Icons.Rounded.Tune, child(Page.SYNC).fillMaxWidth(),
                    detail = "调整下次连接时报告的音频延迟",
                    trailing = if (audioDelay == -1) "默认" else "$audioDelay ms") { open(Page.SYNC) }
                CastButton("镜像优化", Icons.Rounded.Speed, child(Page.SMOOTH).fillMaxWidth(),
                    trailing = if (automatic) "自动" else "手动",
                    detail = "流畅保护与下次连接的画质") { open(Page.SMOOTH) }
                CastButton("使用预设", Icons.Rounded.Tune, child(Page.PRESETS).fillMaxWidth(),
                    detail = "电影、办公、游戏，随时恢复自定义设置") { open(Page.PRESETS) }
                Note("画质为镜像上限。播放中按下键微调音画。")
            }
            Page.PRESETS -> {
                PresetNotes(audioDelay, trial, notice)
                MirrorPreset.entries.forEach { choice ->
                    val selected = choice == preset
                    CastButton(choice.label, if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.Tune,
                        if (choice == (preset ?: MirrorPreset.MOVIE)) first else Modifier.fillMaxWidth(),
                        detail = choice.parameters(), trailing = if (selected) "当前" else when (choice) {
                            MirrorPreset.MOVIE -> "流畅观影"
                            MirrorPreset.OFFICE -> "文字演示"
                            MirrorPreset.GAME -> "快速动作"
                        }) { selectPreset(choice) }
                }
                CastButton("恢复自定义", Icons.Rounded.Refresh, Modifier.fillMaxWidth(),
                    detail = customSummary(size, fps, protect, customAutomatic),
                    trailing = if (preset == null) "当前" else null) { selectPreset(null) }
            }
            Page.SMOOTH -> {
                CastButton("流畅保护", Icons.Rounded.Speed, first,
                    detail = "缓冲短时抖动，有新画面时追赶积压帧",
                    trailing = if (protect) "已开启" else "已关闭") { vm.set(Prefs.MIRROR_PROTECT, !protect) }
                CastButton("自动画质", Icons.Rounded.Tune, Modifier.fillMaxWidth(),
                    detail = "仅在断开后调整，不中断当前投屏",
                    trailing = if (automatic) "已开启" else "已关闭") { vm.set(Prefs.AUTO_QUALITY, !automatic) }
                Note("遇到持续丢帧、画面积压或声音断续，下次连接尝试降低一档。连续流畅播放 30 秒后可逐档恢复。")
                Note("以「${custom?.label ?: "自定义"}」为上限，同一台电视上的设备共用。重新启动接收或关闭此项可恢复手动上限。")
                CastButton("返回画质设置", Icons.Rounded.ChevronRight, Modifier.fillMaxWidth()) { back() }
            }
            Page.SYNC -> {
                var draft by remember { mutableIntStateOf(if (audioDelay < 0) 250 else audioDelay) }
                Text("$draft ms", fontSize = 36.sp, fontWeight = FontWeight.SemiBold, color = Apricot)
                Note("默认 250 毫秒。用拍手视频对比口型和声音，每次微调一档。若偏差变大，请反向调整。")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CastButton("减 25 ms", Icons.Rounded.Remove, Modifier.focusRequester(focus)) {
                        draft = (draft - 25).coerceAtLeast(0)
                    }
                    CastButton("加 25 ms", Icons.Rounded.Add) { draft = (draft + 25).coerceAtMost(1000) }
                }
                CastButton("保存", Icons.Rounded.Check) {
                    vm.set(Prefs.AUDIO_LATENCY_MS, if (draft == 250) -1 else draft)
                    back()
                }
                CastButton("恢复默认", Icons.Rounded.Refresh) {
                    vm.set(Prefs.AUDIO_LATENCY_MS, -1)
                    back()
                }
                Note("重新连接后生效。此设置只向发送端报告延迟，实际效果取决于设备和应用，不调整直投视频。")
            }
            Page.SETTINGS -> {
                CastButton("电视名称", Icons.Rounded.Tv, child(Page.NAME, true).fillMaxWidth(), detail = name) { open(Page.NAME) }
                CastButton("设备切换与配对", Icons.Rounded.Devices, child(Page.DEVICES), detail = "防抢投、连接验证码和电视确认",
                    trailing = if (allowSwitch) "允许切换" else "当前优先") { open(Page.DEVICES) }
                CastButton("播放信息", Icons.Rounded.Speed, detail = "镜像时显示帧率、码率和丢帧情况", trailing = if (debug) "已开启" else "已关闭") { vm.set(Prefs.DEBUG_ENABLED, !debug) }
                CastButton("连接诊断", Icons.Rounded.Sensors, child(Page.NETWORK), detail = "找不到电视或连接失败时查看") { open(Page.NETWORK) }
                CastButton(if (starting) "取消启动" else if (running) "暂停接收" else "启动接收", Icons.Rounded.PowerSettingsNew) {
                    if (grant) onLocalNetwork() else if (running || starting) vm.pauseReception() else vm.startServer()
                    last = Page.HELP
                    back()
                }
                CastButton("更多工具", Icons.Rounded.Tune, child(Page.TOOLS).fillMaxWidth(),
                    detail = "手机工具、DLNA、免打扰、后台接收与常亮") { open(Page.TOOLS) }
                Note("镜屿投屏 2.2 预览   ·   基于 UxPlay   ·   GPLv3")
            }
            Page.TOOLS -> {
                CastButton("手机工具    ·    统一扫码", Icons.Rounded.Devices, child(Page.QUICK, true).fillMaxWidth(),
                    detail = "在手机上选择任务，电视确认后打开") { if (grant) onLocalNetwork() else open(Page.QUICK) }
                CastButton("播放视频直链", Icons.Rounded.Movie, child(Page.LINK).fillMaxWidth(),
                    detail = "用手机提交自己的 HTTPS MP4 地址") { if (grant) onLocalNetwork() else open(Page.LINK) }
                CastButton("DLNA 接收    ·    试用", Icons.Rounded.Tv, child(Page.DMR).fillMaxWidth(),
                    detail = "本页临时暂停空闲 AirPlay，退出后恢复") {
                    when {
                        grant -> onLocalNetwork()
                        conns > 0 -> notice = "请先结束当前的 AirPlay 连接，再开启 DLNA。"
                        else -> open(Page.DMR)
                    }
                }
                CastButton("本地播放免打扰", Icons.Rounded.Lock, Modifier.fillMaxWidth(),
                    detail = "播放时暂停空闲接收，退出后恢复",
                    trailing = if (quiet) "每次" else if (onceQuiet) "仅下次" else "关") {
                    when {
                        quiet -> vm.set(Prefs.QUIET_LOCAL, false)
                        onceQuiet -> { vm.set(Prefs.QUIET_LOCAL, true); onceQuiet = false }
                        else -> onceQuiet = true
                    }
                }
                CastButton("离开后保留接收", Icons.Rounded.PowerSettingsNew, child(Page.BACKGROUND).fillMaxWidth(),
                    detail = if (reception.started) "已开始计时，返回应用不会延长" else "仅本次，首次离开后开始计时",
                    trailing = if (extended) "${reception.minutes} 分钟" else "关") { open(Page.BACKGROUND) }
                val returnDelay by vm.pref(Prefs.RETURN_HOME_SECONDS).collectAsState()
                CastButton("投屏结束返回桌面", Icons.Rounded.Schedule, Modifier.fillMaxWidth(),
                    detail = "AirPlay 结束后空闲倒计时，按任意键取消",
                    trailing = if (returnDelay == 0) "关" else "$returnDelay 秒") {
                    val delays = Prefs.RETURN_HOME_DELAYS
                    vm.set(Prefs.RETURN_HOME_SECONDS, delays[(delays.indexOf(returnDelay) + 1) % delays.size])
                }
                CastButton("常亮与画面保护", Icons.Rounded.BrightnessHigh, child(Page.SCREEN).fillMaxWidth(),
                    detail = "分别设置投屏、视频、照片和音乐的常亮方式") { open(Page.SCREEN) }
                Note(notice ?: "后台只保留 AirPlay，可能需要手动返回镜屿查看画面。离开工具页会立即结束网页授权。")
            }
            Page.BACKGROUND -> {
                Note(when {
                    reception.started -> "已开始计时，调整时长请先关闭。"
                    !running -> "请先回到首页启动接收。"
                    else -> notice ?: "首次离开后开始计时，返回应用不会延长。"
                })
                val initial = if (extended) reception.minutes else 30
                for (minutes in AirPlayService.BACKGROUND_MINUTES + 0) {
                    val selected = minutes == reception.minutes
                    CastButton(if (minutes == 0) "关闭" else "$minutes 分钟",
                        when {
                            selected -> Icons.Rounded.CheckCircle
                            minutes == 0 -> Icons.Rounded.PowerSettingsNew
                            else -> Icons.Rounded.Schedule
                        },
                        if (minutes == initial) first else Modifier.fillMaxWidth(),
                        trailing = if (selected) "当前" else null) {
                        if (!selected && (!reception.started || minutes == 0)) {
                            notice = if (vm.extendReception(minutes)) null else "请先回到首页启动接收。"
                        }
                    }
                }
                Note("仅本次保留 AirPlay。关闭或到期不打断投屏。\n相册、媒体库和网页授权不会延长。")
            }
            Page.SCREEN -> {
                Note("关闭常亮或进入画面保护后，电视按系统设置休眠。")
                ScreenChoice(vm, Prefs.KEEP_SCREEN_ON, "镜像与 AirPlay 视频", Icons.Rounded.Tv,
                    "屏幕镜像和视频直投", first)
                ScreenChoice(vm, Prefs.KEEP_VIDEO_ON, "本地与网络视频", Icons.Rounded.Movie,
                    "媒体库、短片、视频直链和 DLNA")
                ScreenChoice(vm, Prefs.KEEP_PHOTOS_ON, "照片轮播", Icons.Rounded.PhotoLibrary,
                    "包括单张照片和自动轮播")
                ScreenChoice(vm, Prefs.KEEP_MUSIC_ON, "AirPlay 音乐", Icons.Filled.MusicNote,
                    "1 分钟自动暗屏仍可在音乐页单独设置")
                val minutes by vm.pref(Prefs.STATIC_SCREEN_MINUTES).collectAsState()
                CastButton("静态画面保护", Icons.Rounded.Bedtime, Modifier.fillMaxWidth(),
                    detail = "画面静止后自动暗屏，按任意键唤回",
                    trailing = if (minutes == 0) "关" else "$minutes 分钟") {
                    val delays = Prefs.STATIC_SCREEN_DELAYS
                    vm.set(Prefs.STATIC_SCREEN_MINUTES, delays[(delays.indexOf(minutes) + 1) % delays.size])
                }
            }
            Page.DEVICES -> {
                CastButton("防抢投", Icons.Rounded.Devices, first,
                    detail = if (allowSwitch) "允许新设备尝试接替当前投屏" else "当前投屏优先，先在电视上选换设备",
                    trailing = if (allowSwitch) "已关闭" else "已开启") { vm.set(Prefs.ALLOW_NEW_CONN, !allowSwitch) }
                CastButton("连接验证码", Icons.Rounded.Lock, detail = "需配对时在发送端输入电视上的数字",
                    trailing = if (pin) "已开启" else "已关闭") { vm.set(Prefs.REQUIRE_PIN, !pin) }
                if (pin) CastButton("显示前确认", Icons.Rounded.Check,
                    detail = "收到验证码请求，先用遥控器允许显示",
                    trailing = if (confirmPin) "已开启" else "已关闭") { vm.set(Prefs.CONFIRM_PIN, !confirmPin) }
                Note("无需验证码的连接不会弹出确认。防抢投和验证码修改在接收器重启后生效。")
                Note("镜像按确认键遮挡并静音。镜像或音乐按返回键换设备，视频直投选顶部设备图标。")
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
                val networkType = if (link.wired) "有线网络" else "局域网"
                val missing = if (starting) "启动中" else if (!running) "已停止" else "等待网络"
                Note("$networkType    ${link.ip.ifEmpty { "未获取到 IPv4 地址" }}\n" +
                    "屏幕镜像    ${discovery.mirror?.label ?: missing}\n" +
                    "音乐接收    ${discovery.music?.label ?: missing}\n" +
                    "镜像解码    ${if (running) vm.decoderSummary.ifBlank { "尚未取得" } else "未启动"}")
                Note(when {
                    grant -> "请允许局域网访问，再进行连接测试。"
                    starting -> "正在准备接收器，请稍候。"
                    !running -> issue ?: "当前已暂停接收。"
                    link.ip.isEmpty() -> "检查网线或 Wi-Fi。恢复联网后会重新发布。"
                    discovery.ready -> "电视已发布设备名称。若手机找不到，请先扫码，再检查路由器的设备隔离和组播设置。"
                    else -> "正在尝试发布设备名称。请让电视与发送设备连接同一个家庭网络。"
                })
                CastButton(if (grant) "允许访问" else "扫码测试连接", Icons.Rounded.Wifi,
                    child(Page.CHECK, true)) { if (grant) onLocalNetwork() else open(Page.CHECK) }
                CastButton("投屏报告与电视资源", Icons.Rounded.Speed, child(Page.REPORTS)) { open(Page.REPORTS) }
                CastButton("本机音画体检", Icons.Rounded.Movie, child(Page.HEALTH)) { open(Page.HEALTH) }
                CastButton("本地播放问题", Icons.Rounded.Tune, child(Page.LOCAL_ISSUES)) { open(Page.LOCAL_ISSUES) }
                if (running) CastButton(if (trial) "取消兼容试用" else "下次镜像试用兼容模式", Icons.Rounded.Speed,
                    Modifier.fillMaxWidth(), detail = "仅试一次 720p · 30 帧 · H.264") {
                    notice = if (vm.temporaryCompatibility(!trial)) "正在更新接收设置，请稍后从设备重新连接。"
                        else "请等当前连接结束后再试。"
                }
                notice?.let { Note(it) }
                if (running) CastButton("刷新设备广播", Icons.Rounded.Sensors) {
                    vm.refreshDiscovery()
                }
                CastButton(if (starting) "取消启动" else if (running) "重新启动接收" else "启动接收", Icons.Rounded.Refresh) {
                    if (grant) onLocalNetwork() else if (starting) vm.pauseReception() else if (running) vm.reconnect() else vm.startServer()
                    last = Page.HELP
                    parents = emptyList()
                    returningFrom = null
                    page = Page.HOME
                }
            }
            else -> Unit
        }
    }
}

private fun policyLabel(protect: Boolean, automatic: Boolean) =
    "保护${if (protect) "开" else "关"} · 调档${if (automatic) "开" else "关"}"

private fun MirrorPreset.parameters(): String {
    val limit = "${quality.size.substringAfter('x')}p ${quality.fps} 帧"
    val percentile = Prefs.ADAPTIVE_PERCENTILES[quality.cushion]
    return "$limit · 缓冲 P$percentile · ${policyLabel(protect, automatic)}"
}

private fun customSummary(size: String, fps: Int, protect: Boolean, automatic: Boolean): String {
    val resolution = when (size) {
        Prefs.AUTO -> "自动"
        Prefs.LANDSCAPE -> "横屏"
        Prefs.PORTRAIT -> "竖屏"
        else -> size.replace('x', '×')
    }
    return "$resolution $fps 帧 · ${policyLabel(protect, automatic)}"
}

@Composable
private fun PresetNotes(delay: Int, trial: Boolean, notice: String?) {
    val calibration = if (delay < 0) "默认" else "$delay ms"
    Note(buildString {
        if (notice != null) appendLine(notice)
        if (trial) appendLine("下次优先试用兼容模式 720p · 30 帧 · H.264。")
        appendLine("空闲时更新流畅保护和音频自动缓冲，音乐共用缓冲。")
        appendLine("P 表示缓冲目标分位。自动画质在断开后调档。")
        appendLine("重连时按上限协商，编码自动。游戏不保证低延迟。")
        append("保留音画校准（$calibration）。镜像时按下键微调画面。")
    })
}

@Composable
private fun ScreenChoice(
    vm: MainViewModel, setting: BoolPref, title: String, icon: ImageVector, detail: String,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    val enabled by vm.pref(setting).collectAsState()
    CastButton(title, icon, modifier, detail = detail,
        trailing = if (enabled) "常亮" else "跟随系统") { vm.set(setting, !enabled) }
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
