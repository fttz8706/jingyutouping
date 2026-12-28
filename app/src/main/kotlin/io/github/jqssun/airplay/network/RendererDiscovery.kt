// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.network

import io.github.jqssun.airplay.library.Folder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.Locale

private const val GROUP = "239.255.255.250"
private const val PORT = 1900

internal class RendererDiscovery(private val uuid: String, private val location: String) {
    private val types = listOf("upnp:rootdevice", uuid, RENDERER_URN) + RendererService.entries.map { it.urn }
    private val meta = "CACHE-CONTROL: max-age=180\r\nLOCATION: $location\r\nSERVER: ${RendererServer.SERVER_NAME}\r\n"

    private fun usn(type: String) = if (type == uuid) uuid else "$uuid::$type"

    fun replies(search: String): List<String> {
        val lines = search.lineSequence().iterator()
        if (!lines.hasNext() || !lines.next().trim().equals("M-SEARCH * HTTP/1.1", true)) return emptyList()
        val fields = lines.asSequence().take(32).associate {
            it.substringBefore(':').trim().lowercase(Locale.ROOT) to it.substringAfter(':', "").trim()
        }
        if (!fields["man"].orEmpty().trim('"').equals("ssdp:discover", true)) return emptyList()
        val target = fields["st"] ?: return emptyList()
        return types.filter { target.equals("ssdp:all", true) || target.equals(it, true) }.map { type ->
            "HTTP/1.1 200 OK\r\n${meta}EXT:\r\nST: $type\r\nUSN: ${usn(type)}\r\n\r\n"
        }
    }

    fun announcements(alive: Boolean) = types.map { type ->
        "NOTIFY * HTTP/1.1\r\nHOST: $GROUP:$PORT\r\n" +
            (if (alive) meta else "") + "NT: $type\r\nNTS: ssdp:${if (alive) "alive" else "byebye"}\r\n" +
            "USN: ${usn(type)}\r\n\r\n"
    }

    /** Called on IO only while the user has the DLNA page open. */
    suspend fun advertise(ip: String, ready: () -> Unit) {
        val address = InetAddress.getByName(ip)
        val nic = requireNotNull(NetworkInterface.getByInetAddress(address))
        val group = InetSocketAddress(GROUP, PORT)
        MulticastSocket(null).use { socket ->
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(PORT))
            socket.soTimeout = 850
            socket.networkInterface = nic
            socket.timeToLive = 1
            socket.joinGroup(group, nic)
            fun send(text: String, destination: java.net.SocketAddress) {
                val bytes = text.toByteArray(Charsets.US_ASCII)
                socket.send(DatagramPacket(bytes, bytes.size, destination))
            }
            try {
                var announceAt = 0L
                var window = 0L
                var quota = 0
                val bytes = ByteArray(2048)
                while (currentCoroutineContext().isActive) {
                    val now = System.nanoTime() / 1_000_000
                    if (now >= announceAt) {
                        announcements(true).forEach { send(it, group) }
                        if (announceAt == 0L) ready()
                        announceAt = now + 80_000
                    }
                    if (now >= window) { quota = 30; window = now + 1000 }
                    val packet = DatagramPacket(bytes, bytes.size)
                    try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                    val sender = packet.address.hostAddress ?: continue
                    if (sender == ip || !Folder.isPrivateIp(sender) || packet.port < 1024 || quota == 0 ||
                        packet.length == bytes.size) continue
                    val matches = replies(String(bytes, 0, packet.length, Charsets.US_ASCII))
                    for (text in matches.take(quota)) {
                        runCatching { send(text, packet.socketAddress) }
                        quota--
                    }
                }
            } finally {
                announcements(false).forEach { runCatching { send(it, group) } }
                runCatching { socket.leaveGroup(group, nic) }
            }
        }
    }
}
