package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.Charset

class MovieFeaturesTest {
    private val sample = "1\r\n00:00:01,125 --> 00:00:02,450\r\n<i>镜屿投屏</i>\r\n第二行\r\n\r\n" +
        "2\n00:00:04.500 --> 00:00:05.999\n字幕测试\n"

    @Test fun subtitleEncodingTimingAndBackwardsSeek() {
        val versions = listOf(("\uFEFF" + sample).toByteArray(), sample.toByteArray(Charsets.UTF_16),
            sample.toByteArray(Charset.forName("GB18030")))
        versions.forEach {
            val captions = requireNotNull(Subtitles.parse(it))
            assertNull(captions.at(1124))
            assertEquals("镜屿投屏\n第二行", captions.at(1125))
            assertNull(captions.at(2450))
            assertEquals("字幕测试", captions.at(4500))
            assertNull(captions.at(5999))
            assertEquals("镜屿投屏\n第二行", captions.at(1700))
        }
    }

    @Test fun rejectsBrokenOrOversizedSidecars() {
        assertNull(Subtitles.parse(ByteArray(Subtitles.MAX_BYTES + 1)))
        assertNull(Subtitles.parse("0\n00:00:02,200 --> 00:00:01,400\n坏数据".toByteArray()))
        assertNull(Subtitles.parse("1\n00:90:00,100 --> 01:00:00,000\n坏数据".toByteArray()))
        assertNull(Subtitles.parse(ByteArray(43)))
        assertNotNull(Subtitles.parse(("垃圾行\n\n" + sample).toByteArray()))
    }

    private val one = Entry("夏天.mp4", false, 1000, 1)
    private val two = one.copy(name = "秋天.mov")
    private val three = one.copy(name = "冬天.mkv")

    @Test fun choosesExactSidecarAndNeverListsItAsMovie() {
        val exact = one.copy(name = "夏天.srt")
        val upper = one.copy(name = "夏天.SRT")
        val catalog = Catalog(listOf(one, two, upper, exact))
        assertEquals(exact, catalog.sidecar(one))
        assertEquals(upper, Catalog(listOf(one, upper)).sidecar(one))
        assertNull(catalog.sidecar(two))
        assertEquals(2, catalog.items.size)
    }

    @Test fun userOrderWinsAndRemovedOrReplacedFilesCannotReturn() {
        val catalog = Catalog(listOf(one, two, three))
        val q = MovieQueue().toggle(three).toggle(one).toggle(two)
        assertEquals(one, q.next(three, catalog))
        assertNull(q.next(two, catalog))
        assertEquals(two, q.toggle(one).next(three, catalog))
        val r = q.reconcile(Catalog(listOf(one.copy(modified = 2), three)))
        assertEquals(listOf(three), r.entries)
        assertEquals(r, r.toggle(one.copy(directory = true)))
        assertNull(r.next(three, catalog))
    }

    @Test fun queueIsBoundedAndAFullQueueStillAllowsRemoval() {
        var q = MovieQueue()
        repeat(120) { q = q.toggle(one.copy(name = "$it.mp4")) }
        assertEquals(MovieQueue.MAX, q.entries.size)
        assertEquals(99, q.toggle(q.entries.first()).entries.size)
        assertNull(MovieQueue().next(one, Catalog(listOf(one,two), limited = true)))
    }

