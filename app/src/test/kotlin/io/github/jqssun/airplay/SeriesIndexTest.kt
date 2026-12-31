// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import org.junit.Assert.*
import org.junit.Test

class SeriesIndexTest {
    private fun file(name: String) = Entry(name, false, 1024, 1)
    private val two = file("星河.第2集.mkv")
    private val ten = file("星河.第十集.mp4")
    private val version = file("星河.S01E02.4K.mp4")
    private val special = file("星河.SP01.mkv")

    @Test fun regularEpisodesAreCountedOnceWithAllEditionsAndSpecialsStillSelectable() {
        val next = file("星河第二季第一集.webm")
        val files = listOf(ten, special, version, next, two)
        for (source in listOf(files, files.reversed())) {
            val index = Catalog(source).series
            val group = index.root.single() as SeriesGroup
            assertEquals("星河", group.name)
            assertEquals(2, group.seasons)
            assertEquals(3, group.episodes)
            assertEquals(listOf(version, two, ten, next, special), group.files)
            files.forEach { assertSame(group, index.group(it)) }
            assertTrue(requireNotNull(index.episode(special)).special)
            assertNull(index.group(two.copy(modified = 99)))
        }
    }

    @Test fun aFolderWithTheSameNameAndUnclearVideosRemainRealEntries() {
        val folder = Entry("星河", true, 0, 1)
        val extra = file("星河.S01E02-03.mp4")
        val title = file("星河.mp4")
        val third = file("星河EP03.mkv")
        val catalog = Catalog(listOf(extra, two, folder, third, title, ten, file("星河.jpg")))
        val root = catalog.series.root
        assertSame(folder, root.first())
        assertTrue(title in root && extra in root)
        assertEquals(4, root.size)
        val group = root.filterIsInstance<SeriesGroup>().single()
        assertEquals(listOf(two, third, ten), group.files)
        assertSame(third, catalog.next(two))
        assertSame(ten, catalog.next(third))
        assertNull(catalog.next(ten))
    }

    @Test fun aSingleEpisodeSeveralEncodesOrAnIncompleteScanCannotCreateASeries() {
        for (catalog in listOf(
            Catalog(listOf(two, special, version)),
            Catalog(listOf(two, ten), limited = true),
            Catalog(listOf(file("旅行2.mp4"), file("旅行10.mp4"), file("第2集.mp4"), file("第10集.mp4")))
        )) {
            assertFalse(catalog.series.hasGroups)
            assertSame(catalog.items, catalog.series.root)
        }
    }

    @Test fun sameNameShowsStaySeparateByYearCaseAndDirectory() {
        val files = listOf("Lake (2012)", "Lake (2025)", "LAKE (2012)").flatMap { title ->
            listOf(file("$title.S01E02.mp4"), file("$title.S01E10.mp4"))
        }
        val catalog = Catalog(files.shuffled(kotlin.random.Random(23)))
        assertEquals(3, catalog.series.root.size)
        for ((first, second) in files.chunked(2)) {
            val group = requireNotNull(catalog.series.group(first))
            assertEquals(listOf(first, second), group.files)
            assertSame(second, catalog.next(first))
            assertNull(catalog.next(second))
            assertNull(Catalog(listOf(first)).series.group(first))
        }
    }

    @Test fun fullDirectoryHasExactlyOneRouteToEveryRealFile() {
        val entries = (1..1000).flatMap { listOf(file("节目$it.S01E10.mp4"), file("节目$it.S01E02.mp4")) }
        val catalog = Catalog(entries)
        val groups = catalog.series.root.filterIsInstance<SeriesGroup>()
        assertEquals(1000, groups.size)
        assertEquals(catalog.items, groups.flatMap { it.files })
    }
}
