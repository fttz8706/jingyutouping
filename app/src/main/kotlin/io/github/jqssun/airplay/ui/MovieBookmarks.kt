// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.Player
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.renderer.MAX_MEDIA_MS
import io.github.jqssun.airplay.ui.theme.Apricot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// A bookmark is an exact time. A pending seek, unknown duration or EOF must not turn into a mark at zero.
private fun Player.acceptsBookmark(ms: Long) = playbackState == Player.STATE_READY &&
    isCurrentMediaItemSeekable && isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) &&
    ms in 0L..MAX_MEDIA_MS && ms < duration

internal fun Player.bookmarkPosition() = currentPosition.takeIf { acceptsBookmark(it) }

internal fun Player.seekToBookmark(positionMs: Long): Boolean {
    if (!acceptsBookmark(positionMs)) return false
    seekTo(positionMs)
    return true
}

private fun MovieBookmark.time() = clockTime(positionMs) + "." + (positionMs % 1000).toString().padStart(3, '0')

@Composable
internal fun MovieBookmarkOption(id: String, position: () -> Long?, seek: (Long) -> Boolean) {
    var open by remember(id) { mutableStateOf(false) }
    CastButton("影片书签", Icons.Rounded.Star, Modifier.fillMaxWidth(),
        detail = "记录当前位置，或跳转到已保存的片段") { open = true }
    if (open) key(id) { BookmarkDialog(id, position, seek) { open = false } }
}

private enum class BookmarkPage { LIST, DETAIL, RENAME, DELETE }

