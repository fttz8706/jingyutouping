// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.library.Entry
import io.github.jqssun.airplay.library.LibraryItem
import io.github.jqssun.airplay.library.MovieDirectory
import io.github.jqssun.airplay.library.MovieQueue
import io.github.jqssun.airplay.library.SeriesGroup
import io.github.jqssun.airplay.library.SeriesIndex
import io.github.jqssun.airplay.library.clockTime
import io.github.jqssun.airplay.ui.theme.Apricot
import io.github.jqssun.airplay.ui.theme.Ink
import io.github.jqssun.airplay.ui.theme.Mist

private const val POSTER_COLUMNS = 4

@Composable
internal fun PosterGrid(
    entries: List<LibraryItem>, initialIndex: Int, target: FocusRequester,
    queue: MovieQueue, suggested: Entry?, progress: (Entry) -> Pair<Long, Boolean>,
    series: SeriesIndex, directory: MovieDirectory,
    image: @Composable (LibraryItem) -> Bitmap?, onFocus: (Int) -> Unit,
    onOpen: (LibraryItem) -> Unit, onToggle: (Entry) -> Unit, onDetails: ((Entry) -> Unit)?
) {
    val scroll = rememberLazyGridState(initialFirstVisibleItemIndex = initialIndex)
    // A row beyond the viewport may not exist yet. Materialize it before moving focus
    // so the platform's spatial search cannot move sideways into the tools column.
    val nextCard = remember { FocusRequester() }
    var destination by remember { mutableIntStateOf(-1) }
    LaunchedEffect(destination) {
        val index = destination
        if (index < 0) return@LaunchedEffect
        if (scroll.layoutInfo.visibleItemsInfo.none { it.index == index }) {
            val row = index - index % POSTER_COLUMNS
            val first = if (row > scroll.firstVisibleItemIndex) row - POSTER_COLUMNS else row
            scroll.scrollToItem(first.coerceAtLeast(0))
        }
        nextCard.requestFocusUntilLanded()
        destination = -1
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(POSTER_COLUMNS), state = scroll, modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        itemsIndexed(entries) { index, item ->
            key(item) {
                var focused by remember { mutableStateOf(false) }
                val file = item as? Entry
                val (saved, finished) = remember(progress, item) {
                    if (file?.isVideo == true) progress(file) else 0L to false
                }
                val position = if (file == null) -1 else queue.entries.indexOf(file)
                val shape = RoundedCornerShape(12.dp)
                Box(Modifier.fillMaxWidth().aspectRatio(.70f)
                    .thenIf(index == initialIndex) { focusRequester(target) }
                    .thenIf(index == destination) { focusRequester(nextCard) }
                    .onFocusChanged {
                        focused = it.isFocused
                        if (focused) onFocus(index)
                    }
                    .movieDetailsKeys(file, onDetails)
                    .onPreviewKeyEvent { event ->
                        if (event.key == Key.DirectionUp || event.key == Key.DirectionDown) {
                            if (event.type == KeyEventType.KeyDown) {
                                val row = index / POSTER_COLUMNS
                                if (event.key == Key.DirectionUp && row > 0) destination = index - POSTER_COLUMNS
                                if (event.key == Key.DirectionDown && row < entries.lastIndex / POSTER_COLUMNS)
                                    destination = minOf(index + POSTER_COLUMNS, entries.lastIndex)
                            }
                            return@onPreviewKeyEvent true
                        }
                        if (file?.isVideo != true || event.key != Key.Menu) return@onPreviewKeyEvent false
                        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) onToggle(file)
                        true
                    }
                    .clip(shape)
                    .border(if (focused) 3.dp else 1.dp, if (focused) Apricot else Color(0x26ffffff), shape)
                    .clickable { onOpen(item) }
                ) {
                    val poster = if (file?.directory == true) null else image(item)
                    if (poster == null) PosterPlaceholder(file?.directory == true, item is SeriesGroup)
                    else Image(remember(poster) { poster.asImageBitmap() }, null,
                        Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                    val badge = when {
                        item is SeriesGroup -> "选集"
                        position >= 0 -> "队列 ${position + 1}"
                        else -> null
                    }
                    if (badge != null) Text(badge, modifier = Modifier.padding(8.dp)
                        .background(Apricot, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                        color = Ink, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()
                        .background(Brush.verticalGradient(0f to Color.Transparent, .42f to Color(0xda071326), 1f to Ink))
                        .padding(start = 9.dp, end = 9.dp, top = 36.dp, bottom = 9.dp)) {
                        Text(item.name, color = Color.White, fontSize = 14.sp, lineHeight = 17.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        remember(directory, item) { directory.sortDetail(item) }?.let {
                            Text(it, fontSize = 11.sp, color = Mist, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            val detail = when (item) {
                                is SeriesGroup -> directory.summary(item)
                                is Entry -> when {
                                    item.directory -> "文件夹"
                                    item == suggested -> "推荐下一集"
                                    finished -> "已看完"
                                    saved > 0 -> "继续观看"
                                    else -> series.episode(item)?.label ?: item.extension.uppercase()
                                }
                            }
                            Text(detail, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (item == suggested || saved > 0) Apricot else Mist)
                            if (saved > 0) Text(clockTime(saved), fontSize = 11.sp, color = Mist)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PosterPlaceholder(directory: Boolean, series: Boolean) {
    val tint = if (directory) Color(0xff71514b) else Color(0xff315879)
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(tint, Ink))).padding(bottom = 30.dp),
        contentAlignment = Alignment.Center) {
        if (directory) {
            Box(Modifier.size(48.dp, 38.dp)) {
                Box(Modifier.size(22.dp, 12.dp).background(Apricot, RoundedCornerShape(4.dp)))
                Box(Modifier.align(Alignment.BottomCenter).size(48.dp, 33.dp)
                    .background(Apricot, RoundedCornerShape(4.dp)))
                Box(Modifier.align(Alignment.BottomCenter).size(48.dp, 26.dp)
                    .background(Color(0xffffddbe), RoundedCornerShape(4.dp)))
            }
        } else if (series) {
            Icon(Icons.AutoMirrored.Rounded.List, null, Modifier.size(44.dp), tint = Mist)
        } else {
            Icon(Icons.Rounded.Movie, "暂无海报", Modifier.size(44.dp), tint = Mist)
        }
    }
}
