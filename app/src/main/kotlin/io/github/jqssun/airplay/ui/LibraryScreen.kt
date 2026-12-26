// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.theme.Apricot
import io.github.jqssun.airplay.ui.theme.Mist
import kotlinx.coroutines.*

@Composable
internal fun LibraryScreen(ip: String, leave: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val store = remember { LibraryStore(context.applicationContext) }
    var favorites by remember { mutableStateOf(store.favorites) }
    var autoplay by remember { mutableStateOf(store.autoplay) }
    var library by remember { mutableStateOf<SmbLibrary?>(null) }
    var current by remember { mutableStateOf(favorites.firstOrNull()) }
    var listing by remember { mutableStateOf<Catalog?>(null) }
    var issue by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var movie by remember { mutableStateOf<Entry?>(null) }
    var selection by remember { mutableStateOf<String?>(null) }

    var queue by remember { mutableStateOf(MovieQueue()) }
    var queueOnly by remember { mutableStateOf(false) }
    var recentOnly by remember { mutableStateOf(false) }
    var fromRemote by remember { mutableStateOf(false) }

    fun saveFavorites(next: List<Folder>) {
        store.favorites = next
        favorites = next
    }

    val session = library
    val folder = current
    val catalog = listing
    val playing = movie
    fun go(next: Folder, highlight: String? = null) {
        if (next != current) queue = MovieQueue()
        queueOnly = false
        recentOnly = false
        fromRemote = false
        movie = null
        selection = highlight
        listing = null
        issue = null
        current = next
        refresh++
    }
    fun disconnect() {
        movie = null
        library = null
        queue = MovieQueue()
        queueOnly = false
        recentOnly = false
        fromRemote = false
        listing = null
        issue = null
    }
    fun up() {
        val parent = folder?.parent()
        if (parent == null) disconnect() else go(parent, folder.components.last())
    }
    BackHandler {
        when {
            playing != null -> {
                selection = playing.name
                movie = null
                fromRemote = false
            }
            queueOnly -> queueOnly = false
            recentOnly -> recentOnly = false
            session == null -> leave()
            catalog == null -> disconnect()
            else -> up()
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) leave()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    DisposableEffect(session) { onDispose { session?.close() } }

    LaunchedEffect(session, folder, refresh) {
        if (session == null || folder == null) return@LaunchedEffect
        try {
            val result = withContext(Dispatchers.IO) { session.browse(folder) }
            queue = queue.reconcile(result)
            listing = result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            issue = connectionFailure(e).hint
        } catch (_: LinkageError) {
            issue = "当前系统不支持此共享组件"
        }
    }
    if (session != null && folder != null && catalog != null && playing != null) {
        val remote = rememberMovieRemote(ip)
        val next = queue.next(playing, catalog)
        key(playing) {
            LibraryMovie(session, folder, playing, store, next != null, catalog.sidecar(playing), remote,
                queue, fromRemote, select = { target ->
                    if (movie == playing && target != playing && target in queue.entries) {
                        selection = target.name
                        fromRemote = true
                        movie = target
                    }
                }) { ended, skip ->
                if (movie != playing) return@LibraryMovie
                fromRemote = false
                movie = if (skip || ended && autoplay) next else null
                selection = movie?.name ?: playing.name
            }
        }
        return
    }

    Bay()
    Box(Modifier.fillMaxSize().background(Color(0xde07152a)).padding(horizontal = 54.dp, vertical = 36.dp)) {
        when {
            session == null || folder == null -> ShareForm(folder, favorites, ::saveFavorites) { location, login ->
                go(location)
                library = login
            }
            catalog == null -> {
                val focus = remember { FocusRequester() }
                LaunchedEffect(issue) { focus.requestFocusUntilLanded() }
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    Text(if (issue == null) "正在读取共享目录" else "连接未完成", fontSize = 30.sp, color = Color.White)
                    Note(issue ?: "${folder.host}    /    ${folder.label}")
                    if (issue == null) CircularProgressIndicator(Modifier.size(32.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CastButton(if (issue == null) "取消" else "编辑连接", Icons.Rounded.Tune,
                            Modifier.focusRequester(focus), onClick = ::disconnect)
                        if (issue != null) CastButton("重试", Icons.Rounded.Refresh) { go(folder) }
                    }
                }
            }
            recentOnly -> RecentBrowser(folder, catalog, store, session.account, selection,
                open = { movie = it }, close = { recentOnly = false })
            else -> key(queueOnly) {
                LibraryBrowser(folder, catalog, store, session.account, selection, autoplay, folder in favorites,
                queue, queueOnly,
                onQueue = {
                    queue = it
                    if (it.entries.isEmpty()) queueOnly = false
                },
                onShowQueue = { queueOnly = !queueOnly },
                onOpen = { if (it.directory) go(folder.child(it.name)) else movie = it },
                onPin = {
                    if (folder in favorites) saveFavorites(favorites - folder)
                    else if (favorites.size < LibraryStore.MAX_FOLDERS) saveFavorites(favorites + folder)
                },
                onAutoplay = { autoplay = !autoplay; store.autoplay = autoplay },
                onRefresh = { go(folder, selection) }, onUp = ::up, onClose = ::disconnect,
                full = favorites.size >= LibraryStore.MAX_FOLDERS, onRecent = { recentOnly = true })
            }
        }
    }
}

@Composable
internal fun ShareForm(
    initial: Folder?, favorites: List<Folder>, save: (List<Folder>) -> Unit,
    connect: (Folder, SmbLibrary) -> Unit
) {
    var host by remember { mutableStateOf(initial?.host.orEmpty()) }
    var path by remember { mutableStateOf(initial?.label.orEmpty()) }
    var account by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    val loginFocus = remember { FocusRequester() }
    val savedFocus = remember { FocusRequester() }
    var picker by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf(first) }
    val focus = LocalFocusManager.current
    if (picker) {
        SavedFolders(favorites, save = { next ->
            if (favorites.any { it.host == host && it.label == path && it !in next }) {
                host = ""
                path = ""
                account = ""
                password = ""
            }
            save(next)
        }, close = {
            target = if (favorites.isEmpty()) first else savedFocus
            picker = false
        }) { choice ->
            host = choice?.host.orEmpty()
            path = choice?.label.orEmpty()
            account = ""
            password = ""
            error = null
            target = if (choice == null) first else loginFocus
            picker = false
        }
        return
    }
    LaunchedEffect(Unit) { target.requestFocusUntilLanded() }

    fun submit() {
        val location = try { Folder.parse(host, path) } catch (e: IllegalArgumentException) {
            error = e.message
            return
        }
        if (account.isBlank() || account.any { it.isISOControl() } || password.isEmpty()) {
            error = "请输入有读取权限的 Mac 账户和密码"
            return
        }
        val login = SmbLibrary(account.trim(), password)
        password = ""
        focus.clearFocus(force = true)
        connect(location, login)
    }

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("镜屿投屏    /    SMB", color = Apricot, fontSize = 16.sp)
            Text("家庭媒体库", fontSize = 38.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            Note("在 Mac 的「系统设置 → 通用 → 共享」中开启文件共享，为专用账户提供只读权限。")
            Note("输入同一家庭网络中 Mac 的 IP 和共享名称。播放时请让 Mac 保持唤醒。")
            Note("账户和密码仅本次使用。收藏只保存地址与目录。")
            if (favorites.isNotEmpty()) CastButton("收藏目录  ·  ${favorites.size}", Icons.Rounded.Star,
                Modifier.focusRequester(savedFocus)) {
                password = ""
                picker = true
            }
        }
        Column(Modifier.width(400.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            @Composable
            fun field(label: String, value: String, modifier: Modifier = Modifier, secret: Boolean = false, change: (String) -> Unit) {
                OutlinedTextField(value, { if (it.length <= 1024) { error = null; change(it) } },
                    modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
                    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
                        imeAction = if (secret) ImeAction.Done else ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Down) },
                        onDone = { submit() }))
            }
            field("Mac 地址，例如 192.168.1.20", host, Modifier.focusRequester(first)) {
                if (host != it) password = ""
                host = it
            }
            field("共享名称，例如 家庭视频", path) { path = it }
            field("Mac 账户名", account, Modifier.focusRequester(loginFocus)) { account = it }
            field("密码", password, secret = true) { password = it }
            Spacer(Modifier.height(3.dp))
            CastButton("连接并浏览", Icons.Rounded.Lan, Modifier.fillMaxWidth(), onClick = ::submit)
            Text(error ?: "按返回键退出", color = if (error == null) Mist else Apricot,
                fontSize = 14.sp, maxLines = 2)
        }
    }
}

