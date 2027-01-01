// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.CaptionMode
import io.github.jqssun.airplay.ui.SubtitleSelection
import io.github.jqssun.airplay.ui.readSubtitleFile
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SubtitleSelectionTest {
    private fun file(name: String) = Entry(name, false, 128, 0)
    private val movie = file("片段.mp4")
    private val files = Catalog(listOf(movie, file("片段.srt"), file("片段.zh.ass"),
        file("片段.zh.ssa"), file("片段.zh.vtt"))).sidecars(movie)

    @Test fun switchingAwayInterruptsAnOldReadAndAnotherFileStillLoads() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val interrupted = CompletableDeferred<Unit>()
        val waiting = CountDownLatch(1)
        val old = launch {
            readSubtitleFile {
                started.complete(Unit)
                try {
                    waiting.await(30, TimeUnit.SECONDS)
                } catch (e: InterruptedException) {
                    interrupted.complete(Unit)
                    throw IOException(e)
                }
                null
            }
            fail("A cancelled read must not publish a result")
        }
        try {
            withTimeout(10_000) {
                started.await()
                old.cancelAndJoin()
                interrupted.await()
            }
        } finally {
            waiting.countDown()
        }
        assertNull(readSubtitleFile { throw IOException() })
        val track = readSubtitleFile {
            Subtitles.parse("WEBVTT\n\n00:00.000 --> 00:01.000\n下一轨".toByteArray(), SubtitleFormat.WEBVTT)
        }
        assertEquals("下一轨", track?.at(0))
    }

    @Test fun failedOrPendingAutomaticTrackCanAdvanceDespiteAnEmbeddedSelection() {
        var selection = SubtitleSelection.preferred(files, "zh")
        assertEquals(SubtitleFormat.ASS, files[selection.fileIndex].format)
        assertNull(Subtitles.parse("broken".toByteArray(), files[selection.fileIndex].format))
        for (format in listOf(SubtitleFormat.SSA, SubtitleFormat.WEBVTT)) {
            selection = selection.next(files.size, 2, selectedEmbedded = 1)
            assertEquals(CaptionMode.FILE, selection.mode)
            assertEquals(format, files[selection.fileIndex].format)
        }
        // Repeated presses can arrive before Media3 reports the new embedded track.
        for (track in 0..1) {
            selection = selection.next(files.size, 2, selectedEmbedded = -1)
            assertEquals(SubtitleSelection(CaptionMode.EMBEDDED, track), selection)
            assertEquals(-1, selection.fileIndex)
        }
        selection = selection.next(files.size, 2, selectedEmbedded = 0)
        assertEquals(SubtitleSelection.preferred(files, "off"), selection)
        assertEquals(0, selection.next(files.size, 2, selectedEmbedded = 1).fileIndex)
    }

    @Test fun onlyBrokenFileCanBeTurnedOffAndRetried() {
        val one = files.takeLast(1)
        val first = SubtitleSelection.preferred(one, null)
        val off = first.next(1, 0, -1)
        assertEquals(CaptionMode.OFF, off.mode)
        assertEquals(-1, off.fileIndex)
        assertEquals(SubtitleSelection(CaptionMode.FILE, 0), off.next(1, 0, -1))
    }

    @Test fun automaticEmbeddedTrackAndNoAvailableTracksBothReachOff() {
        val auto = SubtitleSelection.preferred(files, "ja")
        assertEquals(-1, auto.fileIndex)
        val second = auto.next(files.size, 2, selectedEmbedded = 0)
        assertEquals(SubtitleSelection(CaptionMode.EMBEDDED, 1), second)
        assertEquals(CaptionMode.OFF, second.next(files.size, 2, 1).mode)
        val empty = SubtitleSelection.preferred(emptyList(), null)
        assertEquals(CaptionMode.OFF, empty.next(0, 0, -1).mode)
    }
}
