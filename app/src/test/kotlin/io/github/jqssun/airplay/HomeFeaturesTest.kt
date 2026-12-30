// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import fi.iki.elonen.NanoHTTPD
import io.github.jqssun.airplay.discovery.*
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.network.*
import io.github.jqssun.airplay.photo.PhotoAlbum
import io.github.jqssun.airplay.photo.PhotoServer
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal const val LOOPBACK = "127.0.0.1"
internal data class LocalResponse(val code: Int, val text: String, val cache: String?)
internal fun http(url: String, path: String, body: String? = null, vararg headers: Pair<String, String>): LocalResponse {
    val connection = URL(URL(url), path).openConnection() as HttpURLConnection
    connection.connectTimeout = 10_000
    connection.readTimeout = 10_000
    connection.instanceFollowRedirects = false
    return try {
        headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
        if (body != null) {
            val bytes = body.toByteArray()
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
        }
        val code = connection.responseCode
        val source = if (code < 400) connection.inputStream else connection.errorStream
        LocalResponse(code, source?.bufferedReader()?.use { it.readText() }.orEmpty(),
            connection.getHeaderField("Cache-Control"))
    } finally { connection.disconnect() }
}

internal inline fun <T : NanoHTTPD> T.local(block: T.() -> Unit) {
    start(10_000, true)
    try { block() } finally { stop() }
}

class HomeFeaturesTest {
    private fun file(name: String) = Entry(name, false, 1024, 2)

    @Test fun multilingualSidecarsUseWholeStemAndChooseByLanguage() {
        val movie = file("旅行.01.mp4")
        val catalog = Catalog(listOf(movie, file("旅行.010.zh.srt"), file("旅行.01.SRT"),
            file("旅行.01.en.srt"), file("旅行.01.zh-Hans.srt"), file("旅行.01.zho.srt"),
            file("旅行.01.EN_us.SRT"), file("旅行.01.unknown.srt"), file("旅行.01.zh.forced.srt")))
        val captions = catalog.sidecars(movie)
        assertEquals(listOf(null, "en", "en-US", "zh", "zh-Hans"), captions.map { it.language })
        assertEquals("旅行.01.SRT", captions[captions.preferredFile(null)].entry.name)
        assertEquals("旅行.01.zh-Hans.srt", captions[captions.preferredFile("zh-Hans")].entry.name)
        assertEquals(1, captions.preferredFile("en-GB"))
        assertEquals(3, captions.preferredFile("zh-CN"))
        assertEquals(-1, captions.preferredFile("off"))
        assertEquals(-1, captions.preferredFile("ko"))
        assertEquals("ja", languageTag("jpn"))
        assertEquals("zh-Hant-TW", languageTag("CHI_hant_tw"))
        assertNull(languageTag("und"))
        assertNull(languageTag("10"))
    }

    @Test fun queueOrderingAndOnlyExplicitCountdown() {
        val a = file("第1集.mkv")
        val b = file("第2集.mkv")
        val c = file("第10集.mkv")
        val catalog = Catalog(listOf(c, b, a))
        val queue = MovieQueue().toggle(b).toggle(c).toggle(a).move(a, 0).move(b, 2)
        assertEquals(listOf(a, c, b), queue.entries)
        assertEquals(c, queue.next(a, catalog))
        assertNull(queue.next(b, catalog))
        assertSame(queue, queue.move(a, -1))
        assertSame(queue, queue.move(a, 3))
        assertEquals(listOf(a, b), queue.reconcile(Catalog(listOf(a, b, c.copy(size = 1)))).entries)
        assertTrue(shouldCountDown(true, true, false))
        assertFalse(shouldCountDown(false, true, false))
        assertFalse(shouldCountDown(true, false, false))
        assertFalse(shouldCountDown(true, true, true))
    }

