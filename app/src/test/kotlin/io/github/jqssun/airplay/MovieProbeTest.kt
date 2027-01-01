package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MovieProbeTest {
    private val sample by lazy { File("../docs/JingyuCast-Tracks.mp4").readBytes() }
    private val entry get() = Entry("电影.mp4", false, sample.size.toLong(), 1)

    private class Reader(val bytes: ByteArray, val maxRead: Int = Int.MAX_VALUE) : MediaReader {
        val offsets = mutableListOf<Long>()
        var received = 0
        var closes = 0

        override fun read(at: Long, buffer: ByteArray, count: Int): Int {
            offsets.add(at)
            val n = minOf(count, bytes.size - at.toInt(), maxRead)
            bytes.copyInto(buffer, 0, at.toInt(), at.toInt() + n)
            received += n
            return n
        }

        override fun close() { closes++ }
    }

    @Test fun readsTheIndexOnlyAndKeepsBothAudioTracksAndChineseText() {
        val reader = Reader(sample)
        val details = probeMovie(entry) { reader }
        assertTrue(details.durationMs!! in 19_900..20_100)
        assertEquals(1280, details.width)
        assertEquals(720, details.height)
        assertEquals("H.264", details.videoCodec)
        assertEquals(2, details.audio.size)
        assertTrue(details.audio.all { it.contains("AAC") })
        assertTrue(details.subtitles.single().contains("中文"))
        assertTrue(reader.received <= 64 * 1024)
        assertEquals(1, reader.closes)
    }

    @Test fun matroskaTrackMetadataNeedsNoPlayableFrame() {
        // EBML header, segment info (1000 ms), VP8 track at 640 × 360, empty cluster.
        val data = ("1a45dfa3 87 4282 84 7765626d 18538067 ff " +
            "1549a966 87 4489 84 447a0000 " +
            "1654ae6b 99 ae 97 d78101 838101 8685565f565038 e088 b0820280 ba820168 " +
            "1f43b675 83 e78100").replace(" ", "").hexToByteArray()
        val reader = Reader(data)
        val details = probeMovie(Entry("影片.webm", false, data.size.toLong(), 1)) { reader }
        assertEquals(MovieDetails(1000L, 640, 360, "VP8"), details)
        assertEquals(1, reader.closes)
    }

    @Test fun jumpsAcrossLargeBoxesToTheMovieIndexAndBoundsRepeatedSeeks() {
        val ftyp = ByteBuffer.wrap(sample).int
        val gap = 512 * 1024
        fun padded(boxes: Int): Reader {
            val data = ByteBuffer.allocate(sample.size + boxes * gap)
            data.put(sample, 0, ftyp)
            repeat(boxes) {
                data.putInt(gap).put("free".toByteArray())
                data.position(data.position() + gap - 8)
            }
            data.put(sample, ftyp, sample.size - ftyp)
            return Reader(data.array())
        }
        val reader = padded(1)
        assertEquals("H.264", probeMovie(entry.copy(size = reader.bytes.size.toLong())) { reader }.videoCodec)
        assertEquals(listOf(0L, ftyp.toLong() + gap), reader.offsets)
        assertEquals(1, reader.closes)
        val over = padded(10)
        assertThrows(IOException::class.java) { probeMovie(entry.copy(size = over.bytes.size.toLong())) { over } }
        assertEquals(9, over.offsets.size)
        assertEquals(1, over.closes)
    }

    @Test fun shortResponsesCannotCauseUnboundedRequests() {
        val reader = Reader(sample, maxRead = 1)
        assertThrows(IOException::class.java) { probeMovie(entry) { reader } }
        assertEquals(64, reader.offsets.size)
        assertEquals(1, reader.closes)
    }

    @Test fun rejectsNonVideosBeforeOpenAndClosesOnInvalidData() {
        assertThrows(IllegalArgumentException::class.java) {
            probeMovie(entry.copy(directory = true)) { error("unexpected open") }
        }
        val reader = Reader(ByteArray(200))
        assertThrows(IOException::class.java) { probeMovie(entry.copy(size = 200)) { reader } }
        assertEquals(1, reader.closes)
    }

    @Test fun interruptedOpenClosesTheHandleWithoutReading() {
        val reader = Reader(sample)
        try {
            assertThrows(InterruptedIOException::class.java) {
                probeMovie(entry) {
                    Thread.currentThread().interrupt()
                    reader
                }
            }
        } finally {
            Thread.interrupted()
        }
        assertTrue(reader.offsets.isEmpty())
        assertEquals(1, reader.closes)
    }
}
