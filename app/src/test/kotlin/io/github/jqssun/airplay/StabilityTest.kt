// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.media3.common.PlaybackException
import io.github.jqssun.airplay.discovery.*
import io.github.jqssun.airplay.renderer.*
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.*
import org.junit.Test

class StabilityTest {
    private class Clock {
        class Work(val delay: Long, val run: () -> Unit) { var cancelled = false }
        val tasks = mutableListOf<Work>()
        fun later(delay: Long, run: () -> Unit): () -> Unit {
            val item = Work(delay, run)
            tasks.add(item)
            return { item.cancelled = true }
        }
        fun execute(delay: Long) {
            val work = tasks.first { !it.cancelled && it.delay == delay }
            work.cancelled = true
            work.run()
        }
    }

    private val clock = Clock()

    @Test fun invalidSenderValuesCannotOverflowMedia3OrTurnIntoSeeks() {
        for (value in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.MAX_VALUE)) {
            assertNull(videoPositionMs(value))
            assertNull(videoRate(value))
        }
        assertNull(videoPositionMs(-1f))
        assertEquals(0L, videoPositionMs(0f))
        assertEquals(85423750L, videoPositionMs(85423.75f))
        assertEquals(0f, videoRate(0f))
        assertEquals(1.5f, videoRate(1.5f))
    }

    private val records = listOf(MIRROR, MUSIC).map { MdnsService("TV", it, 17000, emptyMap()) }
    private class Registration(val type: String, val reply: (String?) -> Unit) { var closed = false }
    private val registrations = mutableListOf<Registration>()
    private var status = Discovery()
    private val ads = Publications(clock::later, { record, complete ->
        val registration = Registration(record.type, complete)
        registrations.add(registration)
        val cancel: () -> Unit = { registration.closed = true }
        cancel
    }) { status = it }

    @Test fun partialFailureDoesNotStopHealthyService() {
        ads.replace(records)
        registrations[0].reply("TV (2)")
        registrations[1].reply(null)
        assertFalse(status.ready)
        assertTrue(status.summary.contains("音乐正在恢复"))
        assertEquals("TV (2)", status.mirror?.name)
        assertEquals(1, status.music?.retrySeconds)
        clock.execute(1000)
        assertEquals(MUSIC, registrations[2].type)
        registrations[2].reply("Audio")
        assertTrue(status.ready)
        assertFalse(registrations[0].closed)
        assertTrue(clock.tasks.all { it.cancelled })
    }

    @Test fun lateRegistrationAndTimeoutCannotCorruptNewNetwork() {
        ads.replace(records)
        registrations[1].reply("Music")
        clock.execute(12000)
        assertTrue(registrations.first().closed)
        assertTrue(status.summary.contains("镜像正在恢复"))
        val late = clock.tasks.last().run
        ads.replace(records)
        registrations[2].reply("Living room")
        registrations[3].reply("Audio")
        registrations[0].reply("Stale")
        late()
        assertEquals(4, registrations.size)
        assertTrue(status.ready)
        assertEquals("Living room", status.mirror?.name)
    }

    @Test fun publishingBackoffHasACeilingAndStopsOnRelease() {
        ads.replace(records.take(1))
        for (seconds in listOf(1, 2, 4, 8, 16, 32, 32)) {
            registrations.last().reply(null)
            assertEquals(seconds, status.mirror?.retrySeconds)
            clock.execute(seconds * 1000L)
        }
        registrations.last().reply("Restored")
        assertTrue(status.ready)
        ads.replace(emptyList())
        assertTrue(registrations.all { it.closed })
        assertTrue(clock.tasks.all { it.cancelled })
        assertFalse(status.ready)
    }

    @Test fun repeatedWakeAndNetworkChangesDoNotLeavePublicationsOrTimers() {
        repeat(100) { i ->
            ads.replace(records)
            registrations[2*i].reply("TV")
            registrations[2*i+1].reply(if (i % 2 == 0) "Audio" else null)
        }
        ads.replace(emptyList())
        clock.tasks.toList().forEach { it.run() }
        registrations.forEach { it.reply("Too late") }
        assertEquals(200, registrations.size)
        assertTrue(registrations.all { it.closed })
        assertTrue(clock.tasks.all { it.cancelled })
        assertEquals(Discovery(), status)
    }

    @Test fun httpAndDecoderFailuresAreSeparated() {
        val http = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        listOf(408, 500, 502, 503, 504).forEach { assertEquals(Failure.TRANSIENT, Failure.classify(http, it)) }
        listOf(401, 403).forEach { assertEquals(Failure.ACCESS, Failure.classify(http, it)) }
        listOf(404, 410, 429).forEach { assertEquals(Failure.ADDRESS, Failure.classify(http, it)) }
        assertEquals(Failure.TRANSIENT, Failure.classify(PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW))
        assertEquals(Failure.TRANSIENT, Failure.classify(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        assertEquals(Failure.FORMAT, Failure.classify(PlaybackException.ERROR_CODE_DECODING_FAILED))
        assertEquals(Failure.ACCESS, Failure.classify(PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED))
    }

    @Test fun playbackRetryBudgetResetsOnlyAfterSustainedPlayback() {
        val recovery = PlaybackRecovery(clock::later)
        var runs = 0
        for (delay in listOf(1500L, 4000L)) {
            assertTrue(recovery.retry(Failure.TRANSIENT) { runs++ })
            clock.execute(delay)
            recovery.ready()
            recovery.playing(0, true)
            recovery.playing(29999, true)
        }
        assertFalse(recovery.retry(Failure.TRANSIENT) { runs++ })
        assertEquals(2, runs)
        recovery.playing(30000, true)
        recovery.playing(60000, true)
        assertTrue(recovery.retry(Failure.TRANSIENT) { runs++ })
        assertEquals(1, recovery.indicator)
        clock.execute(1500)
        assertEquals(3, runs)
    }

    @Test fun cancelledOrExpiredRetriesCannotRestartOldMovies() {
        val recovery = PlaybackRecovery(clock::later)
        assertTrue(recovery.retry(Failure.TRANSIENT) { fail("Old movie restarted") })
        val stale = clock.tasks.last()
        recovery.ready()
        stale.run()
        assertTrue(stale.cancelled)
        assertEquals(0, recovery.indicator)
        for (failure in listOf(Failure.ADDRESS, Failure.ACCESS, Failure.FORMAT, Failure.OTHER)) {
            assertFalse(recovery.retry(failure) { fail("Not recoverable") })
        }
        assertTrue(clock.tasks.all { it.cancelled })
    }

    @Test fun staticScreenAndIsolatedDropsNeverSuggestDowngrade() {
        val health = MirrorHealth()
        for (i in 0L..20L) health.sample(MirrorHealth.Sample(i * 2000, i, i, 0, i.toInt()*4))
        health.sample(MirrorHealth.Sample(42000, 80, 26, 0, 80))
        health.sample(MirrorHealth.Sample(44000, 140, 26, 0, 80))
        assertNull(health.reason)
        health.sample(MirrorHealth.Sample(46000, 200, 30, 0, 80))
        health.sample(MirrorHealth.Sample(48000, 260, 34, 0, 80))
        assertEquals("镜像持续丢帧", health.reason)
    }

    @Test fun sustainedAudioUnderrunsTriggerButSleepDoesNot() {
        val health = MirrorHealth()
        for (i in listOf(0L, 1L, 9L, 10L)) health.sample(MirrorHealth.Sample(i*2000, i*60, 0, 0, i.toInt()*5))
        assertNull(health.reason)
        health.sample(MirrorHealth.Sample(22000, 660, 0, 0, 55))
        assertEquals("音频缓冲多次不足", health.reason)
    }

    @Test fun mixedSymptomsAndCounterResetsDoNotTriggerMirrorWarnings() {
        val health = MirrorHealth()
        health.sample(MirrorHealth.Sample(0, 0, 0, 0, 0))
        health.sample(MirrorHealth.Sample(2000, 60, 4, 0, 0))
        health.sample(MirrorHealth.Sample(4000, 120, 4, 0, 5))
        health.sample(MirrorHealth.Sample(6000, 180, 4, 1, 5))
        assertNull(health.reason)
        health.sample(MirrorHealth.Sample(8000, 240, 4, 2, 0))
        health.sample(MirrorHealth.Sample(10000, 300, 4, 3, 0))
        assertNull(health.reason)
        health.sample(MirrorHealth.Sample(12000, 360, 4, 4, 0))
        assertEquals("解码器多次重置", health.reason)
    }

    @Test fun malformedAudioMetadataDoesNotOverflowAndNormalTitlesStillParse() {
        fun item(key: String, data: ByteArray): ByteArray =
            java.nio.ByteBuffer.allocate(8 + data.size).put(key.toByteArray()).putInt(data.size).put(data).array()
        var title = item("minm", "家庭音乐".toByteArray())
        val parser = io.github.jqssun.airplay.audio.DmapParser
        assertEquals("家庭音乐", parser.parse(title)["minm"])
        repeat(1000) { title = item("mlit", title) }
        assertTrue(io.github.jqssun.airplay.audio.TrackInfo.fromDmap(parser.parse(title)).title.isEmpty())
        assertTrue(parser.parse(ByteArray(512 * 1024 + 1)).isEmpty())
    }

    @Test fun probeIsReadOnlyAndScopedToCurrentPage() {
        fun request(url: String, method: String = "GET"): Int {
            val c = URL(url).openConnection() as HttpURLConnection
            c.requestMethod = method
            c.connectTimeout = 2000
            c.readTimeout = 2000
            return try { c.responseCode } finally { c.disconnect() }
        }
        var last = ""
        repeat(4) {
            val probe = LinkProbe("127.0.0.1", "diagnostics")
            probe.start(3000, true)
            try {
                val url = probe.address
                val base = url.substringBeforeLast('/')
                assertEquals(404, request("$base/$last"))
                assertEquals(404, request(url, "POST"))
                assertFalse(probe.reachable.value)
                assertEquals(200, request(url))
                assertTrue(probe.reachable.value)
                last = url.substringAfterLast('/')
            } finally { probe.stop() }
            assertFalse(probe.isAlive)
        }
    }
}
