// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.photo

import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response.Status
import java.io.DataInputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Semaphore

// The paired owner can review guest submissions. Published photos have no download endpoint.
// Only the visible activity owns a server. Keep encoded bytes within a strict heap budget.
class PhotoServer(
    private val ip: String,
    private val page: String,
    maxBytes: Int,
    private val validJpeg: (ByteArray) -> Boolean
) : NanoHTTPD(ip, 0) {
    val code = (100000 + SecureRandom().nextInt(900000)).toString()
    private val key = UUID.randomUUID().toString()
    val album = PhotoAlbum(maxBytes)
    val slide = album.slide
    private val uploading = Semaphore(1)
    private val invitation = MutableStateFlow<String?>(null)
    val guestKey = invitation.asStateFlow()
    private var guestUntil = 0L
    private var guestGeneration = -1L

    @Synchronized
    fun closeGuests() {
        invitation.value = null
        album.discardInbox()
    }

    @Synchronized
    fun expireGuests(now: Long = System.nanoTime()) {
        if (invitation.value != null && (now - guestUntil >= 0 || guestGeneration != slide.value.generation))
            closeGuests()
    }

    @Synchronized
    private fun invite(): Response {
        if (closed) return reply(Status.GONE)
        if (invitation.value == null) {
            guestUntil = System.nanoTime() + 600_000_000_000L
            guestGeneration = slide.value.generation
            invitation.value = "guest-" + UUID.randomUUID()
        }
        return status()
    }

    private fun authorizedGuest(token: String?) = token != null && token == invitation.value
    private var failures = 0
    private var windowStart = System.nanoTime()
    @Volatile private var closed = false
    val address get() = "http://$ip:$listeningPort"

    @Synchronized
    fun retire() {
        closed = true
        closeGuests()
        album.change("clear")
    }

    private fun reply(status: Status, body: String = "", mime: String = "text/plain") =
        newFixedLengthResponse(status, "$mime; charset=utf-8", body).apply {
            closeConnection(true)
            addHeader("Cache-Control", "no-store")
            addHeader("Referrer-Policy", "no-referrer")
            addHeader("X-Frame-Options", "DENY")
            addHeader("X-Content-Type-Options", "nosniff")
            addHeader("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src blob: data:; connect-src 'self'; base-uri 'none'; frame-ancestors 'none'")
        }

    @Synchronized
    private fun pair(pin: String?): Response {
        if (closed) return reply(Status.GONE)
        expireGuests()
        if (invitation.value != null) return reply(Status.FORBIDDEN)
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

    private fun upload(s: IHTTPSession, guest: String? = null): Response {
        val generation = s.headers["x-album"]?.toLongOrNull() ?: return reply(Status.BAD_REQUEST)
        if (generation != slide.value.generation) return reply(Status.PRECONDITION_FAILED)
        val length = s.headers["content-length"]?.toIntOrNull() ?: return reply(Status.LENGTH_REQUIRED)
        if (length !in 1..MAX_PHOTO_BYTES || s.headers.containsKey("transfer-encoding")) return reply(Status.PAYLOAD_TOO_LARGE)
        if (!uploading.tryAcquire()) return reply(Status.SERVICE_UNAVAILABLE)
        try {
            val bytes = ByteArray(length)
            DataInputStream(s.inputStream).readFully(bytes)
            if (!validJpeg(bytes)) return reply(Status.UNSUPPORTED_MEDIA_TYPE)
            synchronized(this) {
                if (closed) return reply(Status.GONE)
                expireGuests()
                if (guest != null && !authorizedGuest(guest)) return reply(Status.GONE)
                return when (if (guest == null) album.append(bytes, generation) else album.submit(bytes, generation)) {
                    PhotoAlbum.Upload.STALE -> reply(Status.PRECONDITION_FAILED)
                    PhotoAlbum.Upload.FULL -> reply(Status.CONFLICT)
                    PhotoAlbum.Upload.ADDED -> if (guest == null) status() else guestStatus(guest)
                }
            }
        } finally {
            uploading.release()
        }
    }

    @Synchronized
    private fun guestStatus(token: String): Response {
        expireGuests()
        if (!authorizedGuest(token)) return reply(Status.GONE)
        val s = slide.value
        val available = if (s.usedBytes >= s.maxBytes) 0
            else minOf(8 - s.pending.size, PhotoAlbum.LIMIT - s.count - s.pending.size)
        return reply(Status.OK, """{"guest":true,"generation":${s.generation},"available":$available}""",
            "application/json")
    }

    @Synchronized
    private fun review(path: String, id: Long?): Response {
        expireGuests()
        if (closed || id == null || invitation.value == null) return reply(Status.PRECONDITION_FAILED)
        if (path == "/preview") {
            val bytes = album.preview(id) ?: return reply(Status.PRECONDITION_FAILED)
            return newFixedLengthResponse(Status.OK, "image/jpeg", bytes.inputStream(), bytes.size.toLong()).apply {
                closeConnection(true)
                addHeader("Cache-Control", "no-store")
                addHeader("Content-Security-Policy", "default-src 'none'; sandbox")
                addHeader("X-Content-Type-Options", "nosniff")
            }
        }
        if (!album.review(id, path == "/accept")) return reply(Status.PRECONDITION_FAILED)
        return status()
    }

    @Synchronized
    private fun status(): Response {
        expireGuests()
        val s = slide.value
        return reply(Status.OK, """
            {"index":${s.index},"count":${s.count},"auto":${s.auto},"photoId":${s.photoId},
             "seconds":${s.seconds},"rotation":${s.rotation},"shuffled":${s.shuffled},"loop":${s.loop},
             "usedBytes":${s.usedBytes},"maxBytes":${s.maxBytes},"limit":${PhotoAlbum.LIMIT},
             "generation":${s.generation},"revision":${s.revision},
             "invitation":"${invitation.value.orEmpty()}","pending":${s.pending}}
        """.trimIndent(), "application/json")
    }

    @Synchronized
    private fun control(action: String, headers: Map<String, String>): Response {
        if (closed) return reply(Status.GONE)
        val ok = when (action) {
            "rotate", "remove" -> album.change(action,
                photoId = headers["x-photo"]?.toLongOrNull() ?: return reply(Status.BAD_REQUEST))
            "clear" -> album.change(action,
                revision = headers["x-revision"]?.toLongOrNull() ?: return reply(Status.BAD_REQUEST))
            "prev", "next", "play", "pause", "random", "ordered", "loop", "once",
            "interval3", "interval5", "interval10" -> album.change(action)
            else -> return reply(Status.NOT_FOUND)
        }
        return if (ok) status() else reply(Status.PRECONDITION_FAILED)
    }

    override fun serve(session: IHTTPSession): Response {
        val h = session.headers
        if (h["host"] != "$ip:$listeningPort" || (h["origin"] != null && h["origin"] != address))
            return reply(Status.FORBIDDEN)
        if (closed) return reply(Status.GONE)
        val path = session.uri
        if (path == "/" && session.method == Method.GET) return reply(Status.OK, page, "text/html")
        if (session.method != Method.POST) return reply(Status.NOT_FOUND)
        if (path == "/pair") return pair(h["x-code"])
        expireGuests()
        val token = h["x-session"]
        if (token != key && !authorizedGuest(token)) return reply(Status.UNAUTHORIZED)
        return try {
            if (token != key) return when (path) {
                "/status" -> guestStatus(requireNotNull(token))
                "/photo" -> upload(session, requireNotNull(token))
                else -> reply(Status.FORBIDDEN)
            }
            when (path) {
                "/invite" -> invite()
                "/revoke" -> { closeGuests(); status() }
                "/preview", "/accept", "/reject" -> review(path, h["x-pending"]?.toLongOrNull())
                "/status" -> status()
                "/photo" -> upload(session)
                else -> control(path.removePrefix("/"), h)
            }
        } catch (_: Exception) {
            reply(Status.BAD_REQUEST)
        }
    }

    companion object { const val MAX_PHOTO_BYTES = 2 * 1024 * 1024 }
}
