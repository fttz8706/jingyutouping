// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

internal enum class SubtitleColor { DEFAULT, WHITE, YELLOW, CYAN }
internal enum class SubtitlePosition { LOW, MIDDLE, HIGH }

/** A profile keeps the last opacity even while the subtitle background is off. */
internal data class SubtitleStyle(
    val size: Int = 1,
    val background: Boolean = true,
    val opacity: Int = 70,
    val color: SubtitleColor = SubtitleColor.DEFAULT,
    val outline: Boolean = true,
    val position: SubtitlePosition = SubtitlePosition.LOW
) {
    companion object {
        val opacities = listOf(40, 70, 100)
    }
}
