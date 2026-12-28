// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.network

import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response.Status
import io.github.jqssun.airplay.library.Folder
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.DataInputStream
import java.io.StringReader
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

private const val SOAP = "http://schemas.xmlsoap.org/soap/envelope/"
private const val NOT_IMPLEMENTED = "NOT_IMPLEMENTED"

internal fun rendererTime(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return String.format(Locale.ROOT, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
}

internal fun parseRendererTime(text: String): Long? {
    // Some control points use unpadded H:M:S. Always format our responses as HH:MM:SS.
    val time = Regex("""(\d{1,2}):([0-5]?\d):([0-5]?\d)(?:\.(\d{1,9}))?""").matchEntire(text)?.groupValues
        ?: return null
    return time[1].toLong() * 3_600_000 + time[2].toLong() * 60_000 +
        time[3].toLong() * 1000 + time[4].take(3).padEnd(3, '0').toLong()
}

private fun Node.elements(): List<Node> = (0 until childNodes.length)
    .map { childNodes.item(it) }.filter { it.nodeType == Node.ELEMENT_NODE }

/** Parse only the SOAP action and its immediate scalar arguments. Ignore untrusted DIDL metadata. */
internal fun soapArgs(body: String, service: RendererService, action: String): Map<String, String>? {
    if (body.length > 32768 || "<!DOCTYPE" in body || "<!ENTITY" in body || '\u0000' in body) return null
    // No DTD, stylesheet, entity resolver or URI input. CDATA containing the sender's title is ignored.
    return try {
        val builder = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
        }.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        val root = builder.parse(InputSource(StringReader(body.removePrefix("\uFEFF")))).documentElement
        if (root.localName != "Envelope" || root.namespaceURI != SOAP) return null
        val content = root.elements().singleOrNull { it.localName == "Body" && it.namespaceURI == SOAP } ?: return null
        val command = content.elements().singleOrNull() ?: return null
        if (command.localName != action || command.namespaceURI != service.urn) return null
        val values = linkedMapOf<String, String>()
        for (item in command.elements()) {
            if (item.localName == "CurrentURIMetaData") continue
            if (item.localName in values || item.elements().isNotEmpty()) return null
            values[item.localName] = item.textContent.trim()
        }
        values
    } catch (_: Exception) { null }
}

