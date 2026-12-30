// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.service.*
import org.junit.Assert.*
import org.junit.Test

class NetworkQualityTest {
    private var now = 0L
    private val reports = CastDiagnostics({ now }, { 1_800_000_000_000L })
    private fun start(mode: CastMode) = CastSession(mode, now).also { reports.transition(it, 7) }
    private fun current(session: CastSession) = checkNotNull(reports.current(session))
    private fun play(session: CastSession) = reports.video(session, waiting = false, playing = true)
    private fun buffer(session: CastSession) = reports.video(session, waiting = true, playing = false)

    @Test fun seamlessHandoverAndRefreshDoNotCountAsOutages() {
        reports.network(true)
        val mirror = start(CastMode.MIRROR)
        reports.network(true, changed = true)
        repeat(3) { reports.network(true) }
        with(current(mirror)) {
            assertEquals(1, quality.changes)
            assertEquals(0, losses)
            assertEquals(0, restored)
            assertNull(quality.offlineMs)
        }
    }

    @Test fun shortLossIsTimedOnceDespiteRepeatedCallbacks() {
        val music = start(CastMode.MUSIC)
        reports.network(true)
        reports.network(false)
        now += 150
        reports.network(false)
        now += 250
        val offline = current(music)
        assertEquals(400L, offline.quality.offlineMs)
        assertEquals(400L, offline.quality.longestLossMs)
        reports.network(true)
        reports.network(true)
        now += 1000
        reports.network(false)
        now += 50
        reports.network(true)
        with(current(music)) {
            assertEquals(2, losses)
            assertEquals(2, restored)
            assertEquals(0, quality.changes)
            assertNull(quality.offlineMs)
            assertEquals(400L, quality.longestLossMs)
        }
        assertEquals(0, offline.restored)
    }

    @Test fun receiverRestartNeedsANewOnlineBaseline() {
        reports.network(true)
        reports.resetNetwork()
        val mirror = start(CastMode.MIRROR)
        reports.network(false)
        reports.network(true)
        reports.sample(mirror, MirrorCounts(5), 0, 0)
        now += 6000
        reports.sample(mirror, MirrorCounts(5), 1, 0)
        reports.transition(null, 7)
        with(reports.recent().single()) {
            assertEquals(0, losses)
            assertEquals(0, restored)
            assertEquals(0L, quality.longestLossMs)
            assertEquals(0, quality.sustainedWaits)
        }
    }

    @Test fun initialLoadingAndZeroDurationCallbacksDoNotCountAsRebuffering() {
        val video = start(CastMode.VIDEO)
        buffer(video)
        now += 7000
        assertNull(current(video).quality.waitingMs)
        play(video)
        buffer(video)
        play(video)
        with(current(video)) {
            assertEquals(7000L, bufferMs)
            assertEquals(0, quality.briefWaits)
            assertEquals(0, quality.sustainedWaits)
            assertEquals(0, quality.recoveries)
        }
    }

    @Test fun oneWaitCrossesTheThresholdWithoutDoubleCounting() {
        val video = start(CastMode.VIDEO)
        play(video)
        buffer(video)
        now += 3999
        buffer(video)
        val before = current(video).quality
        assertEquals(1, before.briefWaits)
        assertEquals(0, before.sustainedWaits)
        now++
        with(current(video).quality) {
            assertEquals(0, briefWaits)
            assertEquals(1, sustainedWaits)
            assertEquals(4000L, waitingMs)
            assertEquals(4000L, longestWaitMs)
            assertEquals(0, recoveries)
        }
        play(video)
        play(video)
        buffer(video)
        now++
        play(video)
        with(current(video)) {
            assertNull(quality.waitingMs)
            assertEquals(1, quality.briefWaits)
            assertEquals(1, quality.sustainedWaits)
            assertEquals(2, quality.recoveries)
            assertEquals(4000L, quality.longestWaitMs)
            assertEquals(0, losses)
        }
    }

    @Test fun pauseAndSeekBreakTheWaitAndRequireActualPlaybackToRearm() {
        for (seek in listOf(false, true)) {
            val video = start(CastMode.VIDEO)
            play(video)
            buffer(video)
            now += 500
            reports.video(video, waiting = seek, playing = false, interrupted = seek)
            buffer(video)
            now += 5000
            assertNull(current(video).quality.waitingMs)
            play(video)
            assertEquals(0, current(video).quality.recoveries)
            buffer(video)
            now += 100
            play(video)
            assertEquals(1, current(video).quality.recoveries)
        }
    }

    @Test fun networkRecoveryDoesNotEndBufferingEvenUnderMemoryPressure() {
        val video = start(CastMode.VIDEO)
        reports.network(true)
        play(video)
        reports.network(false)
        buffer(video)
        now += 800
        reports.lowMemory()
        reports.network(true)
        now += 4000
        with(current(video)) {
            assertEquals(1, restored)
            assertEquals(800L, quality.longestLossMs)
            assertEquals(4800L, quality.waitingMs)
            assertEquals(0, quality.recoveries)
        }
        play(video)
        assertEquals(1, current(video).quality.recoveries)
    }

    @Test fun unfinishedIntervalsFreezeAtDisconnectAndNeverRecoverOnTheNextDevice() {
        val old = start(CastMode.VIDEO)
        reports.network(true)
        play(old)
        buffer(old)
        now += 4000
        reports.network(false)
        now += 300
        reports.transition(null, 7)
        val next = start(CastMode.VIDEO)
        now += 5000
        reports.network(true)
        play(old)
        play(next)
        with(reports.recent().single()) {
            assertEquals(1, losses)
            assertEquals(0, restored)
            assertEquals(300L, quality.longestLossMs)
            assertEquals(4300L, quality.longestWaitMs)
            assertEquals(1, quality.sustainedWaits)
            assertEquals(0, quality.recoveries)
        }
        with(current(next)) {
            assertEquals(0, restored)
            assertEquals(0, quality.recoveries)
            assertEquals(0L, quality.longestWaitMs)
        }
    }

    @Test fun automaticDiscoveryFeedsAnonymousCountsIntoTheSharedSummary() {
        var address: String? = "7/192.168.1.41"
        var pending: () -> Unit = {}
        val link = io.github.jqssun.airplay.discovery.LinkRecovery({ address }, { _, task ->
            pending = task
            val cancel: () -> Unit = {}
            cancel
        }, reports::network)
        link.start()
        val video = start(CastMode.VIDEO)
        play(video)
        address = "9/192.168.1.42"
        link.changed()
        link.lost("7")
        pending()
        buffer(video)
        now += 600
        play(video)
        val report = current(video)
        val shared = report.summary()
        assertTrue("电视网络变更 1 次" in shared)
        assertTrue("短暂缓冲 1 次" in shared)
        assertTrue("恢复播放 1 次" in shared)
        assertTrue("原因未知" in shared)
        assertFalse("192.168" in shared)
        assertFalse("192.168" in report.toString())
        assertEquals(0, report.losses)
        link.release()
    }

    @Test fun disconnectWithoutNetworkEvidenceDoesNotDiagnoseAnOutage() {
        start(CastMode.MUSIC)
        reports.transition(null, 7)
        val report = reports.recent().single()
        assertNull(report.issue)
        assertTrue("原因未知" in report.advice)
        assertTrue("电视网络暂无记录" in report.summary())
    }
}
