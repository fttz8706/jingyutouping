// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

internal data class SkipSettings(val introSeconds: Int = 0, val creditsSeconds: Int = 0) {
    companion object { const val MAX_SECONDS = 999 }

    init { require(introSeconds in 0..MAX_SECONDS && creditsSeconds in 0..MAX_SECONDS) }

    val enabled get() = introSeconds != 0 || creditsSeconds != 0
    val introMs get() = introSeconds * 1000L

    // Keep at least ten seconds of content. A short extra in a series folder may have no titles.
    fun fits(durationMs: Long) = durationMs >= introMs + creditsSeconds * 1000L + 10_000L
    fun creditsAt(durationMs: Long) = durationMs - creditsSeconds * 1000L
}

internal enum class SkipAction { NONE, INTRO, CREDITS }
internal enum class EpisodeEnd { NATURAL, SKIPPED_CREDITS }

/** One per episode, retained on retries. Only samples from a playing player advance the timeline. */
internal class EpisodeTimeline {
    private var introChecked = false
    private var previousMs: Long? = null
    var end: EpisodeEnd? = null
        private set

    // A resume or seek establishes a new baseline. Landing inside credits is not a natural crossing.
    fun seek(positionMs: Long) {
        introChecked = true
        previousMs = positionMs
    }

    fun sample(settings: SkipSettings, positionMs: Long, durationMs: Long, blocked: Boolean): SkipAction {
        if (end != null || durationMs <= 0L) return SkipAction.NONE
        val previous = previousMs
        previousMs = positionMs
        val first = !introChecked
        introChecked = true
        if (blocked || !settings.enabled || !settings.fits(durationMs)) return SkipAction.NONE
        if (first && positionMs < settings.introMs) return SkipAction.INTRO
        val boundary = settings.creditsAt(durationMs)
        if (settings.creditsSeconds > 0 && previous != null && previous < boundary &&
            positionMs >= boundary && positionMs < durationMs) return SkipAction.CREDITS
        return SkipAction.NONE
    }

    // Both natural end callbacks and the credits check can fire before Compose disposes the player.
    fun finish(reason: EpisodeEnd): Boolean {
        if (end != null) return false
        end = reason
        return true
    }
}
