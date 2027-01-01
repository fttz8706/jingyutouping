// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class MovieDirectoryTest {
    private fun movie(name: String, size: Long = 100, modified: Long = 1) =
        Entry(name, false, size, modified)
    private val folder = Entry("星河", true, 0, 1)
    private val two = movie("星河.第2集.mkv", 200, 2)
    private val four = movie("星河.S01E04.mkv", 400, 1)
    private val premiere = movie("星河.S02E01.mp4", 300, 3)
    private val film = movie("旅行.mp4", 350, 2)

    @Test fun defaultReusesTheCatalogAndReverseKeepsFoldersBeforeMovies() {
        val album = folder.copy(name = "相册")
        val special = movie("星河.SP01.mp4")
        val catalog = Catalog(listOf(film, album, folder, two, special, premiere, four))
        val group = requireNotNull(catalog.series.group(two))
        val original = MovieDirectory(catalog)
        assertSame(catalog.items, original.files)
        assertSame(catalog.series.root, original.root)
        assertSame(group.files, original.episodes(group))
        assertEquals(listOf(two, four, premiere, special), original.episodes(group))

        val reversed = MovieDirectory(catalog, MovieOrder.NAME_DESC)
        val folders = catalog.items.take(2).reversed()
        assertEquals(folders + catalog.items.drop(2).reversed(), reversed.files)
        assertEquals(folders + original.root.drop(2).reversed(), reversed.root)
        assertEquals(listOf(special, premiere, four, two), reversed.episodes(group))
    }

    @Test fun sizeAndTimeCompareLongValuesAndBreakTiesByNaturalFilename() {
        val first = movie("旅行2.mp4", Long.MAX_VALUE, Long.MIN_VALUE)
        val last = movie("旅行10.mp4", Long.MAX_VALUE, Long.MIN_VALUE)
        val small = movie("旅行3.mp4", 1, Long.MAX_VALUE)
        val catalog = Catalog(listOf(last, small, first, folder))
        fun view(order: MovieOrder) = MovieDirectory(catalog, order) { error("No history needed") }.files
        assertEquals(listOf(folder, first, small, last), view(MovieOrder.NAME))
        assertEquals(listOf(folder, last, small, first), view(MovieOrder.NAME_DESC))
        assertEquals(listOf(folder, first, last, small), view(MovieOrder.LARGEST))
        assertEquals(listOf(folder, first, last, small), view(MovieOrder.OLDEST))
        assertEquals(listOf(folder, small, first, last), view(MovieOrder.SMALLEST))
        assertEquals(listOf(folder, small, first, last), view(MovieOrder.NEWEST))
        assertSame(small, catalog.next(first))
    }

    @Test fun filteringReadsEachVideoOnceAndKeepsTheGroupEvenForOneRemainingEpisode() {
        val untouched = movie("新片.mp4")
        val catalog = Catalog(listOf(folder, two, four, film, untouched, movie("旅行.srt")))
        val group = requireNotNull(catalog.series.group(two))
        val reads = mutableListOf<Entry>()
        fun view(filter: MovieFilter) = MovieDirectory(catalog, filter = filter) {
            reads.add(it)
            when (it) {
                four -> 10_000L to true
                two -> 15_000L to false
                film -> 0L to true
                else -> 0L to false
            }
        }
        val watched = view(MovieFilter.WATCHED)
        assertEquals(listOf(folder, film, four), watched.files)
        assertSame(group, watched.root.last())
        assertSame(four, watched.episodes(group).single())
        val unfinished = view(MovieFilter.UNFINISHED)
        assertEquals(listOf(folder, two), unfinished.files)
        assertSame(group, unfinished.root.last())
        assertSame(two, unfinished.episodes(group).single())
        val videos = catalog.items.filter { it.isVideo }
        assertEquals(videos + videos, reads)
        val empty = MovieDirectory(catalog, filter = MovieFilter.UNFINISHED)
        assertEquals(listOf(folder), empty.root)
        assertTrue(empty.episodes(group).isEmpty())
    }

    @Test fun firstMatchingEpisodeDeterminesGroupPositionForTimeAndSize() {
        val catalog = Catalog(listOf(film, folder, two, four, premiere))
        val group = requireNotNull(catalog.series.group(four))
        val largest = MovieDirectory(catalog, MovieOrder.LARGEST)
        assertEquals(listOf(folder, group, film), largest.root)
        assertEquals(listOf(four, premiere, two), largest.episodes(group))
        val filtered = MovieDirectory(catalog, MovieOrder.LARGEST, MovieFilter.WATCHED) { 0L to (it != four) }
        assertEquals(listOf(folder, film, group), filtered.root)
        assertEquals(listOf(premiere, two), filtered.episodes(group))
        val latest = MovieDirectory(catalog, MovieOrder.NEWEST)
        assertEquals(listOf(folder, group, film), latest.root)
        assertEquals(listOf(premiere, two, four), latest.episodes(group))
        val earlier = MovieDirectory(catalog, MovieOrder.NEWEST, MovieFilter.WATCHED) { 0L to (it != premiere) }
        assertEquals(listOf(folder, film, group), earlier.root)
        assertEquals(listOf(two, four), earlier.episodes(group))
    }

    @Test fun filteringAFileVersionDoesNotResolveAmbiguousPlaybackOrReplaceQueueEntries() {
        val edition = movie("星河.S01E04.4K.mp4")
        val catalog = Catalog(listOf(two, four, edition, premiere))
        val queue = MovieQueue(listOf(premiere, two, edition))
        val saved = listOf(two, four, premiere)
        for (order in MovieOrder.entries) {
            val view = MovieDirectory(catalog, order, MovieFilter.WATCHED) { 0L to (it in saved) }
            assertEquals(saved.toSet(), view.files.toSet())
            assertNull(catalog.next(two))
            assertSame(edition, queue.next(two, catalog))
            assertNull(queue.next(edition, catalog))
            assertEquals(listOf(premiere, two, edition), queue.entries)
        }
        val replaced = four.copy(modified = four.modified + 1)
        val refreshed = MovieDirectory(Catalog(listOf(replaced)), filter = MovieFilter.WATCHED) { 0L to (it in saved) }
        assertTrue(refreshed.files.isEmpty())
    }

    @Test fun hiddenNextEpisodeKeepsItsNaturalPositionAndPartialListingsStayFlat() {
        val files = listOf(four, premiere, two)
        for (limited in listOf(false, true)) {
            val catalog = Catalog(files, limited)
            val view = MovieDirectory(catalog, MovieOrder.NEWEST, MovieFilter.WATCHED) { 0L to (it != four) }
            assertEquals(listOf(premiere, two), view.files)
            assertSame(if (limited) null else four, MovieQueue().next(two, catalog))
            assertSame(if (limited) null else premiere, MovieQueue().next(four, catalog))
            if (limited) assertSame(view.files, view.root)
        }
    }

    @Test fun aCancelledProgressLookupStopsTheScanImmediately() {
        val catalog = Catalog(listOf(two, four, film))
        var count = 0
        assertThrows(CancellationException::class.java) {
            MovieDirectory(catalog, filter = MovieFilter.WATCHED) {
                count++
                throw CancellationException()
            }
        }
        assertEquals(1, count)
    }
}
