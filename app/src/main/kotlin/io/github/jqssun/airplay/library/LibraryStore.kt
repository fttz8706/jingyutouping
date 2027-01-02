// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.UUID
import java.util.WeakHashMap

internal data class ResumeRow(val entry: Entry, val id: String, val position: Long, val savedAt: Long)

// Keep the original episode_skips keys stable for this exact host, path and login.
internal fun folderIdentity(folder: Folder, account: String): String {
    val input = listOf(folder.host, folder.label, account).joinToString("\u0000")
    return MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        .joinToString("") { it.toInt().and(255).toString(16).padStart(2, '0') }
}

// Empty live preference handles and flush pending apply() writes before removing the backing file.
internal fun WatchProfile.deletePreferences(context: Context, base: String): Boolean {
    if (id == null) return false
    val file = storageName(base)
    val flushed = context.getSharedPreferences(file, Context.MODE_PRIVATE).edit().clear().commit()
    return context.deleteSharedPreferences(file) && flushed
}

/** Only explicit preferences and bounded, opaque resume records. */
internal class LibraryStore(
    context: Context, private val vault: LoginVault, val profile: WatchProfile = vault.profile
) {
    constructor(context: Context, profile: WatchProfile = WatchProfile.DEFAULT) :
        this(context, LoginVault(context.applicationContext, profile), profile)

    init { require(profile.id == vault.profile.id) }

    private val app = context.applicationContext
    private fun preferences(base: String) = app.getSharedPreferences(profile.storageName(base), Context.MODE_PRIVATE)
    private val settings = preferences(SETTINGS)
    private val history = preferences(HISTORY)
    private val watched = preferences(WATCHED)
    private val skips = preferences(SKIPS)

    // Access only under favoritesLock. Changes to another profile cannot cancel a pending save.
    private var favoriteRevision: Long
        get() = revisions[settings] ?: 0L
        set(value) { revisions[settings] = value }

    /** Called on IO after leaving the profile. Each store uses the same lock as its writers. */
    suspend fun deleteProfileData(): Boolean {
        if (profile.id == null) return false
        return try {
            val cleared = synchronized(favoritesLock) {
                favoriteRevision++
                profile.deletePreferences(app, SETTINGS)
            }
            listOf(
                cleared, vault.deleteProfileFiles(),
                profile.deletePreferences(app, HISTORY),
                profile.deletePreferences(app, WATCHED),
                profile.deletePreferences(app, SKIPS),
                PlaylistStore.deleteProfileData(app, profile),
                BookmarkStore.deleteProfileData(app, profile),
                NewMovieStore(app, profile).deleteProfileFiles()
            ).all { it }
        } catch (_: SecurityException) {
            false
        }
    }

    fun skipSettings(folder: Folder, account: String) = skipSettings(folderIdentity(folder, account))

    fun skipSettings(key: String): SkipSettings {
        val saved = skips.all[key] as? String ?: return SkipSettings()
        val fields = saved.split(':', limit = 4)
        if (fields.size != 3 || fields[0].toLongOrNull() == null) return SkipSettings()
        fun seconds(text: String) = text.toIntOrNull()?.takeIf { it in 0..SkipSettings.MAX_SECONDS }
        val intro = seconds(fields[1]) ?: return SkipSettings()
        val credits = seconds(fields[2]) ?: return SkipSettings()
        return SkipSettings(intro, credits)
    }

    fun setSkipSettings(folder: Folder, account: String, value: SkipSettings) =
        setSkipSettings(folderIdentity(folder, account), value)

    fun setSkipSettings(key: String, value: SkipSettings) {
        skips.edit {
            if (!value.enabled) {
                remove(key)
                return@edit
            }
            val entries = skips.all
            if (key !in entries && entries.size >= 100) {
                val oldest = entries.minByOrNull { (it.value as? String)?.substringBefore(':')?.toLongOrNull() ?: 0L }
                oldest?.let { remove(it.key) }
            }
            putString(key, "${System.currentTimeMillis()}:${value.introSeconds}:${value.creditsSeconds}")
        }
    }

    var preferredAudio: String?
        get() = settings.getString("audioLanguage", null)
        set(value) = settings.edit { putString("audioLanguage", languageTag(value)) }

    var preferredText: String?
        get() = settings.getString("subtitleLanguage", null)
        set(value) = settings.edit { putString("subtitleLanguage", if (value == "off") value else languageTag(value)) }

    fun finished(id: String): Boolean = watched.contains(id)

    fun finishEpisode(id: String, reason: EpisodeEnd) {
        if (reason == EpisodeEnd.NATURAL) complete(id) else forget(id)
    }

    fun complete(id: String) {
        history.edit { remove(id) }
        watched.edit {
            if (!watched.contains(id) && watched.all.size >= ProgressBackup.LIMIT) {
                watched.all.minByOrNull { it.value as? Long ?: 0L }?.let { remove(it.key) }
            }
            putLong(id, System.currentTimeMillis())
        }
    }

    /** Resolve the latest completed episode only against the current account and listing. */
    suspend fun suggested(folder: Folder, account: String, catalog: Catalog, queue: MovieQueue): Entry? {
        val snapshot = watched.all
        if (snapshot.isEmpty()) return null
        val context = currentCoroutineContext()
        val last = catalog.items.asSequence().filter { it.isVideo }.mapNotNull {
            context.ensureActive()
            val time = snapshot[it.identity(folder, account)] as? Long ?: return@mapNotNull null
            it to time
        }.maxByOrNull { it.second }?.first ?: return null
        currentCoroutineContext().ensureActive()
        return queue.next(last, catalog)?.takeUnless { finished(it.identity(folder, account)) }
    }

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
        set(value) = synchronized(favoritesLock) {
            val entries = value.distinct()
            require(entries.size <= MAX_FOLDERS)
            val removed = favorites - entries.toSet()
            val revoked = removed.mapNotNull(::loginId)
            settings.edit {
                removed.forEach {
                    remove(aliasKey(it))
                    remove(loginKey(it))
                }
                writeFolders(entries)
            }
            if (removed.isNotEmpty()) favoriteRevision++
            revoked.forEach(vault::delete)
        }

    private fun SharedPreferences.Editor.writeFolders(entries: List<Folder>) {
        remove("host")
        remove("path")
        if (entries.isEmpty()) remove("folders")
        else putString("folders", entries.joinToString("\n") { "${it.host}/${it.label}" })
    }

    /** Call only after confirmation and a successful listing. Playback data stays tied to its host. */
    fun updateFavoriteAddress(original: Folder, replacement: Folder): Boolean = synchronized(favoritesLock) {
        val entries = favorites.toMutableList()
        val index = entries.indexOf(original)
        if (index < 0 || original.components != replacement.components || replacement in entries) return false
        entries[index] = replacement
        val title = alias(original)
        val revoked = loginId(original)
        settings.edit {
            writeFolders(entries)
            remove(aliasKey(original))
            remove(loginKey(original))
            putString(aliasKey(replacement), title)
        }
        favoriteRevision++
        revoked?.let(vault::delete)
        true
    }

    // Preferences hold only a random handle. Removing or moving the favorite revokes it in the same edit.
    private fun loginKey(folder: Folder) = "login/${folder.host}/${folder.label}"

    fun loginId(folder: Folder): UUID? = synchronized(favoritesLock) {
        val value = settings.all[loginKey(folder)] as? String ?: return null
        if (folder !in favorites) return null
        runCatching { UUID.fromString(value) }.getOrNull()
    }

    suspend fun rememberLogin(folder: Folder, login: SavedLogin): Boolean {
        val (revision, previous) = synchronized(favoritesLock) {
            if (folder !in favorites) return false
            favoriteRevision to loginId(folder)
        }
        val id = UUID.randomUUID()
        var published = false
        try {
            if (!withContext(Dispatchers.IO) { vault.save(id, folder, login) }) return false
            val job = currentCoroutineContext()
            synchronized(favoritesLock) {
                job.ensureActive()
                if (revision != favoriteRevision || folder !in favorites || previous != loginId(folder)) return false
                settings.edit { putString(loginKey(folder), id.toString()) }
                published = true
                previous?.let(vault::delete)
            }
            return true
        } finally {
            if (!published) vault.delete(id)
        }
    }

    suspend fun readLogin(folder: Folder, id: UUID): SavedLogin? {
        if (loginId(folder) != id) return null
        var login: SavedLogin? = null
        try {
            withContext(Dispatchers.IO) { login = vault.read(id, folder) }
            if (loginId(folder) != id) return null
            return login.also { login = null }
        } finally {
            login?.close()
        }
    }

    fun forgetLogin(folder: Folder, id: UUID) = synchronized(favoritesLock) {
        if (loginId(folder) != id) return@synchronized
        settings.edit { remove(loginKey(folder)) }
        favoriteRevision++
        vault.delete(id)
    }

    // Display names belong to the exact saved location and never participate in login or history.
    private fun aliasKey(folder: Folder) = "alias/${folder.host}/${folder.label}"
    fun alias(folder: Folder) = settings.getString(aliasKey(folder), null)
    fun rename(folder: Folder, label: String) = synchronized(favoritesLock) {
        val title = label.trim()
        require(folder in favorites && title.length <= 32 && title.none { it.isISOControl() })
        settings.edit { putString(aliasKey(folder), title.ifBlank { null }) }
    }

    companion object {
        const val MAX_FOLDERS = 8
        private const val SETTINGS = "library"
        private const val HISTORY = "resume"
        private const val WATCHED = "finished"
        private const val SKIPS = "episode_skips"
        private val favoritesLock = Any()
        private val revisions = WeakHashMap<SharedPreferences, Long>()
    }

    var posterView: Boolean
        get() = settings.getBoolean("poster_view", false)
        set(value) = settings.edit { putBoolean("poster_view", value) }

    var autoplay: Boolean
        get() = settings.getBoolean("autoplay", false)
        set(value) = settings.edit { putBoolean("autoplay", value) }

    // Read one snapshot and keep the original size and background keys for existing profiles.
    var subtitleStyle: SubtitleStyle
        get() {
            val saved = settings.all
            val defaults = SubtitleStyle()
            return SubtitleStyle(
                size = (saved["subtitleSize"] as? Int)?.takeIf { it in 0..2 } ?: defaults.size,
                background = saved["subtitleBackground"] as? Boolean ?: defaults.background,
                opacity = (saved["subtitleOpacity"] as? Int)?.takeIf { it in SubtitleStyle.opacities } ?: defaults.opacity,
                color = SubtitleColor.entries.firstOrNull { it.name == saved["subtitleColor"] } ?: defaults.color,
                outline = saved["subtitleOutline"] as? Boolean ?: defaults.outline,
                position = SubtitlePosition.entries.firstOrNull { it.name == saved["subtitlePosition"] } ?: defaults.position
            )
        }
        set(value) = settings.edit {
            putInt("subtitleSize", value.size.coerceIn(0, 2))
            putBoolean("subtitleBackground", value.background)
            putInt("subtitleOpacity", value.opacity.takeIf { it in SubtitleStyle.opacities } ?: SubtitleStyle().opacity)
            putString("subtitleColor", value.color.name)
            putBoolean("subtitleOutline", value.outline)
            putString("subtitlePosition", value.position.name)
        }

    var subtitleSize: Int
        get() = subtitleStyle.size
        set(value) = settings.edit { putInt("subtitleSize", value.coerceIn(0, 2)) }

    var subtitleBackground: Boolean
        get() = subtitleStyle.background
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
        if (finished(id)) watched.edit { remove(id) }
        history.edit {
            if (!history.contains(id)) {
                val entries = history.all
                if (entries.size >= ProgressBackup.LIMIT) {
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

    // Like record() and complete(), snapshot and confirm on the UI thread.
    fun progressRecords(): ProgressRecords = buildMap {
        history.all.forEach { (id, value) ->
            val record = value as String
            put(id, ProgressMark(record.substringBefore(':').toLong(), record.substringAfter(':').toLong()))
        }
        watched.all.forEach { (id, time) ->
            check(put(id, ProgressMark(time as Long, 0)) == null)
        }
    }

    fun restoreProgress(preview: ProgressPreview, replace: Boolean): Boolean {
        val merged = preview.merge(replace)
        if (preview.profile != profile || !ProgressBackup.fits(merged) || progressRecords() != preview.local) return false
        val points = history.edit()
        val completed = watched.edit()
        for ((id, mark) in merged) {
            if (preview.local[id] == mark) continue
            if (mark.position == 0L) {
                points.remove(id)
                completed.putLong(id, mark.savedAt)
            } else {
                completed.remove(id)
                points.putString(id, "${mark.savedAt}:${mark.position}")
            }
        }
        points.apply()
        completed.apply()
        return true
    }

    fun forget(id: String) = history.edit { remove(id) }
    fun clearHistory() {
        history.edit { clear() }
        watched.edit { clear() }
    }
}
