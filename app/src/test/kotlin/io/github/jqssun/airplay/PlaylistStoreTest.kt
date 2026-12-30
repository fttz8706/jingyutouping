// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.library.PlaylistResult.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaylistStoreTest {
    private val app = RuntimeEnvironment.getApplication()
    private val store = PlaylistStore(app)
    private val folder = Folder.parse("192.168.0.11", "Home/冬季")
    private val account = "lan-reader"
    private val first = Entry("小雪.mp4", false, 1024, 100)
    private val second = first.copy(name = "大雪.mp4")
    private val third = first.copy(name = "冬至.mp4")
    private val queue = MovieQueue(listOf(third, first, second))
    private val playlist = SavedPlaylist.fromQueue("  周末 / 晚上  ", queue, folder, account)

    @Test fun reopenUsesOnlyTheCurrentLoginAndRestoresOriginalOrder() {
        assertEquals(SAVED, store.save(folder, account, playlist))
        val saved = PlaylistStore(app).list(folder, account).single()
        assertEquals("周末 / 晚上", saved.name)
        val fresh = third.copy()
        val catalog = Catalog(listOf(first, second, fresh))
        val restored = saved.resolve(catalog, folder, account)
        assertEquals(queue.entries, restored)
        assertSame(fresh, restored.first())
        val raw = app.getSharedPreferences("playlists", 0).all.toString()
        for (text in listOf(folder.host, folder.share, "冬季", account, first.name, second.name, third.name)) {
            assertFalse(raw.contains(text))
        }
        for ((location, user) in listOf(
            folder.copy(host = "192.168.0.12") to account, folder.child("雪") to account, folder to "other"
        )) {
            assertTrue(store.list(location, user).isEmpty())
            assertFalse(store.delete(location, user, saved))
            assertTrue(saved.resolve(catalog, location, user).all { it == null })
        }
    }

    @Test fun replacedMissingAndUnlistedFilesStayInTheirSlotsUntilExplicitlyRemoved() {
        assertEquals(SAVED, store.save(folder, account, playlist))
        for (replacement in listOf(first.copy(size = 20), first.copy(modified = 101),
            first.copy(name = "改名.mp4"), first.copy(directory = true))) {
            val listing = Catalog(listOf(second, replacement, third))
            val resolved = playlist.resolve(listing, folder, account)
            assertEquals(listOf(third, null, second), resolved)
            assertEquals(second, MovieQueue(resolved.filterNotNull()).next(third, listing))
        }
        val partial = Catalog(listOf(first), limited = true)
        assertEquals(listOf(null, first, null), playlist.resolve(partial, folder, account))
        assertEquals(playlist, store.list(folder, account).single())
        val edited = playlist.copy(ids = playlist.ids.filterIndexed { i, _ -> i != 1 })
        assertEquals(SAVED, store.save(folder, account, edited, playlist))
        val reopened = PlaylistStore(app).list(folder, account).single()
        assertEquals(listOf(third, second), reopened.resolve(Catalog(queue.entries), folder, account))
    }

    @Test fun reorderingAndRenamingAreAtomicAndRejectStaleOrDuplicateEdits() {
        val other = playlist.copy(name = "周五")
        assertEquals(SAVED, store.save(folder, account, playlist))
        assertEquals(SAVED, store.save(folder, account, other))
        assertEquals(DUPLICATE, store.save(folder, account, other.copy(name = " 周五 ")))
        assertEquals(DUPLICATE, store.save(folder, account, other, playlist))
        val reordered = playlist.copy(ids = playlist.ids.reversed())
        assertEquals(SAVED, store.save(folder, account, reordered, playlist))
        val oldStore = PlaylistStore(app)
        assertFalse(oldStore.delete(folder, account, playlist))
        assertEquals(STALE, oldStore.save(folder, account, playlist, playlist))
        val renamed = reordered.copy(name = "周末")
        assertEquals(SAVED, store.save(folder, account, renamed, reordered))
        assertEquals(setOf(other, renamed), oldStore.list(folder, account).toSet())
        assertTrue(store.delete(folder, account, renamed))
        assertEquals(STALE, oldStore.save(folder, account, reordered, renamed))
        assertEquals(listOf(other), store.list(folder, account))
    }

    @Test fun invalidNamesAndInvalidOrDuplicateIdsAreRejected() {
        for (name in listOf("", "  ", "周\n末", "雪".repeat(PlaylistStore.MAX_NAME + 1))) {
            assertEquals(INVALID, store.save(folder, account, playlist.copy(name = name)))
        }
        val tooMany = (0..MovieQueue.MAX).map { it.toString().padStart(64, '0') }
        for (ids in listOf(emptyList(), listOf(first.name), playlist.ids + playlist.ids.first(), tooMany)) {
            assertEquals(INVALID, store.save(folder, account, playlist.copy(ids = ids)))
        }
        assertTrue(store.list(folder, account).isEmpty())
        val max = playlist.copy(name = "雪".repeat(PlaylistStore.MAX_NAME), ids = tooMany.drop(1))
        assertEquals(SAVED, store.save(folder, account, max))
        assertEquals(max, store.list(folder, account).single())
    }

    @Test fun fullFolderAllowsEditsAndDoesNotEvictAnotherList() {
        val lists = List(PlaylistStore.MAX_LISTS) { playlist.copy(name = "周末$it") }
        lists.forEach { assertEquals(SAVED, store.save(folder, account, it)) }
        assertEquals(FULL, store.save(folder, account, playlist))
        assertEquals(lists.toSet(), store.list(folder, account).toSet())
        assertEquals(SAVED, store.save(folder, account, playlist, lists.first()))
        assertEquals(SAVED, store.save(folder, "other", playlist))
        assertTrue(store.delete(folder, account, playlist))
        assertEquals(SAVED, store.save(folder, account, lists.first()))
        assertEquals(listOf(playlist), store.list(folder, "other"))
    }

    @Test fun corruptRecordsAreHiddenAndNeverSilentlyReplaced() {
        assertEquals(SAVED, store.save(folder, account, playlist))
        val prefs = app.getSharedPreferences("playlists", 0)
        val key = prefs.all.keys.single()
        prefs.edit().putInt(key, 1)
            .putString(key + "1", "bad")
            .putString(key + "2", "a".repeat(7000))
            .putString(key + "3", (playlist.ids + playlist.ids).joinToString(",")).apply()
        assertTrue(store.list(folder, account).isEmpty())
        assertEquals(DUPLICATE, store.save(folder, account, playlist))
        assertEquals(STALE, store.save(folder, account, playlist, playlist))
        assertFalse(store.delete(folder, account, playlist))
        val other = playlist.copy(name = "另外一张")
        assertEquals(SAVED, store.save(folder, account, other))
        assertEquals(listOf(other), store.list(folder, account))
        assertEquals(1, prefs.getInt(key, 0))
    }

    @Test fun folderIdentityStillReadsExistingEpisodeSkipSettings() {
        val key = "e581082f2fa64247a92c90902a2a2be9bf8ca451f498176babcca0a30bda196a"
        app.getSharedPreferences("episode_skips", 0).edit().putString(key, "100:10:20").apply()
        assertEquals(SkipSettings(10, 20), LibraryStore(app).skipSettings(folder, account))
    }
}
