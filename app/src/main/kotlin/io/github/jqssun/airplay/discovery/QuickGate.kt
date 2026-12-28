// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.discovery

import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response.Status
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

internal enum class QuickTask(val title: String) {
    PHOTO("照片轮播"), CLIP("发送一部短片"), CHECK("检测局域网"), LINK("发送视频直链")
}

/** A one-use chooser. One browser requests one tool, and the TV must approve it. */
internal class QuickGate(
    private val ip: String, private val page: String,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 }
) : NanoHTTPD(ip, 0) {
    private val deadline = now() + 120_000
    private val ticket = UUID.randomUUID().toString()
    private var token: String? = null
    private val task = MutableStateFlow<QuickTask?>(null)
    val requested = task.asStateFlow()
    private var allowed: QuickTask? = null
    private var target: String? = null
    private var closed = false
    private val origin get() = "http://$ip:$listeningPort"
    val address get() = "$origin/#$ticket"

    @Synchronized fun approve(choice: QuickTask): Boolean {
        if (closed || now() >= deadline || task.value != choice || allowed != null) return false
        allowed = choice
        return true
    }

    @Synchronized fun handOff(choice: QuickTask, address: String) {
        if (!closed && allowed == choice && target == null && address.startsWith("http://$ip:")) target = address
    }

    @Synchronized fun retire() {
        closed = true
        token = null
        target = null
    }

    @Synchronized override fun serve(session: IHTTPSession): Response {
        fun reply(status: Status, content: String = "", type: String = "text/plain") =
            newFixedLengthResponse(status, "$type; charset=utf-8", content).apply {
                closeConnection(true)
                addHeader("Cache-Control", "no-store")
                addHeader("Referrer-Policy", "no-referrer")
                addHeader("X-Content-Type-Options", "nosniff")
                addHeader("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; base-uri 'none'; frame-ancestors 'none'")
            }
        val h = session.headers
        if (h["host"] != "$ip:$listeningPort" || h["origin"]?.let { it != origin } == true)
            return reply(Status.FORBIDDEN)
        if (closed || now() >= deadline) return reply(Status.GONE)
        if (session.method == Method.GET && session.uri == "/") return reply(Status.OK, page, "text/html")
        if (session.method != Method.POST || (h["content-length"] ?: "0") != "0" ||
            h.containsKey("transfer-encoding")) return reply(Status.BAD_REQUEST)
        if (session.uri == "/request") {
            if (token != null || h["x-ticket"] != ticket) return reply(Status.FORBIDDEN)
            val choice = QuickTask.entries.firstOrNull { it.name == h["x-task"] } ?: return reply(Status.BAD_REQUEST)
            val unique = UUID.randomUUID().toString()
            token = unique
            task.value = choice
            return reply(Status.OK, unique)
        }
        if (session.uri != "/ready" || token == null || token != h["x-session"]) return reply(Status.UNAUTHORIZED)
        val result = target ?: return reply(Status.OK)
        retire()
        return reply(Status.OK, result)
    }
}
