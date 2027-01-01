// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import android.content.Context

internal data class SavedPlaylist(val name: String, val ids: List<String>) {
    /** A missing slot survives a partial listing, a renamed file or a different file version. */
    fun resolve(catalog: Catalog, folder: Folder, account: String): List<Entry?> {
        val pending = ids.toMutableSet()
        val matches = mutableMapOf<String, Entry>()
        for (entry in catalog.items) {
            if (pending.isEmpty()) break
            if (!entry.isVideo) continue
            val id = entry.identity(folder, account)
            if (pending.remove(id)) matches[id] = entry
        }
        return ids.map { matches[it] }
    }

    companion object {
        fun fromQueue(name: String, queue: MovieQueue, folder: Folder, account: String): SavedPlaylist {
            val ids = queue.entries.map { it.identity(folder, account) }
            return SavedPlaylist(name.trim(), ids)
        }
    }
}

internal enum class PlaylistResult { SAVED, INVALID, DUPLICATE, FULL, STALE, ERROR }

/** One preference per named list. Only a successful login's current listing can recover file names. */
internal class PlaylistStore(context: Context, profile: WatchProfile = WatchProfile.DEFAULT) {
    private val prefs = context.getSharedPreferences(profile.storageName(PREFS), Context.MODE_PRIVATE)

    private fun prefix(folder: Folder, account: String) = "v1/${folderIdentity(folder, account)}/"

    private fun valid(playlist: SavedPlaylist): Boolean {
        val (name, ids) = playlist
        return name.length in 1..MAX_NAME && name == name.trim() && name.none { it.isISOControl() } &&
            ids.size in 1..MovieQueue.MAX && ids.all { ID.matches(it) } && ids.toSet().size == ids.size
    }

    fun list(folder: Folder, account: String): List<SavedPlaylist> {
        val prefix = prefix(folder, account)
        return prefs.all.mapNotNull { (key, value) ->
            if (!key.startsWith(prefix) || value !is String || value.length > 65 * MovieQueue.MAX) {
                return@mapNotNull null
            }
            SavedPlaylist(key.removePrefix(prefix), value.split(',', limit = MovieQueue.MAX + 1))
                .takeIf(::valid)
        }.sortedBy { it.name }
    }

    // Check the user's original snapshot before editing or deleting an existing record.
    private fun current(prefix: String, playlist: SavedPlaylist) = valid(playlist) &&
        prefs.all[prefix + playlist.name] == playlist.ids.joinToString(",")

    fun save(
        folder: Folder, account: String, playlist: SavedPlaylist, previous: SavedPlaylist? = null
    ): PlaylistResult = synchronized(lock) {
        val next = playlist.copy(name = playlist.name.trim())
        if (!valid(next)) return PlaylistResult.INVALID
        val prefix = prefix(folder, account)
        if (previous != null && !current(prefix, previous)) return PlaylistResult.STALE
        val key = prefix + next.name
        if (previous?.name != next.name && prefs.contains(key)) return PlaylistResult.DUPLICATE
        if (previous == null && prefs.all.keys.count { it.startsWith(prefix) } >= MAX_LISTS) {
            return PlaylistResult.FULL
        }
        val edit = prefs.edit()
        if (previous != null && previous.name != next.name) edit.remove(prefix + previous.name)
        val written = edit.putString(key, next.ids.joinToString(",")).commit()
        if (written) PlaylistResult.SAVED else PlaylistResult.ERROR
    }

    fun delete(folder: Folder, account: String, playlist: SavedPlaylist): Boolean = synchronized(lock) {
        val prefix = prefix(folder, account)
        current(prefix, playlist) && prefs.edit().remove(prefix + playlist.name).commit()
    }

    companion object {
        private const val PREFS = "playlists"
        fun deleteProfileData(context: Context, profile: WatchProfile) = synchronized(lock) {
            profile.deletePreferences(context, PREFS)
        }

        const val MAX_LISTS = 30
        const val MAX_NAME = 32
        private val ID = Regex("[0-9a-f]{64}")
        private val lock = Any()
    }
}
