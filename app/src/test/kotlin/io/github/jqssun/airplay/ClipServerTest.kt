// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.clip.ClipCache
import io.github.jqssun.airplay.clip.ClipFile
import io.github.jqssun.airplay.clip.ClipServer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.nio.ByteBuffer

class ClipServerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val example get() = File("../docs/JingyuCast-Sync.mp4").readBytes()
    private val client = "a".repeat(32)
    private val transfer = "b".repeat(32)
    private var clock = 0L
    private var space = Long.MAX_VALUE
    private var token = ""
    private lateinit var server: ClipServer

    private fun loopback(pair: Boolean = true, run: () -> Unit) {
        server = ClipServer("127.0.0.1", tmp.root, "page:__NONCE__", { clock }, { space })
        server.start(12_000, true)
        try {
            if (pair) login()
            run()
        } finally {
            server.revoke()
            server.stop()
            server.retire()
            assertTrue(tmp.root.resolve("local-clips").listFiles().isNullOrEmpty())
        }
    }

    private fun login() {
        token = post("pair", headers = mapOf("X-Client" to client, "X-Code" to server.code))
        assertTrue(token.isNotEmpty())
        assertTrue(server.state.value.paired)
    }

    private fun post(
        path: String, expected: Int = 200, revision: Long = 0,
        body: ByteArray = byteArrayOf(), headers: Map<String, String> = emptyMap()
    ): String {
        val c = URL("${server.address}/$path").openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        c.requestMethod = "POST"
        c.setRequestProperty("X-Transfer", transfer)
        c.setRequestProperty("X-Revision", revision.toString())
        if (token.isNotEmpty()) c.setRequestProperty("X-Session", token)
        headers.forEach(c::setRequestProperty)
        c.doOutput = true
        c.setFixedLengthStreamingMode(body.size)
        return try {
            c.outputStream.use { it.write(body) }
            assertEquals(path, expected, c.responseCode)
            assertEquals("no-store", c.getHeaderField("Cache-Control"))
            if (expected == 200) c.inputStream.bufferedReader().use { it.readText() } else ""
        } finally { c.disconnect() }
    }

    private fun begin(size: Long, code: Int = 200, rev: Long = 0) =
        post("begin", code, rev, headers = mapOf("X-Size" to size.toString()))

    private fun send(bytes: ByteArray, rev: Long = 0) {
        begin(bytes.size.toLong(), rev = rev)
        for (offset in bytes.indices step ClipServer.CHUNK_BYTES) {
            post("chunk", revision = rev,
                body = bytes.copyOfRange(offset, minOf(bytes.size, offset + ClipServer.CHUNK_BYTES)),
                headers = mapOf("X-Offset" to offset.toString()))
        }
        post("finish", revision = rev)
    }

    @Test fun pairingIsLimitedToOneClientAndReadbackIsNotExposed() = loopback(false) {
        post("status", 401)
        repeat(6) { post("pair", 403, headers = mapOf("X-Code" to "000000", "X-Client" to client)) }
        post("pair", 429, headers = mapOf("X-Code" to server.code, "X-Client" to client))
        clock += 30_000
        login()
        val first = token
        login()
        assertEquals(first, token)
        post("pair", 409, headers = mapOf("X-Code" to server.code, "X-Client" to "d".repeat(32)))
        post("download", 404)
        val c = URL("${server.address}/file").openConnection() as HttpURLConnection
        try { assertEquals(404, c.responseCode) } finally { c.disconnect() }
        server.revoke()
        post("status", 410)
    }

    @Test fun pairingAndIdleTimeoutDoNotDependOnPolling() = loopback(false) {
        clock = ClipServer.PAIR_MS - 1
        assertFalse(server.expired())
        clock++
        post("pair", 410, headers = mapOf("X-Code" to server.code, "X-Client" to client))
    }

    @Test fun oneShotExpiryWakeupFollowsPairingAndAcceptedChunks() = loopback(false) {
        assertEquals(ClipServer.PAIR_MS, server.remainingMs())
        clock = ClipServer.PAIR_MS - 50
        assertEquals(50L, server.remainingMs())
        login()
        clock += 50 // Old pairing timeout fires after successful pairing.
        assertEquals(ClipServer.IDLE_MS - 50, server.remainingMs())
        begin(ClipServer.CHUNK_BYTES.toLong() + 1)
        clock += ClipServer.IDLE_MS - 1
        assertEquals(1L, server.remainingMs())
        post("chunk", body = ByteArray(ClipServer.CHUNK_BYTES), headers = mapOf("X-Offset" to "0"))
        clock++
        assertEquals(ClipServer.IDLE_MS - 1, server.remainingMs())
        post("status")
        clock += ClipServer.IDLE_MS
        assertEquals(0L, server.remainingMs())
        post("status", 410)
    }

    @Test fun pollingCannotExtendIdleUpload() = loopback {
        begin(10)
        clock = ClipServer.IDLE_MS - 1
        post("status")
        clock++
        assertTrue(server.expired())
        post("finish", 410)
    }

    @Test fun receiveOnlyContiguousChunksAndKeepExactlyOneCompleteVideo() = loopback {
        val sample = example
        val block = sample.copyOf(ClipServer.CHUNK_BYTES)
        begin(sample.size.toLong())
        post("finish", 409)
        post("chunk", 400, body = byteArrayOf(1), headers = mapOf("X-Offset" to "0"))
        post("chunk", body = block, headers = mapOf("X-Offset" to "0"))
        begin(sample.size.toLong()) // duplicate begin must not truncate
        post("chunk", 409, body = byteArrayOf(0), headers = mapOf("X-Offset" to "0"))
        assertEquals(block.size.toLong(), server.state.value.received)
        post("chunk", body = sample.copyOfRange(block.size, sample.size),
            headers = mapOf("X-Offset" to block.size.toString()))
        assertNull(server.state.value.ready)
        repeat(2) { post("finish") }
        val ready = server.state.value.ready!!
        assertArrayEquals(sample, ready.readBytes())
        post("cancel", 409)
        begin(1, 409)
        clock += ClipServer.IDLE_MS
        assertEquals(Long.MAX_VALUE, server.remainingMs())
        assertFalse(server.expired())
        ClipCache.sweep(tmp.root)
        assertTrue(ready.isFile)
    }

    @Test fun lateBodyAfterCancelCannotChangeNextTransfer() = loopback {
        val size = 32768
        begin(size.toLong())
        Socket("127.0.0.1", server.listeningPort).use { socket ->
            socket.soTimeout = 10_000
            val out = socket.getOutputStream()
            val header = listOf("POST /chunk HTTP/1.1", "Host: 127.0.0.1:${server.listeningPort}",
                "X-Session: $token", "X-Transfer: $transfer", "X-Revision: 0", "X-Offset: 0",
                "Content-Length: $size", "Connection: close", "", "").joinToString("\r\n")
            out.write(header.toByteArray())
            out.write(1)
            out.flush()
            post("cancel")
            begin(size.toLong(), 412)
            begin(size.toLong(), rev = 1)
            out.write(ByteArray(size - 1))
            out.flush()
            assertTrue(socket.getInputStream().bufferedReader().readLine().contains(" 412 "))
            assertEquals(0L, server.state.value.received)
            assertEquals(0L, tmp.root.resolve("local-clips").listFiles()!!.single().length())
        }
    }

    @Test fun sizeHeadroomAndReplacementAreCheckedBeforePlayback() = loopback {
        begin(0, 413)
        begin(ClipServer.MAX_BYTES + 1, 413)
        space = ClipServer.RESERVE_BYTES + 7
        begin(8)
        assertEquals("space", server.state.value.error)
        space++
        begin(8, rev = 1)
        space--
        post("chunk", revision = 1, body = ByteArray(8), headers = mapOf("X-Offset" to "0"))
        assertEquals("space", server.state.value.error)
        space = Long.MAX_VALUE
        begin(8, rev = 2)
        tmp.root.resolve("local-clips").listFiles()!!.single().delete()
        post("chunk", revision = 2, body = ByteArray(8), headers = mapOf("X-Offset" to "0"))
        assertEquals("missing", server.state.value.error)
    }

    @Test fun malformedOversizeAndAudioOnlyFilesCannotBecomeReady() = loopback {
        val source = example
        val tags = String(source, Charsets.ISO_8859_1)
        val movie = tags.indexOf("mvhd") + 4
        assertEquals(0, source[movie].toInt())
        val box = ByteBuffer.wrap(source)
        box.putInt(movie + 16, box.getInt(movie + 12) * (ClipServer.MAX_SECONDS + 1))
        send(source)
        assertEquals("duration", server.state.value.error)
        val noVideo = example
        "soun".toByteArray().copyInto(noVideo, tags.indexOf("vide"))
        send(noVideo, 1)
        assertEquals("format", server.state.value.error)
        send(example.copyOf(32), 2)
        assertEquals("format", server.state.value.error)
        assertNull(server.state.value.ready)
    }

    @Test fun scanSkipsMdatAndRejectsBadBoxLengthsWithoutLargeAllocation() {
        val file = tmp.newFile("clip.mp4")
        val sample = example
        file.writeBytes(sample)
        // The AAC track includes 1024 extra samples and is slightly longer than the movie header.
        assertEquals(20_021L, ClipFile.durationMs(file))
        for (length in listOf(-1, 1, 2, 7, Int.MAX_VALUE)) {
            ByteBuffer.wrap(sample).putInt(0, length)
            file.writeBytes(sample)
            assertEquals(0L, ClipFile.durationMs(file))
        }
        file.writeBytes(ByteArray(0))
        assertEquals(0L, ClipFile.durationMs(file))
    }

    @Test fun oldProcessFilesAreSweptWithoutTouchingLiveFilesOrOtherCaches() {
        val live = ClipCache.create(tmp.root)
        val orphan = live.parentFile!!.resolve("clip-old.mp4").apply { writeText("partial") }
        val other = tmp.root.resolve("clip-other.mp4").apply { writeText("other") }
        ClipCache.sweep(tmp.root)
        assertFalse(orphan.exists())
        assertTrue(other.exists())
        assertTrue(live.exists())
        ClipCache.discard(live)
        assertFalse(live.exists())
    }
}
