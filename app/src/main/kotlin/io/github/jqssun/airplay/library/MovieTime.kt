// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import io.github.jqssun.airplay.renderer.MAX_MEDIA_MS

/** A movie time is elapsed media time, so its hours never wrap at midnight. */
internal data class MovieTime(val hours: String = "", val minutes: String = "", val seconds: String = "") {
    fun targetMs(durationMs: Long): Long? {
        if (durationMs <= 0 || hours.isEmpty() && minutes.isEmpty() && seconds.isEmpty()) return null
        val h = hours.component(10, MAX_MEDIA_MS / 3_600_000L) ?: return null
        val m = minutes.component(2, 59) ?: return null
        val s = seconds.component(2, 59) ?: return null
        val ms = ((h * 60 + m) * 60 + s) * 1000
        return ms.takeIf { it <= MAX_MEDIA_MS && it < durationMs }
    }

    private fun String.component(digits: Int, maximum: Long): Long? {
        if (isEmpty()) return 0L
        if (length > digits || any { it !in '0'..'9' }) return null
        return toLongOrNull()?.takeIf { it <= maximum }
    }
}

internal fun movieTimeLabel(ms: Long): String {
    val time = clockTime(ms)
    return if (ms < 3_600_000L) "00:$time" else time.padStart(8, '0')
}
