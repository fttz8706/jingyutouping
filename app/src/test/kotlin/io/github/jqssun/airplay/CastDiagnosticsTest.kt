// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.discovery.*
import io.github.jqssun.airplay.renderer.*
import io.github.jqssun.airplay.service.*
import org.junit.Assert.*
import org.junit.Test

class CastDiagnosticsTest {
    private var now = 0L
    private var wall = 1_800_000_000_000L
    private val reports = CastDiagnostics({ now }, { wall })
    private val control = CastControl({ now }) {}.apply {
        onTransition = { reports.transition(it, 7) }
    }
    private fun start(mode: CastMode): CastSession {
        control.start(mode)
        return checkNotNull(control.session.value)
    }

    @Test fun lateMirrorResetAmendsOnlyTheSameConnection() {
        start(CastMode.MIRROR)
        now += 400
        control.end()
        reports.resetMirror(6)
        assertEquals(CastEnd.DISCONNECTED, reports.recent().single().end)
        reports.resetMirror(7)
        assertEquals(CastEnd.RESET, reports.recent().single().end)
        assertTrue(reports.recent().single().advice.contains("原因未知"))
        start(CastMode.MIRROR)
        control.end()
        now += 3001
        reports.resetMirror(7)
        assertEquals(CastEnd.DISCONNECTED, reports.recent().first().end)
    }

    @Test fun deliberateShutdownAndNewStreamsCannotTurnIntoReset() {
        val old = start(CastMode.MIRROR)
        reports.ending(old, CastEnd.SWITCH)
        reports.ending(old, CastEnd.RECEIVER)
        control.end()
        reports.resetMirror(7)
        assertEquals(CastEnd.SWITCH, reports.recent().single().end)
        start(CastMode.MIRROR)
        control.end()
        val fresh = start(CastMode.MIRROR)
        reports.resetMirror(7)
        reports.ending(old, CastEnd.FAILED, Failure.TRANSIENT)
        assertNull(reports.current(fresh)!!.failure)
        assertEquals(CastEnd.DISCONNECTED, reports.recent().first().end)
    }

    @Test fun privacyRotationAndWallClockChangesKeepOneReport() {
        val first = start(CastMode.MIRROR)
        val stamp = wall
        reports.sample(first, MirrorCounts(60, 58, 2, 0, 0), 11, 7)
        wall -= 3_600_000L
        now += 2000
        control.toggle(first)
        val hidden = start(CastMode.MIRROR)
        assertTrue(hidden.hidden)
        assertTrue(reports.recent().isEmpty())
        reports.sample(hidden, MirrorCounts(120, 116, 4, 0, 0), 13, 7)
        now += 3000
        control.end()
        with(reports.recent().single()) {
            assertEquals(stamp, startedAt)
            assertEquals(5000L, durationMs)
            assertEquals(2L, underruns)
            assertEquals("镜像丢帧偏多", issue)
        }
    }

    @Test fun staticMirrorAndResetAudioCountersStayNeutral() {
        val session = start(CastMode.MIRROR)
        reports.sample(session, MirrorCounts(1, 1), 200, 20)
        reports.sample(session, MirrorCounts(1, 1), 0, 0)
        reports.sample(session, MirrorCounts(1, 1), 1, 0)
        now += 100_000
        control.end()
        with(reports.recent().single()) {
            assertNull(issue)
            assertEquals(1L, underruns)
            assertEquals(0L, audioErrors)
        }
    }

    @Test fun localNetworkOutageCountsOnlyObservedEdges() {
        val music = start(CastMode.MUSIC)
        reports.network(false)
        reports.network(true)
        assertEquals(0, reports.current(music)!!.losses)
        reports.network(false)
        reports.network(false)
        assertEquals(1, reports.current(music)!!.losses)
        reports.network(true)
        reports.network(true)
        control.end()
        assertEquals(1, reports.recent().single().restored)
        reports.network(false)
        start(CastMode.VIDEO)
        reports.network(true)
        control.end()
        assertEquals(0, reports.recent().first().restored)
    }

    @Test fun reportListIsBoundedAndClearDoesNotEndTheNextCast() {
        repeat(10000) {
            val music = start(CastMode.MUSIC)
            reports.sample(music, null, 1, 1)
            reports.sample(music, null, 5, 1)
            now += 5000
            control.end()
        }
        val prior = reports.recent()
        assertEquals(listOf(10000L, 9999L, 9998L, 9997L, 9996L), prior.map { it.id })
        assertTrue(prior.all { it.issue == "音频缓冲或解码异常" })
        val live = start(CastMode.MIRROR)
        reports.clear()
        assertTrue(reports.recent().isEmpty())
        assertNotNull(reports.current(live))
        control.end()
        assertEquals(10001L, reports.recent().single().id)
    }

