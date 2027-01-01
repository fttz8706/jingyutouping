// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.hasLocalNetwork
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.theme.Apricot
import io.github.jqssun.airplay.ui.theme.Mist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun ShelfHeading(title: String, detail: String) {
    Text(title, color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.SemiBold)
    Text(detail, color = Apricot, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Spacer(Modifier.height(6.dp))
}

@Composable
internal fun SavedFolders(
    folders: List<Folder>, save: (List<Folder>) -> Unit, close: () -> Unit,
    editAddress: (Folder) -> Unit, libraryStore: LibraryStore? = null, use: (Folder?) -> Unit
) {
    val context = LocalContext.current
    val store = libraryStore ?: remember { LibraryStore(context.applicationContext) }
    var alias by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Folder?>(null) }
    var selected by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    val current = editing
    val index = selected.coerceAtMost(folders.lastIndex.coerceAtLeast(0))
    val list = rememberLazyListState()
    fun back() {
        confirm = false
        when {
            alias != null -> alias = null
            current == null -> close()
            else -> editing = null
        }
    }
    BackHandler { back() }
    LaunchedEffect(current, folders, alias != null) {
        if (current == null && folders.isNotEmpty()) list.scrollToItem(index)
        first.requestFocusUntilLanded()
    }
    LaunchedEffect(confirm) { if (confirm) { delay(4500); confirm = false } }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(42.dp)) {
        Column(Modifier.width(276.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
            ShelfHeading("收藏目录", "${folders.size} / ${LibraryStore.MAX_FOLDERS} 个目录")
            Note("打开家庭媒体库时会填入默认目录。选择其他目录后，请重新登录。")
            if (current == null) {
                CastButton("新建连接", Icons.Rounded.Add, Modifier.fillMaxWidth()
                    .thenIf(folders.isEmpty()) { focusRequester(first) }) { use(null) }
                CastButton("返回登录页", Icons.Rounded.ChevronRight, Modifier.fillMaxWidth(), onClick = close)
            } else {
                Note("移除收藏也会删除别名和已保存的登录。Mac 上的文件与观看进度都会保留。")
            }
        }
        if (current == null) {
            LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                itemsIndexed(folders, key = { _, f -> "${f.host}/${f.label}" }) { i, folder ->
                    val title = store.alias(folder)
                    CastButton(title ?: folder.label, Icons.Rounded.Star,
                        Modifier.fillMaxWidth().thenIf(i == index) { focusRequester(first) },
                        detail = if (title == null) folder.host else "${folder.host} / ${folder.label}",
                        trailing = if (i == 0) "默认" else null) {
                        selected = i
                        editing = folder
                    }
                }
            }
        } else if (alias != null) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Note("${current.host}  /  ${current.label}")
                OutlinedTextField(alias.orEmpty(), { value ->
                    if (value.length <= 32 && value.none { it.isISOControl() }) alias = value
                }, Modifier.fillMaxWidth().focusRequester(first), singleLine = true,
                    label = { Text("目录别名，留空恢复原名") })
                CastButton("保存别名", Icons.Rounded.Star, Modifier.fillMaxWidth()) {
                    if (current in store.favorites) store.rename(current, alias.orEmpty())
                    back()
                }
                CastButton("取消", Icons.Rounded.ChevronRight, Modifier.fillMaxWidth(), onClick = ::back)
            }
        } else {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                Text(current.label, fontSize = 22.sp, color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Note(current.host)
                CastButton("使用此目录", Icons.Rounded.Lan, Modifier.fillMaxWidth().focusRequester(first)) {
                    use(current)
                }
                if (current in folders) MacWakeOption(current, onOpen = { confirm = false }, use = {
                    if (current in store.favorites) use(current)
                }) { onAttempt ->
                    MacWake.tryWake(current, { store.favorites }, { context.hasLocalNetwork() }, onAttempt)
                }
                CastButton("更新 Mac 地址", Icons.Rounded.Lan, Modifier.fillMaxWidth()) { editAddress(current) }
                if (current != folders.firstOrNull()) CastButton("设为默认目录", Icons.Rounded.Star, Modifier.fillMaxWidth()) {
                    save(listOf(current) + (folders - current))
                    selected = 0
                    back()
                }
                CastButton(if (confirm) "再按确认移除收藏" else "移除收藏", Icons.Rounded.Remove,
                    Modifier.fillMaxWidth()) {
                    if (!confirm) confirm = true else {
                        save(folders - current)
                        back()
                    }
                }
                CastButton("设置别名", Icons.Rounded.Tune, Modifier.fillMaxWidth(), detail = store.alias(current)) {
                    confirm = false
                    alias = store.alias(current).orEmpty()
                }
                CastButton("返回收藏目录", Icons.Rounded.ChevronRight, Modifier.fillMaxWidth(), onClick = ::back)
            }
        }
    }
}

