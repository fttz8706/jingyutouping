// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.library.BookmarkResult.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BookmarkStoreTest {
    private val app = RuntimeEnvironment.getApplication()
    private val store = BookmarkStore(app)
    private val folder = Folder.parse("192.168.0.11", "Home/冬季")
    private val account = "lan-reader"
    private val movie = Entry("小雪.mp4", false, 1024, 100)
    private val id = movie.identity(folder, account)
    private val mark = MovieBookmark(12_345L, "出发")

    @Test fun reopenKeepsMillisecondOrderIncludingZeroAndEqualLabels() {
        val start = MovieBookmark(0L, "片头")
        val later = mark.copy(positionMs = mark.positionMs + 1)
        val end = MovieBookmark(3_000_000_000L, "终点")
        for (bookmark in listOf(end, later, start, mark)) {
            assertEquals(SAVED, store.save(id, bookmark.copy(name = "  " + bookmark.name + "  ")))
        }
        assertEquals(DUPLICATE, store.save(id, mark.copy(name = "覆盖")))
        assertEquals(listOf(start, mark, later, end), BookmarkStore(app).list(id))
    }

    @Test fun recordsStayWithTheOriginalFileVersionLocationAndLogin() {
        assertEquals(SAVED, store.save(id, mark))
        val raw = app.getSharedPreferences("bookmarks", 0).all.toString()
        for (value in listOf(movie.name, folder.host, folder.share, "冬季", account)) {
            assertFalse(raw.contains(value))
        }
        for (other in listOf(
            movie.identity(folder, "guest"),
            movie.identity(folder.copy(host = "192.168.0.12"), account),
            movie.identity(folder.child("旅行"), account),
            movie.copy(name = "小雪2.mp4").identity(folder, account),
            movie.copy(size = 1025).identity(folder, account),
            movie.copy(modified = 101).identity(folder, account)
        )) {
            assertTrue(store.list(other).isEmpty())
            assertFalse(store.delete(other, mark))
            assertEquals(STALE, store.save(other, mark.copy(name = "新名称"), mark))
        }
        assertEquals(listOf(mark), store.list(id))
    }

    @Test fun renameKeepsThePositionAndRejectsOldMenuEdits() {
        val other = BookmarkStore(app)
        val renamed = mark.copy(name = "山顶")
        assertEquals(SAVED, store.save(id, mark))
        assertEquals(INVALID, store.save(id, mark.copy(positionMs = 10L), mark))
        assertEquals(SAVED, store.save(id, renamed, mark))
        assertFalse(other.delete(id, mark))
        assertEquals(STALE, other.save(id, mark.copy(name = "停车"), mark))
        assertEquals(listOf(renamed), other.list(id))
        assertTrue(other.delete(id, renamed))
        assertEquals(STALE, store.save(id, mark, renamed))
        assertTrue(store.list(id).isEmpty())
    }

    @Test fun bookmarksAndViewingHistoryAreIndependent() {
        val history = LibraryStore(app)
        val later = mark.copy(positionMs = 20_000L)
        history.record(id, 15_000L, 60_000L)
        assertEquals(SAVED, store.save(id, mark))
        assertEquals(SAVED, store.save(id, later))
        assertTrue(store.delete(id, mark))
        assertEquals(15_000L, history.point(id))
        history.complete(id)
        assertEquals(listOf(later), store.list(id))
        assertTrue(store.delete(id, later))
        assertTrue(history.finished(id))
        assertEquals(SAVED, store.save(id, mark))
        history.clearHistory()
        assertEquals(listOf(mark), store.list(id))
    }

    @Test fun invalidKeysTimesAndNamesCannotBeStored() {
        for (badId in listOf("", movie.name, id + "0", "x".repeat(64))) {
            assertEquals(INVALID, store.save(badId, mark))
            assertTrue(store.list(badId).isEmpty())
            assertFalse(store.delete(badId, mark))
        }
        assertEquals(INVALID, store.save(id, mark.copy(positionMs = -1L)))
        for (badName in listOf("", "   ", "一\n二", "\t前", "雪".repeat(BookmarkStore.MAX_NAME + 1))) {
            assertEquals(INVALID, store.save(id, mark.copy(name = badName)))
        }
        val longest = mark.copy(name = "雪".repeat(BookmarkStore.MAX_NAME))
        assertEquals(SAVED, store.save(id, longest))
        assertEquals(listOf(longest), store.list(id))
    }

    @Test fun fullMovieKeepsAllMarksAndStillAllowsRenameAndDelete() {
        val marks = List(BookmarkStore.MAX_BOOKMARKS) { mark.copy(positionMs = it.toLong()) }
        marks.forEach { assertEquals(SAVED, store.save(id, it)) }
        assertEquals(FULL, store.save(id, mark))
        assertEquals(marks, store.list(id))
        assertEquals(SAVED, store.save(movie.identity(folder, "guest"), mark))
        val renamed = marks.first().copy(name = "开始")
        assertEquals(SAVED, store.save(id, renamed, marks.first()))
        assertTrue(store.delete(id, renamed))
        assertEquals(SAVED, store.save(id, mark))
        assertEquals(marks.drop(1) + mark, store.list(id))
    }

    @Test fun malformedRowsAreIgnoredAndCannotSilentlyReplaceValidMarks() {
        assertEquals(SAVED, store.save(id, mark))
        val prefs = app.getSharedPreferences("bookmarks", 0)
        val key = prefs.all.keys.single()
        val prefix = key.substringBeforeLast('/') + "/"
        prefs.edit().putInt(key, 42)
            .putString(prefix + "-1", "起点")
            .putString(prefix + "001", "重复位置")
            .putString(prefix + "9223372036854775808", "超长")
            .putString(prefix + "2", " ")
            .putString(prefix + "3", "x".repeat(100))
            .apply()
        assertTrue(store.list(id).isEmpty())
        assertEquals(DUPLICATE, store.save(id, mark))
        assertFalse(store.delete(id, mark))
        val valid = mark.copy(positionMs = 1L)
        assertEquals(SAVED, store.save(id, valid))
        assertEquals(listOf(valid), store.list(id))
        assertEquals(42, prefs.getInt(key, 0))
    }
}
