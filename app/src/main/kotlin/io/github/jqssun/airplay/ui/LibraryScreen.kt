// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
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
import io.github.jqssun.airplay.hasLocalNetwork
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.theme.Apricot
import io.github.jqssun.airplay.ui.theme.Mist
import java.io.IOException
import kotlinx.coroutines.*

private class NewMoviePage(
    val check: Entry? = null,
    val loading: Boolean = true,
    val rows: List<NewMovie>? = null
)

@Composable
internal fun LibraryScreen(ip: String, leave: () -> Unit) {
    LibraryContent(ip, { session, folder ->
        withContext(Dispatchers.IO) { session.browse(folder) }
    }, leave = leave)
}

@Composable
internal fun LibraryContent(
    ip: String, browse: suspend (SmbLibrary, Folder) -> Catalog,
    loginStore: LibraryStore? = null, leave: () -> Unit
) {
    val app = LocalContext.current.applicationContext
    WatchProfileHost(leave) { profile, manage ->
        val store = remember(profile, loginStore) {
            loginStore?.takeIf { it.profile == profile } ?: LibraryStore(app, profile)
        }
        var storage by remember { mutableStateOf(false) }
        var backup by remember { mutableStateOf(false) }
        if (backup) ProgressBackupScreen(store) { backup = false }
        else if (storage) StorageScreen(ip, store) { storage = false }
        else LibrarySession(ip, browse, store, manage, { storage = true }, { backup = true }, leave)
    }
}