@Composable
private fun BookmarkDialog(id: String, position: () -> Long?, seek: (Long) -> Boolean, close: () -> Unit) {
    val context = LocalContext.current
    val store = remember { BookmarkStore(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var marks by remember { mutableStateOf<List<MovieBookmark>?>(null) }
    var page by remember { mutableStateOf(BookmarkPage.LIST) }
    var selected by remember { mutableStateOf<MovieBookmark?>(null) }
    var writing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(id) { marks = withContext(Dispatchers.IO) { store.list(id) } }

    fun show(next: BookmarkPage) {
        notice = null
        page = next
    }
    fun back() {
        if (writing) return
        when (page) {
            BookmarkPage.LIST -> close()
            BookmarkPage.DETAIL -> show(BookmarkPage.LIST)
            BookmarkPage.RENAME, BookmarkPage.DELETE -> show(BookmarkPage.DETAIL)
        }
    }

    fun update(focusMs: Long?, write: () -> BookmarkResult) {
        if (writing) return
        writing = true
        scope.launch {
            val (result, latest) = withContext(Dispatchers.IO) { write() to store.list(id) }
            writing = false
            marks = latest
            if (result == BookmarkResult.INVALID) {
                notice = "请填写 1 到 ${BookmarkStore.MAX_NAME} 个字符的名称"
                return@launch
            }
            selected = latest.find { it.positionMs == focusMs }
            page = BookmarkPage.LIST
            notice = when (result) {
                BookmarkResult.DUPLICATE -> "此位置已有书签"
                BookmarkResult.FULL -> "本片已存满 ${BookmarkStore.MAX_BOOKMARKS} 个书签，请先删除旧书签"
                BookmarkResult.STALE, BookmarkResult.ERROR -> "书签已变更或写入失败，请重新选择"
                else -> null
            }
        }
    }

    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        TelevisionFrame {
            val first = remember { FocusRequester() }
            val full = Modifier.fillMaxWidth()
            val mark = selected
            val rows = marks
            LaunchedEffect(page, mark, rows) {
                if (rows != null) first.requestFocusUntilLanded()
            }
            Column(Modifier.align(Alignment.Center).width(510.dp).heightIn(max = 484.dp)
                .onPreviewKeyEvent { writing }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(when (page) {
                    BookmarkPage.LIST -> "本片书签"
                    BookmarkPage.DETAIL -> "书签详情"
                    BookmarkPage.RENAME -> "重命名书签"
                    BookmarkPage.DELETE -> "删除这个书签？"
                }, color = Color.White, fontSize = 26.sp)
                notice?.let { Text(it, color = Apricot, fontSize = 15.sp) }
                if (rows == null) {
                    Note("正在读取书签…")
                } else if (page == BookmarkPage.LIST || mark == null) {
                    CastButton("添加当前位置", Icons.Rounded.Add,
                        full.thenIf(mark == null) { focusRequester(first) }) {
                        val ms = position()
                        if (ms == null) {
                            notice = "暂时无法添加书签，请等待影片就绪并确认支持跳转"
                        } else {
                            val number = (1..(rows.size + 1)).first { n -> rows.none { it.name == "书签 $n" } }
                            update(ms) { store.save(id, MovieBookmark(ms, "书签 $number")) }
                        }
                    }
                    if (rows.isEmpty()) Note("还没有书签。播放或暂停时都可以记录当前位置。")
                    else key(rows, mark?.positionMs) {
                        val index = rows.indexOf(mark).coerceAtLeast(0)
                        LazyColumn(Modifier.heightIn(max = 272.dp), state = rememberLazyListState(index),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            itemsIndexed(rows, key = { _, item -> item.positionMs }) { i, item ->
                                CastButton(item.name, Icons.Rounded.Star,
                                    full.thenIf(mark != null && i == index) { focusRequester(first) },
                                    detail = item.time()) {
                                    selected = item
                                    show(BookmarkPage.DETAIL)
                                }
                            }
                        }
                    }
                    CastButton("返回播放设置", Icons.Rounded.ChevronRight, full, onClick = ::back)
                } else {
                    Text("${mark.time()}    ·    ${mark.name}", color = Apricot, fontSize = 16.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    when (page) {
                        BookmarkPage.DETAIL -> {
                            CastButton("跳转到此处", Icons.Rounded.PlayArrow, full.focusRequester(first)) {
                                if (seek(mark.positionMs)) close()
                                else notice = "暂时无法跳转，请检查影片是否就绪或书签是否超出时长"
                            }
                            CastButton("重命名", Icons.Rounded.Tune, full) { show(BookmarkPage.RENAME) }
                            CastButton("删除书签", Icons.Rounded.Remove, full) { show(BookmarkPage.DELETE) }
                        }
                        BookmarkPage.RENAME -> RenameBookmark(mark.name, first) { name ->
                            update(mark.positionMs) { store.save(id, mark.copy(name = name), mark) }
                        }
                        BookmarkPage.DELETE -> {
                            Note("只删除这个时间点，保留本片的续播进度。")
                            CastButton("确认删除", Icons.Rounded.Remove, full) {
                                update(null) {
                                    if (store.delete(id, mark)) BookmarkResult.SAVED else BookmarkResult.ERROR
                                }
                            }
                        }
                        BookmarkPage.LIST -> Unit
                    }
                    CastButton("取消", Icons.Rounded.Close,
                        full.thenIf(page == BookmarkPage.DELETE) { focusRequester(first) }, onClick = ::back)
                }
            }
        }
    }
}

@Composable
private fun RenameBookmark(original: String, first: FocusRequester, save: (String) -> Unit) {
    var name by remember { mutableStateOf(original) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    fun submit() {
        keyboard?.hide()
        save(name)
    }
    OutlinedTextField(name, { value ->
        if (value.length <= BookmarkStore.MAX_NAME && value.none { it.isISOControl() }) name = value
    }, Modifier.fillMaxWidth().focusRequester(first).onPreviewKeyEvent {
        it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown && focus.moveFocus(FocusDirection.Down)
    }, label = { Text("书签名称") }, singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }))
    CastButton("保存", Icons.Rounded.Check, Modifier.fillMaxWidth(), onClick = ::submit)
}
