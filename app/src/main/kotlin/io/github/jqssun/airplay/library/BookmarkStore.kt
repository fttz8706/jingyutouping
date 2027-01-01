// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import android.content.Context

internal data class MovieBookmark(val positionMs: Long, val name: String)

internal enum class BookmarkResult { SAVED, INVALID, DUPLICATE, FULL, STALE, ERROR }

/** The caller supplies Entry.identity for the current movie. Bookmarks outlive resume records. */
internal class BookmarkStore(context: Context, profile: WatchProfile = WatchProfile.DEFAULT) {
    private val prefs = context.getSharedPreferences(profile.storageName(PREFS), Context.MODE_PRIVATE)

    private fun cleanName(name: String): String? {
        if (name.any { it.isISOControl() }) return null
        return name.trim().takeIf { it.length in 1..MAX_NAME }
    }

    private fun prefix(id: String) = "v1/$id/"

    fun list(id: String): List<MovieBookmark> {
        if (!ID.matches(id)) return emptyList()
        val prefix = prefix(id)
        return prefs.all.mapNotNull { (key, value) ->
            if (!key.startsWith(prefix) || value !is String || cleanName(value) != value) return@mapNotNull null
            val position = key.removePrefix(prefix).toLongOrNull() ?: return@mapNotNull null
            if (position < 0 || key != prefix + position) return@mapNotNull null
            MovieBookmark(position, value)
        }.sortedBy { it.positionMs }
    }

    // Serialize edits across instances so an old menu cannot overwrite a concurrent rename.
    fun save(
        id: String, bookmark: MovieBookmark, previous: MovieBookmark? = null
    ): BookmarkResult = synchronized(lock) {
        if (!ID.matches(id) || bookmark.positionMs < 0) return BookmarkResult.INVALID
        val name = cleanName(bookmark.name) ?: return BookmarkResult.INVALID
        val key = prefix(id) + bookmark.positionMs
        if (previous == null) {
            if (prefs.contains(key)) return BookmarkResult.DUPLICATE
            if (list(id).size >= MAX_BOOKMARKS) return BookmarkResult.FULL
        } else {
            if (previous.positionMs != bookmark.positionMs) return BookmarkResult.INVALID
            if (cleanName(previous.name) != previous.name || prefs.all[key] != previous.name) return BookmarkResult.STALE
        }
        if (prefs.edit().putString(key, name).commit()) BookmarkResult.SAVED else BookmarkResult.ERROR
    }

    fun delete(id: String, bookmark: MovieBookmark): Boolean = synchronized(lock) {
        if (!ID.matches(id) || bookmark.positionMs < 0 || cleanName(bookmark.name) != bookmark.name) return false
        val key = prefix(id) + bookmark.positionMs
        prefs.all[key] == bookmark.name && prefs.edit().remove(key).commit()
    }

    companion object {
        private const val PREFS = "bookmarks"
        fun deleteProfileData(context: Context, profile: WatchProfile) = synchronized(lock) {
            profile.deletePreferences(context, PREFS)
        }

        const val MAX_BOOKMARKS = 50
        const val MAX_NAME = 32
        private val ID = Regex("[0-9a-f]{64}")
        private val lock = Any()
    }
}
