package io.github.jqssun.airplay.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Ink = Color(0xff0a1830)
val Mist = Color(0xffc7d7eb)
val Apricot = Color(0xffffc498)

@Composable
fun AirPlayTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Apricot, onPrimary = Ink,
            background = Ink, surface = Color(0xff14233c),
            onSurface = Color.White, onSurfaceVariant = Mist,
            surfaceContainerHigh = Color(0xff172943)
        ), content = content
    )
}
