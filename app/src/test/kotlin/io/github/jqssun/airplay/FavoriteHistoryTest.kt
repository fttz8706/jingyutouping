// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FavoriteHistoryTest {
    private val app = RuntimeEnvironment.getApplication()
    private val store = LibraryStore(app)
    private val history = app.getSharedPreferences("resume", 0)
    private val account = "viewer"
    private val current = Folder.parse("192.168.1.20", "家庭视频")
    private val first = current.child("旅行")
    private val second = Folder.parse(current.host, "家庭录像/聚会")
    private val foreign = first.copy(host = "192.168.1.21")
    private val film = Entry("夏天.mp4", false, 1024, 100)
    private val other = film.copy(name = "冬天.mp4")

    // Use explicit timestamps so sorting assertions do not depend on wall-clock resolution.
    private fun save(
        folder: Folder, entry: Entry = film, user: String = account, time: Long = 100, position: Long = 10_000
    ): FavoriteResume {
        val id = entry.identity(folder, user)
        history.edit().putString(id, "$time:$position").apply()
        return FavoriteResume(folder, ResumeRow(entry, id, position, time))
    }

    @Test fun sameNameMoviesStayDistinctAndTiesKeepFavoriteOrderWithoutContactingOtherHosts() = runBlocking {
        store.favorites = listOf(first, foreign, second)
        val a = save(first)
        val b = save(second, time = 200, position = 20_000)
        val c = save(second, other)
        save(first, other, user = "guest", time = 300)
        save(first.child("未收藏"), time = 400)
        save(foreign, time = 500)
        val before = history.all
        val calls = mutableListOf<Folder>()
        val result = store.favoriteHistory(current, account) {
            calls.add(it)
            Catalog(listOf(film, other, Entry("未收藏", true, 0, 0)))
        }
        assertEquals(listOf(first, second), calls)
        assertEquals(FavoriteHistory(listOf(b, a, c), 0, 0), result)
        assertEquals(before, history.all)
        assertTrue(store.favoriteHistory(current, "someone") { Catalog(listOf(film, other)) }.entries.isEmpty())
    }

    @Test fun offlineDeniedAndReplacedFilesDoNotLeakTitlesOrDiscardOtherResults() = runBlocking {
        val denied = first.child("只读")
        val offline = first.child("离线")
        val restricted = first.child("撤权")
        store.favorites = listOf(offline, first, denied, restricted, second)
        for (folder in store.favorites) save(folder)
        val visible = save(second, other)
        val result = store.favoriteHistory(current, account) {
            when (it) {
                offline -> throw IOException()
                denied -> throw LibraryFailure("不可读取", action = LibraryAction.LOGIN)
                restricted -> throw SecurityException()
                first -> Catalog(listOf(film.copy(modified = 200)))
                else -> Catalog(listOf(film.copy(size = 10), other), limited = true)
            }
        }
        assertEquals(FavoriteHistory(listOf(visible), 3, 1), result)
        assertFalse(result.toString().contains(film.name))
        assertEquals(6, history.all.size)
    }

    @Test fun removalsAndClearingDuringAnotherListingInvalidateEarlierMatches() = runBlocking {
        val third = first.child("后来移除")
        store.favorites = listOf(first, second, third)
        val removed = save(first)
        val kept = save(second)
        val result = store.favoriteHistory(current, account) {
            if (it == second) store.favorites = listOf(second)
            assertNotEquals(third, it)
            Catalog(listOf(film), limited = it == first)
        }
        assertEquals(FavoriteHistory(listOf(kept), 0, 0), result)
        assertTrue(store.point(removed.row.id) > 0)
        store.favorites = listOf(first, second)
        val cleared = store.favoriteHistory(current, account) {
            if (it == second) store.clearHistory()
            Catalog(listOf(film))
        }
        assertTrue(cleared.entries.isEmpty())
    }

    @Test fun selectionReturnsTheFreshCatalogWithItsOwnSiblingsAndSidecars() = runBlocking {
        store.favorites = listOf(first)
        val selected = save(first)
        val caption = Entry("夏天.srt", false, 8, 105)
        val fresh = Catalog(listOf(film.copy(), other, caption))
        val result = store.recheckFavorite(current, account, selected) {
            assertEquals(first, it)
            fresh
        }
        assertSame(fresh, result)
        assertEquals(caption, result?.sidecar(film))
    }

    @Test fun staleAccountHostPathOrClearedProgressCannotTriggerAnotherRead() = runBlocking {
        store.favorites = listOf(first, foreign)
        val selected = save(first)
        val elsewhere = save(foreign)
        val notSaved = save(second)
        val noRead: suspend (Folder) -> Catalog = { error("Unexpected directory access") }
        assertNull(store.recheckFavorite(current, "guest", selected, noRead))
        assertNull(store.recheckFavorite(current, account, elsewhere, noRead))
        assertNull(store.recheckFavorite(current, account, notSaved, noRead))
        assertNull(store.recheckFavorite(current, account, elsewhere.copy(folder = first), noRead))
        store.forget(selected.row.id)
        assertNull(store.recheckFavorite(current, account, selected, noRead))
    }

    @Test fun selectionRejectsRevocationReplacementAndChangesWhileReading() = runBlocking {
        store.favorites = listOf(first)
        val selected = save(first)
        assertNull(store.recheckFavorite(current, account, selected) { throw SecurityException() })
        assertNull(store.recheckFavorite(current, account, selected) { throw LibraryFailure("已离线") })
        for (entry in listOf(film.copy(modified = 101), film.copy(size = 9), other)) {
            assertNull(store.recheckFavorite(current, account, selected) { Catalog(listOf(entry)) })
        }
        assertNull(store.recheckFavorite(current, account, selected) {
            store.favorites = emptyList()
            Catalog(listOf(film))
        })
        store.favorites = listOf(first)
        assertNull(store.recheckFavorite(current, account, selected) {
            store.clearHistory()
            Catalog(listOf(film))
        })
    }

    @Test fun cancellationStopsBothDiscoveryAndSelection() = runBlocking {
        store.favorites = listOf(first, second)
        val selected = save(first)
        val calls = mutableListOf<Folder>()
        val cancel: suspend (Folder) -> Catalog = { calls.add(it); throw CancellationException() }
        try {
            store.favoriteHistory(current, account, cancel)
            fail("Cancellation was swallowed")
        } catch (_: CancellationException) {
            assertEquals(listOf(first), calls)
        }
        try {
            store.recheckFavorite(current, account, selected, cancel)
            fail("Cancellation was swallowed")
        } catch (_: CancellationException) {
            assertEquals(listOf(first, first), calls)
        }
    }
}
