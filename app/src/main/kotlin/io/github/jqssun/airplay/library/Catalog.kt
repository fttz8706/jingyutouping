// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

/** User-provided locations are limited to home LAN shares. Never accept SMB URLs or credentials here. */
internal data class Folder(val host: String, val components: List<String>) {
    val share get() = components.first()
    val path get() = components.drop(1).joinToString("\\")
    val label get() = components.joinToString("/")
    fun child(name: String) = Folder(host, components + name)
    fun parent() = if (components.size == 1) null else Folder(host, components.dropLast(1))

    init {
        require(isPrivateIp(host)) { "请输入 Mac 的局域网 IPv4 地址，例如 192.168.1.20" }
        require(components.size in 1..32 && components.all(::validName) && label.length <= 1024) {
            "请输入共享名称，可用 / 分隔子目录，例如 家庭视频/旅行"
        }
    }

    companion object {
        fun parse(host: String, folder: String) = Folder(host.trim(), folder.trim().split('/'))

        fun isPrivateIp(ip: String): Boolean {
            val parts = ip.split('.')
            if (parts.size != 4) return false
            val bytes = parts.map {
                val n = it.toIntOrNull() ?: return false
                if (n !in 0..255 || it != n.toString()) return false
                n
            }
            return bytes[0] == 10 || (bytes[0] == 172 && bytes[1] in 16..31) ||
                (bytes[0] == 192 && bytes[1] == 168)
        }
    }
}

internal fun validName(name: String) = name.length in 1..255 && name.isNotBlank() &&
    !name.startsWith('.') && !name.endsWith('.') && !name.endsWith(' ') &&
    name.none { it.isISOControl() || it in "\\/:*?\"<>|@" }

internal data class Entry(override val name: String, val directory: Boolean, val size: Long, val modified: Long) : LibraryItem {
    init { require(validName(name) && size >= 0L) }
    val extension get() = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val isVideo get() = !directory && size > 0 && extension in VIDEO
    fun remotePath(folder: Folder) = listOf(folder.path, name).filter(String::isNotEmpty).joinToString("\\")
    fun identity(folder: Folder, account: String): String {
        val input = listOf(folder.host, folder.label, account, name, size, modified).joinToString("\u0000")
        return MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
            .joinToString("") { it.toInt().and(255).toString(16).padStart(2, '0') }
    }

    private companion object { val VIDEO = setOf("mp4", "m4v", "mov", "mkv", "webm") }
}

// Compare digit runs by significant length, even if an episode number exceeds Long.MAX_VALUE.
internal fun episodeOrder(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        if (a[i] in '0'..'9' && b[j] in '0'..'9') {
            val left = i
            val right = j
            while (i < a.length && a[i] in '0'..'9') i++
            while (j < b.length && b[j] in '0'..'9') j++
            val x = a.substring(left, i).trimStart('0')
            val y = b.substring(right, j).trimStart('0')
            val cmp = if (x.length != y.length) x.length.compareTo(y.length) else x.compareTo(y)
            if (cmp != 0) return cmp
        } else {
            val cmp = a[i++].lowercaseChar().compareTo(b[j++].lowercaseChar())
            if (cmp != 0) return cmp
        }
    }
    val cmp = (a.length - i).compareTo(b.length - j)
    return if (cmp == 0) a.compareTo(b) else cmp
}

