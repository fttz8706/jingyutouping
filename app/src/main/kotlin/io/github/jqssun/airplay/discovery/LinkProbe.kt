// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.discovery

import fi.iki.elonen.NanoHTTPD
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

// Read-only, scoped to one visit to diagnostics and one local IPv4 address.
class LinkProbe(private val ip: String, page: String) : NanoHTTPD(ip, 0) {
    private val path = "/" + UUID.randomUUID()
    private val nonce = UUID.randomUUID().toString()
    private val html = page.replace("__NONCE__", nonce)
    val address get() = "http://$ip:$listeningPort$path"
    private val reached = MutableStateFlow(false)
    val reachable = reached.asStateFlow()
    private val remaining = AtomicInteger(24)
    private val sample = ByteArray(256 * 1024)

    override fun serve(session: IHTTPSession): Response {
        val uri = if (session.method == Method.GET && session.headers["host"] == "$ip:$listeningPort")
            session.uri else null
        val response = when (uri) {
            path -> {
                reached.value = true
                newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", html)
            }
            "$path/ping" -> newFixedLengthResponse(Response.Status.OK, "text/plain", "ok")
            "$path/sample" -> if (remaining.getAndDecrement() > 0) {
                newFixedLengthResponse(Response.Status.OK, "application/octet-stream",
                    sample.inputStream(), sample.size.toLong())
            } else newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "")
            else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "")
        }
        return response.apply {
            closeConnection(true)
            addHeader("Cache-Control", "no-store")
            addHeader("Referrer-Policy", "no-referrer")
            addHeader("X-Content-Type-Options", "nosniff")
            addHeader("Content-Security-Policy", "default-src 'none'; connect-src 'self'; " +
                "style-src 'unsafe-inline'; script-src 'nonce-$nonce'; frame-ancestors 'none'; base-uri 'none'")
        }
    }
}
