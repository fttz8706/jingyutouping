// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class ResumeRow(val entry: Entry, val id: String, val position: Long, val savedAt: Long)

/** Only explicit preferences and bounded, opaque resume records. */
internal class LibraryStore(context: Context) {
    private val settings = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val history = context.getSharedPreferences("resume", Context.MODE_PRIVATE)

    // The first entry is the default. Folder validation rejects control characters, including
    // the line separator below. Retain the original host/path keys until the first edit.
    var favorites: List<Folder>
        get() {
            val saved = settings.getString("folders", null)
            if (saved == null) {
                val host = settings.getString("host", null) ?: return emptyList()
                val path = settings.getString("path", null) ?: return emptyList()
                return listOfNotNull(runCatching { Folder.parse(host, path) }.getOrNull())
            }
            return saved.lineSequence().filter { '/' in it }.mapNotNull { row ->
                runCatching { Folder.parse(row.substringBefore('/'), row.substringAfter('/')) }.getOrNull()
            }.distinct().take(MAX_FOLDERS).toList()
        }
        set(value) {
            val entries = value.distinct()
            require(entries.size <= MAX_FOLDERS)
            settings.edit {
                remove("host")
                remove("path")
                if (entries.isEmpty()) remove("folders")
                else putString("folders", entries.joinToString("\n") { "${it.host}/${it.label}" })
            }
        }

    companion object { const val MAX_FOLDERS = 8 }

    var autoplay: Boolean
        get() = settings.getBoolean("autoplay", false)
        set(value) = settings.edit { putBoolean("autoplay", value) }

    var subtitleSize: Int
        get() = settings.getInt("subtitleSize", 1).coerceIn(0, 2)
        set(value) = settings.edit { putInt("subtitleSize", value.coerceIn(0, 2)) }

    var subtitleBackground: Boolean
        get() = settings.getBoolean("subtitleBackground", true)
        set(value) = settings.edit { putBoolean("subtitleBackground", value) }

    fun point(id: String): Long =
        history.getString(id, null)?.substringAfter(':')?.toLongOrNull()?.coerceAtLeast(0) ?: 0L

    fun record(id: String, position: Long, duration: Long) {
        if (duration <= 0) return
        val point = resumePoint(position, duration)
        if (point == 0L) {
            history.edit { remove(id) }
            return
        }
        history.edit {
            if (!history.contains(id)) {
                val entries = history.all
                if (entries.size >= 100) {
                    val oldest = entries.minByOrNull { it.value.toString().substringBefore(':').toLongOrNull() ?: 0L }
                    oldest?.let { remove(it.key) }
                }
            }
            putString(id, "${System.currentTimeMillis()}:$point")
        }
    }

    /** Resolve only files already listed by this login. No extra SMB reads or stored file names. */
    suspend fun recent(folder: Folder, account: String, catalog: Catalog): List<ResumeRow> {
        val snapshot = history.all
        if (snapshot.isEmpty()) return emptyList()
        val matches = mutableListOf<ResumeRow>()
        for (entry in catalog.items) {
            currentCoroutineContext().ensureActive()
            if (!entry.isVideo) continue
            val id = entry.identity(folder, account)
            val record = snapshot[id] as? String ?: continue
            val time = record.substringBefore(':').toLongOrNull() ?: continue
            val point = record.substringAfter(':', "").toLongOrNull() ?: continue
            if (point > 0) matches.add(ResumeRow(entry, id, point, time))
        }
        return matches.sortedByDescending { it.savedAt }
    }

    fun forget(id: String) = history.edit { remove(id) }
    fun clearHistory() = history.edit { clear() }
}