    @Test fun repeatAndCaptionOffsetUseMediaTime() {
        val a = RepeatRange().mark(10_000)
        assertEquals(RepeatRange(8_000), a.mark(8_000))
        assertNull(a.mark(10_999).end)
        val ab = a.mark(15_000)
        assertEquals(RepeatRange(), ab.seek(9_999))
        assertEquals(ab, ab.seek(10_000))
        assertEquals(ab, ab.seek(11_000))
        assertEquals(ab, ab.seek(14_999))
        assertEquals(RepeatRange(), ab.seek(15_000))
        assertEquals(RepeatRange(), ab.seek(15_001))
        assertEquals(RepeatRange(), ab.mark(12_000))
        assertEquals("提前 0.5 秒", offsetLabel(-500))
        assertEquals("延后 0.5 秒", offsetLabel(500))
        val cues = Subtitles.parse("1\n00:00:10,000 --> 00:00:11,000\n镜屿\n".toByteArray())!!
        assertNull(cues.at(10499L - 500))
        assertEquals("镜屿", cues.at(10500L - 500))
        assertEquals("镜屿", cues.at(9500L + 500))
        assertEquals(listOf(0.75f, 1f, 1.25f, 1.5f, 2f, 0.75f), generateSequence(.75f, ::nextSpeed).take(6).toList())
    }

    @Test fun guestSubmissionsShareHeapAndCannotReachSlidesWithoutReview() {
        val album = PhotoAlbum(9)
        val first = ByteArray(4) { 1 }
        val second = ByteArray(5) { 2 }
        assertEquals(PhotoAlbum.Upload.ADDED, album.submit(first, 0))
        assertEquals(PhotoAlbum.Upload.ADDED, album.submit(second, 0))
        val waiting = album.slide.value
        assertNull(waiting.jpeg)
        assertEquals(0, waiting.count)
        assertEquals(9, waiting.usedBytes)
        assertEquals(PhotoAlbum.Upload.FULL, album.append(byteArrayOf(3), 0))
        val (id1, id2) = waiting.pending
        assertSame(first, album.preview(id1))
        assertTrue(album.review(id2, true))
        assertFalse(album.review(id2, false))
        assertNull(album.preview(id2))
        assertSame(second, album.slide.value.jpeg)
        assertEquals(9, album.slide.value.usedBytes)
        album.discardInbox()
        assertEquals(5, album.slide.value.usedBytes)
        assertFalse(album.review(id1, true))
        assertTrue(album.slide.value.pending.isEmpty())
        assertSame(second, album.slide.value.jpeg)
        val limit = PhotoAlbum(100)
        repeat(8) { assertEquals(PhotoAlbum.Upload.ADDED, limit.submit(byteArrayOf(1), 0)) }
        assertEquals(PhotoAlbum.Upload.FULL, limit.submit(byteArrayOf(2), 0))
        repeat(32) { assertEquals(PhotoAlbum.Upload.ADDED, limit.append(byteArrayOf(3), 0)) }
        assertEquals(PhotoAlbum.Upload.FULL, limit.append(byteArrayOf(4), 0))
        assertTrue(limit.review(limit.slide.value.pending.first(), false))
        assertEquals(PhotoAlbum.Upload.ADDED, limit.submit(byteArrayOf(5), 0))
    }

    @Test fun expiredInvitationsDiscardPendingAndDoNotAcceptLateUploads() {
        val checked = CountDownLatch(1)
        val allow = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor()
        try {
            PhotoServer(LOOPBACK, "", 32) { bytes ->
                if (bytes[0] == 'b'.code.toByte()) {
                    checked.countDown()
                    allow.await(8, TimeUnit.SECONDS)
                }
                true
            }.local {
                val owner = http(address, "/pair", "", "X-Code" to code).text
                fun invite(): String {
                    assertEquals(200, http(address, "/invite", "", "X-Session" to owner).code)
                    return requireNotNull(guestKey.value)
                }
                val guest = invite()
                fun send(value: String) = http(address, "/photo", value, "X-Session" to guest, "X-Album" to "0")
                assertEquals(200, send("first").code)
                assertEquals(1, slide.value.pending.size)
                assertEquals(0, slide.value.count)
                val late = worker.submit<LocalResponse> { send("blocked") }
                assertTrue(checked.await(8, TimeUnit.SECONDS))
                expireGuests(System.nanoTime() + TimeUnit.MINUTES.toNanos(11))
                assertTrue(slide.value.pending.isEmpty())
                assertEquals(0, slide.value.usedBytes)
                assertNotEquals(guest, invite())
                allow.countDown()
                assertEquals(410, late.get(10, TimeUnit.SECONDS).code)
                assertEquals(401, send("late").code)
                assertTrue(slide.value.pending.isEmpty())
                assertEquals(0, slide.value.usedBytes)
                retire()
            }
        } finally {
            allow.countDown()
            worker.shutdownNow()
        }
    }

