// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import io.github.jqssun.airplay.library.Entry
import io.github.jqssun.airplay.library.Folder
import io.github.jqssun.airplay.library.MovieQueue
import io.github.jqssun.airplay.library.NewMovie
import kotlinx.coroutines.delay

// SMB FILETIME counts 100 ns ticks from 1601. Ignore unset and out-of-range values.
internal fun modificationMillis(ticks: Long): Long? =
    (ticks / 10_000 - 11_644_473_600_000L).takeIf { it in 0..253_402_300_799_999L }

private fun NewMovie.timeDetail(): String {
    fun stamp(millis: Long) = DateFormat.format("yyyy-MM-dd HH:mm", millis)
    val modified = modificationMillis(entry.modified)?.let(::stamp) ?: "未知"
    return "首次发现  ${stamp(discoveredAt)}    ·    文件修改  $modified"
}

@Composable
internal fun NewMoviePanel(
    folder: Folder, rows: List<NewMovie>?, limited: Boolean, changed: Boolean,
    queue: MovieQueue, selection: String?, onQueue: (MovieQueue) -> Unit,
    onRefresh: () -> Unit, onClose: () -> Unit, onOpen: (Entry) -> Unit
) {
    val entries = if (limited) emptyList() else rows.orEmpty()
    val index = remember(entries, selection) { entries.indexOfFirst { it.entry.name == selection }.coerceAtLeast(0) }
    val first = remember { FocusRequester() }
    val list = rememberLazyListState()
    var notice by remember(folder, entries) { mutableStateOf<String?>(null) }
    LaunchedEffect(folder, entries, index) {
        if (entries.isNotEmpty()) list.scrollToItem(index)
        first.requestFocusUntilLanded()
    }
    LaunchedEffect(notice) {
        if (notice != null) { delay(2200); notice = null }
    }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(34.dp)) {
        Column(Modifier.width(250.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ShelfHeading("新增影片", folder.label)
            Note("只看当前账户在本目录近 30 天发现的影片，最新的排在前面，最多显示 100 部。")
            CastButton("刷新新增", Icons.Rounded.Refresh, Modifier.fillMaxWidth()
                .thenIf(entries.isEmpty()) { focusRequester(first) }, onClick = onRefresh)
            CastButton("返回目录", Icons.Rounded.ChevronRight, Modifier.fillMaxWidth(), onClick = onClose)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (changed) Note("影片已变更或移除，请重新选片。")
            when {
                limited -> Note("目录不完整，无法判断新增影片。请拆分目录后重试。")
                rows == null -> Note("本地记录不可用，请稍后刷新。")
                entries.isEmpty() -> Note("暂无新增影片。首次完整读取只记录已有影片，添加影片后请刷新。")
                else -> Note(notice ?: "${entries.size} 部    ·    确认键播放    ·    右键加入或移出队列")
            }
            LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(entries) { i, row ->
                    val file = row.entry
                    val position = queue.entries.indexOf(file)
                    CastButton(file.name, Icons.Rounded.PlayArrow,
                        Modifier.fillMaxWidth().thenIf(i == index) { focusRequester(first) }
                            .onPreviewKeyEvent { event ->
                                if (event.key != Key.DirectionRight) return@onPreviewKeyEvent false
                                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                                    val updated = queue.toggle(file)
                                    if (updated == queue) notice = "队列已满，最多 ${MovieQueue.MAX} 部"
                                    else {
                                        notice = if (position < 0) "已加入队列" else "已移出队列"
                                        onQueue(updated)
                                    }
                                }
                                true
                            },
                        detail = remember(row) { row.timeDetail() },
                        trailing = if (position >= 0) "队列 ${position + 1}" else null
                    ) { onOpen(file) }
                }
            }
        }
    }
}
