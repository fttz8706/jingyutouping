// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.theme.Apricot
import kotlinx.coroutines.*

private data class StorageStep(val id: String, val name: String, val index: Int)

@Composable
internal fun StorageScreen(ip: String, store: LibraryStore, leave: () -> Unit) {
    var backup by remember { mutableStateOf(false) }
    if (backup) {
        ProgressBackupScreen(store) { backup = false }
        return
    }
    val resolver = LocalContext.current.contentResolver
    var tree by remember { mutableStateOf<Uri?>(null) }
    var path by remember { mutableStateOf(emptyList<StorageStep>()) }
    var directory by remember { mutableStateOf<StorageDirectory?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var playback by remember { mutableStateOf<MoviePlayback?>(null) }
    var index by remember { mutableIntStateOf(0) }
    var speed by remember { mutableFloatStateOf(1f) }
    fun reset(hint: String?) {
        playback = null
        directory = null
        tree = null
        path = emptyList()
        index = 0
        message = hint
    }
    // The system picker stops this activity. Only release an already selected listing.
    LeaveWhenHidden { if (tree != null) reset(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data?.data != null &&
            data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0) {
            reset(null)
            tree = data.data
        } else reset("已取消或未授予读取权限，可以重新选择目录。")
    }
    val root = tree
    val listing = directory
    val active = playback
    val movie = active?.current
    fun back() {
        when {
            movie != null -> playback = null
            path.isNotEmpty() -> {
                index = path.last().index
                directory = null
                path = path.dropLast(1)
            }
            else -> leave()
        }
    }
    BackHandler { back() }
    LaunchedEffect(root, path) {
        if (root == null) return@LaunchedEffect
        val child = path.lastOrNull()?.id
        try {
            directory = runInterruptible(Dispatchers.IO) { StorageDirectory.list(resolver, root, child) }
        } catch (e: LibraryFailure) {
            ensureActive()
            reset(e.hint)
        }
    }
    if (listing != null) {
        LaunchedEffect(listing, movie) {
            while (true) {
                if (!runInterruptible(Dispatchers.IO) { listing.accessible(movie) }) {
                    reset(STORAGE_LOST)
                    break
                }
                delay(if (movie == null) 4000L else 1500L)
            }
        }
    }
    if (listing != null && movie != null) {
        val catalog = listing.catalog
        val next = catalog.next(movie)
        val remote = rememberMovieRemote(ip)
        MovieSleepEffect(active)
        key(movie) {
            val files = remember(listing) { listing.files(movie) }
            LibraryMovie(files, movie, store, next, catalog.sidecars(movie), remote,
                remember { MovieQueue() }, active, store.autoplay, speed, { speed = it }, ip,
                select = {}, onRefresh = { reset(STORAGE_LOST) }, onLogin = { reset(STORAGE_LOST) }) { advance ->
                if (playback === active && active.current === movie) {
                    val target = if (advance) next else null
                    active.change(movie, target)
                    if (target != null) index = catalog.items.indexOf(target)
                }
            }
        }
        return
    }

    Bay()
    Box(Modifier.fillMaxSize().background(Color(0xde07152a)).padding(40.dp)) {
        Column(Modifier.align(Alignment.Center).widthIn(max = 740.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("U 盘与移动硬盘", color = Color.White, fontSize = 28.sp)
            if (root == null) {
                val first = remember { FocusRequester() }
                LaunchedEffect(message) { first.requestFocusUntilLanded() }
                Note(message ?: "插入存储设备后，在系统文件选择器里打开影片所在的文件夹。仅本次浏览使用，退出后需要重新选择。")
                CastButton(if (message == null) "选择影片目录" else "重新选择目录", Icons.Rounded.Movie,
                    Modifier.fillMaxWidth().focusRequester(first)) {
                    try {
                        picker.launch(storagePicker())
                    } catch (_: ActivityNotFoundException) {
                        message = "电视未提供目录选择器，请安装支持目录选择的文件管理器，或返回使用家庭共享。"
                    } catch (_: SecurityException) {
                        message = "系统拒绝了目录选择，请检查文件管理器权限。"
                    }
                }
                CastButton("进度备份与恢复", Icons.Rounded.Refresh, Modifier.fillMaxWidth()) { backup = true }
                CastButton("返回", Icons.Rounded.Close, Modifier.fillMaxWidth(), onClick = leave)
            } else if (listing == null) {
                Note("正在读取目录，按返回键取消。")
            } else key(listing) {
                val items = listing.catalog.items
                val initial = index.coerceIn(0, items.lastIndex.coerceAtLeast(0))
                val scroll = rememberLazyListState(initial)
                val first = remember { FocusRequester() }
                LaunchedEffect(Unit) { first.requestFocusUntilLanded() }
                Text(path.lastOrNull()?.name ?: "已选目录", fontSize = 18.sp, color = Apricot,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (listing.catalog.limited) Note("仅检查前 2000 项，请选择较小的目录。")
                if (items.isEmpty()) Note("未找到支持的影片或子目录，请选择其他目录。")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CastButton("重新选择目录", Icons.Rounded.Refresh,
                        if (items.isEmpty()) Modifier.focusRequester(first) else Modifier) { reset(null) }
                    CastButton(if (path.isEmpty()) "返回" else "上一级", Icons.Rounded.Close, onClick = ::back)
                }
                LazyColumn(Modifier.weight(1f, fill = false), state = scroll,
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(items) { i, entry ->
                        val tracks = listing.catalog.sidecars(entry)
                        val detail = when {
                            entry.directory -> "打开文件夹"
                            tracks.isNotEmpty() -> "播放影片 · ${tracks.size} 份外挂字幕"
                            else -> "播放影片"
                        }
                        CastButton(entry.name, if (entry.directory) Icons.Rounded.ChevronRight else Icons.Rounded.PlayArrow,
                            Modifier.fillMaxWidth().then(if (i == initial) Modifier.focusRequester(first) else Modifier),
                            detail = detail) {
                            if (entry.directory) {
                                path = path + StorageStep(listing.child(entry), entry.name, i)
                                directory = null
                                index = 0
                            } else {
                                index = i
                                playback = MoviePlayback(entry, SystemClock::elapsedRealtime)
                            }
                        }
                    }
                }
            }
        }
    }
}