    @Test fun gateRequiresMatchingTelevisionApprovalAndIsSingleUse() {
        QuickGate(LOOPBACK, "<html>choose</html>").local {
            val access = "X-Ticket" to address.substringAfter('#')
            assertFalse(approve(QuickTask.PHOTO))
            assertEquals(403, http(address, "/request", "", "X-Task" to "PHOTO").code)
            assertEquals(400, http(address, "/request", "", access, "X-Task" to "LIBRARY").code)
            val response = http(address, "/request", "", access, "X-Task" to "PHOTO")
            assertEquals(200, response.code)
            assertEquals("no-store", response.cache)
            val browser = "X-Session" to response.text
            assertEquals(QuickTask.PHOTO, requested.value)
            assertEquals(403, http(address, "/request", "", access, "X-Task" to "CLIP").code)
            assertFalse(approve(QuickTask.CHECK))
            val url = "http://127.0.0.1:9142/#handOff"
            handOff(QuickTask.PHOTO, url)
            assertEquals("", http(address, "/ready", "", browser).text)
            assertTrue(approve(QuickTask.PHOTO))
            assertFalse(approve(QuickTask.PHOTO))
            handOff(QuickTask.PHOTO, "http://example.org/#outside")
            handOff(QuickTask.CHECK, url)
            assertEquals("", http(address, "/ready", "", browser).text)
            handOff(QuickTask.PHOTO, url)
            assertEquals(401, http(address, "/ready", "", access).code)
            assertEquals(url, http(address, "/ready", "", browser).text)
            assertEquals(410, http(address, "/ready", "", browser).code)
        }
    }

    @Test fun shortLivedToolsExpireAndDoNotReuseAuthorizations() {
        val time = java.util.concurrent.atomic.AtomicLong(0)
        QuickGate(LOOPBACK, "choose", time::get).local {
            val ticket = "X-Ticket" to address.substringAfter('#')
            val token = http(address, "/request", "", ticket, "X-Task" to "CHECK").text
            time.addAndGet(120_000)
            assertFalse(approve(QuickTask.CHECK))
            assertEquals(410, http(address, "/ready", "", "X-Session" to token).code)
        }
        OneTimeReport(LOOPBACK, "read", "local only", time::get).local {
            time.addAndGet(120_000)
            assertEquals(410, http(address, "/report", "", "X-Ticket" to address.substringAfter('#')).code)
        }
        val session = NetworkSession()
        LinkReceiver(LOOPBACK, "submit", session, time::get).local {
            time.addAndGet(120_000)
            assertEquals(410, http(address, "/submit", "https://example.com/a.mp4",
                "X-Ticket" to address.substringAfter('#')).code)
            assertNull(session.state.value.request)
        }
    }

    @Test fun onlyOneReaderCanConsumeTheChosenReport() {
        OneTimeReport(LOOPBACK, "read", "短片 · 上传中断").local {
            val ticket = "X-Ticket" to address.substringAfter('#')
            assertEquals("read", http(address, "/").text)
            assertEquals(403, http(address, "/report").code)
            assertEquals(403, http(address, "/report", "", "X-Ticket" to "invalid").code)
            val workers = Executors.newFixedThreadPool(4)
            val start = CountDownLatch(1)
            try {
                val calls = List(4) { workers.submit<LocalResponse> { start.await(); http(address, "/report", "", ticket) } }
                start.countDown()
                val results = calls.map { it.get(30, TimeUnit.SECONDS) }
                assertEquals(listOf(200, 410, 410, 410), results.map { it.code }.sorted())
                assertEquals("短片 · 上传中断", results.single { it.code == 200 }.text)
                assertTrue(results.all { it.cache == "no-store" })
            } finally { workers.shutdownNow() }
        }
    }

    @Test fun linkReceiverAcceptsOnlyOneValidLinkAndNeverConfirmsIt() {
        val session = NetworkSession()
        LinkReceiver(LOOPBACK, "form", session).local {
            val ticket = "X-Ticket" to address.substringAfter('#')
            val link = "https://example.org/a.mp4?key=private"
            assertEquals(403, http(address, "/submit", link).code)
            assertEquals(400, http(address, "/submit", "http://127.0.0.1/a.mp4", ticket).code)
            assertNull(session.state.value.request)
            assertEquals(200, http(address, "/submit", link, ticket).code)
            assertFalse(session.state.value.accepted)
            assertEquals(link, session.state.value.request!!.link.raw)
            assertFalse("private" in session.state.value.toString())
            assertEquals(410, http(address, "/submit", link, ticket).code)
        }
    }
}
