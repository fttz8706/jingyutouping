// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import io.github.jqssun.airplay.library.CaptionFile
import io.github.jqssun.airplay.library.Subtitles
import io.github.jqssun.airplay.library.preferredFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible

// Switching tracks cancels the old effect. Interrupt its blocking SMB read, including between chunks.
internal suspend fun readSubtitleFile(read: () -> Subtitles?): Subtitles? = try {
    runInterruptible(Dispatchers.IO, read)
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    // A transport may wrap an interruption as a read failure.
    currentCoroutineContext().ensureActive()
    null
}

internal enum class CaptionMode { AUTO, OFF, FILE, EMBEDDED }

internal fun nextSubtitleFile(current: Int, count: Int, occupied: Int): Int {
    val next = current + if (current + 1 == occupied) 2 else 1
    return if (next < count) next else -1
}

/** A read error or a pending SMB request must not strand the user on a file. */
internal data class SubtitleSelection(val mode: CaptionMode, val index: Int = -1) {
    val fileIndex get() = if (mode == CaptionMode.FILE || mode == CaptionMode.AUTO) index else -1

    fun next(files: Int, embedded: Int, selectedEmbedded: Int, secondary: Int = -1): SubtitleSelection {
        // An automatic file may be loading while Media3 still has an embedded track selected.
        val track = when (mode) {
            CaptionMode.EMBEDDED -> index
            CaptionMode.AUTO -> if (fileIndex < 0) selectedEmbedded else -1
            else -> -1
        }
        val next = nextSubtitleFile(fileIndex, files, secondary)
        if (track < 0 && next >= 0) return SubtitleSelection(CaptionMode.FILE, next)
        if (track + 1 < embedded) return SubtitleSelection(CaptionMode.EMBEDDED, track + 1)
        return SubtitleSelection(CaptionMode.OFF)
    }

    companion object {
        fun preferred(files: List<CaptionFile>, language: String?, secondary: Int = -1) = if (language == "off") {
            SubtitleSelection(CaptionMode.OFF)
        } else SubtitleSelection(CaptionMode.AUTO, files.preferredFile(language, secondary))
    }
}
