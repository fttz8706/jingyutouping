// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.renderer.MAX_MEDIA_MS
import org.junit.Assert.*
import org.junit.Test

class MovieTimeTest {
    @Test fun blankFieldsDefaultToZeroOnlyAfterTheFirstDigit() {
        assertNull(MovieTime().targetMs(5_000))
        assertEquals(0L, MovieTime(seconds = "0").targetMs(1))
        assertEquals(120_000L, MovieTime(minutes = "02").targetMs(150_000))
        assertEquals(3_605_000L, MovieTime("1", "", "05").targetMs(4_000_000))
        assertEquals("00:00:00", movieTimeLabel(0))
        assertEquals("00:59:59", movieTimeLabel(3_599_999))
        assertEquals("01:00:05", movieTimeLabel(3_605_000))
    }

    @Test fun rejectsMalformedComponentsWithoutCarryingOrTruncating() {
        for (bad in listOf(" ", "1 ", "+1", "-1", "１", "a", "1.5", "00000000000", "9".repeat(100))) {
            assertNull(MovieTime(hours = bad).targetMs(Long.MAX_VALUE))
        }
        for (bad in listOf("60", "99", "000", "-1", "３", "+2")) {
            assertNull(MovieTime(minutes = bad).targetMs(Long.MAX_VALUE))
            assertNull(MovieTime(seconds = bad).targetMs(Long.MAX_VALUE))
        }
    }

    @Test fun targetMustPrecedeTheKnownEndEvenByOneMillisecond() {
        val time = MovieTime(minutes = "1", seconds = "2")
        for (duration in listOf(Long.MIN_VALUE + 1, -1L, 0L, 61_999L, 62_000L)) {
            assertNull(time.targetMs(duration))
        }
        assertEquals(62_000L, time.targetMs(62_001))
    }

    @Test fun longMoviesRetainAllHoursAndRespectMedia3ConversionLimit() {
        val longMovie = requireNotNull(MovieTime("123", "59", "59").targetMs(446_400_000))
        assertEquals(446_399_000L, longMovie)
        assertEquals("123:59:59", movieTimeLabel(longMovie))
        val lastSecond = MovieTime("2562047788", "00", "54")
        assertEquals(MAX_MEDIA_MS / 1000 * 1000, lastSecond.targetMs(Long.MAX_VALUE))
        assertNull(lastSecond.copy(seconds = "55").targetMs(Long.MAX_VALUE))
        assertNull(MovieTime("9999999999").targetMs(Long.MAX_VALUE))
    }

    @Test fun requestedTimeMatchesLoopBoundariesAndOffsetSubtitles() {
        val loop = RepeatRange(10_000, 15_000)
        val cues = requireNotNull(Subtitles.parse("1\n00:00:09,500 --> 00:00:14,500\n片段\n".toByteArray()))
        val a = requireNotNull(MovieTime(seconds = "10").targetMs(20_000))
        val b = requireNotNull(MovieTime(seconds = "15").targetMs(20_000))
        assertEquals(loop, loop.seek(a))
        assertEquals(RepeatRange(), loop.seek(b))
        assertNull(cues.at(b - 500))
        assertEquals("片段", cues.at(a - 500))
    }
}
