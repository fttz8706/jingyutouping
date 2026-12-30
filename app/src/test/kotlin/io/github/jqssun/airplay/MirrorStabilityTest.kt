package io.github.jqssun.airplay

import io.github.jqssun.airplay.renderer.*
import io.github.jqssun.airplay.service.CastControl
import io.github.jqssun.airplay.service.CastMode
import org.junit.Assert.*
import org.junit.Test

class MirrorStabilityTest {
    private val ms = 1_000_000L

    @Test fun exactCadenceAddsNoLatencyAndOffsetsAreBounded() {
        val clock = MirrorClock()
        var now = 1234 * ms
        var pts = 88_000_000L
        for (delay in listOf(0, 20, 40, 60, 80, 120, -10)) {
            assertEquals(now + delay.coerceIn(0, 80) * ms, clock.deadline(pts, now, delay))
            assertFalse(clock.late)
            pts += 16667
            now += 16667000
        }
        assertEquals(0, clock.cushionMs)
    }

    @Test fun repeatedJitterBuildsAndShedsSmallMargin() {
        val clock = MirrorClock()
        var now = 100 * ms
        var pts = 10000L
        repeat(120) { i ->
            clock.deadline(pts, now + if (i % 2 == 0) 0 else 30 * ms, 0)
            pts += 33333
            now += 33333000
        }
        assertTrue(clock.cushionMs in 1..24)
        repeat(600) {
            val target = clock.deadline(pts, now, 0)
            assertTrue(target - now in 0L..MirrorClock.MAX_WAIT_NS)
            pts += 33333
            now += 33333000
        }
        assertEquals(0, clock.cushionMs)
        assertFalse(clock.late)
    }

    @Test fun burstsMarkStaleOutputButStaticSlidesAndClockChangesDoNot() {
        val clock = MirrorClock()
        clock.deadline(10000, ms, 0)
        val burst = 160 * ms
        assertEquals(burst, clock.deadline(43333, burst, 0))
        assertTrue(clock.late)
        clock.deadline(76666, burst, 0)
        assertTrue(clock.late)
        clock.deadline(143333, burst, 0)
        assertFalse(clock.late)
        val later = burst + 3000 * ms
        assertEquals(later + 20 * ms, clock.deadline(176666, later, 20))
        assertFalse(clock.late)
        assertEquals(0, clock.cushionMs)
        for (pts in listOf(0L, 111L, 111L, Long.MAX_VALUE, 500L, Long.MIN_VALUE, -1L)) {
            assertEquals(later, clock.deadline(pts, later, 0))
            assertFalse(clock.late)
        }
        clock.reset()
        assertEquals(later, clock.deadline(350000L, later, 0))
    }

    @Test fun longRunWithDriftLossAndResyncCannotQueueUnboundedLatency() {
        val clock = MirrorClock()
        var now = 1000 * ms
        var previous = now
        var pts = 1_000_000L
        // More than six hours at 60 fps with a drifting clock, interruptions and bursts.
        repeat(1_300_000) { i ->
            // Queued frames can arrive together after a stall. Going backwards resets the clock
            // and would skip the catch-up path this test is meant to exercise.
            val arrival = maxOf(previous, now + if (i % 1800 == 0) 140 * ms else 0L)
            previous = arrival
            val target = clock.deadline(pts, arrival, 80)
            if (target < arrival || target > arrival + MirrorClock.MAX_WAIT_NS ||
                clock.cushionMs !in 0..24) fail("Unbounded delay at frame $i")
            now += 16667000L
            pts += 16680L
            if (i % 50000 == 0) { now += 1500 * ms; pts = 10000L }
        }
    }

    @Test fun lastFrameChecksAreFiniteAndCancelledAcrossConnections() {
        val window = TailWindow()
        assertFalse(window.active)
        repeat(10000) { i ->
            window.fed(i * 16L)
            assertEquals(32L, window.poll(i * 16L + 16))
        }
        val last = 9999 * 16L
        repeat(3) { assertEquals(0L, window.poll(last + 48L * (it + 1))) }
        assertFalse(window.active)
        assertEquals(-1L, window.poll(last + 1000))
        window.fed(0)
        window.cancel()
        assertEquals(-1L, window.poll(48))
    }

    @Test fun twoBadWindowsLowerOnlyOneTierPerConnectionAndNeverRaiseAboveManual() {
        val policy = MirrorQuality(MirrorLimit.FAST)
        val monitor = MirrorHealth()
        repeat(10) { i ->
            monitor.sample(MirrorHealth.Sample(i * 2000L, i * 60L, 0, 0, 0, 4L * i))
            if (i < 2) assertEquals(0, monitor.step)
            policy.suggest(1, monitor.step)
        }
        assertEquals("镜像画面持续积压", monitor.reason)
        assertEquals(MirrorLimit.FAST, policy.current)
        assertEquals(MirrorLimit.FULL, policy.proposed)
        assertEquals(MirrorLimit.FULL, policy.idle(1))
        assertNull(policy.idle(1))
        policy.suggest(2, -1)
        assertEquals(MirrorLimit.HD, policy.idle(2))
        policy.suggest(3, -1)
        assertNull(policy.idle(3))
        policy.suggest(4, 1)
        assertEquals(MirrorLimit.FULL, policy.idle(4))
        val manual = MirrorQuality(MirrorLimit.FULL)
        manual.suggest(4, 1)
        assertNull(manual.idle(4))
    }

    @Test fun staleDisconnectManualModeAndCustomSizesNeverChangeTheCeiling() {
        assertNull(MirrorLimit.ceiling("auto", 30))
        assertNull(MirrorLimit.ceiling("1920x1080", 24))
        assertEquals(MirrorLimit.HD, MirrorLimit.ceiling("1280x720", 30))
        val disabled = MirrorQuality(null)
        disabled.suggest(1, -1)
        assertNull(disabled.idle(1))
        val active = MirrorQuality(MirrorLimit.FULL)
        active.suggest(10, -1)
        assertNull(active.idle(11))
        assertEquals(MirrorLimit.FULL, active.current)
        active.suggest(11, 0)
        assertNull(active.idle(11))
    }

    @Test fun recoveryRequiresThirtySecondsOfContinuousMotion() {
        val h = MirrorHealth()
        var now = 0L
        var frames = 0L
        var drops = 0L
        fun sample(input: Long, lost: Long = 0) {
            now += 2000
            frames += input
            drops += lost
            h.sample(MirrorHealth.Sample(now, frames, drops, 0, 0))
        }
        sample(0)
        repeat(2) { sample(60, 4) }
        assertEquals(-1, h.step)
        repeat(15) { sample(60) }
        assertEquals(0, h.step)
        assertNull(h.reason)
        repeat(15) { sample(1) }
        repeat(14) { sample(60) }
        assertEquals(0, h.step)
        sample(60)
        assertEquals(1, h.step)
        now += 9000
        sample(60)
        assertEquals(0, h.step)
    }

    @Test fun sessionCorrectionSurvivesPrivacyButDoesNotReachAnotherDevice() {
        val control = CastControl({ 0L }) {}
        control.start(CastMode.MIRROR)
        val session = requireNotNull(control.session.value)
        repeat(8) { session.adjustment.nudge(true) }
        assertEquals(80, session.adjustment.delayMs.value)
        control.toggle(session)
        assertEquals(80, control.session.value!!.adjustment.delayMs.value)
        control.end()
        control.start(CastMode.MIRROR)
        session.adjustment.nudge(false)
        assertEquals(60, session.adjustment.delayMs.value)
        assertEquals(0, control.session.value!!.adjustment.delayMs.value)
    }
}
