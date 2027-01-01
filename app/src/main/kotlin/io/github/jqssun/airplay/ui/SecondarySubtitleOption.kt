// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.jqssun.airplay.library.offsetLabel

@Composable
internal fun SecondarySubtitleOption(
    label: String, offset: Int, canAdjust: Boolean, onNext: () -> Unit, onOffset: (Int) -> Unit
) {
    val full = Modifier.fillMaxWidth()
    CastButton("副字幕", Icons.Rounded.Movie, full, detail = label, onClick = onNext)
    if (canAdjust) {
        CastButton("副字幕校时    ${offsetLabel(offset)}", Icons.Rounded.Tune,
            full.dpadAdjust(
                { onOffset((offset - 100).coerceAtLeast(-60_000)) },
                { onOffset((offset + 100).coerceAtMost(60_000)) }
            ), detail = "左右键调整 0.1 秒，确认键重置") { onOffset(0) }
    }
}
