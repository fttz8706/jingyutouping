// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response.Status
import java.util.UUID
import java.util.ArrayDeque
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Only explicitly queued movies, in TV order. The wire format contains no paths or file IDs. */
internal class RemoteQueue(names: List<String>, val current: Int) {
    init {
        require(names.size in 2..MovieQueue.MAX && current in names.indices && names.all(::validName))
    }
    val size = names.size
    val text = names.joinToString("\n")

    fun target(action: String): Int? {
        if (!action.startsWith("pick:")) return null
        val index = action.substringAfter(':').toIntOrNull() ?: return null
        return index.takeIf { it in 0 until size && it != current && action == "pick:$it" }
    }
}

internal fun MovieQueue.choices(item: Entry): RemoteQueue? {
    val index = entries.indexOf(item)
    if (index < 0 || entries.size < 2) return null
    return RemoteQueue(entries.map { it.name }, index)
}

/** One ticket per QR, one browser per playback session. No file, path or directory endpoints. */
internal class MovieRemote(
    private val ip: String,
    private val page: String,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 }
) : NanoHTTPD(ip, 0) {
    private val ticket = UUID.randomUUID().toString()
    private val token = UUID.randomUUID().toString()
    private val origin get() = "http://$ip:$listeningPort"
    val address get() = "$origin/#$ticket"
    private val commands = ArrayDeque<String>()
    private var expires = clock() + 120_000
    private var activeUntil = Long.MIN_VALUE
    private val changes = MutableStateFlow(0L)
    val revision get() = changes.value

    @Synchronized fun hasReader() = !expired() && paired && clock() < activeUntil

    // Read revision before taking commands. An action arriving just before suspension
    // then causes an immediate return, even if both UI collectors are between frames.
    suspend fun awaitChange(since: Long, maxWait: Long = Long.MAX_VALUE) {
        val remaining = synchronized(this) { if (closed) 0L else expires - clock() }
        val wait = minOf(remaining, maxWait)
        if (wait > 0) withTimeoutOrNull(wait) { changes.first { it != since } }
    }
    private var closed = false
    private var episode: String? = null
    private var snapshot = "{}"
    private var queue: RemoteQueue? = null

    @Volatile var paired = false
        private set

    @Synchronized
    fun expired(): Boolean = closed || clock() >= expires

    @Synchronized
    fun publish(id: String, json: String, choices: RemoteQueue? = null) {
        if (expired()) return
        if (episode != id) commands.clear()
        episode = id
        snapshot = json
        queue = choices
    }

    @Synchronized
    fun unbind(id: String) {
        if (episode == id) {
            episode = null
            queue = null
            commands.clear()
            snapshot = "{}"
        }
    }

    @Synchronized
    fun take(id: String): String? = if (episode == id && !expired()) commands.pollFirst() else null

    @Synchronized
    fun retire() {
        if (closed) return
        closed = true
        paired = false
        queue = null
        commands.clear()
        episode = null
        snapshot = "{}"
        changes.value++
    }

    private fun reply(status: Status, body: String = "", mime: String = "text/plain") =
        newFixedLengthResponse(status, "$mime; charset=utf-8", body).apply {
            closeConnection(true)
            addHeader("Cache-Control", "no-store")
            addHeader("Referrer-Policy", "no-referrer")
            addHeader("X-Content-Type-Options", "nosniff")
            addHeader("X-Frame-Options", "DENY")
            addHeader("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'")
        }

    @Synchronized
    override fun serve(session: IHTTPSession): Response {
        val h = session.headers
        if (h["host"] != "$ip:$listeningPort" || h["origin"]?.let { it != origin } == true)
            return reply(Status.FORBIDDEN)
        if (expired()) return reply(Status.GONE)
        if (session.method == Method.GET && session.uri == "/") return reply(Status.OK, page, "text/html")
        if (session.method != Method.POST || h.containsKey("transfer-encoding") ||
            (h["content-length"] ?: "0") != "0") return reply(Status.BAD_REQUEST)
        if (session.uri == "/pair") {
            if (paired || h["x-ticket"] != ticket) return reply(Status.FORBIDDEN)
            paired = true
            expires = clock() + 600_000
            activeUntil = clock() + READER_WINDOW
            changes.value++
            return reply(Status.OK, token)
        }
        if (!paired || h["x-session"] != token) return reply(Status.UNAUTHORIZED)
        if (session.uri == "/quit") {
            retire()
            return reply(Status.OK)
        }
        if (session.uri == "/state") {
            val wake = !hasReader()
            activeUntil = clock() + READER_WINDOW
            expires = clock() + 600_000
            if (wake) changes.value++
            return reply(Status.OK, snapshot, "application/json")
        }
        if (session.uri != "/action" && session.uri != "/queue") return reply(Status.NOT_FOUND)
        if (episode == null || h["x-episode"] != episode) return reply(Status.CONFLICT)
        if (session.uri == "/queue") {
            val choices = queue ?: return reply(Status.CONFLICT)
            return reply(Status.OK, choices.text)
        }
        val action = h["x-command"] ?: return reply(Status.BAD_REQUEST)
        if (action !in ACTIONS && !SEEK.matches(action) && queue?.target(action) == null)
            return reply(Status.BAD_REQUEST)
        if (commands.size >= COMMAND_LIMIT) return reply(Status.TOO_MANY_REQUESTS)
        commands.addLast(action)
        activeUntil = clock() + READER_WINDOW
        changes.value++
        return reply(Status.OK)
    }

    companion object {
        const val COMMAND_LIMIT = 6
        private const val READER_WINDOW = 4_000L
        private val ACTIONS = setOf("play", "pause", "next", "forward", "back", "audio", "subtitle",
            "speed", "stopAfter", "keepPlaying", "finish", "repeat", "earlier", "later", "resetOffset")
        private val SEEK = Regex("seek:[0-9]{1,10}")
    }
}
