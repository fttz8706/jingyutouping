// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FavoriteAddressStoreTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences("library", 0)
    private val store = LibraryStore(app)
    private val old = Folder.parse("192.168.0.11", "Share/旅行")
    private val next = old.copy(host = "192.168.0.21")

    @Test fun legacyDefaultCanChangeAddressWithoutInventingAnAlias() {
        prefs.edit().putString("host", old.host).putString("path", old.label).apply()
        assertFalse(store.updateFavoriteAddress(old, old))
        assertTrue(prefs.contains("host"))
        assertTrue(store.updateFavoriteAddress(old, next))
        val reopened = LibraryStore(app)
        assertEquals(listOf(next), reopened.favorites)
        assertNull(reopened.alias(next))
        assertEquals(setOf("folders"), prefs.all.keys)
    }

    @Test fun fullListKeepsDefaultSiblingsAndLatestAliasAcrossReopen() {
        val sibling = old.child("冬季")
        val neighbor = next.child("夏季")
        val full = listOf(old, sibling, neighbor) + List(LibraryStore.MAX_FOLDERS - 3) { old.child("合集$it") }
        store.favorites = full
        store.rename(old, "旧别名")
        store.rename(sibling, "冬季")
        store.rename(neighbor, "夏季")
        val other = LibraryStore(app)
        other.rename(old, "客厅")
        assertTrue(store.updateFavoriteAddress(old, next))
        val reopened = LibraryStore(app)
        assertEquals(listOf(next) + full.drop(1), reopened.favorites)
        assertNull(reopened.alias(old))
        assertEquals("客厅", reopened.alias(next))
        assertEquals("冬季", reopened.alias(sibling))
        assertEquals("夏季", reopened.alias(neighbor))
        other.rename(sibling, "")
        val moved = sibling.copy(host = next.host)
        assertTrue(store.updateFavoriteAddress(sibling, moved))
        assertNull(reopened.alias(moved))
        assertEquals(listOf(next, moved) + full.drop(2), reopened.favorites)
    }

    @Test fun duplicateChangedPathAndStaleRequestsLeaveEveryPreferenceUntouched() {
        store.favorites = listOf(old, next)
        store.rename(old, "原收藏")
        store.rename(next, "另一台")
        val saved = prefs.all
        assertFalse(store.updateFavoriteAddress(old, next))
        assertFalse(store.updateFavoriteAddress(old, Folder.parse(next.host, "share/旅行")))
        assertFalse(store.updateFavoriteAddress(old, next.child("冬季")))
        assertEquals(saved, prefs.all)
        val other = LibraryStore(app)
        other.favorites = listOf(next)
        val remaining = prefs.all
        assertFalse(store.updateFavoriteAddress(old, old.copy(host = "10.0.0.12")))
        assertEquals(remaining, prefs.all)
    }

    @Test fun changingAddressNeitherMigratesNorErasesHostBoundData() {
        val account = "reader"
        val video = Entry("夏天.mp4", false, 100, 500)
        val finished = video.copy(name = "春天.mp4")
        val oldId = video.identity(old, account)
        val nextId = video.identity(next, account)
        store.favorites = listOf(old)
        store.autoplay = true
        store.record(oldId, 12_000, 60_000)
        store.record(nextId, 7_000, 60_000)
        store.complete(finished.identity(old, account))
        store.setSkipSettings(old, account, SkipSettings(15, 60))
        val bookmark = MovieBookmark(9000, "海边")
        val playlist = SavedPlaylist("夏季", listOf(oldId))
        assertEquals(BookmarkResult.SAVED, BookmarkStore(app).save(oldId, bookmark))
        assertEquals(PlaylistResult.SAVED, PlaylistStore(app).save(old, account, playlist))
        assertTrue(store.updateFavoriteAddress(old, next))
        val reopened = LibraryStore(app)
        assertTrue(reopened.autoplay)
        assertEquals(12_000L, reopened.point(oldId))
        assertEquals(7_000L, reopened.point(nextId))
        assertTrue(reopened.finished(finished.identity(old, account)))
        assertFalse(reopened.finished(finished.identity(next, account)))
        assertEquals(SkipSettings(15, 60), reopened.skipSettings(old, account))
        assertEquals(SkipSettings(), reopened.skipSettings(next, account))
        assertEquals(listOf(bookmark), BookmarkStore(app).list(oldId))
        assertTrue(BookmarkStore(app).list(nextId).isEmpty())
        assertEquals(listOf(playlist), PlaylistStore(app).list(old, account))
        assertTrue(PlaylistStore(app).list(next, account).isEmpty())
        assertEquals(setOf("folders", "autoplay"), prefs.all.keys)
    }
}
