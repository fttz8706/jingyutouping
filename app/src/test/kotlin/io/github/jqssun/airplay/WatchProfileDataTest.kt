// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import java.io.File
import java.util.UUID
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatchProfileDataTest {
    private val app = RuntimeEnvironment.getApplication()
    private val home = Folder.parse("192.168.1.25", "共享/旅行")
    private val account = "viewer"
    private val one = Entry("旅行1.mp4", false, 1024, 1)
    private val two = one.copy(name = "旅行2.mp4")
    private val first = one.identity(home, account)
    private val second = two.identity(home, account)
    private val catalog = Catalog(listOf(one, two))
    private val a = WatchProfile(UUID.randomUUID(), "小明")
    private val b = WatchProfile(UUID.randomUUID(), "小林")
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun login() = SavedLogin(account, "sample-password".toCharArray(), UUID.randomUUID())

    @Test fun legacyFilesBelongOnlyToTheDefaultProfileEvenAfterRename() = runBlocking {
        val folder = folderIdentity(home, account)
        app.getSharedPreferences("library", 0).edit().putString("host", home.host)
            .putString("path", home.label).putBoolean("autoplay", true).apply()
        app.getSharedPreferences("resume", 0).edit().putString(first, "1:15000").apply()
        app.getSharedPreferences("finished", 0).edit().putLong(second, 2).apply()
        app.getSharedPreferences("episode_skips", 0).edit().putString(folder, "3:4:5").apply()
        app.getSharedPreferences("bookmarks", 0).edit().putString("v1/$first/3000", "开头").apply()
        app.getSharedPreferences("playlists", 0).edit().putString("v1/$folder/周末", first).apply()
        val renamed = WatchProfile.DEFAULT.copy(name = "原来的档案")
        val old = LibraryStore(app, renamed)
        assertEquals(listOf(home), old.favorites)
        assertTrue(old.autoplay)
        assertEquals(15_000L, old.point(first))
        assertTrue(old.finished(second))
        assertEquals(SkipSettings(4, 5), old.skipSettings(home, account))
        assertEquals("开头", BookmarkStore(app, renamed).list(first).single().name)
        assertEquals("周末", PlaylistStore(app, renamed).list(home, account).single().name)
        assertFalse(old.deleteProfileData())
        assertEquals(15_000L, LibraryStore(app).point(first))
        assertEmpty(a)
    }

    private fun assertEmpty(profile: WatchProfile) {
        val store = LibraryStore(app, profile)
        assertTrue(store.favorites.isEmpty())
        assertNull(store.alias(home))
        assertNull(store.loginId(home))
        assertEquals(0L, store.point(first))
        assertFalse(store.finished(second))
        assertEquals(SkipSettings(), store.skipSettings(home, account))
        assertNull(store.preferredAudio)
        assertNull(store.preferredText)
        assertEquals(1, store.subtitleSize)
        assertTrue(store.subtitleBackground)
        assertFalse(store.posterView)
        assertFalse(store.autoplay)
        assertTrue(PlaylistStore(app, profile).list(home, account).isEmpty())
        assertTrue(BookmarkStore(app, profile).list(first).isEmpty())
    }

    @Test fun sameAccountCanKeepDifferentHistoryPreferencesAndCollections() = runBlocking {
        val store = LibraryStore(app, a)
        store.record(first, 16_000, 60_000)
        store.complete(second)
        store.favorites = listOf(home)
        store.rename(home, "客厅")
        store.setSkipSettings(home, account, SkipSettings(12, 14))
        store.preferredAudio = "en"
        store.preferredText = "off"
        store.subtitleSize = 2
        store.subtitleBackground = false
        store.autoplay = true
        store.posterView = true
        assertEmpty(b)
        assertEmpty(WatchProfile.DEFAULT)
        val other = LibraryStore(app, b)
        other.complete(first)
        other.record(second, 23_000, 60_000)
        other.favorites = listOf(home)
        other.rename(home, "卧室")
        assertEquals(two, other.suggested(home, account, catalog, MovieQueue()))
        val reopened = LibraryStore(app, a.copy(name = "明明"))
        assertEquals(16_000L, reopened.point(first))
        assertEquals(one, reopened.recent(home, account, catalog).single().entry)
        assertTrue(reopened.finished(second))
        assertEquals("客厅", reopened.alias(home))
        assertEquals(SkipSettings(12, 14), reopened.skipSettings(home, account))
        assertEquals("en", reopened.preferredAudio)
        assertEquals("off", reopened.preferredText)
        assertEquals(2, reopened.subtitleSize)
        assertFalse(reopened.subtitleBackground)
        assertTrue(reopened.autoplay && reopened.posterView)
        reopened.clearHistory()
        assertTrue(other.finished(first))
        assertEquals(23_000L, other.point(second))
        assertEquals("卧室", other.alias(home))
    }

    @Test fun sameBookmarkAndPlaylistNamesAndIndependentDiscoveryBaselines() = runBlocking {
        val list = SavedPlaylist("周末", listOf(first, second))
        val mark = MovieBookmark(5000L, "出发")
        val others = list.copy(ids = listOf(second))
        assertEquals(PlaylistResult.SAVED, PlaylistStore(app, a).save(home, account, list))
        assertEquals(BookmarkResult.SAVED, BookmarkStore(app, a).save(first, mark))
        assertEquals(PlaylistResult.SAVED, PlaylistStore(app, b).save(home, account, others))
        assertEquals(BookmarkResult.SAVED, BookmarkStore(app, b).save(first, mark.copy(name = "预告")))
        assertEquals(listOf(list), PlaylistStore(app, a).list(home, account))
        assertEquals(listOf(mark), BookmarkStore(app, a).list(first))
        val scan = NewMovieStore(app, a)
        assertTrue(scan.scan(home, account, Catalog(listOf(one)), 10).isEmpty())
        assertTrue(NewMovieStore(app, b).scan(home, account, catalog, 20).isEmpty())
        assertEquals(NewMovie(two, 30), scan.scan(home, account, catalog, 30).single())
        assertTrue(NewMovieStore(app, b).scan(home, account, catalog, 40).isEmpty())
    }

    @Test fun loginFilesAndAuthenticatedBindingsIncludeTheProfileId() {
        val id = UUID.randomUUID()
        val original = LoginVault(app, a) { key }
        val other = LoginVault(app, b) { key }
        login().use { assertTrue(original.save(id, home, it)) }
        val renamed = LoginVault(app, a.copy(name = "明明")) { key }
        requireNotNull(renamed.read(id, home)).use { assertEquals(account, it.account) }
        assertNull(other.read(id, home))
        fun file(profile: WatchProfile) = File(app.noBackupFilesDir, profile.storageName("login") + "-$id")
        file(a).copyTo(file(b))
        assertNull(other.read(id, home))
        assertThrows(IllegalArgumentException::class.java) { LibraryStore(app, original, b) }
        assertTrue(other.deleteProfileFiles())
        assertTrue(file(a).exists())
    }

    @Test fun deletingOneProfileClearsAllOfItsLocalStoresAndRevokesSavedLogin() = runBlocking {
        val vault = LoginVault(app, a) { key }
        val old = LibraryStore(app, vault, a)
        old.favorites = listOf(home)
        old.rename(home, "旅行")
        old.record(first, 10_000L, 60_000L)
        old.complete(second)
        old.autoplay = true
        old.setSkipSettings(home, account, SkipSettings(10, 20))
        login().use { assertTrue(old.rememberLogin(home, it)) }
        val id = requireNotNull(old.loginId(home))
        val other = LibraryStore(app, LoginVault(app, b) { key })
        other.favorites = listOf(home)
        login().use { assertTrue(other.rememberLogin(home, it)) }
        val otherId = requireNotNull(other.loginId(home))
        assertNull(other.readLogin(home, id))
        for (profile in listOf(a, b)) {
            val list = SavedPlaylist("列表", listOf(first))
            assertEquals(PlaylistResult.SAVED, PlaylistStore(app, profile).save(home, account, list))
            assertEquals(BookmarkResult.SAVED, BookmarkStore(app, profile).save(first, MovieBookmark(0L, "收藏")))
            NewMovieStore(app, profile).scan(home, account, Catalog(listOf(one)), 20)
        }
        assertTrue(LibraryStore(app, a).deleteProfileData())
        assertNull(old.loginId(home))
        assertNull(vault.read(id, home))
        assertEmpty(a)
        assertEmpty(WatchProfile(UUID.randomUUID(), a.name))
        assertTrue(NewMovieStore(app, a).scan(home, account, catalog, 30).isEmpty())
        assertEquals(two, NewMovieStore(app, b).scan(home, account, catalog, 30).single().entry)
        assertEquals("列表", PlaylistStore(app, b).list(home, account).single().name)
        assertEquals("收藏", BookmarkStore(app, b).list(first).single().name)
        requireNotNull(other.readLogin(home, otherId)).use { assertEquals(account, it.account) }
    }

    @Test fun deletingDuringEncryptionPreventsTheInFlightSaveFromPublishing() = runBlocking {
        val store = LibraryStore(app, LoginVault(app, a) {
            runBlocking { assertTrue(LibraryStore(app, a).deleteProfileData()) }
            key
        })
        store.favorites = listOf(home)
        login().use { assertFalse(store.rememberLogin(home, it)) }
        assertNull(store.loginId(home))
        assertEmpty(a)
        val files = requireNotNull(app.noBackupFilesDir).listFiles().orEmpty()
        assertFalse(files.any { it.name.startsWith(a.storageName("login")) })
    }
}
