// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.readSubtitleFile
import io.github.jqssun.airplay.ui.subtitlePairAt
import java.io.File
import java.lang.ref.Reference
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class DualSubtitleLoopbackTest {
    private val folder = Folder.parse("192.168.1.1", "Share/家庭录像")

    private fun fixture(): SmbLibrary {
        val port = System.getenv("JINGYU_FIXTURE_PORT")?.toIntOrNull()
        assumeTrue("No loopback fixture", port != null)
        return SmbLibrary(requireNotNull(System.getenv("JINGYU_FIXTURE_USER")),
            requireNotNull(System.getenv("JINGYU_FIXTURE_PASSWORD"))) { client, _ ->
            client.connect("127.0.0.1", requireNotNull(port))
        }
    }

    private suspend fun SmbLibrary.readPair(primary: CaptionFile, secondary: CaptionFile) = coroutineScope {
        val first = async { readSubtitleFile { subtitles(folder, primary.entry) } }
        val second = async { readSubtitleFile { subtitles(folder, secondary.entry) } }
        first.await() to second.await()
    }

    @Test fun switchingEpisodesResolvesBothLanguagesAgainAndDeduplicatesOnlyMatchingCues() = runBlocking {
        fixture().use { session ->
            val old = session.browse(folder)
            val first = old.sidecars(old.items.single { it.name == "第2集.mp4" })
            val zh = first[first.preferredFile("zh")]
            val en = first[first.preferredFile("en")]
            val (ass, vtt) = session.readPair(zh, en)
            val mixed = subtitlePairAt(ass, vtt, 500, 0, 0)
            assertEquals("旅行\n海边", mixed.primary)
            assertEquals("Trip & sea", mixed.secondary)

            val fresh = session.browse(folder)
            assertNull(session.subtitles(folder, zh.entry))
            assertNull(session.subtitles(folder, en.entry))
            // SmbLibrary holds catalogs weakly. Keep them alive across suspension as LibraryScreen does.
            Reference.reachabilityFence(old)
            val next = fresh.sidecars(fresh.items.single { it.name == "第10集.mp4" })
            val (primary, secondary) = session.readPair(next[next.preferredFile("zh")], next[next.preferredFile("en")])
            Reference.reachabilityFence(fresh)
            // Both SRT files contain the same text. A time shift can put them on different cues.
            val same = subtitlePairAt(primary, secondary, 4_050, 0, 0)
            assertEquals("按遥控器上键打开播放设置", same.primary)
            assertNull(same.secondary)
            val shifted = subtitlePairAt(primary, secondary, 4_050, 0, 400)
            assertEquals(same.primary, shifted.primary)
            assertTrue(shifted.secondary?.contains("外挂字幕测试") == true)
        }
    }

    @Test fun brokenCompanionDoesNotHideTheOtherTrackOrBlockSwitching() = runBlocking {
        fixture().use { session ->
            val catalog = session.browse(folder)
            val tracks = catalog.sidecars(catalog.items.single { it.name == "第2集.mp4" })
            val english = tracks[tracks.preferredFile("en")]
            val (bad, good) = session.readPair(tracks[tracks.preferredFile("fr")], english)
            assertNull(bad)
            val alone = subtitlePairAt(bad, good, 500, 0, 0)
            assertNull(alone.primary)
            assertEquals("Trip & sea", alone.secondary)
            val replacement = tracks.single { it.format == SubtitleFormat.SSA }
            val other = readSubtitleFile { session.subtitles(folder, replacement.entry) }
            Reference.reachabilityFence(catalog)
            val both = subtitlePairAt(other, good, 500, 0, 0)
            assertEquals("旧版字幕", both.primary)
            assertEquals(alone.secondary, both.secondary)
        }
    }

    @Test fun syncSamplesKeepIndependentOffsetsAcrossOverlapsPausesAndBackwardSeeks() {
        fun sample(suffix: String, format: SubtitleFormat) = requireNotNull(
            Subtitles.parse(File("../docs/JingyuCast-Sync.$suffix").readBytes(), format)
        )
        val en = sample("en.vtt", SubtitleFormat.WEBVTT)
        val zh = sample("zh-Hans.ass", SubtitleFormat.ASS)
        fun at(position: Long) = subtitlePairAt(zh, en, position, 100, -100)
        for (ms in listOf(6_000L, 6_000L, 8_000L, 6_000L)) {
            val pair = at(ms)
            assertEquals(if (ms == 6_000L) "ASS · 长句" else "ASS · 短句", pair.primary)
            assertEquals(if (ms == 6_000L) "WebVTT · Short cue" else "WebVTT · Long cue", pair.secondary)
        }
        val ssa = sample("zh-Hans.ssa", SubtitleFormat.SSA)
        val srt = sample("srt", SubtitleFormat.SRT)
        val changed = subtitlePairAt(ssa, srt, 8_000, 0, 0)
        assertEquals("SSA · 长句", changed.primary)
        assertEquals("选择字幕大小，按确认键切换", changed.secondary)
    }
}
