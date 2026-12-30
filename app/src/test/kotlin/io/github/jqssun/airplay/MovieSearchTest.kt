// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.Catalog
import io.github.jqssun.airplay.library.Entry
import io.github.jqssun.airplay.library.MovieSearch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MovieSearchTest {
    private fun movie(name: String) = Entry(name, false, 100, 1)

    @Test fun filtersOnlyPlayableMoviesAndPreservesOrderAndIdentity() = runBlocking {
        val first = movie("旅行.mp4")
        val other = first.copy(modified = 2)
        val last = movie("海边.mov")
        val search = MovieSearch(listOf(other, first.copy(directory = true), movie("旅行.srt"),
            first.copy(size = 0), last, first))
        assertEquals(listOf(other, last, first), search.matches("   "))
        val results = search.matches("旅行")
        assertEquals(2, results.size)
        assertSame(other, results.first())
        assertSame(first, results.last())
        assertTrue(search.matches("未找到").isEmpty())
        assertEquals(listOf(other, last, first), search.matches(""))
    }

    @Test fun simplifiedAndTraditionalTitlesMatchInEitherDirection() = runBlocking {
        val simplified = movie("电影花絮.mp4")
        val traditional = movie("電影院.mkv")
        val search = MovieSearch(listOf(simplified, traditional))
        assertEquals(listOf(simplified, traditional), search.matches("電影"))
        assertEquals(listOf(simplified, traditional), search.matches("电影"))
        assertEquals(listOf(traditional), search.matches("DYY"))
    }

    @Test fun initialsAndTermsIgnoreCaseWidthAndSeparators() = runBlocking {
        val movie = movie("家庭 录像 - ＡＢＣ 第０２集.MP4")
        val other = movie.copy(name = "家庭录像 第12集.mp4")
        val search = MovieSearch(listOf(movie, other))
        assertEquals(listOf(movie, other), search.matches("ＪＴｌｘ"))
        assertEquals(listOf(movie), search.matches("  jTlX    abc  ２ "))
        assertEquals(listOf(movie), search.matches("第2集"))
        assertTrue(search.matches("ABC 12").isEmpty())
    }

    @Test fun episodeNumbersIgnorePaddingAndDoNotMatchOtherNumbersOrFileExtensions() = runBlocking {
        val two = movie("Series.S01E02.mkv")
        val twelve = movie("Series.S01E12.mp4")
        val twenty = movie("Series.S01E20.mp4")
        val huge = movie("第999999999999999999999999999集.mp4")
        val catalog = Catalog(listOf(twenty, huge, twelve, two), limited = true)
        val search = MovieSearch(catalog.items)
        assertEquals(listOf(two), search.matches("2"))
        assertEquals(listOf(two), search.matches("0002"))
        assertEquals(listOf(twelve), search.matches("s01e12"))
        assertEquals(listOf(two), search.matches("s01e02"))
        assertEquals(listOf(two), search.matches("1e2"))
        assertTrue(search.matches("4").isEmpty())
        assertEquals(listOf(huge), search.matches("999999999999999999999999999"))
        assertNull(catalog.next(two))
    }

    @Test @Config(sdk = [24])
    fun minimumSdkSupportsLiteralNamesAndInitialsWithoutScriptConversion() = runBlocking {
        val traditional = movie("電影院 第2集.mkv")
        val search = MovieSearch(listOf(traditional, movie("電影 第20集.mkv")))
        assertEquals(listOf(traditional), search.matches("電影 第2"))
        assertEquals(listOf(traditional), search.matches("DYY 2"))
    }
}
