// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.network

import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response.Status
import java.io.DataInputStream
import java.io.IOException
import java.util.UUID

/** A short-lived form for one HTTPS MP4. Opening this page never issues a media request. */
internal class LinkReceiver(
    private val ip: String, private val page: String, private val playback: NetworkSession,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 }
) : NanoHTTPD(ip, 0) {
    private val expires = now() + 120_000
    private val ticket = UUID.randomUUID().toString()
    private var used = false
    private val origin get() = "http://$ip:$listeningPort"
    val address get() = "$origin/#$ticket"

    @Synchronized fun retire() { used = true }
    @Synchronized private fun submit(link: VideoLink, host: String): Boolean {
        if (used || now() >= expires || !playback.offer(link, host)) return false
        used = true
        return true
    }

    override fun serve(session: IHTTPSession): Response {
        fun reply(code: Status, text: String = "", type: String = "text/plain") =
            newFixedLengthResponse(code, "$type; charset=utf-8", text).apply {
                closeConnection(true)
                addHeader("Cache-Control", "no-store")
                addHeader("Referrer-Policy", "no-referrer")
                addHeader("X-Content-Type-Options", "nosniff")
                addHeader("Content-Security-Policy", "default-src 'none'; connect-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; frame-ancestors 'none'; form-action 'none'; base-uri 'none'")
            }
        val h = session.headers
        if (h["host"] != "$ip:$listeningPort" || h["origin"]?.let { it != origin } == true)
            return reply(Status.FORBIDDEN)
        if (session.method == Method.GET && session.uri == "/") return reply(Status.OK, page, "text/html")
        if (session.method != Method.POST || session.uri != "/submit" || h["x-ticket"] != ticket)
            return reply(Status.FORBIDDEN)
        val size = h["content-length"]?.toIntOrNull() ?: return reply(Status.LENGTH_REQUIRED)
        if (size !in 1..4096 || "transfer-encoding" in h) return reply(Status.BAD_REQUEST)
        val bytes = ByteArray(size)
        try { DataInputStream(session.inputStream).readFully(bytes) }
        catch (_: IOException) { return reply(Status.BAD_REQUEST) }
        val link = VideoLink.parse(bytes.toString(Charsets.UTF_8)) ?: return reply(Status.BAD_REQUEST)
        return reply(if (submit(link, session.remoteIpAddress)) Status.OK else Status.GONE)
    }
}
