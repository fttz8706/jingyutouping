// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.library.Catalog
import io.github.jqssun.airplay.library.Entry
import io.github.jqssun.airplay.library.MovieDirectory
import io.github.jqssun.airplay.library.MovieFilter
import io.github.jqssun.airplay.library.MovieSearch
import io.github.jqssun.airplay.ui.theme.Apricot
import io.github.jqssun.airplay.ui.theme.Mist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A detour to details keeps the query and index. Leaving search drops both. */
internal class MovieSearchCursor(directory: MovieDirectory) {
    val search = MovieSearch(directory.files)
    val scope = if (directory.filter == MovieFilter.ALL) "本目录" else "本目录 · ${directory.filter.label}"
    var query by mutableStateOf("")
    var selected: Entry? = null
}

@Composable
internal fun MovieSearchPanel(
    catalog: Catalog, notice: String?, cursor: MovieSearchCursor, close: () -> Unit,
    showResults: @Composable (List<Entry>, FocusRequester, Int) -> Unit
) {
    val input = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val query = cursor.query
    // Invalidate the previous list immediately, including while a fast second query is pending.
    var matches by remember(query) { mutableStateOf<List<Entry>?>(null) }
    var submitted by remember { mutableStateOf(cursor.selected != null) }
    LaunchedEffect(Unit) { if (cursor.selected == null) input.requestFocusUntilLanded() }
    LaunchedEffect(query) {
        if (query.isNotBlank() && cursor.selected == null) delay(150)
        matches = withContext(Dispatchers.Default) { cursor.search.matches(query) }
    }
    val results = matches
    LaunchedEffect(submitted, results) {
        if (!submitted || results == null) return@LaunchedEffect
        if (results.isNotEmpty()) first.requestFocusUntilLanded()
        submitted = false
    }
    fun submit() {
        keyboard?.hide()
        submitted = true
    }
    BackHandler(onBack = close)
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(query, { value ->
                if (value != query && value.length <= 255) {
                    submitted = false
                    cursor.selected = null
                    cursor.query = value
                }
            },
                Modifier.weight(1f).focusRequester(input).onPreviewKeyEvent {
                    if (it.key != Key.DirectionDown || it.type != KeyEventType.KeyDown) false
                    else { submit(); true }
                },
                label = { Text("片名、集号或拼音首字母") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }))
            CastButton("清空并返回", Icons.Rounded.Close, onClick = close)
        }
        if (catalog.limited) Text("目录过大，只搜索已读取的影片，默认连播已暂停。", color = Apricot, fontSize = 15.sp)
        Text(when {
            results == null -> "正在筛选本目录影片…"
            results.isEmpty() -> if (query.isBlank()) "${cursor.scope}没有可搜索的影片" else "没有匹配的影片"
            else -> notice ?: "${cursor.scope}  ${results.size} 部    ·    下键选择    ·    确认键播放    ·    右键加入或移出队列"
        }, color = Mist, fontSize = 15.sp)
        if (!results.isNullOrEmpty()) key(query) {
            val index = remember(results) { results.indexOfFirst { it == cursor.selected }.coerceAtLeast(0) }
            showResults(results, first, index)
        }
    }
}
