// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.library.SkipAction.*
import io.github.jqssun.airplay.ui.MoviePlayback
import org.junit.Assert.*
import org.junit.Test

class EpisodeTimelineTest {
    private val settings = SkipSettings(30, 20)
    private val timeline = EpisodeTimeline()
    private fun sample(position: Long, duration: Long = 120_000L, blocked: Boolean = false) =
        timeline.sample(settings, position, duration, blocked)

    @Test fun introOnlyOnceEvenAfterRewindAndRecovery() {
        assertEquals(NONE, sample(0, -1))
        assertEquals(INTRO, sample(80))
        timeline.seek(settings.introMs)
        assertEquals(NONE, sample(30_100))
        timeline.seek(0)
        assertEquals(NONE, sample(0))
        timeline.seek(12_000)
        assertEquals(NONE, sample(12_050))
        assertEquals(INTRO, EpisodeTimeline().sample(settings, 0, 120_000, false))
    }

    @Test fun resumeInsideIntroAndSeekingIntoCreditsRespectTheChosenPoint() {
        timeline.seek(12_000)
        assertEquals(NONE, sample(12_100))
        timeline.seek(101_000)
        assertEquals(NONE, sample(102_000))
        assertEquals(NONE, sample(120_000))
        assertTrue(timeline.finish(EpisodeEnd.NATURAL))
        assertFalse(timeline.finish(EpisodeEnd.SKIPPED_CREDITS))
        assertEquals(EpisodeEnd.NATURAL, timeline.end)
    }

    @Test fun unknownDurationAndShortExtrasNeverLoseTheWholeMovie() {
        for (duration in listOf(0L, 18_000L, 50_000L, 59_999L)) {
            val short = EpisodeTimeline()
            assertEquals(NONE, short.sample(settings, 0, duration, false))
            assertEquals(NONE, short.sample(settings, duration - 1, duration, false))
        }
        assertFalse(SkipSettings().enabled)
        assertEquals(NONE, timeline.sample(SkipSettings(), 0, 120_000, false))
        assertThrows(IllegalArgumentException::class.java) { SkipSettings(-1, 20) }
        assertThrows(IllegalArgumentException::class.java) { SkipSettings(30, 1000) }
    }

    @Test fun skippingCreditsEndsOnceAndHonorsStopAfter() {
        assertEquals(INTRO, sample(0))
        assertEquals(NONE, sample(99_999))
        assertEquals(CREDITS, sample(100_000))
        assertTrue(timeline.finish(EpisodeEnd.SKIPPED_CREDITS))
        assertFalse(timeline.finish(EpisodeEnd.NATURAL))
        assertEquals(NONE, sample(100_100))
        assertEquals(EpisodeEnd.SKIPPED_CREDITS, timeline.end)
        assertFalse(shouldCountDown(true, true, stopAfter = true))
        assertTrue(shouldCountDown(true, true, stopAfter = false))
    }

    @Test fun cancellationOrLoopAcrossBoundaryDoesNotCatchUpAfterwards() {
        assertEquals(NONE, sample(0, blocked = true))
        assertEquals(NONE, sample(200))
        assertEquals(NONE, sample(98_000))
        assertEquals(NONE, sample(100_100, blocked = true))
        assertEquals(NONE, sample(100_200))
        timeline.seek(99_000)
        assertEquals(NONE, sample(99_100))
        assertEquals(CREDITS, sample(100_000))
    }

    @Test fun creditsOnlyAndIntroOnlyAreIndependent() {
        val credits = SkipSettings(creditsSeconds = 1)
        assertEquals(NONE, timeline.sample(credits, 0, 20_000, false))
        assertEquals(CREDITS, timeline.sample(credits, 19_010, 20_000, false))
        val intro = SkipSettings(introSeconds = 5)
        val another = EpisodeTimeline()
        assertEquals(INTRO, another.sample(intro, 0, 20_000, false))
        assertEquals(NONE, another.sample(intro, 19_999, 20_000, false))
    }

    @Test fun shortCreditsStillTriggerAfterPausingAndResumingAtDoubleSpeed() {
        val credits = SkipSettings(creditsSeconds = 1)
        assertEquals(NONE, timeline.sample(credits, 18_900, 20_000, false))
        // No samples while paused. The first 100 ms at 2x crosses the credits boundary.
        assertEquals(CREDITS, timeline.sample(credits, 19_100, 20_000, false))
        assertTrue(timeline.finish(EpisodeEnd.SKIPPED_CREDITS))
        assertFalse(timeline.finish(EpisodeEnd.NATURAL))
    }

    @Test fun sleepExpiryStillWinsAfterSkippingCredits() {
        val episode = Entry("01.mp4", false, 2048, 1)
        var now = 0L
        val playback = MoviePlayback(episode) { now }
        playback.sleep.set(15)
        sample(80_000)
        assertEquals(CREDITS, sample(100_100))
        assertTrue(timeline.finish(EpisodeEnd.SKIPPED_CREDITS))
        now = 900_000L
        playback.change(episode, episode.copy(name = "02.mp4"))
        assertNull(playback.current)
    }
}
