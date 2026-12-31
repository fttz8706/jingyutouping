// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

/** A group is only a browser row. Only real entries have SMB paths, progress and queue membership. */
internal sealed interface LibraryItem { val name: String }

internal class SeriesGroup(
    override val name: String,
    val files: List<Entry>,
    val seasons: Int,
    val episodes: Int
) : LibraryItem

/** Derived once per listing. Never merge titles across folders, or remove years or edition names. */
internal class SeriesIndex(items: List<Entry>, limited: Boolean) {
    private val names = mutableMapOf<Entry, EpisodeName>()
    private val membership = mutableMapOf<Entry, SeriesGroup>()
    private val following = mutableMapOf<Entry, Entry>()
    val root: List<LibraryItem>
    val hasGroups get() = membership.isNotEmpty()

    init {
        if (!limited) {
            for (file in items) episodeName(file)?.let { names[file] = it }
            for ((title, files) in names.keys.groupBy { names.getValue(it).title }) {
                // Stable sort retains natural filename order for all versions of a single episode.
                val ordered = files.sortedWith(compareBy(
                    { names.getValue(it).special }, { names.getValue(it).season }, { names.getValue(it).episode }
                ))
                val regular = ordered.groupBy { names.getValue(it) }.filterKeys { !it.special }
                if (regular.size < 2) continue
                val group = SeriesGroup(title, ordered, regular.keys.map { it.season }.distinct().size, regular.size)
                for (file in files) membership[file] = group

                // Never pick an edition or jump over an ambiguous episode to find another.
                regular.entries.zipWithNext { (a, from), (b, to) ->
                    val sameSeason = a.season == b.season
                    val premiere = b.season == a.season + 1 && b.episode == 1
                    if ((sameSeason || premiere) && from.size == 1 && to.size == 1) {
                        following[from.single()] = to.single()
                    }
                }
            }
        }
        root = if (!hasGroups) items else buildList {
            val shown = mutableSetOf<SeriesGroup>()
            for (entry in items) {
                val group = membership[entry]
                if (group == null) add(entry) else if (shown.add(group)) add(group)
            }
        }
    }

    fun group(file: Entry) = membership[file]
    fun episode(file: Entry) = names[file]

    /** A recognized episode, including a standalone special, is a boundary for ordinary films. */
    fun next(file: Entry, adjacent: Entry?): Entry? =
        if (file in names) following[file] else adjacent?.takeUnless { it in names }
}
