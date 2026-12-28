// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.clip

import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response.Status
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Semaphore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ClipState(
    val paired: Boolean = false,
    val revision: Long = 0,
    val transfer: String = "",
    val received: Long = 0,
    val total: Long = 0,
    val ready: File? = null,
    val error: String = ""
)

/** One browser, one file, one visible TV screen. Never expose a file name or a download route. */
class ClipServer(
    private val ip: String,
    private val cache: File,
    page: String,
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
    private val space: () -> Long = { cache.usableSpace }
) : NanoHTTPD(ip, 0) {
    val address get() = "http://$ip:$listeningPort"
    val code = (100000 + SecureRandom().nextInt(900000)).toString()
    private val nonce = UUID.randomUUID().toString()
    private val html = page.replace("__NONCE__", nonce)
    private val key = UUID.randomUUID().toString()
    private val current = MutableStateFlow(ClipState())
    val state = current.asStateFlow()
    private var file: File? = null
    private var client: String? = null
    private var failures = 0
    private var last = now()
    private var window = last
    private val reading = Semaphore(1)
    @Volatile private var closed = false

    // May be called from the main thread even while another thread is writing a chunk.
    fun revoke() { closed = true }

    @Synchronized
    fun retire() {
        revoke()
        ClipCache.discard(file)
        file = null
        current.value = ClipState()
    }

    // Pairing and accepted uploads can only extend the deadline. A waiting UI can sleep
    // until the previous deadline, then re-check it without polling every second.
    @Synchronized
    internal fun remainingMs(): Long {
        if (closed) return 0
        val state = current.value
        if (state.ready != null) return Long.MAX_VALUE
        val limit = if (state.paired) IDLE_MS else PAIR_MS
        val left = limit - (now() - last)
        if (left <= 0) revoke()
        return left.coerceAtLeast(0L)
    }

    fun expired() = remainingMs() == 0L

    private fun reply(status: Status, body: String = "", type: String = "text/plain") =
        newFixedLengthResponse(status, "$type; charset=utf-8", body).apply {
            closeConnection(true)
            addHeader("Cache-Control", "no-store")
            addHeader("Referrer-Policy", "no-referrer")
            addHeader("X-Content-Type-Options", "nosniff")
            addHeader("Content-Security-Policy", "default-src 'none'; connect-src 'self'; " +
                "style-src 'unsafe-inline'; media-src blob:; script-src 'nonce-$nonce'; frame-ancestors 'none'; base-uri 'none'")
        }

    @Synchronized
    private fun pair(h: Map<String, String>): Response {
        if (expired()) return reply(Status.GONE)
        val id = h["x-client"]?.takeIf { ID.matches(it) } ?: return reply(Status.BAD_REQUEST)
        if (client != null && client != id) return reply(Status.CONFLICT)
        val time = now()
        if (time - window >= 30_000) { failures = 0; window = time }
        if (failures >= 6) return reply(Status.TOO_MANY_REQUESTS)
        if (h["x-code"] != code) {
            failures++
            return reply(Status.FORBIDDEN)
        }
        if (client == null) {
            client = id
            current.value = ClipState(paired = true)
            last = time
        }
        return reply(Status.OK, key)
    }

    private fun status(): Response {
        val s = current.value
        return reply(Status.OK, """
            {"revision":${s.revision},"transfer":"${s.transfer}","received":${s.received},
             "total":${s.total},"ready":${s.ready != null},"error":"${s.error}",
             "max":$MAX_BYTES,"chunk":$CHUNK_BYTES,"seconds":$MAX_SECONDS}
        """.trimIndent(), "application/json")
    }

    private fun clear(reason: String = ""): Response {
        ClipCache.discard(file)
        file = null
        current.value = ClipState(true, current.value.revision + 1, error = reason)
        last = now()
        return status()
    }

    // Only disk work is serialized. Never hold this monitor while waiting for a browser socket.
    @Synchronized
    private fun update(path: String, h: Map<String, String>, bytes: ByteArray? = null): Response {
        if (expired()) return reply(Status.GONE)
        val s = current.value
        if (path == "/status") return status()
        if (h["x-revision"]?.toLongOrNull() != s.revision) return reply(Status.PRECONDITION_FAILED)
        val id = h["x-transfer"]?.takeIf { ID.matches(it) } ?: return reply(Status.BAD_REQUEST)
        if (s.transfer.isNotEmpty() && id != s.transfer) return reply(Status.CONFLICT)
        if (s.ready != null) return if (path == "/finish") status() else reply(Status.CONFLICT)
        return try {
            when (path) {
                "/cancel" -> clear() // advances revision even if a delayed /begin is still in flight
                "/begin" -> {
                    val size = h["x-size"]?.toLongOrNull() ?: return reply(Status.BAD_REQUEST)
                    if (size !in 1..MAX_BYTES) return reply(Status.PAYLOAD_TOO_LARGE)
                    if (file != null) return if (size == s.total) status() else reply(Status.CONFLICT)
                    if (space() < size + RESERVE_BYTES) return clear("space")
                    file = ClipCache.create(cache)
                    current.value = ClipState(true, s.revision, id, total = size)
                    last = now()
                    status()
                }
                "/chunk" -> {
                    val target = file ?: return reply(Status.CONFLICT)
                    if (h["x-offset"]?.toLongOrNull() != s.received) return reply(Status.CONFLICT)
                    val count = minOf(s.total - s.received, CHUNK_BYTES.toLong()).toInt()
                    if (bytes == null || bytes.size != count || count == 0) return reply(Status.BAD_REQUEST)
                    if (!target.isFile || target.length() != s.received) return clear("missing")
                    if (space() < count + RESERVE_BYTES) return clear("space")
                    java.io.FileOutputStream(target, true).use { it.write(bytes) }
                    if (closed) return reply(Status.GONE)
                    current.value = s.copy(received = s.received + count)
                    last = now()
                    status()
                }
                "/finish" -> {
                    val target = file ?: return reply(Status.CONFLICT)
                    if (s.total != s.received) return reply(Status.CONFLICT)
                    if (target.length() != s.total) return clear("missing")
                    val duration = ClipFile.durationMs(target)
                    if (duration == 0L) return clear("format")
                    if (duration > MAX_SECONDS * 1000L) return clear("duration")
                    if (closed) return reply(Status.GONE)
                    current.value = s.copy(ready = target)
                    status()
                }
                else -> reply(Status.NOT_FOUND)
            }
        } catch (_: IOException) {
            clear("disk")
        }
    }

    override fun serve(session: IHTTPSession): Response {
        val h = session.headers
        if (h["host"] != "$ip:$listeningPort" || h["origin"]?.let { it != address } == true)
            return reply(Status.FORBIDDEN)
        if (expired()) return reply(Status.GONE)
        val path = session.uri
        if (session.method == Method.GET && path == "/") return reply(Status.OK, html, "text/html")
        if (session.method != Method.POST) return reply(Status.NOT_FOUND)
        if (path == "/pair") return pair(h)
        if (h["x-session"] != key || !current.value.paired) return reply(Status.UNAUTHORIZED)
        if (path != "/chunk") return update(path, h)
        val length = h["content-length"]?.toIntOrNull() ?: return reply(Status.LENGTH_REQUIRED)
        if (length !in 1..CHUNK_BYTES || "transfer-encoding" in h) return reply(Status.PAYLOAD_TOO_LARGE)
        if (!reading.tryAcquire()) return reply(Status.SERVICE_UNAVAILABLE)
        return try {
            val data = ByteArray(length)
            DataInputStream(session.inputStream).readFully(data)
            update(path, h, data)
        } catch (_: IOException) {
            reply(Status.BAD_REQUEST)
        } finally { reading.release() }
    }

    companion object {
        private val ID = Regex("[a-f0-9]{32}")
        const val MAX_BYTES = 256L * 1024 * 1024
        const val CHUNK_BYTES = 512 * 1024
        const val MAX_SECONDS = 600
        const val RESERVE_BYTES = 128L * 1024 * 1024
        const val PAIR_MS = 120_000L
        const val IDLE_MS = 300_000L
    }
}
