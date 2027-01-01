// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

private const val MAX_LINES = 3
private const val MAX_CHARS = 240
private const val SRT_TIME = """(\d{1,3}):([0-5]\d):([0-5]\d)[,.](\d{3})"""
private const val VTT_TIME = """(?:(\d{2,6}):)?([0-5]\d):([0-5]\d)\.(\d{3})"""
private val srtTiming = Regex("""^$SRT_TIME\s*-->\s*$SRT_TIME(?:\s.*)?$""")
private val vttTiming = Regex("""^$VTT_TIME[ \t]+-->[ \t]+$VTT_TIME(?:[ \t].*)?$""")
private val srtTags = Regex("""</?(?:i|b|u|font)(?:\s[^>]{0,80})?>""", RegexOption.IGNORE_CASE)
private val vttTags = Regex("""</?(?:c|i|b|u|ruby|rt|v|lang)(?:[. \t][^>]{0,240})?>|<$VTT_TIME>""")
private val vttEntity = Regex("&(amp|lt|gt|nbsp|lrm|rlm);")

private fun vttText(line: String) = line.replace(vttTags, "").replace(vttEntity) {
    when (it.value) {
        "&amp;" -> "&"
        "&lt;" -> "<"
        "&gt;" -> ">"
        "&nbsp;" -> "\u00a0"
        "&lrm;" -> "\u200e"
        else -> "\u200f"
    }
}

private fun List<String>.millis(i: Int): Long = (get(i).toLongOrNull() ?: 0) * 3_600_000 +
    get(i + 1).toLong() * 60_000 + get(i + 2).toLong() * 1000 + get(i + 3).toLong()

private fun Iterator<String>.skipBlock() {
    while (hasNext() && next().isNotBlank()) { /* consume metadata through the separator */ }
}

/** SRT tolerates stray lines. WebVTT has a signature, metadata blocks and optional cue IDs. */
internal fun blockCues(text: String, webVtt: Boolean): Sequence<SubtitleCue> = sequence {
    val rows = text.lineSequence().iterator()
    val timing = if (webVtt) vttTiming else srtTiming
    if (webVtt) {
        val header = rows.next()
        if (!(header == "WEBVTT" || header.startsWith("WEBVTT ") || header.startsWith("WEBVTT\t")) ||
            "-->" in header) return@sequence
        rows.skipBlock()
    }
    while (rows.hasNext()) {
        var row = rows.next().trim()
        if (row.isEmpty()) continue
        if (webVtt && "-->" !in row) {
            if (row == "NOTE" || row.startsWith("NOTE ") || row.startsWith("NOTE\t") ||
                row == "STYLE" || row == "REGION") {
                rows.skipBlock()
                continue
            }
            if (!rows.hasNext()) break
            row = rows.next().trim()
            if (row.isEmpty()) continue
        }
        val times = if (row.length <= 512) timing.matchEntire(row)?.groupValues else null
        if (times == null) {
            if (webVtt) rows.skipBlock()
            continue
        }
        val start = times.millis(1)
        val end = times.millis(5)
        val parts = ArrayList<String>(MAX_LINES)
        while (rows.hasNext()) {
            val line = rows.next().trim()
            if (line.isEmpty()) break
            if (parts.size == MAX_LINES) continue
            val plain = if (webVtt) vttText(line) else line.replace(srtTags, "")
            if (plain.isNotBlank()) parts += plain.take(MAX_CHARS)
        }
        if (end > start && parts.isNotEmpty()) yield(SubtitleCue(start, end, parts.joinToString("\n")))
    }
}

private val assTime = Regex("""(\d{1,3}):([0-5]\d):([0-5]\d)\.(\d{2})""")

private fun centiseconds(value: String): Long? {
    val fields = assTime.matchEntire(value.trim())?.groupValues ?: return null
    return fields[1].toLong() * 3_600_000 + fields[2].toLong() * 60_000 +
        fields[3].toLong() * 1000 + fields[4].toLong() * 10
}

private data class DialogueFormat(val start: Int, val end: Int, val count: Int) {
    fun parse(data: String): SubtitleCue? {
        // The last field is free text and may itself contain commas, including in override tags.
        val fields = data.split(',', limit = count)
        if (fields.size != count) return null
        val from = centiseconds(fields[start]) ?: return null
        val until = centiseconds(fields[end]) ?: return null
        if (from >= until) return null
        val plain = dialogueText(fields.last())
        return if (plain.isBlank()) null else SubtitleCue(from, until, plain)
    }

    companion object {
        // Standard SSA starts with Marked, ASS with Layer. Both put Start and End next.
        val STANDARD = DialogueFormat(1, 2, 10)

        fun from(header: String): DialogueFormat? {
            if (header.length > 512) return null
            val fields = header.split(',').map { it.trim().lowercase() }
            if (fields.last() != "text" || fields.distinct().size != fields.size) return null
            val start = fields.indexOf("start")
            val end = fields.indexOf("end")
            return if (start < 0 || end < 0) null else DialogueFormat(start, end, fields.size)
        }
    }
}

internal fun dialogueCues(text: String): Sequence<SubtitleCue> = sequence {
    var events = false
    var format: DialogueFormat? = null
    for (line in text.lineSequence()) {
        val row = line.trim()
        when {
            row.startsWith('[') -> {
                events = row.equals("[Events]", ignoreCase = true)
                format = DialogueFormat.STANDARD
            }
            !events -> continue
            row.startsWith("Format:", ignoreCase = true) -> format = DialogueFormat.from(row.substringAfter(':'))
            row.startsWith("Dialogue:", ignoreCase = true) -> {
                val cue = format?.parse(row.substringAfter(':')) ?: continue
                yield(cue)
            }
        }
    }
}

private val drawingMode = Regex("""\\p\s*(\d+)""")

// Strip override/comment blocks. In drawing mode the text field contains vector coordinates.
private fun dialogueText(source: String): String {
    val result = StringBuilder()
    var drawing = false
    var lines = 1
    var column = 0
    var i = 0
    while (i < source.length) {
        var c = source[i++]
        if (c == '{') {
            val close = source.indexOf('}', i)
            if (close < 0) break
            for (mode in drawingMode.findAll(source.substring(i, close))) {
                drawing = mode.groupValues[1].any { it != '0' }
            }
            i = close + 1
            continue
        }
        if (drawing) continue
        if (c == '\\' && i < source.length) {
            when (source[i]) {
                'N', 'n' -> {
                    if (++lines > MAX_LINES) break
                    column = 0
                    result.append('\n')
                    i++
                    continue
                }
                'h' -> {
                    c = '\u00a0'
                    i++
                }
            }
        }
        if (column++ < MAX_CHARS) result.append(c)
    }
    return result.toString().trim()
}
