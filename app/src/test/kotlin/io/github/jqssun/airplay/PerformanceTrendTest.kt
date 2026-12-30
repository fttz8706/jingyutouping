// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.service.*
import org.junit.Assert.*
import org.junit.Test

class PerformanceTrendTest {
    private var now = 100_000L
    private val reports = CastDiagnostics({ now }, { 1_800_000_000_000L })

    private fun start(mode: CastMode) = CastSession(mode, now).also { reports.transition(it, 7) }
    private fun current(session: CastSession) = checkNotNull(reports.current(session))

    @Test fun noInputIsUnknownUntilTheFirstFrameArrives() {
        val session = start(CastMode.MIRROR)
        fun sample(input: Long): TrendPoint {
            reports.sample(session, MirrorCounts(input), null, null, pictureBufferMs = 0)
            return current(session).trend.points.last().also { now += 2000 }
        }
        assertEquals(TrendPoint(0), sample(0))
        assertEquals(TrendPoint(2000), sample(0))
        assertEquals(TrendPoint(4000, inputFps = 30, drops = 0, pictureBufferMs = 0), sample(60))
        assertEquals(TrendPoint(6000, inputFps = 0, drops = 0, pictureBufferMs = 0), sample(60))
    }

    @Test fun switchingDevicesWithinTheSameMillisecondRejectsLateMirrorData() {
        val first = start(CastMode.MIRROR)
        reports.sample(first, MirrorCounts(50), null, null)
        val second = start(CastMode.MIRROR)
        reports.sample(first, MirrorCounts(51), null, null)
        assertEquals(PerformanceTrend(), current(second).trend)
        assertEquals(0L, current(second).mirror.input)
        assertEquals(50L, reports.recent().single().mirror.input)
    }

    @Test fun mirrorUsesActualIntervalAndSeparatesStaticFramesFromMissingData() {
        val session = start(CastMode.MIRROR)
        assertTrue(current(session).trend.points.isEmpty())
        reports.sample(session, MirrorCounts(input = 100, drops = 5), null, null)
        assertNull(current(session).trend.points.lastOrNull()?.inputFps)
        now += 2500
        val counts = MirrorCounts(input = 175, output = 120, drops = 7, skipped = 11)
        reports.sample(session, counts, null, null, audioBufferMs = 90, pictureBufferMs = 45)
        assertEquals(TrendPoint(2500, inputFps = 30, drops = 2, pictureBufferMs = 45, audioBufferMs = 90),
            current(session).trend.points.last())
        now += 2000
        reports.sample(session, counts, null, null)
        assertEquals(TrendPoint(4500, inputFps = 0, drops = 0), current(session).trend.points.last())
    }

    @Test fun counterResetAndSamplingGapStartNewMirrorBaselines() {
        val session = start(CastMode.MIRROR)
        fun sample(input: Long, drops: Long): TrendPoint {
            reports.sample(session, MirrorCounts(input = input, drops = drops), 0, 0, audioBufferMs = 80)
            return current(session).trend.points.last()
        }
        sample(500, 20)
        now += 2000
        assertEquals(TrendPoint(2000, audioBufferMs = 80), sample(10, 1))
        now += 2000
        assertEquals(TrendPoint(4000, inputFps = 24, drops = 1, audioBufferMs = 80), sample(58, 2))
        now += 20_000
        assertEquals(TrendPoint(24_000, audioBufferMs = 80), sample(1000, 30))
        now += 2000
        assertEquals(TrendPoint(26_000, inputFps = 30, drops = 0, audioBufferMs = 80), sample(1060, 30))
    }