@Composable
private fun LibrarySession(
    ip: String, browse: suspend (SmbLibrary, Folder) -> Catalog, store: LibraryStore,
    manageProfiles: () -> Unit, openStorage: () -> Unit, openBackup: () -> Unit, leave: () -> Unit
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val checks = LocalCheckHistory.current
    val discoveries = remember { NewMovieStore(context, store.profile) }
    var favorites by remember { mutableStateOf(store.favorites) }
    var autoplay by remember { mutableStateOf(store.autoplay) }
    var library by remember { mutableStateOf<SmbLibrary?>(null) }
    var current by remember { mutableStateOf(favorites.firstOrNull()) }
    // The original favorite remains unchanged while the user checks and signs in at a new address.
    var updating by remember { mutableStateOf<Folder?>(null) }
    var listing by remember { mutableStateOf<Catalog?>(null) }
    var issue by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var playback by remember { mutableStateOf<MoviePlayback?>(null) }
    var selection by remember { mutableStateOf<String?>(null) }

    var speed by remember { mutableFloatStateOf(1f) }
    var queue by remember { mutableStateOf(MovieQueue()) }
    var queueOnly by remember { mutableStateOf(false) }
    var recentOnly by remember { mutableStateOf(false) }
    var newMovies by remember { mutableStateOf<NewMoviePage?>(null) }

    fun saveFavorites(next: List<Folder>) {
        store.favorites = next
        favorites = next
    }

    val session = library
    val loginIp = remember(session) { ip }
    val savedSource = remember(session) { current?.takeIf { session?.usesSavedLogin == true } }
    val folder = current
    val original = updating
    val catalog = listing
    val arrivals = newMovies
    val cursor = remember(session, folder) { DirectoryCursor() }
    // A favorites refresh can invalidate the listing we came from, even when other shares still work.
    var recentCatalog by remember(session, folder, catalog) { mutableStateOf(catalog) }
    var refreshingCurrent by remember(session, folder, catalog) { mutableStateOf(false) }
    val active = playback
    val playing = active?.current
    fun openMovie(item: Entry) {
        selection = item.name
        playback = MoviePlayback(item, SystemClock::elapsedRealtime)
    }
    fun go(next: Folder, highlight: String? = null, verified: Catalog? = null) {
        if (next != current) queue = MovieQueue()
        else if (verified != null) queue = queue.reconcile(verified)
        queueOnly = false
        recentOnly = false
        newMovies = null
        playback = null
        selection = highlight
        listing = verified
        issue = null
        current = next
        refresh++
    }
    fun disconnect() {
        library?.close()
        if (updating != null) {
            favorites = store.favorites
            current = updating?.takeIf { it in favorites } ?: favorites.firstOrNull()
            updating = null
        }
        playback = null
        speed = 1f
        library = null
        queue = MovieQueue()
        queueOnly = false
        recentOnly = false
        newMovies = null
        listing = null
        issue = null
    }
    fun editAddress(source: Folder?) {
        disconnect()
        if (source != null && source in favorites) {
            current = source
            updating = source
        }
    }
    fun profiles() {
        disconnect()
        manageProfiles()
    }
    fun up() {
        val parent = folder?.parent()
        if (parent == null) disconnect() else go(parent, folder.components.last())
    }
    fun showNewMovies(check: Entry? = null) {
        if (folder == null || session == null || library !== session || current != folder) return
        if (ip.isBlank() || loginIp != ip || !context.hasLocalNetwork()) {
            disconnect()
            return
        }
        // Never show the old directory while checking the share, including on playback confirmation.
        go(folder, cursor.file)
        newMovies = NewMoviePage(check)
    }
    fun leaveNewMovies() {
        // Cancelling a read has already invalidated the previous catalog's cover authorization.
        if (listing == null && folder != null) go(folder, cursor.file) else newMovies = null
    }
    fun leaveRecent() {
        recentOnly = false
        if (refreshingCurrent && folder != null) {
            // Cancelling an in-flight favorites scan invalidates the old listing's covers.
            go(folder, selection)
            return
        }
        val fresh = recentCatalog
        if (fresh === catalog) return
        listing = fresh
        if (fresh == null) {
            issue = "原目录已无法读取，请重试或重新登录"
            queue = MovieQueue()
        } else queue = queue.reconcile(fresh)
    }
    BackHandler {
        when {
            playing != null -> active.change(playing, null)
            queueOnly -> queueOnly = false
            recentOnly -> leaveRecent()
            arrivals != null && issue == null -> leaveNewMovies()
            updating != null -> disconnect()
            session == null -> leave()
            catalog == null -> disconnect()
            else -> up()
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                disconnect()
                leave()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    DisposableEffect(session) { onDispose { session?.close() } }

    // A private address checked on one network can point at another computer after a network change.
    val updateIp = remember(original) { ip }
    val latestIp by rememberUpdatedState(ip)
    val arrivalsBlocked = arrivals != null && (ip.isBlank() || loginIp != ip || !context.hasLocalNetwork())
    LaunchedEffect(ip, recentOnly, arrivalsBlocked) {
        if (arrivalsBlocked || (original != null && updateIp != ip) ||
            ((recentOnly || savedSource != null) && loginIp != ip)) disconnect()
    }
    val request = refresh
    LaunchedEffect(session, folder, request) {
        if (session == null || folder == null || catalog != null) return@LaunchedEffect
        fun isCurrent() = library === session && current == folder && refresh == request &&
            updating == original && (original == null || latestIp == updateIp) &&
            ((!session.usesSavedLogin && arrivals == null) || latestIp == loginIp)
        if (!isCurrent()) return@LaunchedEffect
        val conflict = "收藏已变更或新地址已收藏，请取消更新后重新选择"
        try {
            if (original != null) {
                val saved = store.favorites
                if (original !in saved || folder in saved || original.components != folder.components) {
                    issue = conflict
                    return@LaunchedEffect
                }
                if (!context.hasLocalNetwork()) {
                    issue = "请在系统设置中允许访问局域网"
                    return@LaunchedEffect
                }
            }
            val result = browse(session, folder)
            currentCoroutineContext().ensureActive()
            if (!isCurrent()) return@LaunchedEffect
            if (original != null) {
                if (!context.hasLocalNetwork()) {
                    issue = "请在系统设置中允许访问局域网"
                    return@LaunchedEffect
                }
                if (!store.updateFavoriteAddress(original, folder)) {
                    issue = conflict
                    return@LaunchedEffect
                }
                favorites = store.favorites
                updating = null
            }
            queue = queue.reconcile(result)
            listing = result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent()) return@LaunchedEffect
            val reason = connectionFailure(e)
            if (session.usesSavedLogin) session.close()
            issue = reason.hint
            checks?.record(io.github.jqssun.airplay.service.Source.LIBRARY,
                if (reason.action == LibraryAction.LOGIN) io.github.jqssun.airplay.service.LocalProblem.SMB_LOGIN
                else io.github.jqssun.airplay.service.LocalProblem.SMB_READ)
        } catch (_: LinkageError) {
            if (isCurrent()) issue = "当前系统不支持此共享组件"
        }
    }
    // Process accepted listings in order, including verified returns from favorites. A quick
    // refresh must wait for the baseline without delaying ordinary browsing or starting extra SMB reads.
    LaunchedEffect(session, folder) {
        if (session == null || folder == null) return@LaunchedEffect
        snapshotFlow { refresh to listing }.collect { (revision, fresh) ->
            if (fresh == null || library !== session || current != folder || latestIp != loginIp ||
                !context.hasLocalNetwork()) return@collect
            val page = newMovies
            val rows = try {
                discoveries.scan(folder, session.account, fresh)
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
            ensureActive()
            if (page == null || newMovies !== page || listing !== fresh || refresh != revision ||
                library !== session || current != folder) return@collect
            if (latestIp != loginIp || !context.hasLocalNetwork() || !session.isLoginActive(folder)) {
                disconnect()
                return@collect
            }
            // Only the exact version from the new listing is allowed to reach the player.
            val confirmed = page.check?.let { selected -> rows?.firstOrNull { it.entry == selected } }
            if (confirmed != null) {
                newMovies = null
                openMovie(confirmed.entry)
            } else newMovies = NewMoviePage(page.check, loading = false, rows = rows)
        }
    }
    if (session != null && folder != null && catalog != null && playing != null) {
        val remote = rememberMovieRemote(ip)
        val next = queue.next(playing, catalog)
        MovieSleepEffect(active)
        fun change(target: Entry?, fromRemote: Boolean = false) {
            if (playback !== active || active.current != playing) return
            active.change(playing, target, fromRemote)
            selection = active.current?.name ?: playing.name
        }
        key(playing) {
            val files = remember(session, folder, catalog) { session.movieFiles(folder, playing) }
            LibraryMovie(files, playing, store, next, catalog.sidecars(playing), remote,
                queue, active, autoplay, speed, { speed = it }, ip, select = { target ->
                    if (target != playing && target in queue.entries) change(target, fromRemote = true)
                }, onRefresh = { go(folder, playing.name) }, onLogin = ::disconnect) { advance ->
                change(if (advance) next else null)
            }
        }
        return
    }

    Bay()
    Box(Modifier.fillMaxSize().background(Color(0xde07152a)).padding(horizontal = 54.dp, vertical = 36.dp)) {
        when {
            original != null && folder == original -> FavoriteAddressPicker(original, favorites, ::disconnect) {
                current = it
            }
            session == null || folder == null -> key(original, folder, ip) {
                ShareForm(folder, favorites, ::saveFavorites, ::editAddress, original, store,
                    allowSaved = { latestIp == ip && context.hasLocalNetwork() }, onProfiles = ::profiles, openStorage = openStorage,
                    openBackup = openBackup) { location, login ->
                    go(location)
                    library = login
                }
            }
            arrivalsBlocked -> Unit
            catalog == null || arrivals?.loading == true -> {
                val focus = remember { FocusRequester() }
                LaunchedEffect(issue) { focus.requestFocusUntilLanded() }
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    Text(if (issue == null) "正在读取共享目录" else "连接未完成", fontSize = 30.sp, color = Color.White)
                    Text(issue ?: "${folder.host}    /    ${folder.label}", color = Mist, fontSize = 15.sp,
                        maxLines = 3, overflow = TextOverflow.Ellipsis)
                    if (issue == null) CircularProgressIndicator(Modifier.size(32.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val cancel = when {
                            original != null -> "取消更新"
                            issue == null -> "取消"
                            session.usesSavedLogin -> "手动登录"
                            else -> "编辑连接"
                        }
                        CastButton(cancel, Icons.Rounded.Tune, Modifier.focusRequester(focus)) {
                            if (arrivals != null && issue == null) leaveNewMovies() else disconnect()
                        }
                        if (issue != null && original == null) {
                            if (!session.usesSavedLogin) CastButton("重试", Icons.Rounded.Refresh) {
                                if (arrivals != null) showNewMovies() else go(folder)
                            }
                            if (folder in favorites) CastButton("更新 Mac 地址", Icons.Rounded.Lan) { editAddress(folder) }
                        } else if (issue != null && original != null) {
                            CastButton("重新选择地址", Icons.Rounded.Lan) { editAddress(original) }
                        }
                    }
                }
            }
            arrivals != null -> NewMoviePanel(
                folder, arrivals.rows, catalog.limited,
                changed = arrivals.check != null && arrivals.rows != null && !catalog.limited,
                queue = queue, selection = arrivals.check?.name, onQueue = { queue = it },
                onRefresh = { showNewMovies() }, onClose = { leaveNewMovies() },
                onOpen = { showNewMovies(it) }
            )
            recentOnly -> {
                // Each browse can authenticate anew. Never reuse this login on another Mac.
                fun checkLogin(target: Folder) {
                    if (!recentOnly || library !== session || current != folder || target.host != folder.host)
                        throw CancellationException()
                    if (latestIp != loginIp || !context.hasLocalNetwork()) {
                        disconnect()
                        throw CancellationException()
                    }
                }
                RecentBrowser(folder, recentCatalog, store, session.account, selection,
                    open = { item ->
                        recentCatalog?.let { fresh ->
                            listing = fresh
                            queue = queue.reconcile(fresh)
                            openMovie(item)
                        }
                    }, close = ::leaveRecent,
                    browse = { target ->
                        checkLogin(target)
                        if (target == folder) {
                            refreshingCurrent = true
                            recentCatalog = null
                        }
                        var fresh: Catalog? = null
                        try {
                            browse(session, target).also { fresh = it }
                        } finally {
                            currentCoroutineContext().ensureActive()
                            checkLogin(target)
                            if (target == folder) {
                                refreshingCurrent = false
                                recentCatalog = fresh
                            }
                        }
                    },
                    openFavorite = { selected, fresh ->
                        checkLogin(selected.folder)
                        go(selected.folder, selected.row.entry.name, fresh)
                        openMovie(selected.row.entry)
                    })
            }
            else -> key(queueOnly) {
                // Capture the cursor only when entering the browser. Scrolling must not refocus a row.
                val initial = remember(catalog) { selection ?: cursor.file.takeUnless { queueOnly } }
                LibraryBrowser(folder, catalog, store, session.account, initial, autoplay, folder in favorites,
                queue, queueOnly,
                onQueue = {
                    queue = it
                    if (it.entries.isEmpty()) queueOnly = false
                },
                onShowQueue = {
                    // A new queue view starts at its first item, even after watching a later episode.
                    if (!queueOnly) selection = null
                    queueOnly = !queueOnly
                },
                onOpen = { if (it.directory) go(folder.child(it.name)) else openMovie(it) },
                onPin = {
                    if (folder in favorites) {
                        saveFavorites(favorites - folder)
                        if (folder == savedSource) disconnect()
                    } else if (favorites.size < LibraryStore.MAX_FOLDERS) saveFavorites(favorites + folder)
                },
                onAutoplay = { autoplay = !autoplay; store.autoplay = autoplay },
                onRefresh = { go(folder, cursor.file) }, onUp = ::up, onClose = ::disconnect,
                full = favorites.size >= LibraryStore.MAX_FOLDERS, onRecent = { selection = cursor.file; recentOnly = true },
                onNewMovies = { showNewMovies() }, onProfiles = ::profiles,
                cursor = cursor,
                loginSession = session.takeIf { ip == loginIp }, disconnectOnUnpin = folder == savedSource,
                loadDetails = if (ip.isBlank() || ip != loginIp || !context.hasLocalNetwork()) null else { item ->
                    runInterruptible(Dispatchers.IO) {
                        if (latestIp != loginIp || !context.hasLocalNetwork()) throw LibraryFailure("请重新连接共享")
                        session.movieDetails(folder, item)
                    }
                })
            }
        }
    }
}

@Composable
internal fun ShareForm(
    initial: Folder?, favorites: List<Folder>, save: (List<Folder>) -> Unit,
    editAddress: (Folder?) -> Unit, original: Folder? = null,
    store: LibraryStore? = null, allowSaved: () -> Boolean = { false },
    onProfiles: (() -> Unit)? = null, openStorage: (() -> Unit)? = null, openBackup: (() -> Unit)? = null,
    connect: (Folder, SmbLibrary) -> Unit
) {
    var host by remember { mutableStateOf(initial?.host.orEmpty()) }
    var path by remember { mutableStateOf(initial?.label.orEmpty()) }
    var account by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    val discoveryFocus = remember { FocusRequester() }
    val pathFocus = remember { FocusRequester() }
    var scanning by remember { mutableStateOf(false) }
    val loginFocus = remember { FocusRequester() }
    val savedFocus = remember { FocusRequester() }
    var picker by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf(if (original == null) first else loginFocus) }
    var manualRequest by remember { mutableIntStateOf(0) }
    val focus = LocalFocusManager.current
    if (scanning) {
        FindMac({ scanning = false; target = discoveryFocus }) { location ->
            host = location.host
            account = ""
            path = ""
            password = ""
            error = null
            target = pathFocus
            scanning = false
        }
        return
    }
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
        }, editAddress = editAddress, libraryStore = store) { choice ->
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
    LaunchedEffect(manualRequest) { target.requestFocusUntilLanded() }

    fun submit() {
        val location = try {
            if (original != null) requireNotNull(initial) else Folder.parse(host, path)
        } catch (e: IllegalArgumentException) {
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
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("镜屿投屏    /    SMB", color = Apricot, fontSize = 16.sp)
            if (original != null) {
                ShelfHeading("更新 Mac 地址", "原地址    ${original.host}")
                Text("新地址    $host", color = Color.White, fontSize = 22.sp)
                Text(path, color = Mist, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Note("请重新输入账户和密码。只有成功读取这个目录后，才会更新这条收藏。原地址的播放记录不会迁移。")
                CastButton("取消更新", Icons.Rounded.Close) { editAddress(null) }
            } else {
                Text("家庭媒体库", fontSize = 38.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                if (store != null && onProfiles != null) {
                    CastButton("观看档案", Icons.Rounded.Person, Modifier.fillMaxWidth(),
                        trailing = store.profile.name, onClick = onProfiles)
                }
                Note("在 Mac 的「系统设置 → 通用 → 共享」中开启文件共享，为专用账户提供只读权限。")
                Note("在同一家庭网络中输入 Mac 的 IP 和共享名称，播放时请保持 Mac 唤醒。默认仅本次登录。")
                val saved = favorites.firstOrNull { it.host == host && it.label == path }
                if (saved != null && store != null && account.isEmpty() && password.isEmpty()) {
                    SavedLoginOption(saved, store, allowSaved, connect) {
                        target = loginFocus
                        manualRequest++
                    }
                }
                CastButton("自动查找 Mac", Icons.Rounded.Lan, Modifier.focusRequester(discoveryFocus)) {
                    password = ""
                    scanning = true
                }
                if (favorites.isNotEmpty()) CastButton("收藏目录  ·  ${favorites.size}", Icons.Rounded.Star,
                    Modifier.focusRequester(savedFocus)) {
                    password = ""
                    picker = true
                }
                if (openStorage != null) {
                    CastButton("U 盘与移动硬盘", Icons.Rounded.Movie, Modifier.fillMaxWidth()) {
                        password = ""
                        openStorage()
                    }
                }
                if (openBackup != null) {
                    CastButton("进度备份与恢复", Icons.Rounded.Refresh, Modifier.fillMaxWidth()) {
                        password = ""
                        openBackup()
                    }
                }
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
            if (original == null) {
                field("Mac 地址，例如 192.168.1.20", host, Modifier.focusRequester(first)) {
                    if (host != it) password = ""
                    host = it
                }
                field("共享名称，例如 家庭视频", path, Modifier.focusRequester(pathFocus)) { path = it }
            }
            field("Mac 账户名", account, Modifier.focusRequester(loginFocus)) { account = it }
            field("密码", password, secret = true) { password = it }
            Spacer(Modifier.height(3.dp))
            CastButton(if (original == null) "连接并浏览" else "连接并更新收藏",
                Icons.Rounded.Lan, Modifier.fillMaxWidth(), onClick = ::submit)
            Text(error ?: if (original == null) "按返回键退出" else "按返回键取消更新", color = if (error == null) Mist else Apricot,
                fontSize = 14.sp, maxLines = 2)
        }
    }
}

internal val SeriesGroup.summary get() = "电视剧  ·  ${seasons}季 ${episodes}集"

internal val EpisodeName.label get() = if (special) "特别篇" else "第${season}季 第${episode}集"

@Composable
internal fun LibraryBrowser(
    folder: Folder, catalog: Catalog, store: LibraryStore, account: String,
    selection: String?, autoplay: Boolean, pinned: Boolean,
    queue: MovieQueue, queueOnly: Boolean, onQueue: (MovieQueue) -> Unit, onShowQueue: () -> Unit,
    onOpen: (Entry) -> Unit, onPin: () -> Unit, onAutoplay: () -> Unit,
    onRefresh: () -> Unit, onUp: () -> Unit, onClose: () -> Unit,
    full: Boolean = false, onRecent: () -> Unit = {},
    loginSession: SmbLibrary? = null, disconnectOnUnpin: Boolean = false,
    cursor: DirectoryCursor = remember(folder, account, catalog) { DirectoryCursor() },
    onNewMovies: (() -> Unit)? = null,
    onProfiles: (() -> Unit)? = null,
    loadDetails: (suspend (Entry) -> MovieDetails)? = null
) {
    val target = remember { FocusRequester() }
    var arranging by remember { mutableStateOf(false) }
    var suggested by remember(folder, account, catalog, queue) { mutableStateOf<Entry?>(null) }
    LaunchedEffect(folder, account, catalog, queue) {
        suggested = withContext(Dispatchers.Default) { store.suggested(folder, account, catalog, queue) }
    }
    val series = catalog.series
    val filesOnly = !queueOnly && cursor.filesOnly && series.hasGroups
    val order = if (queueOnly) MovieOrder.NAME else cursor.order
    val filter = if (queueOnly) MovieFilter.ALL else cursor.filter
    val filtering = filter != MovieFilter.ALL
    var choosingOrder by remember(catalog, queueOnly) { mutableStateOf(false) }
    var anchor by remember(catalog, selection, queueOnly) {
        mutableStateOf(if (queueOnly && selection == null) null else cursor.selected(catalog, selection))
    }
    var group by remember(catalog, selection, queueOnly) {
        mutableStateOf(if (queueOnly || filesOnly) null else (anchor as? Entry)?.let(series::group))
    }
    val openedGroup = group
    var posterView by remember(store) { mutableStateOf(store.posterView) }
    val grid = posterView && !queueOnly
    val progress: (Entry) -> Pair<Long, Boolean> = remember(store, folder, account) {
        { item: Entry ->
            val id = item.identity(folder, account)
            store.point(id) to store.finished(id)
        }
    }
    val directory = rememberMovieDirectory(catalog, order, filter, progress)
    if (directory == null) {
        Note("正在整理本目录影片…")
        return
    }
    val entries: List<LibraryItem> = when {
        queueOnly -> queue.entries
        filesOnly -> directory.files
        openedGroup != null -> directory.episodes(openedGroup)
        else -> directory.root
    }
    val noMatches = filtering && entries.all { it is Entry && it.directory }
    val clearTarget = remember { FocusRequester() }
    var search by remember(folder, account, catalog, queueOnly) { mutableStateOf<MovieSearchCursor?>(null) }
    var details by remember(folder, account, catalog, queueOnly, loginSession, loadDetails != null) {
        mutableStateOf<Entry?>(null)
    }
    var playlists by remember(folder, account, catalog, queueOnly) { mutableStateOf(false) }
    var directoryIndex by remember(directory, selection, queueOnly) {
        val preferred = when (val item = anchor) {
            is SeriesGroup -> if (filesOnly) directory.episodes(item).firstOrNull() else item
            is Entry -> if (!queueOnly && !filesOnly && openedGroup == null) series.group(item) ?: item else item
            null -> null
        }
        val index = entries.indexOfFirst { it == preferred }
        val first = if (index < 0 && filtering) entries.indexOfFirst { it !is Entry || it.isVideo } else index
        mutableIntStateOf(first.coerceAtLeast(0))
    }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) {
        if (notice != null) { delay(2200); notice = null }
    }
    fun focused(index: Int) {
        if (search != null) return
        directoryIndex = index
        if (!queueOnly) cursor.focus(entries[index])
    }
    fun leaveGroup() {
        if (openedGroup == null) return
        notice = null
        directoryIndex = directory.root.indexOf(openedGroup).coerceAtLeast(0)
        group = null
    }
    fun switchGrouping() {
        notice = null
        val file = when (val old = entries.getOrNull(directoryIndex)) {
            is Entry -> old
            is SeriesGroup -> directory.episodes(old).first()
            null -> null
        }
        directoryIndex = when {
            file == null -> 0
            filesOnly -> directory.root.indexOf(series.group(file) ?: file)
            else -> directory.files.indexOf(file)
        }.coerceAtLeast(0)
        group = null
        cursor.filesOnly = !filesOnly
    }
    fun applyOrder(nextOrder: MovieOrder, nextFilter: MovieFilter) {
        notice = null
        anchor = cursor.apply(catalog, nextOrder, nextFilter)
        choosingOrder = false
    }
    if (choosingOrder) {
        MovieOrderPanel(order, filter, ::applyOrder) { choosingOrder = false }
        return
    }
    val open: (LibraryItem) -> Unit = { item ->
        when (item) {
            is Entry -> onOpen(item)
            is SeriesGroup -> {
                notice = null
                directoryIndex = 0
                group = item
            }
        }
    }
    // The menu action must capture the current queue even when focus stays on one card.
    val toggle: (Entry) -> Unit = { item ->
        val updated = queue.toggle(item)
        if (updated == queue) notice = "队列已满，最多 100 部"
        else {
            notice = if (item in updated.entries) "已加入队列" else "已移出队列"
            onQueue(updated)
        }
    }
    val showDetails: ((Entry) -> Unit)? = if (loadDetails == null || arranging) null else { item ->
        // Reconciled queues can retain an equal Entry from a previous directory listing.
        val listed = catalog.items.firstOrNull { it == item && it.isVideo }
        if (listed != null) {
            notice = null
            search?.selected = listed
            details = listed
        }
    }
    val movie = details
    if (movie != null && loadDetails != null) {
        MovieDetailsPage(catalog, movie, loadDetails,
            onPlay = { details = null; onOpen(movie) }, onClose = { details = null })
        return
    }
    @Composable
    fun rows(entries: List<LibraryItem>, scroll: LazyListState, target: FocusRequester, index: Int) {
        LazyColumn(state = scroll, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(entries) { i, rowItem ->
                val row = Modifier.fillMaxWidth().thenIf(i == index) { focusRequester(target) }
                    .onFocusChanged { if (it.isFocused) focused(i) }
                val sortDetail = remember(directory, rowItem) { directory.sortDetail(rowItem) }
                if (rowItem is SeriesGroup) {
                    val count = sortDetail ?: "${rowItem.files.size} 个文件".takeUnless { filtering }
                    CastButton(rowItem.name, Icons.AutoMirrored.Rounded.List, row,
                        detail = listOfNotNull(directory.summary(rowItem), count).joinToString("    ·    "),
                        trailing = if (suggested in directory.episodes(rowItem)) "推荐下一集" else "选集") { open(rowItem) }
                    return@itemsIndexed
                }
                val item = rowItem as Entry
                val (saved, finished) = remember(item, progress) {
                    if (item.directory) 0L to false else progress(item)
                }
                CastButton(item.name, if (item.directory) Icons.Rounded.ChevronRight else Icons.Rounded.Movie,
                    row.movieDetailsKeys(item, showDetails).onPreviewKeyEvent { event ->
                        if (!item.isVideo || event.key != Key.DirectionRight) return@onPreviewKeyEvent false
                        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                            if (arranging) {
                                notice = "已移到最后"
                                onQueue(queue.move(item, entries.lastIndex))
                            } else toggle(item)
                        }
                        true
                    },
                    trailing = queue.entries.indexOf(item).takeIf { it >= 0 }?.let { "队列 ${it + 1}" },
                    detail = listOfNotNull(series.episode(item)?.label, sortDetail, when {
                        item.directory -> "文件夹"
                        item == suggested -> "推荐下一集" + if (saved > 0) "    ·    ${clockTime(saved)}" else ""
                        finished -> "已看完"
                        saved > 0 -> "继续观看    ${clockTime(saved)}"
                        sortDetail != null -> item.extension.uppercase()
                        else -> "${item.extension.uppercase()}    ·    ${(item.size / 1048576).coerceAtLeast(1)} MB"
                    }).joinToString("    ·    ")) {
                    if (arranging) {
                        onQueue(queue.move(item, 0))
                        notice = "已移到最前"
                    } else onOpen(item)
                }
            }
        }
    }
    fun searchMovies() {
        notice = null
        search = MovieSearchCursor(directory)
    }
    val searching = search
    if (searching != null) {
        MovieSearchPanel(catalog, notice, searching, { search = null; notice = null }) { matches, first, index ->
            rows(matches, rememberLazyListState(index), first, index)
        }
        return
    }
    if (playlists) {
        PlaylistPanel(folder, account, catalog, queue, store.profile, close = { playlists = false }) { restored ->
            playlists = false
            arranging = false
            directoryIndex = 0
            onQueue(restored)
            if (!queueOnly) onShowQueue()
        }
        return
    }
    BackHandler(enabled = openedGroup != null) { leaveGroup() }
    // A result may have a different position from its original row. Restore the directory cursor.
    val index = remember(directory, selection, grid, queueOnly, openedGroup, filesOnly) {
        directoryIndex.coerceAtMost(entries.lastIndex.coerceAtLeast(0))
    }
    LaunchedEffect(directory, selection, grid, queueOnly, openedGroup, filesOnly) {
        (if (noMatches) clearTarget else target).requestFocusUntilLanded()
    }
    Row(Modifier.fillMaxSize().onPreviewKeyEvent {
        if (queueOnly || it.key != Key.Search) false
        else {
            if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) searchMovies()
            true
        }
    }, horizontalArrangement = Arrangement.spacedBy(34.dp)) {
        Column(Modifier.width(250.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("家庭媒体库", color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.SemiBold)
            Text(folder.host, color = Mist, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            if (!queueOnly) CastButton("搜索影片", Icons.Rounded.Search, Modifier.fillMaxWidth()) { searchMovies() }
            if (!queueOnly) CastButton(if (grid) "影片列表" else "海报墙",
                Icons.Rounded.Movie, Modifier.fillMaxWidth()) {
                notice = null
                posterView = !posterView
                store.posterView = posterView
            }
            val selected = entries.getOrNull(directoryIndex) as? Entry
            if (showDetails != null && selected?.isVideo == true) {
                CastButton("影片详情", Icons.Rounded.Info, Modifier.fillMaxWidth(),
                    trailing = "长按确认键") { showDetails(selected) }
            }
            if (!queueOnly && (filtering || catalog.items.isNotEmpty())) {
                CastButton("排序与筛选", Icons.Rounded.Tune, Modifier.fillMaxWidth(),
                    trailing = order.label) { choosingOrder = true }
                if (filtering) CastButton("清除筛选", Icons.Rounded.Close,
                    Modifier.fillMaxWidth().focusRequester(clearTarget), trailing = filter.label) {
                    applyOrder(order, MovieFilter.ALL)
                }
            }
            if (!queueOnly && series.hasGroups) CastButton(if (filesOnly) "按剧分组" else "全部文件",
                Icons.AutoMirrored.Rounded.List, Modifier.fillMaxWidth()) { switchGrouping() }
            if (openedGroup != null) CastButton("返回剧集目录", Icons.Rounded.ChevronRight,
                Modifier.fillMaxWidth()) { leaveGroup() }
            if (!queueOnly) CastButton("继续观看", Icons.Rounded.PlayArrow,
                Modifier.fillMaxWidth(), onClick = onRecent)
            if (!queueOnly && onNewMovies != null) CastButton("新增影片", Icons.Rounded.Add,
                Modifier.fillMaxWidth(), onClick = onNewMovies)
            CastButton(if (queueOnly) "返回影片目录" else "播放队列  ·  ${queue.entries.size}",
                Icons.Rounded.Movie, Modifier.fillMaxWidth()) {
                if (queue.entries.isEmpty()) {
                    notice = if (grid) "先选中影片，按菜单键加入队列" else "先选中影片，按右键加入队列"
                } else onShowQueue()
            }
            CastButton("我的片单", Icons.Rounded.Star, Modifier.fillMaxWidth()) {
                notice = null
                playlists = true
            }
            if (queueOnly && queue.entries.size > 1) CastButton(if (arranging) "完成排序" else "调整顺序",
                Icons.Rounded.Tune, Modifier.fillMaxWidth()) { arranging = !arranging }
            if (queueOnly) CastButton("清空队列", Icons.Rounded.Remove, Modifier.fillMaxWidth()) {
                onQueue(MovieQueue())
            }
            if (!queueOnly && folder.parent() != null) CastButton("上级目录", Icons.Rounded.ChevronRight,
                Modifier.fillMaxWidth(), onClick = onUp)
            if (!queueOnly) CastButton(when {
                disconnectOnUnpin -> "取消收藏并断开"
                pinned -> "取消本目录收藏"
                else -> "收藏本目录"
            }, Icons.Rounded.Star,
                Modifier.fillMaxWidth()) {
                if (!pinned && full) notice = "收藏已满，请先在登录页管理收藏目录"
                else onPin()
            }
            if (!queueOnly && pinned && loginSession != null && !loginSession.usesSavedLogin) {
                RememberLoginOption(folder, store, loginSession)
            }
            CastButton(if (autoplay) "自动连播  ·  开" else "自动连播  ·  关", Icons.Rounded.PlayArrow,
                Modifier.fillMaxWidth(), onClick = onAutoplay)
            if (!queueOnly) CastButton("刷新目录", Icons.Rounded.Refresh, Modifier.fillMaxWidth()
                .thenIf(catalog.items.isEmpty() && !filtering) { focusRequester(target) }, onClick = onRefresh)
            if (onProfiles != null) CastButton("断开并切换档案", Icons.Rounded.Person, Modifier.fillMaxWidth(),
                detail = store.profile.name, onClick = onProfiles)
            CastButton("断开连接", Icons.Rounded.PowerSettingsNew, Modifier.fillMaxWidth(), onClick = onClose)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(when {
                queueOnly -> "播放队列  ·  按当前顺序"
                openedGroup != null -> "${openedGroup.name}    ·    ${directory.summary(openedGroup)}"
                else -> folder.label
            }, color = Apricot, fontSize = 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(notice ?: when {
                queueOnly && arranging -> "确认键移到最前    ·    右键移到最后    ·    左侧完成排序"
                queueOnly -> "确认键播放    ·    右键移出    ·    返回键查看目录"
                openedGroup != null -> "确认键播放    ·    ${if (grid) "菜单键" else "右键"}加入或移出队列    ·    返回键查看目录"
                grid && catalog.limited -> "目录过大，已暂停默认连播。按菜单键可手动排队。"
                grid -> "${entries.size} 项    ·    方向键选片    ·    确认键打开    ·    菜单键加入或移出队列"
                catalog.limited -> "目录过大，已暂停默认连播。按右键可手动排队。"
                else -> "${entries.size} 项    ·    确认键打开    ·    右键加入或移出队列"
            },
                color = Mist, fontSize = 14.sp)
            if (noMatches) {
                Note("没有符合「${filter.label}」条件的影片，可清除筛选。")
            } else if (catalog.items.isEmpty()) {
                Spacer(Modifier.height(72.dp))
                Note("此目录没有可播放的影片。可浏览 MP4、M4V、MOV、MKV 和 WebM 文件。")
            }
            key(folder, account, directory, grid, openedGroup, filesOnly) {
                if (grid) {
                    val images = rememberPosterImages(loginSession?.takeIf { it.account == account }, folder)
                    PosterGrid(entries, index, target, queue, suggested, progress, series, directory,
                        image = { item ->
                            val cover = remember(item) {
                                when (item) {
                                    is SeriesGroup -> directory.episodes(item).firstNotNullOfOrNull(catalog::poster)
                                    is Entry -> catalog.poster(item)
                                }
                            }
                            posterBitmap(images, cover)
                        },
                        onFocus = { focused(it) }, onOpen = open, onToggle = toggle, onDetails = showDetails)
                } else rows(entries, rememberLazyListState(index), target, index)
            }
        }
    }
}
