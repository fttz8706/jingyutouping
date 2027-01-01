// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.annotation.OptIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import io.github.jqssun.airplay.library.SubtitleColor
import io.github.jqssun.airplay.library.SubtitlePosition
import io.github.jqssun.airplay.library.SubtitleStyle
import io.github.jqssun.airplay.ui.*
import io.github.jqssun.airplay.ui.theme.Apricot
import org.junit.Assert.*
import org.junit.Test

@OptIn(UnstableApi::class)
class SubtitleRenderingTest {
    @Test fun defaultStylePreservesTrackContrastAndTheEmbeddedOutline() {
        val style = SubtitleStyle()
        val embedded = style.embeddedStyle()
        assertEquals(Color.White, style.foreground())
        assertEquals(Apricot, style.foreground(secondary = true))
        assertEquals(Color.White.toArgb(), embedded.foregroundColor)
        assertEquals(0xb3000000.toInt(), embedded.backgroundColor)
        assertEquals(CaptionStyleCompat.EDGE_TYPE_OUTLINE, embedded.edgeType)
        assertEquals(Color.Black.toArgb(), embedded.edgeColor)
    }

    @Test fun selectedColorsApplyToBothTracksAndEmbeddedText() {
        for (color in listOf(SubtitleColor.WHITE, SubtitleColor.YELLOW, SubtitleColor.CYAN)) {
            val style = SubtitleStyle(color = color, outline = false)
            val embedded = style.embeddedStyle()
            assertEquals(style.foreground(), style.foreground(secondary = true))
            assertEquals(style.foreground().toArgb(), embedded.foregroundColor)
            assertEquals(CaptionStyleCompat.EDGE_TYPE_NONE, embedded.edgeType)
        }
        assertEquals(3, SubtitleColor.entries.map { SubtitleStyle(color = it).foreground() }.distinct().size)
    }

    @Test fun transparencyDoesNotAffectTextOrClearThePreviousOpacity() {
        for ((opacity, alpha) in listOf(40 to 102, 70 to 179, 100 to 255)) {
            val style = SubtitleStyle(background = false, opacity = opacity)
            assertEquals(0, style.embeddedStyle().backgroundColor)
            assertEquals(Color.Transparent, style.backdrop)
            val enabled = style.copy(background = true)
            assertEquals(alpha shl 24, enabled.embeddedStyle().backgroundColor)
            assertEquals(enabled.backdrop.toArgb(), enabled.embeddedStyle().backgroundColor)
            assertEquals(style.foreground(), enabled.foreground())
        }
    }

    @Test fun allPositionsStayAboveTheControlsAndLeaveRoomForTwoLargeTracks() {
        val positions = SubtitlePosition.entries.map { SubtitleStyle(position = it) }
        assertEquals(listOf(17, 22, 28), (0..2).map { SubtitleStyle(size = it).textSize })
        assertEquals(listOf(36, 116, 196), positions.map { it.bottomInset(false) })
        for (style in positions) {
            val bottom = style.bottomInset(true)
            assertTrue(bottom >= 148 && bottom >= style.bottomInset(false))
            assertTrue(540 - bottom - 76 >= 6 * (28 + 5) + 15)
        }
    }
}
