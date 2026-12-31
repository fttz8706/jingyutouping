// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SeriesPlaybackTest {
    private fun file(name: String) = Entry(name, false, 2048, 1)
    private val two = file("星河.S01E02.mkv")
    private val ten = file("星河.S01E10.mkv")
    private val premiere = file("星河.S02E01.mkv")
    private val special = file("星河.S00E01.mp4")
    private val hd = file("星河.S01E10.1080p.mkv")
    private val uhd = file("星河.S01E10.2160p.mkv")

    @Test fun automaticNextStopsAtTheSeriesBoundaryAndNeverChoosesSpecials() {
        val extra = file("星河.特别篇.mp4")
        val sequel = file("星河传.S01E01.mkv")
        val catalog = Catalog(listOf(premiere, extra, ten, sequel, special, two))
        assertSame(ten, catalog.next(two))
        assertSame(premiere, catalog.next(ten))
        assertNull(catalog.next(premiere))
        assertNull(catalog.next(special))
        assertNull(catalog.next(extra))
        assertNull(catalog.next(two.copy(modified = 2)))
    }

    @Test fun aNewSeasonMustBeAdjacentAndStartAtEpisodeOne() {
        for (gap in listOf("星河.S02E02.mkv", "星河.S03E01.mkv")) {
            val catalog = Catalog(listOf(two, ten, file(gap)))
            assertNull(catalog.next(ten))
        }
        val old = file("星河 (2010).S01E01.mkv")
        val remake = file("星河 (2025).S01E02.mkv")
        assertNull(Catalog(listOf(old, remake)).next(old))
    }

    @Test fun onlyAnExplicitQueueMayChooseBetweenVersionsOrPlayASpecial() {
        val catalog = Catalog(listOf(two, hd, uhd, premiere, special))
        assertNull(MovieQueue().next(two, catalog))
        assertNull(Catalog(listOf(two, ten, file("星河.S01E10.mp4"))).next(two))
        val queue = MovieQueue(listOf(two, uhd, special, hd))
        assertSame(uhd, queue.next(two, catalog))
        assertSame(special, queue.next(uhd, catalog))
        assertSame(hd, queue.next(special, catalog))
        assertNull(queue.next(hd, catalog))
    }

    @Test fun partialListingsKeepExplicitQueuesButCannotInferEpisodes() {
        val catalog = Catalog(listOf(ten, two, premiere), limited = true)
        assertNull(catalog.next(two))
        assertNull(MovieQueue().next(ten, catalog))
        assertSame(two, MovieQueue(listOf(ten, two)).next(ten, catalog))
    }

    @Test fun filesKeepTheirOriginalOrderAndVersionSpecificSidecars() {
        val trip = file("旅行2.mp4")
        val later = file("旅行10.mp4")
        val poster = file("星河.S01E10.2160p.jpg")
        val subtitle = file("星河.S01E10.1080p.srt")
        val catalog = Catalog(listOf(uhd, hd, subtitle, later, two, trip, poster))
        assertEquals(listOf(trip, later, two, hd, uhd), catalog.items)
        assertSame(later, catalog.next(trip))
        assertNull(catalog.next(later))
        assertSame(poster, catalog.poster(uhd))
        assertNull(catalog.poster(hd))
        assertSame(subtitle, catalog.sidecar(hd))
        assertNull(catalog.sidecar(uhd))
    }

    @Test fun suggestionsRespectVersionChoiceAndResumePointsStayPrivate() = runBlocking {
        val store = LibraryStore(RuntimeEnvironment.getApplication())
        val folder = Folder.parse("192.168.2.3", "Share/剧集")
        val catalog = Catalog(listOf(two, hd, uhd, premiere))
        store.complete(two.identity(folder, "home"))
        store.record(hd.identity(folder, "home"), 65_000, 600_000)
        val queue = MovieQueue(listOf(two, uhd))
        assertNull(store.suggested(folder, "home", catalog, MovieQueue()))
        assertSame(uhd, store.suggested(folder, "home", catalog, queue))
        assertSame(hd, store.suggested(folder, "home", Catalog(listOf(two, hd)), MovieQueue()))
        assertNull(store.suggested(folder, "guest", catalog, queue))
        assertNull(store.suggested(folder.child("存档"), "home", catalog, queue))
        assertEquals(65_000L, store.point(hd.identity(folder, "home")))
        assertEquals(0L, store.point(uhd.identity(folder, "home")))
    }
}
