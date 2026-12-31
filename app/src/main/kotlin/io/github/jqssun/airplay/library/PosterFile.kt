// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import java.util.Locale

internal const val POSTER_MAX_BYTES = 2 * 1024 * 1024
private val extensions = listOf("jpg", "jpeg", "png", "webp")
private val Entry.stem get() = name.substringBeforeLast('.')

/** Only directory entries are candidates. Never probe constructed paths or another folder. */
internal fun matchPosters(entries: List<Entry>, limited: Boolean): Map<Entry, Entry> {
    val images = entries.filter { !it.directory && it.size in 1L..POSTER_MAX_BYTES.toLong() && it.extension in extensions }
        .groupBy { it.stem.lowercase(Locale.ROOT) }
    if (images.isEmpty()) return emptyMap()
    val movies = entries.filter { it.isVideo }
    val names = movies.groupBy { it.stem.lowercase(Locale.ROOT) }

    fun find(stem: String, exactOnly: Boolean = false): Entry? {
        val files = images[stem.lowercase(Locale.ROOT)] ?: return null
        val matches = files.filter { it.stem == stem }.ifEmpty {
            if (exactOnly || files.any { it.stem != files.first().stem }) return null
            files
        }
        for (ext in extensions) {
            val candidates = matches.filter { it.extension == ext }
            if (candidates.isNotEmpty()) {
                return candidates.singleOrNull { it.name.endsWith(".$ext") } ?: candidates.singleOrNull()
            }
        }
        return null
    }

    // A partial listing cannot establish that a folder-wide image belongs to just one movie.
    val generic = if (!limited && movies.size == 1) find("poster") ?: find("folder") else null
    return buildMap {
        for (movie in movies) {
            val stem = movie.stem
            val key = stem.lowercase(Locale.ROOT)
            val exactOnly = names.getValue(key).any { it.stem != stem }
            // A separate movie called X-poster has first claim on X-poster.jpg.
            val poster = find(stem, exactOnly)
                ?: (if ("$key-poster" !in names) find("$stem-poster", exactOnly) else null)
                ?: generic
            if (poster != null) put(movie, poster)
        }
    }
}
