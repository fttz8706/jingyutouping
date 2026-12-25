// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/** An optional, independent text layer. Broken sidecars must never fail the video stream. */
internal class Subtitles private constructor(private val lines: List<Cue>) {
    private data class Cue(val start: Long, val end: Long, val text: String)

    // A seek can go in either direction. For overlapping cues the most recent start wins.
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
        private const val TIME = """(\d{1,3}):([0-5]\d):([0-5]\d)[,.](\d{3})"""
        private val timing = Regex("""^$TIME\s*-->\s*$TIME(?:\s.*)?$""")
        private val tags = Regex("""</?(?:i|b|u|font)(?:\s[^>]{0,80})?>""", RegexOption.IGNORE_CASE)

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

        fun parse(bytes: ByteArray): Subtitles? {
            if (bytes.size !in 1..MAX_BYTES) return null
            val text = decode(bytes) ?: return null
            val cues = ArrayList<Cue>()
            val rows = text.lineSequence().iterator()
            while (rows.hasNext()) {
                val row = rows.next()
                if (row.length > 128) continue
                val t = timing.matchEntire(row.trim())?.groupValues ?: continue
                fun millis(i: Int) = t[i].toLong() * 3_600_000 + t[i + 1].toLong() * 60_000 +
                    t[i + 2].toLong() * 1000 + t[i + 3].toLong()
                val start = millis(1)
                val end = millis(5)
                val parts = mutableListOf<String>()
                while (rows.hasNext()) {
                    val line = rows.next().trim()
                    if (line.isBlank()) break
                    if (parts.size < 3) parts += line.take(240).replace(tags, "")
                }
                if (end > start && parts.isNotEmpty()) cues += Cue(start, end, parts.joinToString("\n"))
                if (cues.size > 10_000) return null
            }
            if (cues.isEmpty()) return null
            cues.sortBy { it.start }
            return Subtitles(cues)
        }
    }
}
