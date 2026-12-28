// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.network

import io.github.jqssun.airplay.library.Folder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** NanoHTTPD has no SUBSCRIBE method. A separate, short-lived port handles just UPnP events. */
internal class RendererEvents(private val ip: String, private val playback: NetworkSession) : AutoCloseable {
    private val socket = ServerSocket(0, 6, InetAddress.getByName(ip)).also { it.soTimeout = 800 }
    val base = "http://$ip:${socket.localPort}"
    private class Subscription(val address: String, val port: Int, val path: String, val service: RendererService) {
        val id = "uuid:" + UUID.randomUUID()
        @Volatile var expires = System.nanoTime() + LEASE
        var job: Job? = null
    }
    private val sessions = ConcurrentHashMap<String, Subscription>()

    override fun close() {
        socket.close()
        sessions.values.forEach { it.job?.cancel() }
        sessions.clear()
    }

    suspend fun listen() = coroutineScope {
        while (isActive && !socket.isClosed) {
            for (sub in sessions.values) if (System.nanoTime() >= sub.expires) {
                sessions.remove(sub.id)
                sub.job?.cancel()
            }
            val client = try {
                socket.accept()
            } catch (_: SocketTimeoutException) {
                continue
            } catch (e: SocketException) {
                // Leaving the page closes the socket to wake up accept().
                if (socket.isClosed || !isActive) break
                throw e
            }
            client.use {
                val sub = try { handle(it) } catch (_: Exception) { null } ?: return@use
                sub.job = launch {
                    var seq = 0L
                    try {
                        playback.state.map { state -> event(sub.service, state) }.distinctUntilChanged().collect { xml ->
                            if (sessions[sub.id] !== sub || System.nanoTime() >= sub.expires) cancel()
                            ensureActive()
                            notifySubscriber(sub, seq++, xml)
                        }
                    } catch (_: java.io.IOException) { /* unreachable controller */ }
                    finally { sessions.remove(sub.id) }
                }
            }
        }
    }

    private fun handle(client: Socket): Subscription? {
        val source = client.inetAddress.hostAddress ?: return null
        if (!Folder.isPrivateIp(source) && !(ip == "127.0.0.1" && source == ip)) return null
        client.soTimeout = 1300
        val input = BufferedInputStream(client.getInputStream())
        val text = StringBuilder()
        val until = System.nanoTime() + 2_000_000_000L
        while (text.length < 4096 && System.nanoTime() < until) {
            val c = input.read()
            if (c !in 32..126 && c !in listOf(10, 13, 9)) return null
            text.append(c.toChar())
            if (c == 10 && text.endsWith("\r\n\r\n")) break
        }
        if (!text.endsWith("\r\n\r\n")) return null
        val lines = text.lines()
        val first = lines.first().split(" ")
        val fields = lines.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(':', "").trim() }
        fun reply(status: String, sub: Subscription? = null): Subscription? {
            val extra = if (sub == null) "" else "SID: ${sub.id}\r\nTIMEOUT: Second-300\r\n"
            client.getOutputStream().write("HTTP/1.1 $status\r\n${extra}Content-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return null
        }
        fun failed() = reply("412 Precondition Failed")
        if ("origin" in fields || fields["host"] != "$ip:${socket.localPort}" ||
            (fields["content-length"] ?: "0") != "0" || "transfer-encoding" in fields) return failed()
        val service = RendererService.entries.firstOrNull { first.getOrNull(1) == "/event/${it.label}" }
            ?: return reply("404 Not Found")
        val id = fields["sid"]
        if (id != null) {
            val sub = sessions[id] ?: return failed()
            if (sub.address != source || sub.service != service || "callback" in fields || "nt" in fields) return failed()
            if (first[0] == "UNSUBSCRIBE") {
                sessions.remove(id)
                sub.job?.cancel()
                return reply("200 OK")
            }
            if (first[0] != "SUBSCRIBE") return failed()
            sub.expires = System.nanoTime() + LEASE
            return reply("200 OK", sub)
        }
        if (first[0] != "SUBSCRIBE" || fields["nt"] != "upnp:event" || sessions.size >= 12) return failed()
        val callback = fields["callback"]?.trim('<', '>') ?: return failed()
        val uri = runCatching { URI(callback) }.getOrNull() ?: return failed()
        // Only the TCP peer, on a high port, can receive notifications. No redirects, DNS or credentials.
        if (uri.scheme != "http" || uri.host != source || uri.port !in 1024..65535 || uri.userInfo != null ||
            uri.fragment != null || uri.rawPath?.startsWith('/') != true || callback.length > 512) return failed()
        val sub = Subscription(source, uri.port, uri.rawPath + (uri.rawQuery?.let { "?$it" } ?: ""), service)
        reply("200 OK", sub)
        sessions[sub.id] = sub
        return sub
    }

    private fun notifySubscriber(sub: Subscription, sequence: Long, data: String) {
        val bytes = data.toByteArray()
        val request = "NOTIFY ${sub.path} HTTP/1.1\r\nHOST: ${sub.address}:${sub.port}\r\n" +
            "NT: upnp:event\r\nNTS: upnp:propchange\r\nSID: ${sub.id}\r\nSEQ: $sequence\r\n" +
            "Content-Type: text/xml; charset=\"utf-8\"\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        Socket().use {
            it.soTimeout = 1800
            it.connect(InetSocketAddress(sub.address, sub.port), 1800)
            val stream = it.getOutputStream()
            stream.write(request.toByteArray())
            stream.write(bytes)
            stream.flush()
            val code = ByteArray(12)
            DataInputStream(it.getInputStream()).readFully(code)
            val ack = code.toString(Charsets.US_ASCII)
            if (ack != "HTTP/1.1 200" && ack != "HTTP/1.0 200") throw java.io.IOException("Event delivery failed")
        }
    }

    companion object {
        private const val LEASE = 300_000_000_000L
        internal fun event(service: RendererService, state: PlaybackState): String {
            val changes = when (service) {
                RendererService.CONNECTION ->
                    "<e:property><SourceProtocolInfo/></e:property><e:property><SinkProtocolInfo>$PROTOCOLS</SinkProtocolInfo></e:property>" +
                        "<e:property><CurrentConnectionIDs>0</CurrentConnectionIDs></e:property>"
                else -> {
                    val transport = service == RendererService.TRANSPORT
                    val type = if (transport) "AVT" else "RCS"
                    val fields = if (transport)
                        """<TransportState val="${state.transport}"/><TransportStatus val="OK"/><CurrentTrackDuration val="${rendererTime(state.duration)}"/>"""
                    else """<Volume channel="Master" val="${state.volume}"/><Mute channel="Master" val="${if (state.mute) 1 else 0}"/>"""
                    val change = """<Event xmlns="urn:schemas-upnp-org:metadata-1-0/$type/"><InstanceID val="0">$fields</InstanceID></Event>"""
                    "<e:property><LastChange>${xml(change)}</LastChange></e:property>"
                }
            }
            return """$XML_DECL<e:propertyset xmlns:e="urn:schemas-upnp-org:event-1-0">$changes</e:propertyset>"""
        }
    }
}