    @Test fun privacyAndRendererRestartsKeepTheReportButBreakTheCurve() {
        val session = start(CastMode.MIRROR)
        val id = current(session).id
        reports.sample(session, MirrorCounts(10), null, null)
        now += 2000
        val hidden = CastSession(session.mode, session.startedMs, true, session.adjustment)
        reports.sample(hidden, MirrorCounts(120), null, null)
        assertEquals(1, current(hidden).trend.points.size)
        val visible = CastSession(session.mode, session.startedMs, adjustment = session.adjustment)
        now += 1000
        reports.sample(visible, MirrorCounts(130), null, null)
        assertEquals(TrendPoint(3000, breakBefore = true), current(visible).trend.points.last())
        now += 2000
        reports.sample(visible, MirrorCounts(190), null, null)
        assertEquals(30, current(visible).trend.points.last().inputFps)
        now += 2000
        reports.sample(visible, MirrorCounts(240), null, null, renderer = 1L)
        assertEquals(TrendPoint(7000, breakBefore = true), current(visible).trend.points.last())
        assertEquals(id, current(visible).id)
    }

    @Test fun expiredDataDisappearsEvenWithoutNewSamples() {
        val session = start(CastMode.MUSIC)
        reports.sample(session, null, null, null, audioBufferMs = 20)
        reports.resources(session, TvResources(40, 128))
        now += 60_001
        assertEquals(PerformanceTrend(), current(session).trend)
        reports.transition(null, 7)
        assertEquals(PerformanceTrend(), reports.recent().single().trend)
    }

    @Test fun musicKeepsAudioBufferWithoutInventingMirrorDataOrChangingSharedSummary() {
        val session = start(CastMode.MUSIC)
        reports.sample(session, null, 0, 0, audioBufferMs = 123)
        now += 2000
        reports.sample(session, null, 0, 0, audioBufferMs = 234)
        val report = current(session)
        assertEquals(TrendPoint(2000, audioBufferMs = 234), report.trend.points.last())
        assertFalse(report.summary().contains("234"))
    }

    @Test fun videoSplitsOngoingWaitBetweenTicksAndMarksManualPause() {
        val session = start(CastMode.VIDEO)
        reports.video(session, waiting = false, playing = true)
        reports.tickVideo(session)
        now += 500
        reports.video(session, waiting = true, playing = false)
        now += 1500
        reports.tickVideo(session)
        assertEquals(TrendPoint(2000, waitMs = 1500), current(session).trend.points.last())
        now += 750
        reports.video(session, waiting = false, playing = true)
        now += 1250
        reports.tickVideo(session)
        assertEquals(TrendPoint(4000, waitMs = 750), current(session).trend.points.last())
        reports.video(session, waiting = false, playing = false)
        now += 2000
        reports.tickVideo(session)
        assertTrue(current(session).trend.points.last().paused)
        reports.video(session, waiting = false, playing = true)
        now += 2000
        reports.tickVideo(session)
        assertEquals(TrendPoint(8000, waitMs = 0), current(session).trend.points.last())
        reports.transition(null, 7)
        assertEquals(2250L, reports.recent().single().bufferMs)
    }

    @Test fun recentMinuteRetainsBothSamplingRatesAndExpiresSparseReadings() {
        val session = start(CastMode.MUSIC)
        for (elapsed in 0L..180_000L step 2000L) {
            now = session.startedMs + elapsed
            reports.sample(session, null, 0, 0, audioBufferMs = 120)
            if (elapsed % 10_000 == 0L) reports.resources(session, TvResources(52, 128, 300))
        }
        val trend = current(session).trend
        assertEquals((120_000L..180_000L step 2000L).toList(), trend.points.map { it.elapsedMs })
        assertEquals((120_000L..180_000L step 10_000L).toList(), trend.resources.map { it.elapsedMs })
        now += 65_000
        reports.sample(session, null, 0, 0, audioBufferMs = 100)
        reports.resources(session, TvResources(44, 128))
        val fresh = current(session).trend
        assertEquals(TrendPoint(245_000, audioBufferMs = 100), fresh.points.single())
        assertEquals(ResourcePoint(245_000, 44, null), fresh.resources.single())
        assertEquals(31, trend.points.size)
        assertEquals(7, trend.resources.size)
    }

