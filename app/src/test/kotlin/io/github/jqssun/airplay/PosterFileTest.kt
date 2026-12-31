// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import org.junit.Assert.*
import org.junit.Test

class PosterFileTest {
    private fun file(name: String, size: Long = 500) = Entry(name, false, size, 1)
    private val movie = file("旅行.第2集.mkv")
    private val next = file("旅行.第10集.mp4")

    @Test fun exactWholeNamesBeatSuffixesWithoutChangingEpisodesOrSubtitles() {
        val cover = file("旅行.第2集.JpG")
        val second = file("旅行.第10集-poster.webp")
        val subtitle = file("旅行.第2集.srt")
        val entries = listOf(file("旅行.第2集-poster.png"), movie, file("旅行.第20集.jpg"),
            second, file("旅行.jpg"), file("旅行.第2集.png"), next, cover, subtitle)
        for (files in listOf(entries, entries.reversed())) {
            val catalog = Catalog(files)
            assertEquals(listOf(movie, next), catalog.items)
            assertSame(cover, catalog.poster(movie))
            assertSame(second, catalog.poster(next))
            assertSame(subtitle, catalog.sidecar(movie))
            assertSame(next, catalog.next(movie))
            assertNull(catalog.poster(movie.copy(modified = 2)))
            assertNull(catalog.poster(cover))
        }
    }

    @Test fun onlyCompleteSingleMovieDirectoriesUseGenericArt() {
        val folder = file("folder.jpg")
        val poster = file("Poster.JPEG")
        val base = listOf(movie, folder)
        assertSame(folder, Catalog(base).poster(movie))
        assertSame(poster, Catalog(base + poster).poster(movie))
        assertNull(Catalog(base + poster, limited = true).poster(movie))
        assertNull(Catalog(base + poster + next).poster(movie))
        val specific = file("旅行.第2集-poster.png")
        assertSame(specific, Catalog(base + poster + specific).poster(movie))
        assertSame(specific, Catalog(base + specific, limited = true).poster(movie))
    }

    @Test fun preferredFormatAndCaseAreDeterministicAndAmbiguousNamesAreIgnored() {
        val film = file("Trip.mov")
        val lower = file("trip.jpg")
        val upper = file("TRIP.jpg")
        val exact = file("Trip.PNG")
        assertSame(lower, Catalog(listOf(film, lower)).poster(film))
        assertNull(Catalog(listOf(film, lower, upper)).poster(film))
        assertSame(exact, Catalog(listOf(film, lower, upper, exact)).poster(film))
        val formats = listOf("jpg", "jpeg", "png", "webp").map { file("Trip.$it") }
        for (i in formats.indices) {
            assertSame(formats[i], Catalog(formats.drop(i).reversed() + film).poster(film))
        }
    }

    @Test fun similarMovieNamesCannotBorrowOneAnothersImages() {
        val original = file("Trip.mov")
        val other = file("trip.mp4")
        val sequel = file("Trip-poster.mkv")
        val first = file("Trip.jpg")
        val third = file("Trip-poster.jpg")
        val catalog = Catalog(listOf(original, other, sequel, first, third))
        assertSame(first, catalog.poster(original))
        assertNull(catalog.poster(other))
        assertSame(third, catalog.poster(sequel))
        assertNull(Catalog(listOf(original, sequel, third)).poster(original))
    }

    @Test fun onlySmallSupportedFilesCanBecomeCovers() {
        for (bad in listOf(file("旅行.第2集.jpg", 0), file("旅行.第2集.jpg", POSTER_MAX_BYTES + 1L),
            file("旅行.第2集.jpg", Long.MAX_VALUE), file("旅行.第2集.svg"),
            file("旅行.第2集.jpg").copy(directory = true), file("旅行.第20集.jpg"))) {
            assertNull(Catalog(listOf(movie, bad)).poster(movie))
        }
        val max = file("旅行.第2集.png", POSTER_MAX_BYTES.toLong())
        assertSame(max, Catalog(listOf(movie, max)).poster(movie))
    }

    @Test fun unlistedImagesNeverStartASmbConnection() {
        val folder = Folder.parse("192.168.1.1", "Share")
        val catalog = Catalog(listOf(movie, file("旅行.第2集.png")))
        SmbLibrary("test", "test") { _, _ -> error("Unexpected SMB connection") }.use {
            assertNull(it.posterBytes(folder, requireNotNull(catalog.poster(movie))))
            assertNull(it.posterBytes(folder, movie))
        }
    }
}
