// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.ui.theme.Apricot

/** Stack the active cues in one block so a wrapped translation cannot cover the other track. */
@Composable
internal fun BoxScope.SubtitleOverlay(
    primary: String?, secondary: String?, spSize: Int, backdrop: Boolean, controlsVisible: Boolean
) {
    val main = primary?.trim()?.takeIf { it.isNotEmpty() }
    val translation = secondary?.trim()?.takeIf { it.isNotEmpty() && it != main }
    if (main == null && translation == null) return
    val dual = main != null && translation != null
    val line = Modifier.background(if (backdrop) Color(0xb3000000) else Color.Transparent)
        .padding(horizontal = 10.dp, vertical = 3.dp)
    Column(
        Modifier.align(Alignment.BottomCenter)
            .padding(top = 76.dp, bottom = if (controlsVisible) 148.dp else 36.dp)
            .widthIn(max = 820.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        if (main != null) SubtitleText(main, line, spSize, Color.White, dual)
        if (translation != null) SubtitleText(translation, line, if (dual) spSize - 2 else spSize, Apricot, dual)
    }
}

@Composable
private fun SubtitleText(text: String, modifier: Modifier, size: Int, color: Color, dual: Boolean) {
    Text(text, modifier, fontSize = size.sp, lineHeight = (size + 5).sp, color = color,
        textAlign = TextAlign.Center, maxLines = if (dual) 3 else 5, overflow = TextOverflow.Ellipsis)
}
