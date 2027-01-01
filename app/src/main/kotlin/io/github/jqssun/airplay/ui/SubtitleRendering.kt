// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.annotation.OptIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import io.github.jqssun.airplay.library.SubtitleColor
import io.github.jqssun.airplay.library.SubtitlePosition
import io.github.jqssun.airplay.library.SubtitleStyle
import io.github.jqssun.airplay.ui.theme.Apricot

// Match the 960 x 540 TV layout in both the preview and the player.
internal val SubtitleStyle.textSize get() = when (size) {
    0 -> 17
    2 -> 28
    else -> 22
}

internal fun SubtitleStyle.foreground(secondary: Boolean = false) = when (color) {
    SubtitleColor.DEFAULT -> if (secondary) Apricot else Color.White
    SubtitleColor.WHITE -> Color.White
    SubtitleColor.YELLOW -> Color(0xffffe36a)
    SubtitleColor.CYAN -> Color(0xff8aeeff)
}

internal val SubtitleStyle.backdrop: Color
    get() = if (background) Color.Black.copy(alpha = opacity / 100f) else Color.Transparent

internal fun SubtitleStyle.bottomInset(controlsVisible: Boolean): Int {
    val preferred = when (position) {
        SubtitlePosition.LOW -> 36
        SubtitlePosition.MIDDLE -> 116
        SubtitlePosition.HIGH -> 196
    }
    return if (controlsVisible) maxOf(preferred, 148) else preferred
}

@OptIn(UnstableApi::class)
internal fun SubtitleStyle.embeddedStyle() = CaptionStyleCompat(
    foreground().toArgb(), backdrop.toArgb(), android.graphics.Color.TRANSPARENT,
    if (outline) CaptionStyleCompat.EDGE_TYPE_OUTLINE else CaptionStyleCompat.EDGE_TYPE_NONE,
    android.graphics.Color.BLACK, null
)
