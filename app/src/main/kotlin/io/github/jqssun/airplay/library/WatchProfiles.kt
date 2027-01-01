// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import android.content.Context
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class WatchProfile(val id: UUID?, val name: String) {
    // The original profile owns pre-upgrade storage in place, even after it is renamed.
    fun storageName(base: String) = if (id == null) base else "${base}_$id"

    companion object {
        val DEFAULT = WatchProfile(null, "默认档案")
    }
}

internal data class WatchProfileState(val profiles: List<WatchProfile>, val active: WatchProfile)
internal class ProfileFailure(val hint: String) : IOException(hint)

/** The registry contains display names and local IDs only. A name never identifies data on disk. */
internal class WatchProfiles(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("watch_profiles_v1", Context.MODE_PRIVATE)
    private val WatchProfile.key get() = id?.toString() ?: ORIGINAL

    fun snapshot(): WatchProfileState {
        val entries = prefs.all
        if (entries.isEmpty()) return WatchProfileState(listOf(WatchProfile.DEFAULT), WatchProfile.DEFAULT)
        // A broken active ID must not silently reopen the original profile's saved logins.
        fun invalid(): Nothing = throw ProfileFailure("无法读取观看档案，请稍后重试")
        if (ORIGINAL !in entries || entries.size !in 2..MAX_PROFILES + 1) invalid()
        val profiles = entries.filterKeys { it != ACTIVE }.map { (key, value) ->
            val id = if (key == ORIGINAL) null else try {
                UUID.fromString(key).takeIf { it.toString() == key } ?: invalid()
            } catch (_: IllegalArgumentException) { invalid() }
            if (value !is String || !valid(value)) invalid()
            WatchProfile(id, value)
        }.sortedWith(compareBy({ it.id != null }, { it.name }))
        val active = profiles.firstOrNull { it.key == entries[ACTIVE] } ?: invalid()
        return WatchProfileState(profiles, active)
    }

    private fun valid(name: String) = name.length in 1..MAX_NAME && name == name.trim() &&
        name.none { it.isISOControl() }

    private fun WatchProfileState.validate(name: String, previous: WatchProfile? = null): String {
        val trimmed = name.trim()
        if (!valid(trimmed) || name.any { it.isISOControl() }) throw ProfileFailure("请输入 1 至 $MAX_NAME 个字符的档案名称")
        if (profiles.any { it != previous && it.name.equals(trimmed, ignoreCase = true) }) {
            throw ProfileFailure("已有同名档案，请换一个名称")
        }
        return trimmed
    }

    private fun persist(state: WatchProfileState): Boolean {
        val edit = prefs.edit().clear().putString(ACTIVE, state.active.key)
        state.profiles.forEach { edit.putString(it.key, it.name) }
        return edit.commit()
    }

    private suspend fun update(change: suspend WatchProfileState.() -> WatchProfileState): WatchProfileState =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val previous = snapshot()
                // Finish an explicitly confirmed deletion even if the TV leaves this screen.
                withContext(NonCancellable) {
                    val next = previous.change()
                    if (!persist(next)) {
                        // A failed SharedPreferences commit may already have updated the memory cache.
                        persist(previous)
                        throw ProfileFailure("未能保存观看档案，请检查电视存储空间")
                    }
                    snapshot()
                }
            }
        }

    suspend fun create(name: String) = update {
        if (profiles.size >= MAX_PROFILES) throw ProfileFailure("最多可创建 $MAX_PROFILES 个观看档案")
        val profile = WatchProfile(UUID.randomUUID(), validate(name))
        WatchProfileState(profiles + profile, profile)
    }

    suspend fun switch(profile: WatchProfile) = update {
        if (profile !in profiles) throw ProfileFailure("档案已变更，请重新选择")
        copy(active = profile)
    }

    suspend fun rename(profile: WatchProfile, name: String) = update {
        if (profile !in profiles) throw ProfileFailure("档案已变更，请重新选择")
        val renamed = profile.copy(name = validate(name, profile))
        WatchProfileState(profiles.map { if (it == profile) renamed else it }, if (active == profile) renamed else active)
    }

    suspend fun delete(profile: WatchProfile) = update {
        if (profile !in profiles || profile.id == null || profile == active) {
            throw ProfileFailure("只能删除未使用的非默认档案")
        }
        if (!LibraryStore(app, profile).deleteProfileData()) {
            throw ProfileFailure("档案数据未完全清除，请重试删除")
        }
        copy(profiles = profiles - profile)
    }

    companion object {
        const val MAX_PROFILES = 6
        const val MAX_NAME = 16
        private const val ACTIVE = "active"
        private const val ORIGINAL = "original"
        private val lock = Mutex()
    }
}
