// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.library.CaptionFile
import io.github.jqssun.airplay.library.Entry
import io.github.jqssun.airplay.library.MovieDetails
import io.github.jqssun.airplay.library.clockTime
import io.github.jqssun.airplay.ui.theme.Apricot
import io.github.jqssun.airplay.ui.theme.Mist
import java.util.Locale
import kotlinx.coroutines.launch

internal fun movieSize(bytes: Long) = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1L.shl(20) -> "%.1f KiB".format(Locale.ROOT, bytes / 1024.0)
    bytes < 1L.shl(30) -> "%.1f MiB".format(Locale.ROOT, bytes / 1_048_576.0)
    else -> "%.2f GiB".format(Locale.ROOT, bytes / 1_073_741_824.0)
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.width(122.dp), color = Mist, fontSize = 16.sp)
        Text(value, Modifier.weight(1f), color = Color.White, fontSize = 16.sp)
    }
}

private fun LazyListScope.tracks(label: String, count: Int, empty: String, name: (Int) -> String) {
    if (count == 0) item { DetailLine(label, empty) }
    else items(count) { i -> DetailLine(if (count == 1) label else "$label ${i + 1}", name(i)) }
}

@Composable
internal fun MovieDetailsPanel(
    entry: Entry, sidecars: List<CaptionFile>, details: MovieDetails?, loading: Boolean,
    onPlay: () -> Unit, onClose: () -> Unit
) {
    val first = remember { FocusRequester() }
    val list = key(entry) { rememberLazyListState() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(entry) { first.requestFocusUntilLanded() }
    // Leave focus on the actions even when a long title or several tracks span multiple pages.
    Row(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        val direction = when (event.key) {
            Key.DirectionRight -> 1
            Key.DirectionLeft -> -1
            else -> return@onPreviewKeyEvent false
        }
        if (event.type == KeyEventType.KeyDown) {
            scope.launch { list.scrollBy(direction * list.layoutInfo.viewportSize.height * .75f) }
        }
        true
    }, horizontalArrangement = Arrangement.spacedBy(34.dp)) {
        Column(Modifier.width(240.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ShelfHeading("影片详情", "${entry.extension.uppercase()} 文件")
            CastButton("播放影片", Icons.Rounded.PlayArrow, Modifier.fillMaxWidth().focusRequester(first),
                onClick = onPlay)
            CastButton("返回", Icons.Rounded.ChevronRight, Modifier.fillMaxWidth(), onClick = onClose)
            if (loading) Note("正在读取媒体信息…")
            else if (details == null) Note("未能读取媒体信息，仍可尝试播放。")
            if (list.canScrollBackward || list.canScrollForward) Note("按左右键翻页")
        }
        val missing = if (loading) "读取中" else "未知"
        val resolution = if (details?.width != null && details.height != null) {
            "${details.width} × ${details.height}"
        } else missing
        val audio = details?.audio.orEmpty()
        val subtitles = details?.subtitles.orEmpty()
        LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text(entry.name, color = Apricot, fontSize = 21.sp) }
            item { DetailLine("大小", movieSize(entry.size)) }
            item { DetailLine("时长", details?.durationMs?.let(::clockTime) ?: missing) }
            item { DetailLine("分辨率", resolution) }
            item { DetailLine("视频编码", details?.videoCodec ?: missing) }
            tracks("音轨", audio.size, missing) { audio[it] }
            tracks("内嵌字幕", subtitles.size, missing) { subtitles[it] }
            tracks("外挂字幕", sidecars.size, "未发现") { sidecars[it].entry.name }
        }
    }
}
