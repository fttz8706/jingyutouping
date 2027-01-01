// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.theme.Apricot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Accessed only after a successful directory listing. Only an explicit load changes the live queue. */
@Composable
internal fun PlaylistPanel(
    folder: Folder, account: String, catalog: Catalog, queue: MovieQueue, profile: WatchProfile,
    close: () -> Unit, load: (MovieQueue) -> Unit
) {
    val context = LocalContext.current
    val store = remember(profile) { PlaylistStore(context.applicationContext, profile) }
    val scope = rememberCoroutineScope()
    var lists by remember { mutableStateOf<List<SavedPlaylist>?>(null) }
    var selected by remember { mutableStateOf<SavedPlaylist?>(null) }
    var highlight by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(folder, account) {
        lists = withContext(Dispatchers.IO) { store.list(folder, account) }
    }

    fun back() {
        if (writing) return
        error = null
        when {
            naming -> naming = false
            selected != null -> selected = null
            else -> close()
        }
    }
    fun update(write: () -> PlaylistResult, done: () -> Unit) {
        if (writing) return
        writing = true
        error = null
        scope.launch {
            val (result, latest) = withContext(Dispatchers.IO) {
                write() to store.list(folder, account)
            }
            lists = latest
            writing = false
            when (result) {
                PlaylistResult.SAVED -> done()
                PlaylistResult.INVALID -> error = "请输入 1 到 ${PlaylistStore.MAX_NAME} 个字符的片单名称"
                PlaylistResult.DUPLICATE -> error = "已有同名片单，请换个名称"
                PlaylistResult.FULL -> error = "本目录最多保存 ${PlaylistStore.MAX_LISTS} 个片单，请先删除旧片单"
                PlaylistResult.STALE, PlaylistResult.ERROR -> {
                    naming = false
                    selected = null
                    error = "片单已更改或保存失败，请重新选择"
                }
            }
        }
    }

    BackHandler { back() }
    val saved = lists
    val current = selected
    Column(Modifier.fillMaxSize().onPreviewKeyEvent { writing }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        error?.let { Text(it, color = Apricot, fontSize = 15.sp) }
        when {
            saved == null -> Note("正在读取片单…")
            naming -> PlaylistName(current?.name, ::back) { name ->
                update({
                    val next = current?.copy(name = name) ?: SavedPlaylist.fromQueue(name, queue, folder, account)
                    store.save(folder, account, next, current)
                }) {
                    highlight = name
                    naming = false
                    selected = null
                }
            }
            current == null -> PlaylistShelf(folder, saved, highlight, queue.entries.size,
                close = ::back, create = { error = null; naming = true }) {
                error = null
                highlight = it.name
                selected = it
            }
            else -> PlaylistDetail(current, folder, account, catalog, queue, ::back, load,
                rename = { naming = true },
                edit = { next ->
                    update({ store.save(folder, account, next, current) }) { selected = next }
                },
                delete = {
                    update({
                        if (store.delete(folder, account, current)) PlaylistResult.SAVED else PlaylistResult.ERROR
                    }) {
                        selected = null
                        highlight = null
                    }
                })
        }
    }
}

@Composable
private fun PlaylistShelf(
    folder: Folder, lists: List<SavedPlaylist>, highlight: String?, queueSize: Int,
    close: () -> Unit, create: () -> Unit, open: (SavedPlaylist) -> Unit
) {
    val first = remember { FocusRequester() }
    val index = lists.indexOfFirst { it.name == highlight }.coerceAtLeast(0)
    LaunchedEffect(Unit) { first.requestFocusUntilLanded() }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(34.dp)) {
        Column(Modifier.width(250.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ShelfHeading("我的片单", folder.label)
            if (queueSize > 0) CastButton("保存当前队列", Icons.Rounded.Star, Modifier.fillMaxWidth()
                .thenIf(lists.isEmpty()) { focusRequester(first) }, detail = "共 $queueSize 项", onClick = create)
            CastButton("返回", Icons.Rounded.ChevronRight, Modifier.fillMaxWidth()
                .thenIf(lists.isEmpty() && queueSize == 0) { focusRequester(first) }, onClick = close)
            Note("片单保存在这台电视上。用同一账号打开本目录就能再次载入。")
        }
        if (lists.isEmpty()) Note("还没有片单。先在列表按右键或在海报墙按菜单键加入队列，再来这里保存。")
        else LazyColumn(Modifier.weight(1f), state = rememberLazyListState(index),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(lists, key = { _, list -> list.name }) { i, list ->
                CastButton(list.name, Icons.Rounded.Movie, Modifier.fillMaxWidth()
                    .thenIf(i == index) { focusRequester(first) }, detail = "共 ${list.ids.size} 项") { open(list) }
            }
        }
    }
}

