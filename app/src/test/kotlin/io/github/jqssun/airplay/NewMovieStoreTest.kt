// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NewMovieStoreTest {
    private val app = RuntimeEnvironment.getApplication()
    private val store = NewMovieStore(app)
    private val directory = File(app.noBackupFilesDir, "new_movies_v1")
    private val home = Folder.parse("192.168.1.28", "家庭/电影")
    private val user = "screen-viewer"
    private val old = Entry("原有.mp4", false, 1234, Long.MAX_VALUE)
    private val two = Entry("旅途第2集.mkv", false, 900, 200)
    private val ten = two.copy(name = "旅途第10集.mkv", modified = 1)

    private suspend fun scan(now: Long, vararg items: Entry) =
        store.scan(home, user, Catalog(items.toList()), now)

    @Test fun initialFilesAreNotNewAndLaterVersionsUseDiscoveryTimeAndNaturalOrder() = runBlocking {
        assertTrue(scan(10, old).isEmpty())
        val expected = listOf(NewMovie(two, 20), NewMovie(ten, 20))
        assertEquals(expected, scan(20, old, ten, two, two.copy(), old.copy(name = "海报.jpg"),
            old.copy(directory = true, name = "目录"), old.copy(name = "空.mp4", size = 0)))
        val latest = old.copy(name = "昨天.mp4", modified = 0)
        val copy = ten.copy()
        val rows = NewMovieStore(app).scan(home, user, Catalog(listOf(copy, latest, old, two)), 30)
        assertEquals(listOf(NewMovie(latest, 30)) + expected, rows)
        assertSame(copy, rows.last().entry)
    }

    @Test fun onlyCompleteListingsCanEstablishOrUpdateTheBaseline() = runBlocking {
        assertTrue(store.scan(home, user, Catalog(listOf(old), limited = true), 10).isEmpty())
        assertTrue(scan(20, old, two).isEmpty())
        assertTrue(store.scan(home, user, Catalog(listOf(ten), limited = true), 30).isEmpty())
        assertEquals(listOf(NewMovie(ten, 40)), scan(40, old, ten))
        assertTrue(store.scan(home, user, Catalog(listOf(ten), limited = true), 50).isEmpty())
        assertEquals(listOf(NewMovie(ten, 40)), scan(60, ten, two))
    }

    @Test fun removedFilesCannotAppearAndReturningFilesKeepTheirOriginalDates() = runBlocking {
        assertTrue(scan(10, old).isEmpty())
        assertEquals(listOf(NewMovie(two, 20)), scan(20, two))
        assertTrue(scan(30).isEmpty())
        assertEquals(listOf(NewMovie(two, 20)), scan(40, old, two))
        val renamed = two.copy(name = "新名字.mkv")
        val larger = renamed.copy(size = 12345)
        val rewritten = larger.copy(modified = 5)
        assertEquals(listOf(NewMovie(renamed, 50)), scan(50, renamed))
        assertEquals(listOf(NewMovie(larger, 60)), scan(60, larger))
        assertEquals(listOf(NewMovie(rewritten, 70)), scan(70, rewritten))
        assertEquals(listOf(NewMovie(two, 20)), scan(80, two))
    }

    @Test fun emptyBaselineSurvivesRestartAndRescansNeverExtendTheThirtyDayWindow() = runBlocking {
        val window = 30L * 24 * 60 * 60 * 1000
        assertTrue(scan(1).isEmpty())
        val first = NewMovieStore(app).scan(home, user, Catalog(listOf(old)), 10)
        assertEquals(listOf(NewMovie(old, 10)), first)
        assertTrue(scan(9, old).isEmpty())
        assertEquals(first, scan(9 + window, old))
        assertTrue(scan(10 + window, old).isEmpty())
        assertTrue(scan(100 + window, old).isEmpty())
    }

    @Test fun indexContainsNoPlaintextAndEachLoginPathAndHostStartsIndependently() = runBlocking {
        scan(1)
        scan(2, old)
        val index = directory.listFiles()!!.single()
        val raw = index.name + index.readText()
        assertTrue(raw.contains(old.identity(home, user)))
        for (value in listOf(home.host, home.label, user, old.name)) assertFalse(raw.contains(value))
        for ((folder, account) in listOf(home to "guest", home.child("别处") to user,
            home.copy(host = "192.168.1.29") to user)) {
            assertTrue(store.scan(folder, account, Catalog(listOf(old)), 3).isEmpty())
        }
        assertEquals(listOf(NewMovie(old, 2)), scan(4, old))
    }

    @Test fun damagedOrTruncatedIndexRebuildsWithoutAdvertisingExistingFiles() = runBlocking {
        scan(1, old)
        scan(2, old, two)
        val index = directory.listFiles()!!.single()
        index.writeBytes(index.readBytes().apply { this[lastIndex] = (last().toInt() xor 1).toByte() })
        assertTrue(scan(3, old, two, ten).isEmpty())
        index.writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(scan(4, old, two).isEmpty())
        assertEquals(listOf(NewMovie(ten, 5)), scan(5, old, two, ten))
    }

    @Test fun onlyTheNewestHundredVisibleFilesAreDisplayedButOthersKeepTheirDates() = runBlocking {
        val many = (1..120).map { two.copy(name = "短片$it.mp4") }
        scan(1)
        assertEquals(many.take(100), scan(2, *many.reversed().toTypedArray()).map { it.entry })
        assertEquals(listOf(NewMovie(old, 3), NewMovie(many.last(), 2)), scan(3, many.last(), old))
    }

    @Test fun scansFromDifferentInstancesAreSerializedAndCancelledWorkCannotPublish() = runBlocking {
        val first = async(start = CoroutineStart.UNDISPATCHED) { scan(1, old) }
        val second = async { NewMovieStore(app).scan(home, user, Catalog(listOf(old, two)), 2) }
        assertTrue(first.await().isEmpty())
        assertEquals(listOf(NewMovie(two, 2)), second.await())
        launch {
            cancel()
            scan(3, old, two, ten)
        }.join()
        assertEquals(listOf(NewMovie(ten, 4), NewMovie(two, 2)), scan(4, old, two, ten))
    }

    @Test fun scopeCountIsBoundedAndStorageErrorsAreReported() = runBlocking {
        for (i in 1..35) store.scan(home.child("目录$i"), user, Catalog(emptyList()), 1)
        assertEquals(32, directory.listFiles()!!.size)
        val path = File(directory, folderIdentity(home, user))
        assertTrue(path.mkdir())
        try {
            scan(2, old, two)
            fail("An unreadable scope must not be treated as a successful scan")
        } catch (_: IOException) {
            assertTrue(path.isDirectory)
        }
    }
}