internal class RendererServer(
    private val ip: String,
    name: String,
    val uuid: String,
    eventBase: String,
    private val playback: NetworkSession
) : NanoHTTPD(ip, 0) {
    private val device = deviceDescription(name, uuid, eventBase)
    val location get() = "http://$ip:$listeningPort/device.xml"

    // Keep XML responses length-delimited even when the client advertises gzip.
    // In particular, HEAD probes must not receive a gzip stream after the headers.
    override fun useGzipWhenAccepted(response: Response) = false

    private fun response(status: Status, body: String = "") =
        newFixedLengthResponse(status, "text/xml; charset=\"utf-8\"", body).apply {
            closeConnection(true)
            addHeader("Cache-Control", "no-store")
            addHeader("EXT", "")
            addHeader("Server", SERVER_NAME)
            addHeader("X-Content-Type-Options", "nosniff")
        }

    private fun envelope(body: String) = """$XML_DECL<s:Envelope xmlns:s="$SOAP" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body>$body</s:Body></s:Envelope>"""
    private fun fault(code: Int, explanation: String) = response(Status.INTERNAL_ERROR, envelope(
        """<s:Fault><faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring><detail><UPnPError xmlns="urn:schemas-upnp-org:control-1-0"><errorCode>$code</errorCode><errorDescription>$explanation</errorDescription></UPnPError></detail></s:Fault>"""))

    override fun serve(session: IHTTPSession): Response {
        val host = session.remoteIpAddress
        val h = session.headers
        if (h["host"] != "$ip:$listeningPort" || "origin" in h ||
            (!Folder.isPrivateIp(host) && !(host == "127.0.0.1" && ip == host))) return response(Status.FORBIDDEN)
        if (session.method == Method.GET || session.method == Method.HEAD) {
            if (session.uri == "/device.xml") return response(Status.OK, device)
            val service = RendererService.entries.firstOrNull { session.uri == "/${it.label}.xml" }
            return if (service == null) response(Status.NOT_FOUND) else response(Status.OK, service.description)
        }
        if (session.method != Method.POST) return response(Status.METHOD_NOT_ALLOWED)
        val service = RendererService.entries.firstOrNull { session.uri == "/control/${it.label}" }
            ?: return response(Status.NOT_FOUND)
        val header = h["soapaction"]?.trim()?.trim('"').orEmpty()
        val command = service.actions.firstOrNull { header == "${service.urn}#${it.name}" }
            ?: return fault(401, "Invalid Action")
        val size = h["content-length"]?.toIntOrNull() ?: return response(Status.LENGTH_REQUIRED)
        if (size !in 1..32768 || h.containsKey("transfer-encoding")) return response(Status.PAYLOAD_TOO_LARGE)
        val bytes = ByteArray(size)
        try { DataInputStream(session.inputStream).readFully(bytes) }
        catch (_: Exception) { return response(Status.BAD_REQUEST) }
        val args = soapArgs(bytes.toString(Charsets.UTF_8), service, command.name)
            ?: return fault(402, "Invalid Args")
        if (args["InstanceID"]?.let { it != "0" } == true) return fault(718, "Invalid InstanceID")
        if (args["Channel"]?.let { it != "Master" } == true) return fault(402, "Invalid Channel")
        return runAction(host, service, command, args)
    }

    private fun runAction(host: String, service: RendererService, command: RendererAction, args: Map<String, String>): Response {
        val state = playback.state.value
        val request = state.request
        val action = command.name
        if (request != null && request.controller != host && action != "GetProtocolInfo")
            return fault(705, "Transport is locked")
        fun ok(vararg output: Any): Response {
            val names = command.args(false).keys
            check(names.size == output.size)
            val items = names.zip(output.asList()).joinToString("") { (name, value) ->
                "<$name>${xml(value.toString())}</$name>"
            }
            return response(Status.OK, envelope("""<u:${action}Response xmlns:u="${service.urn}">$items</u:${action}Response>"""))
        }
        fun control(value: Long = 0): Response {
            if (request == null || !playback.control(request, action, value))
                return fault(701, "Transition not available")
            return ok()
        }
        val uri = request?.link?.raw.orEmpty()
        val tracks = if (request == null) 0 else 1
        val duration = rendererTime(state.duration)
        val position = rendererTime(state.position)
        return when (action) {
            "GetProtocolInfo" -> ok("", PROTOCOLS)
            "GetCurrentConnectionIDs" -> ok("0")
            "GetCurrentConnectionInfo" -> if (args["ConnectionID"] == "0")
                ok(0, 0, PROTOCOLS.substringBefore(','), "", -1, "Input", "OK") else fault(706, "No Such Connection")
            "GetTransportInfo" -> ok(state.transport, "OK", "1")
            "GetPositionInfo" -> ok(tracks, duration, "", uri, position, position, 0, 0)
            "GetMediaInfo" -> ok(tracks, duration, uri, "", "", "", if (tracks == 0) "NONE" else "NETWORK",
                NOT_IMPLEMENTED, NOT_IMPLEMENTED)
            "GetTransportSettings" -> ok("NORMAL", NOT_IMPLEMENTED)
            "GetDeviceCapabilities" -> ok("NETWORK", NOT_IMPLEMENTED, NOT_IMPLEMENTED)
            "GetCurrentTransportActions" -> ok(if (tracks == 0) "" else if (state.paused) "Play,Stop,Seek" else "Pause,Stop,Seek")
            "ListPresets" -> ok("FactoryDefaults")
            "SelectPreset" -> if (args["PresetName"] == "FactoryDefaults" && request != null) {
                playback.control(request, "SetVolume", 100)
                playback.control(request, "SetMute", 0)
                ok()
            } else fault(701, "Invalid Name")
            "GetVolume" -> ok(state.volume)
            "SetVolume" -> args["DesiredVolume"]?.toLongOrNull()?.takeIf { it in 0..100 }?.let { control(it) }
                ?: fault(402, "Invalid Args")
            "GetMute" -> ok(if (state.mute) 1 else 0)
            "SetMute" -> when (args["DesiredMute"]?.lowercase()) {
                "1", "true", "yes" -> control(1)
                "0", "false", "no" -> control(0)
                else -> fault(402, "Invalid Args")
            }
            "SetAVTransportURI" -> {
                val link = VideoLink.parse(args["CurrentURI"].orEmpty(), host) ?: return fault(714, "Illegal MIME-type or URI")
                if (playback.offer(link, host)) ok() else fault(705, "Transport is locked")
            }
            "Stop" -> if (request == null) ok() else control()
            "Play" -> if (args["Speed"].orEmpty().ifEmpty { "1" } == "1") control() else fault(717, "Play speed not supported")
            "Pause" -> control()
            "Seek" -> {
                if (args["Unit"] !in listOf("REL_TIME", "ABS_TIME")) return fault(710, "Seek mode not supported")
                val ms = parseRendererTime(args["Target"].orEmpty()) ?: return fault(711, "Illegal seek target")
                control(ms)
            }
            else -> fault(401, "Invalid Action")
        }
    }

    companion object { const val SERVER_NAME = "Android/7.0 UPnP/1.0 JingyuCast/2.1" }
}
