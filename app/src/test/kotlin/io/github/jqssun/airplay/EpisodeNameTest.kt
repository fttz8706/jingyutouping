// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.Entry
import io.github.jqssun.airplay.library.EpisodeName
import io.github.jqssun.airplay.library.episodeName
import org.junit.Assert.*
import org.junit.Test

class EpisodeNameTest {
    private fun parse(name: String) = episodeName(Entry(name, false, 1024, 1))

    @Test fun explicitMarkersAllowPaddingSeparatorsAndKnownMediaTags() {
        for (name in listOf("迷城.S01E02.1080p.WEB-DL.x264.AAC.mkv", "迷城 1x02.mp4", "迷城_s1_e2.MOV",
            "迷城.EP02.m4v", "迷城[E02][2160p][HEVC].webm", "迷城S01E002.4K.HDR10+.mkv")) {
            assertEquals(name, EpisodeName("迷城", 1, 2), parse(name))
        }
        assertEquals(EpisodeName("Space", 12, 106), parse("Space.s12e106.mkv"))
    }

    @Test fun chineseSeasonsAndEpisodesUseNumericValues() {
        assertEquals(EpisodeName("迷城", 1, 2), parse("迷城第2集.mp4"))
        assertEquals(EpisodeName("迷城", 1, 10), parse("迷城 第１０集.1080p.mkv"))
        assertEquals(EpisodeName("迷城", 2, 10), parse("迷城第二季第十集.mp4"))
        assertEquals(EpisodeName("迷城", 2, 21), parse("迷城.第2季.第二十一话.mkv"))
        assertEquals(EpisodeName("迷城", 10, 12), parse("迷城第十季 第十二話.mkv"))
    }

    @Test fun titleIdentityPreservesSpellingPunctuationAndYear() {
        for (title in listOf("Lake (2020)", "Lake (2022)", "LAKE", "Lake", "A.B-1", "A B-1")) {
            assertEquals(EpisodeName(title, 2, 3), parse("$title.S02E03.mkv"))
        }
    }

    @Test fun specialsAndZeroIndicesNeverLookLikeRegularEpisodes() {
        assertEquals(EpisodeName("迷城", 1, 0, true), parse("迷城.特别篇.mp4"))
        assertEquals(EpisodeName("迷城", 1, 2, true), parse("迷城.SP02.720p.mp4"))
        assertEquals(EpisodeName("迷城", 1, 1, true), parse("迷城番外篇1.mkv"))
        assertEquals(EpisodeName("迷城", 0, 1, true), parse("迷城.S00E01.mkv"))
        assertEquals(EpisodeName("迷城", 2, 0, true), parse("迷城.S02E00.mkv"))
        assertEquals(EpisodeName("迷城", 2, 3, true), parse("迷城.S02E03.特别篇.mkv"))
    }

    @Test fun rejectsAmbiguousNumbersRangesAndExtraMaterial() {
        for (name in listOf("第2集", "S01E02", "EP01", "02", "迷城 02", "迷城.2025-01-05", "迷城.1080p",
            "迷城.1920x1080", "迷城.720x48", "迷城.S01E02-03", "迷城.S01E02E03", "迷城.S01E02.S02E01",
            "迷城.第2集-第3集", "迷城.第十十集", "迷城.EP100000", "迷城.EP03.Trailer", "Step02", "Trip.4K")) {
            assertNull(name, parse("$name.mp4"))
        }
    }

    @Test fun onlyPlayableFilesAreCandidates() {
        val video = Entry("迷城.S01E02.mp4", false, 1024, 1)
        assertNull(episodeName(video.copy(directory = true)))
        assertNull(episodeName(video.copy(size = 0)))
        assertNull(parse("迷城.S01E02.srt"))
        assertNull(parse("迷城.S01E02.jpg"))
    }
}
