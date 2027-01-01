// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class MultiFormatCatalogTest {
    private fun file(name: String, size: Long = 128L) = Entry(name, false, size, 4)
    private val movie = file("旅行.01.mkv")

    @Test fun syncSamplesMatchTheDocumentedOrderAndRestoreTheLongCueAtEightSeconds() {
        val film = file("JingyuCast-Sync.mp4")
        val samples = listOf("zh-Hans.ssa", "en.vtt", "srt", "zh-Hans.ass").map { file("JingyuCast-Sync.$it") }
        val tracks = Catalog(samples + film).sidecars(film)
        assertEquals(listOf("SRT", "WebVTT", "ASS", "SSA"), tracks.map { it.format.label })
        for (file in tracks.drop(1)) {
            val bytes = File("../docs", file.entry.name).readBytes()
            val captions = requireNotNull(Subtitles.parse(bytes, file.format))
            val prefix = file.format.label + " · "
            val long = prefix + if (file.language == "en") "Long cue" else "长句"
            val short = prefix + if (file.language == "en") "Short cue" else "短句"
            assertEquals(2, captions.at(100)?.lines()?.size)
            assertEquals(long, captions.at(5_999))
            assertEquals(short, captions.at(6_000))
            assertEquals(long, captions.at(8_000))
            assertEquals(short, captions.at(7_999))
            assertNull(captions.at(19_800))
        }
    }

    @Test fun untaggedFilesKeepSrtFirstAndShowEachFormatRegardlessOfListingOrder() {
        val files = listOf("SRT", "ass", "SsA", "vtt").map { file("旅行.01.$it") }
        for (i in files.indices) {
            val available = files.drop(i)
            val catalog = Catalog(available.reversed() + movie)
            val tracks = catalog.sidecars(movie)
            assertEquals(listOf(movie), catalog.items)
            assertSame(available.first(), catalog.sidecar(movie))
            assertEquals(available, tracks.map { it.entry })
            assertEquals(listOf("外挂 SRT", "外挂 ASS", "外挂 SSA", "外挂 WebVTT").drop(i), tracks.map { it.label })
            assertEquals(0, tracks.preferredFile(null))
            assertEquals(-1, tracks.preferredFile("off"))
        }
    }

    @Test fun exactLanguageThenFamilyCanSelectAcrossFormatsAndKeepDifferentTranslations() {
        val suffixes = listOf("en.ass", "eng.ass", "en.vtt", "en_us.ssa", "zh.SRT", "zh.ass", "zh-Hans.vtt")
        val files = suffixes.map { file("旅行.01.$it") }
        val catalog = Catalog(files.reversed() + movie)
        val tracks = catalog.sidecars(movie)
        assertNull(catalog.sidecar(movie))
        assertEquals(files, tracks.map { it.entry })
        assertEquals(listOf("en", "en", "en", "en-US", "zh", "zh", "zh-Hans"), tracks.map { it.language })
        assertEquals(0, tracks.preferredFile("en-GB"))
        assertEquals(3, tracks.preferredFile("en-US"))
        assertEquals(4, tracks.preferredFile("zh-CN"))
        assertEquals(6, tracks.preferredFile("zh-Hans"))
        assertEquals(-1, tracks.preferredFile("ja"))
        assertEquals("外挂 WebVTT · ${languageName("zh-Hans")}", tracks.last().label)
        assertFalse(tracks.last().label.contains(movie.name.substringBeforeLast('.')))
    }

    @Test fun wholeMovieStemTakesPriorityOverAnApparentLanguageSuffix() {
        val other = file("旅行.01.en.mp4")
        val same = file("旅行.01.en.srt")
        val tagged = file("旅行.01.en.zh-Hant.ssa")
        val catalog = Catalog(listOf(movie, other, same, tagged, file("旅行.010.en.vtt")))
        assertTrue(catalog.sidecars(movie).isEmpty())
        assertSame(same, catalog.sidecar(other))
        assertEquals(listOf(null, "zh-Hant"), catalog.sidecars(other).map { it.language })
        assertEquals(listOf(same, tagged), catalog.sidecars(other).map { it.entry })
    }

    @Test fun exactCaseWinsAndAmbiguousAlternativesAreNotGuessed() {
        val trip = file("Trip.mp4")
        val exact = file("Trip.ass")
        val lower = file("trip.ASS")
        val upper = file("TRIP.ass")
        val tagged = file("Trip.zh.vtt")
        val files = listOf(trip, lower, upper, file("trip.zh.vtt"), file("TRIP.ZH.VTT"))
        assertSame(lower, Catalog(listOf(trip, lower)).sidecar(trip))
        assertTrue(Catalog(files).sidecars(trip).isEmpty())
        assertEquals(listOf(exact, tagged), Catalog(files + exact + tagged).sidecars(trip).map { it.entry })
        val other = file("trip.mov")
        val catalog = Catalog(listOf(trip, other, lower, upper, tagged))
        assertEquals(listOf(tagged), catalog.sidecars(trip).map { it.entry })
        assertEquals(listOf(lower), catalog.sidecars(other).map { it.entry })
        assertFalse(catalog.containsCaption(upper))
    }

    @Test fun onlyCompleteTagsAndSupportedNonemptyFilesWithinTheLimitAreEligible() {
        val max = Subtitles.MAX_BYTES.toLong()
        val valid = file("旅行.01.jpn.Vtt", max)
        val rejected = listOf("zh.forced.srt", "zz.ssa", "en-.ass", "zh_.vtt", "en.webvtt", "ass.bak", "txt")
            .map { file("旅行.01.$it") } + listOf(file("旅行.01.srt", 0), file("旅行.01.ass", max + 1),
                file("旅行.01.ssa").copy(directory = true), file("旅行.02.en.vtt"))
        val catalog = Catalog(rejected + valid + movie)
        val match = catalog.sidecars(movie).single()
        assertSame(valid, match.entry)
        assertEquals("ja", match.language)
        assertEquals(SubtitleFormat.WEBVTT, match.format)
        assertTrue(catalog.containsCaption(valid))
        assertFalse(catalog.containsCaption(valid.copy()))
        assertTrue(catalog.sidecars(movie.copy(modified = 5)).isEmpty())
        for (file in rejected) assertFalse(catalog.containsCaption(file))
    }
}
