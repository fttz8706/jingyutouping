// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.network

import io.github.jqssun.airplay.library.Folder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URI
import java.util.Locale

/** URLs, including their query strings, must not enter reports, preferences or toString(). */
internal class VideoLink private constructor(val raw: String, val host: String, val local: Boolean) {
    companion object {
        // A controller may serve its own media on its own LAN address. It cannot target other LAN devices.
        fun parse(raw: String, controller: String? = null): VideoLink? {
            if (raw.length !in 1..4096 || raw.any { it.isISOControl() || it == '\\' }) return null
            val uri = try { URI(raw) } catch (_: Exception) { return null }
            val host = uri.host?.lowercase(Locale.ROOT) ?: return null
            if (uri.isOpaque || uri.userInfo != null || uri.fragment != null ||
                uri.rawAuthority?.endsWith(':') == true || uri.rawPath.isNullOrBlank()) return null
            val path = uri.path.lowercase(Locale.ROOT)
            if (path.any { it.isISOControl() } || path.endsWith(".m3u8") || path.endsWith(".mpd")) return null
            if (controller == null && !path.endsWith(".mp4")) return null
            val local = host == controller && Folder.isPrivateIp(host)
            if (local) {
                if (!uri.scheme.equals("http", true) || uri.port !in 1024..65535 &&
                    uri.port != -1 && uri.port != 80) return null
            } else {
                if (!uri.scheme.equals("https", true) || uri.port != -1 && uri.port != 443) return null
                if (host.length > 253 || !HOST.matches(host) ||
                    host.substringAfterLast('.') in setOf("local", "localhost", "internal", "lan", "home", "arpa", "onion"))
                    return null
            }
            return VideoLink(uri.toASCIIString(), host, local)
        }

        private val HOST = Regex("(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}")
    }
}

internal class VideoRequest(val link: VideoLink, val controller: String)
internal data class PlaybackState(
    val request: VideoRequest? = null,
    val accepted: Boolean = false,
    val playing: Boolean = false,
    val paused: Boolean = false,
    val buffering: Boolean = false,
    val position: Long = 0,
    val duration: Long = 0,
    val seekTo: Long? = null,
    val volume: Int = 100,
    val mute: Boolean = false
) {
    val transport get() = when {
        request == null -> "NO_MEDIA_PRESENT"
        !accepted || buffering && !paused -> "TRANSITIONING"
        paused -> "PAUSED_PLAYBACK"
        playing -> "PLAYING"
        else -> "STOPPED"
    }
}

/** The socket threads never own a player. Bind every callback to its actual request. */
internal class NetworkSession {
    private val mutable = MutableStateFlow(PlaybackState())
    val state = mutable.asStateFlow()
    private var closed = false

    @Synchronized fun offer(link: VideoLink, controller: String): Boolean {
        if (closed) return false
        val existing = mutable.value.request
        if (existing != null) return existing.controller == controller && existing.link.raw == link.raw
        mutable.value = PlaybackState(request = VideoRequest(link, controller))
        return true
    }

    @Synchronized fun accept(request: VideoRequest) {
        val current = mutable.value
        if (request === current.request && !current.accepted)
            mutable.value = current.copy(accepted = true, buffering = true, playing = !current.paused)
    }

    @Synchronized fun stop(request: VideoRequest) {
        if (request === mutable.value.request) mutable.value = PlaybackState()
    }

    @Synchronized fun snapshot(request: VideoRequest, position: Long, duration: Long, buffering: Boolean) {
        val current = mutable.value
        if (current.accepted && current.request === request) {
            mutable.value = current.copy(position = position.coerceAtLeast(0),
                duration = duration.coerceAtLeast(0), buffering = buffering)
        }
    }

    @Synchronized fun acknowledgeSeek(request: VideoRequest, target: Long) {
        val current = mutable.value
        if (request === current.request && current.seekTo == target)
            mutable.value = current.copy(seekTo = null)
    }

    @Synchronized fun control(request: VideoRequest, action: String, value: Long = 0): Boolean {
        val current = mutable.value
        if (current.request !== request) return false
        mutable.value = when (action) {
            "Stop" -> PlaybackState()
            "Play" -> current.copy(playing = true, paused = false)
            "Pause" -> current.copy(playing = false, paused = true)
            "Seek" -> if (value in 0..359_999_999L)
                current.copy(seekTo = if (current.duration > 0) minOf(value, current.duration) else value)
                else return false
            "SetVolume" -> if (value in 0..100) current.copy(volume = value.toInt()) else return false
            "SetMute" -> current.copy(mute = value != 0L)
            else -> return false
        }
        return true
    }

    @Synchronized fun retire() {
        closed = true
        mutable.value = PlaybackState()
    }
}
