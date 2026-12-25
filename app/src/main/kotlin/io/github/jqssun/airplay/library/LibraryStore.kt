// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import android.content.Context
import androidx.core.content.edit

/** Only explicit preferences and bounded, opaque resume records. */
internal class LibraryStore(context: Context) {
    private val settings = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val history = context.getSharedPreferences("resume", Context.MODE_PRIVATE)

    var favorite: Folder?
        get() {
            val host = settings.getString("host", null) ?: return null
            val path = settings.getString("path", null) ?: return null
            return runCatching { Folder.parse(host, path) }.getOrNull()
        }
        set(value) = settings.edit {
            putString("host", value?.host)
            putString("path", value?.label)
        }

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

    fun clearHistory() = history.edit { clear() }
}
