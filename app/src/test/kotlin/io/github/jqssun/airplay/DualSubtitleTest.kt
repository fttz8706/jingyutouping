// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.*
import org.junit.Assert.*
import org.junit.Test

class DualSubtitleTest {
    private fun entry(name: String) = Entry(name, false, 128, 1)
    private val first = entry("01.mp4")
    private val second = entry("02.mp4")
    private val playback = MoviePlayback(first) { 0 }
    private fun files(movie: Entry, vararg suffixes: String): List<CaptionFile> {
        val tracks = suffixes.map { entry(movie.name.substringBeforeLast('.') + "." + it) }
        return Catalog(tracks + movie).sidecars(movie)
    }

    @Test fun primaryAndSecondarySkipEachOtherAndCanBothBeTurnedOff() {
        val tracks = files(first, "srt", "en.vtt", "zh.ass")
        val secondary = SecondarySubtitle(tracks, playback, first)
        assertEquals(-1, secondary.index)
        var main = SubtitleSelection.preferred(tracks, null)
        secondary.next(main.fileIndex)
        assertEquals("en", secondary.file?.language)
        secondary.offset = 400
        main = main.next(tracks.size, 0, -1, secondary.index)
        assertEquals("zh", tracks[main.fileIndex].language)
        main = main.next(tracks.size, 0, -1, secondary.index)
        assertEquals(CaptionMode.OFF, main.mode)
        assertEquals("en", secondary.file?.language)
        assertEquals(400, secondary.offset)
        secondary.next(main.fileIndex)
        assertEquals("zh", secondary.file?.language)
        assertEquals(0, secondary.offset)
        secondary.next(main.fileIndex)
        assertNull(secondary.file)
        assertNull(playback.secondaryPreference)
    }

    @Test fun oneFileCanMoveBetweenTracksViaOffWithoutBeingSelectedTwice() {
        val tracks = files(first, "en.srt")
        val secondary = SecondarySubtitle(tracks, playback, first)
        secondary.next(0)
        assertNull(secondary.file)
        secondary.next(-1)
        assertEquals(0, secondary.index)
        val auto = SubtitleSelection.preferred(tracks, "en", secondary.index)
        assertEquals(-1, auto.fileIndex)
        val embedded = auto.next(1, 1, -1, secondary.index)
        assertEquals(CaptionMode.EMBEDDED, embedded.mode)
        assertEquals(CaptionMode.OFF, embedded.next(1, 1, 0, secondary.index).mode)
        assertEquals(0, secondary.index)
        secondary.next(-1)
        assertEquals(0, SubtitleSelection.preferred(tracks, null, secondary.index).fileIndex)
    }

    @Test fun automaticAndManualSelectionNeverChooseAnOccupiedFile() {
        val tracks = files(first, "srt", "en.srt", "en.ass", "zh-Hans.ssa", "zh-Hant.vtt")
        for (reserved in tracks.indices) {
            for (language in listOf(null, "en", "zh-Hans", "zh", "off")) {
                val auto = SubtitleSelection.preferred(tracks, language, reserved)
                assertNotEquals(reserved, auto.fileIndex)
            }
            var main = SubtitleSelection(CaptionMode.OFF)
            val cycle = List(tracks.size) {
                main = main.next(tracks.size, 0, -1, reserved)
                main.fileIndex
            }
            assertEquals(tracks.indices.filter { it != reserved } + -1, cycle)
        }
        assertEquals(2, tracks.preferredFile("en", 1))
        assertEquals(4, tracks.preferredFile("zh", 3))
    }

    @Test fun nextEpisodeResolvesByLanguageAndFormatAndResetsTimingEvenWhenFilesReorder() {
        val tracks = files(first, "srt", "en.vtt")
        val selected = SecondarySubtitle(tracks, playback, first)
        selected.next(0)
        selected.offset = -2_500
        playback.change(first, second, remote = true)
        val fresh = files(second, "srt", "en.srt", "en.vtt")
        val restored = SecondarySubtitle(fresh, playback, second)
        assertEquals("02.en.vtt", restored.file?.entry?.name)
        assertEquals(0, restored.offset)
        assertNotEquals(selected.index, restored.index)
        selected.next(0)
        assertEquals(SecondaryPreference("en", SubtitleFormat.WEBVTT), playback.secondaryPreference)
        playback.change(second, null)
        assertNull(playback.secondaryPreference)
        assertNull(SecondarySubtitle(tracks, MoviePlayback(first) { 0 }, first).file)
    }

    @Test fun missingOrAmbiguousLanguageIsNotReplacedByAnUnrelatedFile() {
        val preference = SecondaryPreference("en", SubtitleFormat.WEBVTT)
        assertEquals(0, preference.match(files(second, "en.ssa", "zh.ass")))
        assertEquals(-1, preference.match(files(second, "en.srt", "en.ass")))
        assertEquals(-1, preference.match(files(second, "en-US.vtt", "srt")))
        val firstTrack = SecondarySubtitle(files(first, "srt", "en.vtt"), playback, first)
        firstTrack.next(0)
        playback.change(first, second)
        val missing = SecondarySubtitle(emptyList(), playback, second)
        assertTrue(missing.missing)
        assertTrue(missing.showOption)
        assertNull(missing.file)
        missing.next(-1)
        assertFalse(missing.missing)
        assertTrue(missing.showOption)
        assertNull(playback.secondaryPreference)
    }

    @Test fun untaggedChoicesStayOnThisEpisode() {
        val secondary = SecondarySubtitle(files(first, "srt", "en.vtt"), playback, first)
        secondary.next(1)
        assertEquals(SubtitleFormat.SRT, secondary.file?.format)
        playback.change(first, second)
        assertNull(SecondarySubtitle(files(second, "srt", "en.vtt"), playback, second).file)
    }

    @Test fun bothTracksUseMediaTimeWithoutAccumulatingDriftOrApplyingSpeedTwice() {
        fun track(text: String) = Subtitles.parse(("00:00:01,000 --> 00:00:02,000\n" + text).toByteArray())
        val primary = track("早")
        val secondary = track("Late")
        val options = ViewingControls(1f, false) {}.apply { canAdjust = true }
        options.apply("earlier", 0)
        fun at(time: Long) = subtitlePairAt(primary, secondary, time, options.offset, 100)
        for (speed in listOf(1f, 1.25f, 1.5f, 2f, .75f)) {
            assertEquals(speed, options.speed)
            assertTrue(subtitlePollMs(speed) in 50L..100L)
            assertTrue(subtitlePollMs(speed) * speed <= 100f)
            assertEquals(SubtitlePair("早", null), at(900))
            repeat(2) { assertEquals(SubtitlePair("早", "Late"), at(1_100)) }
            assertEquals(SubtitlePair(null, "Late"), at(1_900))
            assertEquals(SubtitlePair(null, null), at(2_100))
            assertEquals(SubtitlePair("早", "Late"), at(1_500))
            options.apply("speed", 1_500)
        }
    }
}