/** Resolve only entries in this listing. A movie called Trip.en owns Trip.en.ass ahead of Trip. */
private fun matchCaptions(entries: List<Entry>): Map<Entry, List<CaptionFile>> {
    val files = entries.filter {
        !it.directory && it.size in 1L..Subtitles.MAX_BYTES.toLong() && SubtitleFormat.forExtension(it.extension) != null
    }
    if (files.isEmpty()) return emptyMap()
    val movies = entries.filter { it.isVideo }.groupBy { it.name.substringBeforeLast('.') }
    val titles = movies.keys.groupBy { it.lowercase(Locale.ROOT) }
    val matches = mutableMapOf<String, MutableList<CaptionFile>>()
    for (file in files) {
        val stem = file.name.substringBeforeLast('.')
        val plain = stem.lowercase(Locale.ROOT) in titles
        val base = if (plain) stem else stem.substringBeforeLast('.', "")
        val title = if (base in movies) base else titles[base.lowercase(Locale.ROOT)]?.singleOrNull() ?: continue
        val language = if (plain) null else {
            val tag = stem.substringAfterLast('.')
            if (tag.endsWith('-') || tag.endsWith('_')) continue
            languageTag(tag) ?: continue
        }
        matches.getOrPut(title) { mutableListOf() } += CaptionFile(file, language)
    }
    return buildMap {
        for ((title, candidates) in matches) {
            // Only collapse names differing by case. Distinct language aliases may be different translations.
            val ordered = candidates.groupBy { it.entry.name.lowercase(Locale.ROOT) }.values.mapNotNull { variants ->
                variants.singleOrNull() ?: variants.singleOrNull {
                    val suffix = it.language?.let { tag -> ".$tag" }.orEmpty()
                    it.entry.name == "$title$suffix.${it.format.extension}"
                } ?: variants.singleOrNull { it.entry.name.startsWith("$title.") }
            }.sortedWith(compareBy({ it.language }, { it.format }, { it.entry.name }))
            if (ordered.isNotEmpty()) for (movie in movies.getValue(title)) put(movie, ordered)
        }
    }
}

internal class Catalog(entries: List<Entry>, val limited: Boolean = false) {
    private val posters = matchPosters(entries, limited)
    fun poster(movie: Entry): Entry? = posters[movie]
    internal fun containsPoster(entry: Entry) = posters.values.any { it === entry }

    private val captions = matchCaptions(entries)
    fun sidecars(movie: Entry) = captions[movie].orEmpty()
    fun sidecar(movie: Entry) = sidecars(movie).firstOrNull { it.language == null }?.entry
    internal fun containsCaption(entry: Entry) = captions.values.any { files -> files.any { it.entry === entry } }

    val items = entries.filter { it.directory || it.isVideo }.sortedWith { a, b ->
        if (a.directory != b.directory) b.directory.compareTo(a.directory)
        else episodeOrder(a.name, b.name)
    }
    val series = SeriesIndex(items, limited)

    fun next(current: Entry): Entry? {
        val index = items.indexOf(current)
        if (limited || index < 0 || !current.isVideo) return null
        return series.next(current, items.getOrNull(index + 1))
    }
}

internal fun resumePoint(position: Long, duration: Long): Long {
    if (position < 5_000 || duration <= 0 || position >= duration) return 0
    val credits = (duration / 20).coerceIn(2_000, 30_000)
    return if (duration - position <= credits) 0 else position
}

internal fun clockTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60)
    else "%02d:%02d".format(Locale.ROOT, s / 60, s % 60)
}

internal enum class LibraryAction { RETRY, REFRESH, LOGIN }
internal class LibraryFailure(
    val hint: String, val retryable: Boolean = false, val action: LibraryAction = LibraryAction.RETRY
) : IOException(hint)

/** Transient, ordered membership. A refreshed file is only kept if its metadata still matches. */
internal data class MovieQueue(val entries: List<Entry> = emptyList()) {
    fun toggle(entry: Entry): MovieQueue = when {
        !entry.isVideo -> this
        entry in entries -> MovieQueue(entries - entry)
        entries.size >= MAX -> this
        else -> MovieQueue(entries + entry)
    }

    fun move(entry: Entry, destination: Int): MovieQueue {
        if (entry !in entries || destination !in entries.indices) return this
        return MovieQueue(entries.toMutableList().apply { remove(entry); add(destination, entry) })
    }

    fun reconcile(catalog: Catalog): MovieQueue = MovieQueue(entries.filter { it in catalog.items })

    fun next(entry: Entry, catalog: Catalog): Entry? {
        val i = entries.indexOf(entry)
        return if (i < 0) catalog.next(entry) else entries.getOrNull(i + 1)
    }

    companion object { const val MAX = 100 }
}
