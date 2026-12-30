// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException

internal data class FavoriteResume(val folder: Folder, val row: ResumeRow)

internal data class FavoriteHistory(val entries: List<FavoriteResume>, val unavailable: Int, val limited: Int)

/** A favorite is a location only. Require a fresh listing with this login before showing any titles. */
private suspend fun LibraryStore.listFavorite(
    current: Folder, folder: Folder, browse: suspend (Folder) -> Catalog
): Catalog? {
    val context = currentCoroutineContext()
    context.ensureActive()
    if (folder.host != current.host || folder !in favorites) return null
    val catalog = try {
        browse(folder)
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }
    context.ensureActive()
    return catalog?.takeIf { folder in favorites }
}

/** Only requested by the user. Visit each saved path once, without retaining its catalog. */
internal suspend fun LibraryStore.favoriteHistory(
    current: Folder, account: String, browse: suspend (Folder) -> Catalog
): FavoriteHistory {
    val entries = mutableListOf<FavoriteResume>()
    val unavailable = mutableListOf<Folder>()
    val limited = mutableListOf<Folder>()
    for (folder in favorites) {
        if (folder.host != current.host) continue
        val catalog = listFavorite(current, folder, browse)
        if (catalog == null) {
            unavailable.add(folder)
            continue
        }
        if (catalog.limited) limited.add(folder)
        val matches = withContext(Dispatchers.Default) { recent(folder, account, catalog) }
        matches.mapTo(entries) { FavoriteResume(folder, it) }
    }
    // An earlier favorite or its progress may have been removed while a later listing was pending.
    currentCoroutineContext().ensureActive()
    val saved = favorites
    val visible = entries.filter { it.folder in saved && point(it.row.id) == it.row.position }
        .distinctBy { it.row.id }
        .sortedByDescending { it.row.savedAt }
    return FavoriteHistory(visible, unavailable.count { it in saved }, limited.count { it in saved })
}

/** The player needs the newly authorized directory, including siblings and subtitles. */
internal suspend fun LibraryStore.recheckFavorite(
    current: Folder, account: String, selected: FavoriteResume, browse: suspend (Folder) -> Catalog
): Catalog? {
    currentCoroutineContext().ensureActive()
    val (folder, row) = selected
    if (!row.entry.isVideo || row.id != row.entry.identity(folder, account) || point(row.id) <= 0) return null
    val catalog = listFavorite(current, folder, browse) ?: return null
    return catalog.takeIf { row.entry in it.items && point(row.id) > 0 }
}
