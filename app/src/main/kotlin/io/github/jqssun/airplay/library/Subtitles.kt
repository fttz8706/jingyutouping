// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/** The order also decides which of several formats for the same language to try first. */
internal enum class SubtitleFormat(val extension: String, val label: String) {
    SRT("srt", "SRT"), ASS("ass", "ASS"), SSA("ssa", "SSA"), WEBVTT("vtt", "WebVTT");

    companion object {
        fun forExtension(extension: String) = entries.firstOrNull { it.extension.equals(extension, ignoreCase = true) }
    }
}

internal data class SubtitleCue(val start: Long, val end: Long, val text: String)

/** A bounded text layer, independent of the video stream and its seek direction. */
internal class Subtitles private constructor(private val lines: List<SubtitleCue>) {
    fun at(ms: Long): String? {
        var low = 0
        var high = lines.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (lines[mid].start <= ms) low = mid + 1 else high = mid
        }
        return lines.getOrNull(low - 1)?.takeIf { ms < it.end }?.text
    }

    companion object {
        const val MAX_BYTES = 1024 * 1024
        private const val MAX_CUES = 10_000

        fun parse(bytes: ByteArray, format: SubtitleFormat = SubtitleFormat.SRT): Subtitles? {
            if (bytes.size !in 1..MAX_BYTES) return null
            val text = decode(bytes) ?: return null
            val source = when (format) {
                SubtitleFormat.SRT -> blockCues(text, webVtt = false)
                SubtitleFormat.WEBVTT -> blockCues(text, webVtt = true)
                SubtitleFormat.ASS, SubtitleFormat.SSA -> dialogueCues(text)
            }
            val cues = source.take(MAX_CUES + 1).toMutableList()
            if (cues.size !in 1..MAX_CUES) return null
            cues.sortBy { it.start }
            return Subtitles(visibleIntervals(cues))
        }

        // The last cue to start wins. Resume obscured text when a shorter line ends.
        // Precompute at most two boundaries per cue, so seeks never walk a stack of overlaps.
        private fun visibleIntervals(cues: List<SubtitleCue>): List<SubtitleCue> {
            val visible = ArrayList<SubtitleCue>(cues.size)
            val active = ArrayDeque<SubtitleCue>()
            var cursor = 0L
            fun advance(to: Long) {
                while (active.isNotEmpty()) {
                    val top = active.last()
                    val end = minOf(to, top.end)
                    if (cursor < end) {
                        visible += if (cursor == top.start && end == top.end) top else top.copy(start = cursor, end = end)
                        cursor = end
                    }
                    if (top.end > to) break
                    active.removeLast()
                }
                cursor = to
            }
            for (cue in cues) {
                advance(cue.start)
                active.addLast(cue)
            }
            advance(Long.MAX_VALUE)
            return visible
        }

        private fun decode(bytes: ByteArray): String? {
            val charsets = if (bytes.size >= 2 &&
                ((bytes[0] == (-1).toByte() && bytes[1] == (-2).toByte()) ||
                    (bytes[0] == (-2).toByte() && bytes[1] == (-1).toByte()))) listOf(Charsets.UTF_16)
            else listOf(Charsets.UTF_8, Charset.forName("GB18030"))
            for (charset in charsets) {
                try {
                    val text = charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
                    if ('\u0000' !in text) return text.removePrefix("\uFEFF")
                } catch (_: CharacterCodingException) { /* try the next supported encoding */ }
            }
            return null
        }
    }
}
