// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.photo

import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response.Status
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.DataInputStream
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Semaphore

data class Slide(val jpeg: ByteArray? = null, val index: Int = 0, val count: Int = 0, val auto: Boolean = false)

// A short-lived, one-way album. No file names, file paths or photo-reading endpoints.
// Only the visible activity owns a server. Keep encoded bytes within a strict heap budget.
class PhotoServer(
    private val ip: String,
    private val page: String,
    private val maxBytes: Int,
    private val validJpeg: (ByteArray) -> Boolean
) : NanoHTTPD(ip, 0) {
    val code = (100000 + SecureRandom().nextInt(900000)).toString()
    private val key = UUID.randomUUID().toString()
    private val photos = ArrayList<ByteArray>()
    private val state = MutableStateFlow(Slide())
    val slide = state.asStateFlow()
    private var used = 0
    private val uploading = Semaphore(1)
    private var failures = 0
    private var windowStart = System.nanoTime()
    private var closed = false
    val address get() = "http://$ip:$listeningPort"

    @Synchronized
    fun command(action: String) {
        val old = state.value
        if (action == "clear") {
            photos.clear()
            used = 0
            state.value = Slide()
        } else if (photos.isNotEmpty()) {
            val count = photos.size
            val next = when (action) {
                "prev" -> (old.index + count - 1) % count
                "next" -> (old.index + 1) % count
                "tick" -> if (old.auto) (old.index + 1) % count else return
                else -> old.index
            }
            val auto = when (action) {
                "toggle" -> !old.auto
                "prev", "next" -> false
                else -> old.auto
            }
            state.value = Slide(photos[next], next, count, auto)
        }
    }

    @Synchronized
    fun retire() {
        closed = true
        command("clear")
    }

    private fun reply(status: Status, body: String = "", html: Boolean = false) =
        newFixedLengthResponse(status, if (html) "text/html; charset=utf-8" else "text/plain; charset=utf-8", body).apply {
            closeConnection(true)
            addHeader("Cache-Control", "no-store")
            addHeader("Referrer-Policy", "no-referrer")
            addHeader("X-Frame-Options", "DENY")
            addHeader("X-Content-Type-Options", "nosniff")
            addHeader("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src blob: data:; connect-src 'self'; base-uri 'none'; frame-ancestors 'none'")
        }

    @Synchronized
    private fun pair(pin: String?): Response {
        val now = System.nanoTime()
        if (now - windowStart >= 30_000_000_000L) {
            failures = 0
            windowStart = now
        }
        if (failures >= 6) return reply(Status.TOO_MANY_REQUESTS)
        if (pin != code) {
            failures++
            return reply(Status.FORBIDDEN)
        }
        return reply(Status.OK, key)
    }

    private fun upload(s: IHTTPSession): Response {
        val length = s.headers["content-length"]?.toIntOrNull() ?: return reply(Status.LENGTH_REQUIRED)
        if (length !in 1..MAX_PHOTO_BYTES || s.headers.containsKey("transfer-encoding")) return reply(Status.PAYLOAD_TOO_LARGE)
        if (!uploading.tryAcquire()) return reply(Status.SERVICE_UNAVAILABLE)
        try {
            val bytes = ByteArray(length)
            DataInputStream(s.inputStream).readFully(bytes)
            if (!validJpeg(bytes)) return reply(Status.UNSUPPORTED_MEDIA_TYPE)
            synchronized(this) {
                if (closed) return reply(Status.GONE)
                if (photos.size >= 40 || length > maxBytes - used) return reply(Status.CONFLICT)
                photos.add(bytes)
                used += length
                command("refresh")
            }
            return status()
        } finally {
            uploading.release()
        }
    }

    private fun status(): Response {
        val s = state.value
        return reply(Status.OK, """{"index":${s.index},"count":${s.count},"auto":${s.auto}}""")
    }

    override fun serve(session: IHTTPSession): Response {
        val h = session.headers
        if (h["host"] != "$ip:$listeningPort" || (h["origin"] != null && h["origin"] != address))
            return reply(Status.FORBIDDEN)
        val path = session.uri
        if (path == "/" && session.method == Method.GET) return reply(Status.OK, page, true)
        if (session.method != Method.POST) return reply(Status.NOT_FOUND)
        if (path == "/pair") return pair(h["x-code"])
        if (h["x-session"] != key) return reply(Status.UNAUTHORIZED)
        return try {
            when (path) {
                "/status" -> status()
                "/photo" -> upload(session)
                "/next", "/prev", "/toggle", "/clear" -> {
                    command(path.drop(1))
                    status()
                }
                else -> reply(Status.NOT_FOUND)
            }
        } catch (_: Exception) {
            reply(Status.BAD_REQUEST)
        }
    }

    companion object { const val MAX_PHOTO_BYTES = 2 * 1024 * 1024 }
}
