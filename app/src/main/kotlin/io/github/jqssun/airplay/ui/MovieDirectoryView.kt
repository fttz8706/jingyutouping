// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.text.format.DateFormat
import androidx.compose.runtime.*
import io.github.jqssun.airplay.library.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal fun MovieDirectory.summary(group: SeriesGroup) =
    if (filter == MovieFilter.ALL) group.summary
    else "匹配 ${episodes(group).size} / ${group.files.size} 个文件"

/** Show the actual file value used for sorting, including the leading episode of a group. */
internal fun MovieDirectory.sortDetail(item: LibraryItem): String? {
    if (order == MovieOrder.NAME || order == MovieOrder.NAME_DESC) return null
    val file = when (item) {
        is Entry -> item.takeIf { it.isVideo }
        is SeriesGroup -> episodes(item).firstOrNull()
    } ?: return null
    return when (order) {
        MovieOrder.NEWEST, MovieOrder.OLDEST ->
            modificationMillis(file.modified)?.let { DateFormat.format("yyyy-MM-dd HH:mm", it).toString() } ?: "修改时间未知"
        else -> movieSize(file.size)
    }
}

// Created per login and folder. Retain names, never an old listing or its file handles.
internal class DirectoryCursor {
    var filesOnly by mutableStateOf(false)
    var order by mutableStateOf(MovieOrder.NAME)
        private set
    var filter by mutableStateOf(MovieFilter.ALL)
        private set

    private data class Position(val name: String, val group: Boolean) {
        fun resolve(catalog: Catalog): LibraryItem? = if (group) {
            catalog.series.root.firstOrNull { it is SeriesGroup && it.name == name }
        } else catalog.items.firstOrNull { it.name == name }
    }

    private var current: Position? = null
    private var beforeFilter: Position? = null
    val file get() = current?.takeUnless { it.group }?.name

    fun focus(item: LibraryItem) {
        current = Position(item.name, item is SeriesGroup)
    }

    fun selected(catalog: Catalog, selection: String?): LibraryItem? =
        (selection?.let { Position(it, false) } ?: current)?.resolve(catalog)

    fun apply(catalog: Catalog, order: MovieOrder, filter: MovieFilter): LibraryItem? {
        // Moving to the first match must not overwrite the position restored by Clear.
        if (this.filter == MovieFilter.ALL && filter != MovieFilter.ALL) beforeFilter = current
        if (this.filter != MovieFilter.ALL && filter == MovieFilter.ALL) {
            beforeFilter?.takeIf { it.resolve(catalog) != null }?.let { current = it }
            beforeFilter = null
        }
        this.order = order
        this.filter = filter
        return current?.resolve(catalog)
    }
}

/** Rebuild on return from playback so a newly finished film leaves the unfinished view. */
@Composable
internal fun rememberMovieDirectory(
    catalog: Catalog, order: MovieOrder, filter: MovieFilter, progress: (Entry) -> Pair<Long, Boolean>
): MovieDirectory? {
    if (order == MovieOrder.NAME && filter == MovieFilter.ALL) {
        return remember(catalog) { MovieDirectory(catalog) }
    }
    var directory by remember(catalog, order, filter, progress) { mutableStateOf<MovieDirectory?>(null) }
    LaunchedEffect(catalog, order, filter, progress) {
        directory = withContext(Dispatchers.Default) {
            MovieDirectory(catalog, order, filter) { file ->
                ensureActive()
                progress(file)
            }
        }
    }
    return directory
}
