// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.view.ViewConfiguration
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import io.github.jqssun.airplay.library.Catalog
import io.github.jqssun.airplay.library.Entry
import io.github.jqssun.airplay.library.MovieDetails
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

// Wait for release so a held OK cannot activate the play button on the next screen.
internal fun Modifier.movieDetailsKeys(entry: Entry?, show: ((Entry) -> Unit)?): Modifier {
    if (entry?.isVideo != true || show == null) return this
    return onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        when (event.key) {
            Key.Info -> {
                if (event.type == KeyEventType.KeyDown && key.repeatCount == 0) show(entry)
                true
            }
            Key.DirectionCenter, Key.Enter -> {
                val held = event.type == KeyEventType.KeyUp && !key.isCanceled &&
                    key.eventTime - key.downTime >= ViewConfiguration.getLongPressTimeout()
                if (held) show(entry)
                held
            }
            else -> false
        }
    }
}

@Composable
internal fun MovieDetailsPage(
    catalog: Catalog, entry: Entry, load: suspend (Entry) -> MovieDetails,
    onPlay: () -> Unit, onClose: () -> Unit
) {
    val sidecars = remember(catalog, entry) { catalog.sidecars(entry) }
    var loading by remember(entry) { mutableStateOf(true) }
    var details by remember(entry) { mutableStateOf<MovieDetails?>(null) }
    LaunchedEffect(entry) {
        val result = try {
            withTimeoutOrNull(12_000) { load(entry) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }
        ensureActive()
        details = result
        loading = false
    }
    BackHandler(onBack = onClose)
    MovieDetailsPanel(entry, sidecars, details, loading, onPlay, onClose)
}
