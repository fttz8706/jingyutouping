// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.library.SubtitleStyle

@Composable
internal fun BoxScope.SubtitleStylePreview(style: SubtitleStyle) {
    SubtitleOverlay("山海之间", "Between sea and sky", style, controlsVisible = false)
}

/** Scale the same two-track layout into the preview and small screens without clipping either cue. */
@Composable
internal fun BoxScope.SubtitleOverlay(
    primary: String?, secondary: String?, style: SubtitleStyle, controlsVisible: Boolean
) {
    val main = primary?.trim()?.takeIf { it.isNotEmpty() }
    val translation = secondary?.trim()?.takeIf { it.isNotEmpty() && it != main }
    if (main == null && translation == null) return
    val dual = main != null && translation != null
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = minOf(constraints.maxWidth / 960f, constraints.maxHeight / 540f)
        if (scale <= 0f) return@BoxWithConstraints
        CompositionLocalProvider(LocalDensity provides Density(scale)) {
            Column(
                Modifier.align(Alignment.BottomCenter)
                    .padding(top = 76.dp, bottom = style.bottomInset(controlsVisible).dp)
                    .widthIn(max = 820.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (main != null) SubtitleText(main, style, secondary = false, dual)
                if (translation != null) SubtitleText(translation, style, secondary = true, dual)
            }
        }
    }
}

@Composable
private fun SubtitleText(text: String, style: SubtitleStyle, secondary: Boolean, dual: Boolean) {
    val size = if (secondary && dual) style.textSize - 2 else style.textSize
    // Stroke the laid-out glyphs under the fill, retaining a single accessible text node.
    var layout by remember(text, size, style.outline) { mutableStateOf<TextLayoutResult?>(null) }
    val line = Modifier.background(style.backdrop).padding(horizontal = 10.dp, vertical = 3.dp)
    Text(text, if (!style.outline) line else line.drawBehind {
        layout?.let {
            drawText(it, color = Color.Black, drawStyle = Stroke(2.5.dp.toPx(), join = StrokeJoin.Round))
        }
    }, fontSize = size.sp, lineHeight = (size + 5).sp, color = style.foreground(secondary),
        textAlign = TextAlign.Center, maxLines = if (dual) 3 else 5, overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (style.outline) layout = it })
}