@Composable
internal fun RecentBrowser(
    folder: Folder, catalog: Catalog?, store: LibraryStore, account: String, selection: String?,
    open: (Entry) -> Unit, close: () -> Unit, browse: suspend (Folder) -> Catalog,
    openFavorite: (FavoriteResume, Catalog) -> Unit
) {
    var showFavorites by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    // Scope the list, focus, pending reads and both removal confirmations to one request.
    val across = showFavorites
    key(folder, account, if (across) null else catalog, across, refresh) {
        val hasFavorites = remember { store.favorites.any { it.host == folder.host } }
        var history by remember { mutableStateOf<FavoriteHistory?>(null) }
        var checking by remember { mutableStateOf<FavoriteResume?>(null) }
        var failed by remember { mutableStateOf(false) }
        var index by remember { mutableIntStateOf(0) }
        WhileToolOpen {
            if (across) {
                history = store.favoriteHistory(folder, account, browse)
            } else if (catalog == null) {
                history = FavoriteHistory(emptyList(), 1, 0)
            } else {
                val local = withContext(Dispatchers.Default) { store.recent(folder, account, catalog) }
                index = local.indexOfFirst { it.entry.name == selection }.coerceAtLeast(0)
                history = FavoriteHistory(local.map { FavoriteResume(folder, it) }, 0, if (catalog.limited) 1 else 0)
            }
        }
        val target = checking
        if (target != null) WhileToolOpen(target) {
            val fresh = store.recheckFavorite(folder, account, target, browse)
            if (fresh != null) {
                openFavorite(target, fresh)
            } else {
                // Permission may have been withdrawn for the entire folder. Hide all its titles.
                history = history?.let { h -> h.copy(entries = h.entries.filterNot { it.folder == target.folder }) }
                failed = true
                index = 0
                checking = null
            }
        }

        val result = history
        val busy = result == null || target != null
        val entries = if (target == null) result?.entries.orEmpty() else emptyList()
        val first = remember { FocusRequester() }
        val list = rememberLazyListState()
        var remove by remember { mutableStateOf<FavoriteResume?>(null) }
        var confirmAll by remember { mutableStateOf(false) }
        LaunchedEffect(busy, entries) {
            if (entries.isNotEmpty()) list.scrollToItem(index)
            first.requestFocusUntilLanded()
        }
        LaunchedEffect(remove, confirmAll) {
            if (remove != null || confirmAll) {
                delay(4500)
                remove = null
                confirmAll = false
            }
        }
        BackHandler(remove != null || confirmAll) { remove = null; confirmAll = false }
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(34.dp)) {
            Column(Modifier.width(250.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ShelfHeading("继续观看", if (across) "收藏目录    ·    ${folder.host}" else folder.label)
                Note(if (across) "仅显示当前账户可读取的收藏，按最近观看时间排列。"
                    else "仅列出当前账户在本目录尚未看完的影片。最近观看的排在最前面。")
                CastButton("返回影片目录", Icons.Rounded.ChevronRight, Modifier.fillMaxWidth()
                    .thenIf(entries.isEmpty()) { focusRequester(first) }, onClick = close)
                if (target == null && (hasFavorites || across)) {
                    CastButton(if (across) "只看本目录" else "查看收藏进度", Icons.Rounded.Star,
                        Modifier.fillMaxWidth(), detail = if (across) null else "用当前账户读取这台 Mac 的收藏") {
                        showFavorites = !across
                    }
                }
                if (across && !busy) CastButton("刷新收藏进度", Icons.Rounded.Refresh, Modifier.fillMaxWidth()) {
                    refresh++
                }
                if (result != null && target == null) CastButton(if (confirmAll) "确认清除全部进度" else "清除观看进度", Icons.Rounded.Remove,
                    Modifier.fillMaxWidth()) {
                    remove = null
                    if (confirmAll) {
                        store.clearHistory()
                        history = result.copy(entries = emptyList())
                        failed = false
                    }
                    confirmAll = !confirmAll
                }
                if (confirmAll) Note("将清除当前档案在所有共享和账户的进度与已看标记。按返回键取消。")
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (result == null || target != null) {
                    Note(if (target != null) "正在核对访问权限和影片…" else if (across) "正在读取收藏目录…" else "正在读取进度…")
                    CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                } else {
                    Text("确认键打开影片    ·    右键移除一条进度", color = Mist, fontSize = 15.sp)
                    if (failed) Note("无法继续观看。目录、影片或进度可能已变更，请刷新收藏进度。")
                    if (!across && catalog == null) Note("原目录已无法读取，请返回影片目录重试。")
                    else if (result.unavailable > 0) Note("${result.unavailable} 个收藏暂时无法读取，已跳过。")
                    if (result.limited > 0) Note("目录过大，只显示已读取影片的进度。")
                    if (!failed && entries.isEmpty() && (across || catalog != null)) Note(if (across) "可读取的收藏中暂无续播记录。"
                        else "本目录暂无续播记录。影片看完或文件变更后，原记录不会在这里显示。")
                    LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(entries, key = { _, item -> item.row.id }) { i, item ->
                            val row = item.row
                            CastButton(row.entry.name, Icons.Rounded.PlayArrow,
                                Modifier.fillMaxWidth().thenIf(i == index) { focusRequester(first) }
                                    .onPreviewKeyEvent { event ->
                                        if (event.key != Key.DirectionRight) return@onPreviewKeyEvent false
                                        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                                            confirmAll = false
                                            if (remove != item) remove = item else {
                                                store.forget(row.id)
                                                remove = null
                                                index = i.coerceAtMost((entries.size - 2).coerceAtLeast(0))
                                                history = result.copy(entries = entries - item)
                                            }
                                        }
                                        true
                                    },
                                detail = when {
                                    remove == item -> "再按右键移除这条进度"
                                    across -> "${clockTime(row.position)}    ·    ${item.folder.label}"
                                    else -> "上次看到    ${clockTime(row.position)}"
                                }) {
                                remove = null
                                confirmAll = false
                                if (across) checking = item else open(row.entry)
                            }
                        }
                    }
                }
            }
        }
    }
}