    @Test fun burstOfReadingsCannotExceedEitherLimitInsideOneMinute() {
        val session = start(CastMode.MUSIC)
        repeat(500) {
            now += 100
            reports.sample(session, null, 0, 0, audioBufferMs = it)
            reports.resources(session, TvResources(45, 128, 200))
        }
        val trend = current(session).trend
        assertTrue(trend.points.size in 1..31)
        assertTrue(trend.resources.size in 1..7)
    }

    @Test fun lateReadingsCannotChangeFinishedReportOrNextDevice() {
        val old = start(CastMode.VIDEO)
        reports.video(old, waiting = true, playing = false)
        reports.tickVideo(old)
        now += 2000
        reports.tickVideo(old)
        reports.resources(old, TvResources(50, 128, 210))
        val next = start(CastMode.VIDEO)
        now += 2000
        reports.video(old, waiting = false, playing = true)
        reports.tickVideo(old)
        reports.resources(old, TvResources(99, 128, 10, lowMemory = true))
        assertNull(reports.current(old))
        assertTrue(current(next).trend.points.isEmpty())
        assertTrue(current(next).trend.resources.isEmpty())
        val finished = reports.recent().single()
        assertEquals(TrendPoint(2000, waitMs = 2000), finished.trend.points.last())
        assertEquals(ResourcePoint(2000, 50, 210), finished.trend.resources.single())
    }

    @Test fun lowMemoryDiscardsTrendsButKeepsTotalsAndRestartsSamplingOnRecovery() {
        val session = start(CastMode.MIRROR)
        reports.resources(session, TvResources(55, 128, 320))
        reports.sample(session, MirrorCounts(100), 10, 0)
        now += 2000
        reports.sample(session, MirrorCounts(160), 11, 0)
        assertEquals(30, current(session).trend.points.last().inputFps)
        reports.resources(session, TvResources(98, 128, 45, lowMemory = true))
        now += 2000
        reports.sample(session, MirrorCounts(220), 13, 1)
        with(current(session)) {
            assertTrue(trend.points.isEmpty())
            assertTrue(trend.resources.isEmpty())
            assertEquals(220L, mirror.input)
            assertEquals(3L, underruns)
            assertEquals(1L, audioErrors)
            assertEquals(98L, peakHeap)
            assertEquals(45L, minAvailable)
            assertTrue(memoryWarning)
        }
        now += 2000
        reports.resources(session, TvResources(40, 128, 350))
        reports.sample(session, MirrorCounts(280), 13, 1)
        assertNull(current(session).trend.points.lastOrNull()?.inputFps)
        now += 2000
        reports.sample(session, MirrorCounts(328), 13, 1)
        with(current(session)) {
            assertEquals(24, trend.points.last().inputFps)
            assertEquals(ResourcePoint(6000, 40, 350), trend.resources.single())
            assertTrue(memoryWarning)
        }
    }

    @Test fun disconnectKeepsOnlyFiveTrendsAndClearReleasesHistory() {
        repeat(7) { index ->
            val session = start(CastMode.MUSIC)
            reports.sample(session, null, 0, 0, audioBufferMs = 100 + index)
            now += 2000
            reports.sample(session, null, 0, 0, audioBufferMs = 200 + index)
            reports.transition(null, 7)
        }
        assertEquals(listOf(206, 205, 204, 203, 202), reports.recent().map { it.trend.points.last().audioBufferMs })
        reports.clear()
        assertTrue(reports.reports.value.isEmpty())
    }

    @Test fun memoryPressureClearsHistoricalCurvesWithoutErasingSummaries() {
        val session = start(CastMode.MIRROR)
        reports.sample(session, MirrorCounts(120), null, null)
        reports.resources(session, TvResources(60, 128))
        reports.transition(null, 7)
        val snapshot = reports.recent().single()
        reports.lowMemory()
        assertEquals(snapshot.copy(trend = PerformanceTrend()), reports.recent().single())
        assertEquals(1, snapshot.trend.points.size)
        assertEquals(1, snapshot.trend.resources.size)
    }
}