@Composable
internal fun LibraryBrowser(
    folder: Folder, catalog: Catalog, store: LibraryStore, account: String,
    selection: String?, autoplay: Boolean, pinned: Boolean,
    queue: MovieQueue, queueOnly: Boolean, onQueue: (MovieQueue) -> Unit, onShowQueue: () -> Unit,
    onOpen: (Entry) -> Unit, onPin: () -> Unit, onAutoplay: () -> Unit,
    onRefresh: () -> Unit, onUp: () -> Unit, onClose: () -> Unit,
    full: Boolean = false, onRecent: () -> Unit = {}
) {
    val target = remember { FocusRequester() }
    val entries = if (queueOnly) queue.entries else catalog.items
    val index = remember(catalog, selection) { entries.indexOfFirst { it.name == selection }.coerceAtLeast(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) {
        if (notice != null) { delay(2200); notice = null }
    }
    val scroll = rememberLazyListState(index)
    LaunchedEffect(catalog) { target.requestFocusUntilLanded() }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(34.dp)) {
        Column(Modifier.width(250.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("家庭媒体库", color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.SemiBold)
            Text(folder.host, color = Mist, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            if (!queueOnly) CastButton("继续观看", Icons.Rounded.PlayArrow,
                Modifier.fillMaxWidth(), onClick = onRecent)
            CastButton(if (queueOnly) "返回影片目录" else "播放队列  ·  ${queue.entries.size}",
                Icons.Rounded.Movie, Modifier.fillMaxWidth()) {
                if (queue.entries.isEmpty()) notice = "先选中影片，按右键加入队列" else onShowQueue()
            }
            if (queueOnly) CastButton("清空队列", Icons.Rounded.Remove, Modifier.fillMaxWidth()) {
                onQueue(MovieQueue())
            }
            if (!queueOnly && folder.parent() != null) CastButton("上级目录", Icons.Rounded.ChevronRight,
                Modifier.fillMaxWidth(), onClick = onUp)
            if (!queueOnly) CastButton(if (pinned) "取消本目录收藏" else "收藏本目录", Icons.Rounded.Star,
                Modifier.fillMaxWidth()) {
                if (!pinned && full) notice = "收藏已满，请先在登录页管理收藏目录"
                else onPin()
            }
            CastButton(if (autoplay) "自动连播  ·  开" else "自动连播  ·  关", Icons.Rounded.PlayArrow,
                Modifier.fillMaxWidth(), onClick = onAutoplay)
            if (!queueOnly) CastButton("刷新目录", Icons.Rounded.Refresh, Modifier.fillMaxWidth()
                .thenIf(catalog.items.isEmpty()) { focusRequester(target) }, onClick = onRefresh)
            CastButton("断开连接", Icons.Rounded.PowerSettingsNew, Modifier.fillMaxWidth(), onClick = onClose)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (queueOnly) "播放队列  ·  按加入顺序" else folder.label, color = Apricot, fontSize = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(notice ?: when {
                queueOnly -> "确认键播放    ·    右键移出    ·    返回键查看目录"
                catalog.limited -> "目录过大，已暂停默认连播。按右键可手动排队。"
                else -> "${entries.size} 项    ·    确认键打开    ·    右键加入或移出队列"
            },
                color = Mist, fontSize = 14.sp)
            if (catalog.items.isEmpty()) {
                Spacer(Modifier.height(72.dp))
                Note("此目录没有可播放的影片。可浏览 MP4、M4V、MOV、MKV 和 WebM 文件。")
            }
            LazyColumn(state = scroll, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(entries) { i, item ->
                    val saved = remember(item, folder, account) {
                        if (item.directory) 0L else store.point(item.identity(folder, account))
                    }
                    CastButton(item.name, if (item.directory) Icons.Rounded.ChevronRight else Icons.Rounded.Movie,
                        Modifier.fillMaxWidth().thenIf(i == index) { focusRequester(target) }
                            .onPreviewKeyEvent { event ->
                                if (!item.isVideo || event.key != Key.DirectionRight) return@onPreviewKeyEvent false
                                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                                    val updated = queue.toggle(item)
                                    if (updated == queue) notice = "队列已满，最多 100 部"
                                    else {
                                        notice = if (item in updated.entries) "已加入队列" else "已移出队列"
                                        onQueue(updated)
                                    }
                                }
                                true
                            },
                        trailing = queue.entries.indexOf(item).takeIf { it >= 0 }?.let { "队列 ${it + 1}" },
                        detail = when {
                            item.directory -> "文件夹"
                            saved > 0 -> "继续观看    ${clockTime(saved)}"
                            else -> "${item.extension.uppercase()}    ·    ${(item.size / 1048576).coerceAtLeast(1)} MB"
                        }) { onOpen(item) }
                }
            }
        }
    }
}