    @Test fun resourceExtremaAndMissingReadingsDoNotCarryOver() {
        val music = start(CastMode.MUSIC)
        reports.resources(music, TvResources(55, 128, 430))
        reports.resources(music, TvResources(72, 128, 289, true, 4))
        reports.resources(music, TvResources(48, 128, null, false, null))
        val next = start(CastMode.VIDEO)
        reports.resources(music, TvResources(99, 128, 1))
        with(reports.recent().single()) {
            assertEquals(72L, peakHeap)
            assertEquals(289L, minAvailable)
            assertTrue(memoryWarning && heatWarning)
            assertEquals(CastEnd.REPLACED, end)
        }
        assertNull(reports.current(next)!!.peakHeap)
        assertEquals("未提供", TvResources(12, 96).thermalLabel)
    }

    @Test fun videoWaitIsAccumulatedOnceAndStopsOnPauseAndTeardown() {
        val video = start(CastMode.VIDEO)
        reports.video(video, true, false)
        now += 4000
        reports.video(video, true, false)
        reports.retry(video, Failure.STALLED)
        reports.retry(video, Failure.TRANSIENT)
        now += 2000
        assertEquals(6000L, reports.current(video)!!.bufferMs)
        reports.video(video, false, true)
        reports.video(video, false, true)
        now += 3000
        reports.video(video, false, false)
        now += 5000
        reports.video(video, true, false)
        now += 1000
        control.end()
        with(reports.recent().single()) {
            assertEquals(7000L, bufferMs)
            assertEquals(2, retries)
            assertEquals(1, stalls)
            assertEquals(1, resumed)
        }
    }

    @Test fun terminalPlaybackErrorRetainsSpecificAdviceOverEarlierWarnings() {
        for (cause in Failure.entries) {
            val video = start(CastMode.VIDEO)
            reports.resources(video, TvResources(90, 100, 32, true, 5))
            reports.ending(video, CastEnd.FAILED, cause)
            control.end()
            val last = reports.recent().first()
            assertEquals(cause.hint, last.advice)
            assertEquals(CastEnd.FAILED, last.end)
        }
    }

    @Test fun stallNeedsTwentySecondsWithoutAnyBufferProgress() {
        val watch = BufferWatch()
        for (n in 0..180) assertFalse(watch.stalled(n * 1000L, true, 0, n * 100L))
        for (n in 181..199) assertFalse(watch.stalled(n * 1000L, true, 0, 18000))
        assertTrue(watch.stalled(200000, true, 0, 18000))
        assertFalse(watch.stalled(200250, true, 0, 18000))
    }

    @Test fun inactiveSeekAndClockGapsResetTheStallWindow() {
        val watch = BufferWatch()
        for (n in 0..65) assertFalse(watch.stalled(n * 1000L, n != 17, n / 18L, 1000))
        assertFalse(watch.stalled(100000, true, 3, 1000))
        assertFalse(watch.stalled(90000, true, 3, 1000))
        watch.reset()
        assertFalse(watch.stalled(150000, true, 3, 1000))
    }

    @Test fun stallAndTransportErrorsShareBudgetButSelfRecoveryIsFree() {
        var fire = {}
        var delay = 0L
        var retries = 0
        val recovery = PlaybackRecovery { ms, task ->
            fire = task
            delay = ms
            val cancel: () -> Unit = {}
            cancel
        }
        repeat(5) {
            assertTrue(recovery.retry(Failure.STALLED, { false }) { fail("recovered during backoff") })
            fire()
            assertEquals(0, recovery.indicator)
        }
        assertTrue(recovery.retry(Failure.TRANSIENT) { retries++ })
        assertEquals(1500L, delay)
        fire()
        assertTrue(recovery.retry(Failure.STALLED) { retries++ })
        assertEquals(4000L, delay)
        fire()
        assertEquals(2, retries)
        assertFalse(recovery.retry(Failure.STALLED) { fail() })
        recovery.playing(0L, true)
        recovery.playing(30000L, true)
        assertTrue(recovery.retry(Failure.STALLED) { fail("previous source restarted") })
        recovery.ready()
        fire()
    }

    @Test fun unexpectedWithdrawalRepairsOnlyThatRecordAndIgnoresOldTimeouts() {
        val events = mutableListOf<Pair<Long, () -> Unit>>()
        val registrations = mutableListOf<(String?) -> Unit>()
        var state = Discovery()
        val ads = Publications({ ms, task ->
            events.add(ms to task)
            val cancel: () -> Unit = {}
            cancel
        }, { _, done ->
            registrations.add(done)
            val cancel: () -> Unit = {}
            cancel
        }) { state = it }
        val records = listOf(MIRROR, MUSIC).map { MdnsService("TV", it, 17000, emptyMap()) }
        ads.replace(records)
        registrations[0]("Mirror")
        registrations[1]("Music")
        events.first().second()
        assertTrue(state.ready)
        registrations[1](null)
        registrations[1](null)
        assertEquals(1, state.music?.retrySeconds)
        assertEquals("Mirror", state.mirror?.name)
        events.single { it.first == 1000L }.second()
        registrations.last()("Restored")
        registrations[1](null)
        assertTrue(state.ready)
        assertEquals("Restored", state.music?.name)
        ads.replace(emptyList())
        registrations.last()(null)
        assertEquals(3, registrations.size)
    }
}
