// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.discovery

import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response.Status
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** The bearer ticket stays in the fragment. Only POST can consume this one report. */
internal class OneTimeReport(
    private val ip: String, private val html: String, private val summary: String,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 }
) : NanoHTTPD(ip, 0) {
    private val until = now() + 120_000
    private val ticket = UUID.randomUUID().toString()
    private val used = AtomicBoolean()
    private val origin get() = "http://$ip:$listeningPort"
    val address get() = "$origin/#$ticket"
    fun retire() { used.set(true) }

    override fun serve(session: IHTTPSession): Response {
        val h = session.headers
        val reply = when {
            h["host"] != "$ip:$listeningPort" || h["origin"]?.let { it != origin } == true ->
                newFixedLengthResponse(Status.FORBIDDEN, "text/plain", "")
            session.method == Method.GET && session.uri == "/" ->
                newFixedLengthResponse(Status.OK, "text/html; charset=utf-8", html)
            session.method != Method.POST || session.uri != "/report" || h["x-ticket"] != ticket ||
                h.containsKey("transfer-encoding") || (h["content-length"] ?: "0") != "0" ->
                newFixedLengthResponse(Status.FORBIDDEN, "text/plain", "")
            now() >= until || !used.compareAndSet(false, true) ->
                newFixedLengthResponse(Status.GONE, "text/plain", "")
            else -> newFixedLengthResponse(Status.OK, "text/plain; charset=utf-8", summary)
        }
        return reply.apply {
            closeConnection(true)
            addHeader("Cache-Control", "no-store")
            addHeader("Referrer-Policy", "no-referrer")
            addHeader("X-Content-Type-Options", "nosniff")
            addHeader("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; base-uri 'none'; frame-ancestors 'none'")
        }
    }
}
