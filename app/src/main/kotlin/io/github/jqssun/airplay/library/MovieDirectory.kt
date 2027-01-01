// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

internal enum class MovieOrder { NAME, NAME_DESC, NEWEST, OLDEST, LARGEST, SMALLEST }
internal enum class MovieFilter { ALL, WATCHED, UNFINISHED }

/** A display-only view. Playback and recommendations still use the original catalog and queue. */
internal class MovieDirectory(
    catalog: Catalog, val order: MovieOrder = MovieOrder.NAME, val filter: MovieFilter = MovieFilter.ALL,
    progress: (Entry) -> Pair<Long, Boolean> = { 0L to false }
) {
    val files: List<Entry>
    val root: List<LibraryItem>
    private val groups: Map<SeriesGroup, List<Entry>>?

    init {
        val entries = if (filter == MovieFilter.ALL) catalog.items else catalog.items.filter { file ->
            if (file.directory) return@filter true
            val (position, watched) = progress(file)
            if (filter == MovieFilter.WATCHED) watched else !watched && position > 0L
        }
        // Sorts are stable, so ties keep the catalog's natural filename order.
        val foldersFirst = compareByDescending<Entry> { it.directory }
        files = when (order) {
            MovieOrder.NAME -> entries
            MovieOrder.NAME_DESC -> entries.reverseNames()
            MovieOrder.NEWEST -> entries.sortedWith(foldersFirst.thenByDescending { it.modified })
            MovieOrder.OLDEST -> entries.sortedWith(foldersFirst.thenBy { it.modified })
            MovieOrder.LARGEST -> entries.sortedWith(foldersFirst.thenByDescending { it.size })
            MovieOrder.SMALLEST -> entries.sortedWith(foldersFirst.thenBy { it.size })
        }
        val series = catalog.series
        when {
            !series.hasGroups -> {
                root = files
                groups = emptyMap()
            }
            order == MovieOrder.NAME && filter == MovieFilter.ALL -> {
                root = series.root
                groups = null
            }
            order == MovieOrder.NAME || order == MovieOrder.NAME_DESC -> {
                // Grouped names follow season and episode numbers, even for mixed naming styles.
                val visible = entries.toHashSet()
                val matches = mutableMapOf<SeriesGroup, List<Entry>>()
                val rows = series.root.filter { item ->
                    when (item) {
                        is Entry -> item in visible
                        is SeriesGroup -> {
                            val episodes = item.files.filter { it in visible }
                            matches[item] = if (order == MovieOrder.NAME) episodes else episodes.asReversed()
                            episodes.isNotEmpty()
                        }
                    }
                }
                root = if (order == MovieOrder.NAME) rows else rows.reverseNames()
                groups = matches
            }
            else -> {
                // The first matching file in display order determines the group's position.
                val matches = mutableMapOf<SeriesGroup, MutableList<Entry>>()
                root = buildList {
                    for (file in files) {
                        val group = series.group(file)
                        if (group == null) add(file)
                        else matches.getOrPut(group) {
                            add(group)
                            mutableListOf()
                        }.add(file)
                    }
                }
                groups = matches
            }
        }
    }

    fun episodes(group: SeriesGroup): List<Entry> =
        if (groups == null) group.files else groups[group].orEmpty()

    private fun <T : LibraryItem> List<T>.reverseNames(): List<T> {
        val (folders, movies) = partition { it is Entry && it.directory }
        return folders.asReversed() + movies.asReversed()
    }
}
