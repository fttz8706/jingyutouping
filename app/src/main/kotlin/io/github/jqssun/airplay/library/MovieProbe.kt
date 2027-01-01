// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.*
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import java.io.IOException
import java.io.InterruptedIOException
import java.util.Locale

internal data class MovieDetails(
    val durationMs: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val videoCodec: String? = null,
    val audio: List<String> = emptyList(),
    val subtitles: List<String> = emptyList()
)

/** One selected file, one handle, no player or decoder. The caller owns cancellation. */
@OptIn(UnstableApi::class)
internal fun probeMovie(entry: Entry, openReader: () -> MediaReader): MovieDetails {
    require(entry.isVideo)
    checkProbeActive()
    return openReader().use { reader ->
        val source = ProbeInput(reader, entry.size)
        val factory = DefaultSubtitleParserFactory()
        val extractor: Extractor = when (entry.extension) {
            "mkv", "webm" -> MatroskaExtractor(factory,
                MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES or MatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA)
            else -> Mp4Extractor(factory, Mp4Extractor.FLAG_OMIT_TRACK_SAMPLE_TABLE or
                Mp4Extractor.FLAG_DISABLE_ARTWORK_METADATA or Mp4Extractor.FLAG_EMIT_RAW_SUBTITLE_DATA)
        }
        try {
            val tracks = ProbeTracks()
            var input = source.at(0L)
            if (!extractor.sniff(input)) throw IOException()
            input.resetPeekPosition()
            extractor.init(tracks)
            val seek = PositionHolder()
            var seeks = 0
            while (!tracks.ready) {
                checkProbeActive()
                when (extractor.read(input, seek)) {
                    Extractor.RESULT_SEEK -> {
                        if (++seeks > 8) throw IOException()
                        input = source.at(seek.position)
                    }
                    Extractor.RESULT_END_OF_INPUT -> break
                }
            }
            checkProbeActive()
            tracks.details()
        } catch (_: OutOfMemoryError) {
            // A malformed container can declare a huge metadata block before any payload is read.
            throw IOException()
        } finally {
            extractor.release()
        }
    }
}

private fun checkProbeActive() {
    if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
}

/** At most 64 reads of 64 KiB across all seeks, including a jump to a trailing MP4 index. */
@OptIn(UnstableApi::class)
private class ProbeInput(private val reader: MediaReader, private val size: Long) : DataReader {
    private val buffer = ByteArray(64 * 1024)
    private var reads = 0
    private var position = 0L
    private var index = 0
    private var limit = 0

    fun at(offset: Long): DefaultExtractorInput {
        if (offset !in 0..size) throw IOException()
        position = offset
        limit = 0
        index = 0
        return DefaultExtractorInput(this, offset, size)
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        checkProbeActive()
        if (length == 0) return 0
        if (index == limit) {
            if (position == size) return C.RESULT_END_OF_INPUT
            if (++reads > 64) throw IOException()
            val wanted = minOf(buffer.size.toLong(), size - position).toInt()
            limit = reader.read(position, buffer, wanted)
            if (limit !in 1..wanted) throw IOException()
            position += limit
            index = 0
        }
        val n = minOf(length, limit - index)
        buffer.copyInto(target, offset, index, index + n)
        index += n
        return n
    }
}

@OptIn(UnstableApi::class)
private class ProbeTracks : ExtractorOutput {
    private var ended = false
    private var durationUs: Long? = null
    private var video: Format? = null
    private val audio = linkedMapOf<Int, String>()
    private val subtitles = linkedMapOf<Int, String>()
    val ready get() = ended && durationUs != null

    override fun endTracks() { ended = true }
    override fun seekMap(seekMap: SeekMap) { durationUs = seekMap.durationUs }
    override fun track(id: Int, type: Int): TrackOutput = object : ForwardingTrackOutput(DiscardingTrackOutput()) {
        override fun format(format: Format) {
            when (type) {
                C.TRACK_TYPE_VIDEO -> if (video == null) video = format
                C.TRACK_TYPE_AUDIO -> audio[id] = format.description()
                C.TRACK_TYPE_TEXT -> subtitles[id] = format.description()
            }
        }
    }

    fun details(): MovieDetails {
        if (!ended || video == null && audio.isEmpty() && subtitles.isEmpty()) throw IOException()
        return MovieDetails(
            durationMs = durationUs?.takeIf { it > 0 }?.div(1000),
            width = video?.width?.takeIf { it > 0 },
            height = video?.height?.takeIf { it > 0 },
            videoCodec = video?.codec(),
            audio = audio.values.toList(),
            subtitles = subtitles.values.toList()
        )
    }

    private fun Format.description() = listOfNotNull(
        languageTag(language)?.let(::languageName), codec(),
        channelCount.takeIf { it > 0 }?.let { "${it} 声道" }
    ).joinToString(" · ").ifBlank { "未知" }

    private fun Format.codec() = when (sampleMimeType) {
        MimeTypes.VIDEO_H264 -> "H.264"
        MimeTypes.VIDEO_H265 -> "H.265"
        MimeTypes.VIDEO_AV1 -> "AV1"
        MimeTypes.VIDEO_VP8 -> "VP8"
        MimeTypes.VIDEO_VP9 -> "VP9"
        MimeTypes.AUDIO_AAC -> "AAC"
        MimeTypes.AUDIO_MPEG -> "MP3"
        MimeTypes.APPLICATION_TX3G -> "TX3G"
        MimeTypes.APPLICATION_SUBRIP -> "SRT"
        else -> sampleMimeType?.substringAfter('/')?.removePrefix("x-")?.uppercase(Locale.ROOT)
    }
}