@Composable
private fun PlaylistName(previous: String?, cancel: () -> Unit, save: (String) -> Unit) {
    val input = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var name by remember { mutableStateOf(previous.orEmpty()) }
    fun submit() {
        keyboard?.hide()
        save(name.trim())
    }
    LaunchedEffect(Unit) { input.requestFocusUntilLanded() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 100.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ShelfHeading(if (previous == null) "保存当前队列" else "重命名片单", "最多 ${PlaylistStore.MAX_NAME} 个字符")
        OutlinedTextField(name, { value ->
            if (value.length <= PlaylistStore.MAX_NAME && value.none { it.isISOControl() }) name = value
        }, Modifier.fillMaxWidth().focusRequester(input), singleLine = true, label = { Text("片单名称") },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            CastButton("保存", Icons.Rounded.Check, onClick = ::submit)
            CastButton("取消", Icons.Rounded.Close, onClick = cancel)
        }
    }
}

private enum class PlaylistAction { ITEM, REPLACE, DELETE }

@Composable
private fun PlaylistDetail(
    playlist: SavedPlaylist, folder: Folder, account: String, catalog: Catalog, queue: MovieQueue,
    back: () -> Unit, load: (MovieQueue) -> Unit, rename: () -> Unit,
    edit: (SavedPlaylist) -> Unit, delete: () -> Unit
) {
    var resolved by remember(playlist) { mutableStateOf<List<Entry?>?>(null) }
    LaunchedEffect(playlist) {
        resolved = withContext(Dispatchers.Default) { playlist.resolve(catalog, folder, account) }
    }
    var focusedId by remember { mutableStateOf<String?>(null) }
    var action by remember(playlist) { mutableStateOf<PlaylistAction?>(null) }
    val first = remember { FocusRequester() }
    val rows = resolved
    if (rows == null) {
        Note("正在核对本目录的影片…")
        return
    }
    val playable = MovieQueue(rows.filterNotNull())
    val count = playable.entries.size
    val row = focusedId?.let { playlist.ids.indexOf(it).takeIf { index -> index >= 0 } }
    fun cancel() { action = null }
    BackHandler(action != null) { cancel() }
    LaunchedEffect(action, playlist) { first.requestFocusUntilLanded() }

    if (action != null) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            ShelfHeading("编辑片单", playlist.name)
            when {
                action == PlaylistAction.DELETE -> {
                    Note("删除这个片单？当前队列、观看进度和 Mac 上的文件都会保留。")
                    CastButton("确认删除", Icons.Rounded.Remove, onClick = delete)
                }
                action == PlaylistAction.REPLACE -> {
                    Note("用这 $count 部影片替换队列中的 ${queue.entries.size} 部影片？")
                    CastButton("确认替换", Icons.Rounded.Check) { load(playable) }
                }
                row != null -> {
                    val ids = playlist.ids
                    fun change(destination: Int?) {
                        val next = ids.toMutableList()
                        val id = next.removeAt(row)
                        if (destination != null) next.add(destination, id)
                        edit(playlist.copy(ids = next))
                    }
                    Text("第 ${row + 1} 项    ·    ${rows[row]?.name ?: "暂不可用"}",
                        color = Apricot, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (row > 0) CastButton("上移一位", Icons.Rounded.Tune) { change(row - 1) }
                    if (row < ids.lastIndex) CastButton("下移一位", Icons.Rounded.Tune) { change(row + 1) }
                    if (ids.size > 1) CastButton("移除此项", Icons.Rounded.Remove) { change(null) }
                    else Note("这是最后一项。如需移除，请返回并删除片单。")
                }
            }
            CastButton("取消", Icons.Rounded.Close, Modifier.focusRequester(first), onClick = ::cancel)
        }
        return
    }

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(34.dp)) {
        Column(Modifier.width(250.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ShelfHeading("片单详情", playlist.name)
            if (count > 0) CastButton("载入队列", Icons.Rounded.PlayArrow, Modifier.fillMaxWidth()
                .thenIf(row == null) { focusRequester(first) }, detail = "可用 $count / ${rows.size} 项") {
                if (queue.entries.isEmpty() || queue == playable) load(playable)
                else action = PlaylistAction.REPLACE
            }
            CastButton("重命名", Icons.Rounded.Tune, Modifier.fillMaxWidth()
                .thenIf(row == null && count == 0) { focusRequester(first) }, onClick = rename)
            CastButton("删除片单", Icons.Rounded.Remove, Modifier.fillMaxWidth()) { action = PlaylistAction.DELETE }
            CastButton("返回我的片单", Icons.Rounded.ChevronRight, Modifier.fillMaxWidth(), onClick = back)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Note(when {
                catalog.limited -> "目录过大，仅核对已读取的影片。未读到的项目会保留，载入时跳过。"
                count == 0 -> "暂无可用影片，请检查共享内容并刷新目录。"
                count < rows.size -> "文件缺失或版本已变。载入时跳过不可用项，原片单保留。"
                else -> "选中影片按确认键，可调整顺序或移除。修改会自动保存。"
            })
            LazyColumn(state = rememberLazyListState(row ?: 0), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(rows) { i, entry ->
                    CastButton(entry?.name ?: "第 ${i + 1} 项暂不可用", Icons.Rounded.Movie, Modifier.fillMaxWidth()
                        .thenIf(row == i) { focusRequester(first) }, detail = "第 ${i + 1} 项    ·    确认键编辑") {
                        focusedId = playlist.ids[i]
                        action = PlaylistAction.ITEM
                    }
                }
            }
        }
    }
}