    private fun request(url: String, vararg args: Pair<String, String>): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.readTimeout = 3000
        c.connectTimeout = 3000
        args.forEach { c.setRequestProperty(it.first, it.second) }
        return try {
            val code = c.responseCode
            code to if (code == 200) c.inputStream.bufferedReader().use { it.readText() } else ""
        } finally { c.disconnect() }
    }

    @Test fun remoteCanOnlyPickAnotherQueuedMovieWhilePlayingFromTheQueue() {
        val queue = MovieQueue().toggle(three).toggle(one)
        assertNull(MovieQueue().toggle(one).choices(one))
        assertNull(queue.choices(two))
        val choices = requireNotNull(queue.choices(one))
        assertEquals(1, choices.current)
        assertEquals("冬天.mkv\n夏天.mp4", choices.text)
        assertEquals(0, choices.target("pick:0"))
        listOf("pick:1", "pick:2", "pick:+0", "pick:00", "pick:-1", "pick:2147483648", "pick:").forEach {
            assertNull(choices.target(it))
        }
        val server = MovieRemote("127.0.0.1", "test")
        server.start(3000,true)
        try {
            val base = server.address.substringBefore("#")
            val auth = "X-Session" to request(base+"pair","X-Ticket" to server.address.substringAfter('#')).second
            val episode = "X-Episode" to "one"
            fun list() = request(base+"queue", auth, episode)
            fun pick() = request(base+"action", auth, episode,"X-Command" to "pick:0")
            server.publish("one", "{}")
            assertEquals(409, list().first)
            assertEquals(400, pick().first)
            server.publish("one", "{}", choices)
            assertEquals(200 to choices.text, list())
            assertEquals(200, pick().first)
            assertEquals("pick:0", server.take("one"))
            assertEquals(200, pick().first)
            server.unbind("one")
            assertEquals(409, list().first)
            server.publish("two", "{}")
            assertNull(server.take("two"))
            assertEquals(409, pick().first)
        } finally { server.stop() }
    }

    @Test fun remoteWakesWaitersOnlyOnPairingCommandsResumeOrExit() = runBlocking {
        var now = 100L
        val server = MovieRemote("127.0.0.1", "test") { now }
        server.start(3000, true)
        try {
            val base = server.address.substringBefore("#")
            server.publish("one", "{}")
            val initial = server.revision
            assertFalse(server.hasReader())
            val pending = async(start = CoroutineStart.UNDISPATCHED) { server.awaitChange(initial) }
            assertFalse(pending.isCompleted)
            val auth = "X-Session" to request(base+"pair","X-Ticket" to server.address.substringAfter('#')).second
            withTimeout(5000) { pending.await() }
            assertTrue(server.hasReader())
            val paired = server.revision
            assertEquals(200, request(base+"state", auth).first)
            assertEquals(paired, server.revision)
            now += 4500
            assertFalse(server.hasReader())
            assertEquals(200, request(base+"state", auth).first)
            assertTrue(server.hasReader())
            assertNotEquals(paired, server.revision)
            val beforeAction = server.revision
            fun send(action: String) = request(base+"action", auth, "X-Episode" to "one", "X-Command" to action).first
            assertEquals(400, send("bad"))
            assertEquals(beforeAction, server.revision)
            assertEquals(200, send("pause"))
            // The HTTP command arrived between the consumer's read and its call to awaitChange.
            withTimeout(5000) { server.awaitChange(beforeAction) }
            assertEquals("pause", server.take("one"))
            val waiting = List(2) {
                async(start = CoroutineStart.UNDISPATCHED) { server.awaitChange(server.revision) }
            }
            assertEquals(200, request(base+"quit", auth).first)
            withTimeout(5000) { waiting.awaitAll() }
            assertTrue(server.expired())
        } finally { server.stop() }
    }

    @Test fun unpairedTicketAndIdleBrowserExpire() {
        var now = 100L
        for (pair in listOf(false,true)) {
            val server = MovieRemote("127.0.0.1", "test") { now }
            server.start(3000,true)
            try {
                val base = server.address.substringBefore("#")
                val ticket = "X-Ticket" to server.address.substringAfter('#')
                if (pair) {
                    val token = "X-Session" to request(base+"pair",ticket).second
                    now += 590_000L
                    assertEquals(200, request(base+"state",token).first)
                    now += 600_001L
                    assertEquals(410, request(base+"state",token).first)
                } else {
                    now += 120_001L
                    assertEquals(410, request(base+"pair",ticket).first)
                }
                assertTrue(server.expired())
            } finally { server.stop() }
        }
    }

    @Test fun oldCommandsCannotCrossEpisodesOrReopenRetiredControl() {
        val server = MovieRemote("127.0.0.1", "test")
        server.start(3000,true)
        try {
            val base = server.address.substringBefore("#")
            val auth = "X-Session" to request(base+"pair","X-Ticket" to server.address.substringAfter('#')).second
            fun send(id: String) = request(base+"action", auth,"X-Episode" to id,"X-Command" to "next").first
            server.publish("one", "{}")
            repeat(6) { assertEquals(200, send("one")) }
            assertEquals(429, send("one"))
            server.publish("two", "{}")
            server.unbind("one")
            assertNull(server.take("two"))
            assertEquals(409, send("one"))
            assertEquals(200, send("two"))
            assertEquals("next", server.take("two"))
            server.retire()
            assertEquals(410, send("two"))
            assertNull(server.take("two"))
        } finally { server.stop() }
    }
}
