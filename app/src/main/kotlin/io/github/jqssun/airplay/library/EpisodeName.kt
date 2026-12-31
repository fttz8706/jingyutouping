// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

internal data class EpisodeName(val title: String, val season: Int, val episode: Int, val special: Boolean = false)

private const val NUMBER = "[0-9０-９零〇一二两三四五六七八九十百]+"
private const val SPECIAL = "特别篇|特別篇|番外篇?|special|sp"
private val marker = Regex(
    """(?<![a-z0-9])(?:s([0-9]{1,2})[ ._-]*ep?|ep?)[ ._]*([0-9]{1,3})""" +
        """|(?<![a-z0-9])([0-9]{1,2})x([0-9]{2})""" +
        """|(?:第($NUMBER)季[ ._-]*)?第($NUMBER)[集话話]""" +
        """|(?<![a-z0-9])(?:$SPECIAL)(?![a-z])(?:[ ._-]*([0-9]{1,3})(?![0-9]))?""",
    RegexOption.IGNORE_CASE
)

// Only accept known release tags. In particular, "-03" and "E03" can mean a second episode.
private val releaseTags = Regex(
    """(?:[ ._\-\[\]()【】]+(?:480p|720p|1080[pi]|2160p|4k|8k|uhd|hd|hdr10\+?|hdr|sdr|dv|""" +
        """web[ .-]?dl|webrip|bluray|bdrip|hdtv|[xh]\.?26[45]|hevc|av1|10bit|aac|dts|国语|中字))*[\])】]*""",
    RegexOption.IGNORE_CASE
)
private val specialTag = Regex("""^[ ._\-\[【]*(?:$SPECIAL)""", RegexOption.IGNORE_CASE)

private fun number(text: String): Int? {
    if (text.length <= 3) text.toIntOrNull()?.let { return it }
    fun digit(value: String) = value.singleOrNull()?.let { "零一二三四五六七八九".indexOf(it) } ?: -1
    val digits = text.replace('〇', '零').replace('两', '二')
    if (digits.length == 1 && digits != "十") return digit(digits).takeIf { it >= 0 }
    if ('十' !in digits) return null
    val tens = digit(digits.substringBefore('十').ifEmpty { "一" })
    val units = digit(digits.substringAfter('十').ifEmpty { "零" })
    return if (tens in 1..9 && units in 0..9) tens * 10 + units else null
}

/** Read a single, explicitly numbered episode or a special without changing the actual filename. */
internal fun episodeName(entry: Entry): EpisodeName? {
    if (!entry.isVideo) return null
    val stem = entry.name.substringBeforeLast('.')
    val match = marker.find(stem) ?: return null
    val title = stem.take(match.range.first).trimEnd(' ', '.', '-', '_', '[', '【', '(')
    if (title.none { it.isLetter() }) return null
    val suffix = stem.substring(match.range.last + 1)
    val tag = specialTag.find(suffix)
    if (!releaseTags.matches(suffix.drop(tag?.value?.length ?: 0))) return null
    val (s, e, xSeason, xEpisode, chineseSeason, chineseEpisode, special) = match.destructured
    val season = number(s.ifEmpty { xSeason }.ifEmpty { chineseSeason }.ifEmpty { "1" }) ?: return null
    val episode = e.ifEmpty { xEpisode }.ifEmpty { chineseEpisode }
    val index = number(episode.ifEmpty { special }.ifEmpty { "0" }) ?: return null
    return EpisodeName(title, season, index, episode.isEmpty() || tag != null || season == 0 || index == 0)
}
