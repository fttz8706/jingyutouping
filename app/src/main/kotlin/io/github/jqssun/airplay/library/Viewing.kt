// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import java.util.Locale

/** No preference is inferred from the stream's ordinal. */
internal fun languageTag(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val normalized = raw.replace('_', '-').lowercase(Locale.ROOT)
    val tag = when (normalized.substringBefore('-')) {
        "chi", "zho" -> "zh"
        "eng" -> "en"
        "jpn" -> "ja"
        "kor" -> "ko"
        "fre", "fra" -> "fr"
        "deu", "ger" -> "de"
        "spa" -> "es"
        "rus" -> "ru"
        else -> normalized.substringBefore('-').takeIf { it in languages } ?: return null
    }
    val suffix = normalized.substringAfter('-', "")
    return if (suffix.isEmpty()) tag
    else if (suffix.matches(Regex("(?:[a-z]{4}-)?[a-z]{2}|[a-z]{4}")))
        Locale.forLanguageTag("$tag-$suffix").toLanguageTag()
    else null
}

private val languages = Locale.getISOLanguages().toSet()

internal fun languageName(tag: String?) = when (tag) {
    null -> "自动"
    "off" -> "关闭"
    else -> Locale.forLanguageTag(tag).getDisplayName(Locale.SIMPLIFIED_CHINESE).ifBlank { tag }
}

internal data class CaptionFile(val entry: Entry, val language: String?) {
    val format = requireNotNull(SubtitleFormat.forExtension(entry.extension))
    val label get() = if (language == null) "外挂 ${format.label}" else "外挂 ${format.label} · ${languageName(language)}"
}

internal fun List<CaptionFile>.preferredFile(language: String?, excluded: Int = -1): Int {
    if (isEmpty() || language == "off") return -1
    if (language == null) return indices.firstOrNull { it != excluded } ?: -1
    val exact = indices.firstOrNull { it != excluded && get(it).language == language } ?: -1
    if (exact >= 0) return exact
    val base = language.substringBefore('-')
    return indices.firstOrNull { it != excluded && get(it).language?.substringBefore('-') == base } ?: -1
}

internal val playbackSpeeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
internal fun nextSpeed(current: Float) = playbackSpeeds[(playbackSpeeds.indexOf(current) + 1) % playbackSpeeds.size]
internal fun speedText(speed: Float) = speed.toString().removeSuffix(".0") + "×"

internal data class RepeatRange(val start: Long? = null, val end: Long? = null) {
    fun mark(position: Long): RepeatRange = when {
        end != null -> RepeatRange()
        start == null -> RepeatRange(position.coerceAtLeast(0))
        position >= start + 1000 -> copy(end = position)
        else -> RepeatRange(position.coerceAtLeast(0))
    }
    // Playback loops as soon as it reaches B. An explicit seek to B must be able to stay there.
    fun seek(position: Long) = if (start != null && end != null && position !in start until end)
        RepeatRange() else this
    val label get() = when {
        start == null -> "设置起点 A"
        end == null -> "A ${clockTime(start)} · 设置终点 B"
        else -> "${clockTime(start)} – ${clockTime(end)} · 取消"
    }
}

internal fun offsetLabel(ms: Int): String = if (ms == 0) "同步" else
    (if (ms > 0) "延后" else "提前") + String.format(Locale.ROOT, " %.1f 秒", kotlin.math.abs(ms) / 1000.0)

internal const val NEXT_SECONDS = 8
internal fun shouldCountDown(autoplay: Boolean, hasNext: Boolean, stopAfter: Boolean) =
    autoplay && hasNext && !stopAfter
