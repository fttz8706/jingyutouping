// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.compose.runtime.*
import io.github.jqssun.airplay.library.CaptionFile
import io.github.jqssun.airplay.library.Entry
import io.github.jqssun.airplay.library.SubtitleFormat
import io.github.jqssun.airplay.library.Subtitles

internal data class SubtitlePair(val primary: String?, val secondary: String?)

// Keep sampling within 100 ms of media time at the player's supported speeds.
internal fun subtitlePollMs(speed: Float) = (100f / speed.coerceIn(1f, 2f)).toLong()

// Both files use the same media position, including while paused, after seeks and at non-1x speeds.
internal fun subtitlePairAt(
    primary: Subtitles?, secondary: Subtitles?, position: Long, primaryOffset: Int, secondaryOffset: Int
): SubtitlePair {
    val first = primary?.at(position - primaryOffset)
    val second = secondary?.at(position - secondaryOffset)
    return SubtitlePair(first, second?.takeUnless { it == first })
}

/** Only an explicit language and format can follow a playback session to another episode. */
internal data class SecondaryPreference(val language: String, val format: SubtitleFormat) {
    fun match(files: List<CaptionFile>): Int {
        val matches = files.indices.filter { files[it].language == language }
        return matches.singleOrNull { files[it].format == format } ?: matches.singleOrNull() ?: -1
    }
}

/** The choice and timing belong to this episode. Rebuild from the new listing on every change. */
internal class SecondarySubtitle(
    private val files: List<CaptionFile>, private val playback: MoviePlayback, private val episode: Entry
) {
    // Keep the focused button in place if the user clears a missing language.
    val showOption = files.isNotEmpty() || playback.secondaryPreference != null
    var index by mutableIntStateOf(playback.secondaryPreference?.match(files) ?: -1)
        private set
    var offset by mutableIntStateOf(0)
    val file get() = files.getOrNull(index)
    val missing get() = index < 0 && playback.secondaryPreference != null

    fun next(primary: Int) {
        if (playback.current != episode) return
        // The user can turn off a language even in an episode where it is missing.
        index = if (missing) -1 else nextSubtitleFile(index, files.size, primary)
        offset = 0
        playback.secondaryPreference = file?.let { choice ->
            choice.language?.let { SecondaryPreference(it, choice.format) }
        }
    }
}

internal data class SubtitleRead(val captions: Subtitles?, val loading: Boolean)

/** Each call owns its own loading state and cancellation. Never publish the previous file while waiting. */
@Composable
internal fun rememberSubtitleRead(file: CaptionFile?, read: (Entry) -> Subtitles?): SubtitleRead {
    var result by remember(file) { mutableStateOf(SubtitleRead(null, file != null)) }
    LaunchedEffect(file) {
        if (file != null) result = SubtitleRead(readSubtitleFile { read(file.entry) }, false)
    }
    return result
}
