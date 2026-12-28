// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.network.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

class RendererTest {
    private val media = "https://example.com/family.mp4?one=a&two=b"
    private val uuid = "uuid:923ad55d-8614-466f-8c24-05334ee36fba"
    private val sender = "192.168.0.12"
    private val avt = RendererService.TRANSPORT
    private val rc = RendererService.RENDERING
    private val cm = RendererService.CONNECTION

    @Test fun directAndControllerSourcesHaveSeparateRules() {
        listOf("https://example.org/旅行.MP4", media, "https://example.org:443/a.mp4").forEach {
            assertNotNull(it, VideoLink.parse(it))
        }
        listOf("http://example.org/a.mp4", "file:///a.mp4", "https://example.org/index.html",
            "https://example.org/manifest.m3u8", "https://example.org/manifest.mpd",
            "https://localhost/test.mp4", "https://host.local/a.mp4", "https://10.1.2.3/a.mp4",
            "https://192.168.0.12/f.mp4", "https://[::1]/a.mp4", "https://127.0.0.1/a.mp4",
            "https://example.com:8443/movie.mp4", "https://example.org/a.mp4#token",
            "https://user@example.org/video.mp4", "https://example.com/\na.mp4",
            "https://example.com/%00a.mp4", "https://example.com/video.mp4?" + "x".repeat(4096)
        ).forEach { assertNull(it, VideoLink.parse(it)) }
        val local = "http://$sender:8801/rec.mp4"
        assertTrue(VideoLink.parse(local, sender)!!.local)
        assertNull(VideoLink.parse(local))
        assertNull(VideoLink.parse(local, "192.168.0.13"))
        assertNull(VideoLink.parse("http://$sender:445/file", sender))
        assertNull(VideoLink.parse("http://$sender/file.m3u8", sender))
        assertFalse(VideoLink.parse(media, sender)!!.local)
    }

    @Test fun sessionRequiresExplicitAcceptanceAndDoesNotTransferBetweenSenders() {
        val link = VideoLink.parse(media)!!
        val playback = NetworkSession()
        assertTrue(playback.offer(link, sender))
        assertTrue(playback.offer(VideoLink.parse(media)!!, sender))
        val request = playback.state.value.request!!
        assertFalse(playback.offer(link, "192.168.0.19"))
        assertFalse(playback.offer(VideoLink.parse("https://example.org/other.mp4")!!, sender))
        assertTrue(playback.control(request, "Play"))
        assertEquals("TRANSITIONING", playback.state.value.transport)
        assertFalse(playback.state.value.accepted)
        assertTrue(playback.control(request, "Pause"))
        playback.accept(request)
        assertEquals("PAUSED_PLAYBACK", playback.state.value.transport)
        playback.snapshot(request, 150, 30_000, false)
        assertTrue(playback.control(request, "Seek", 999_999L))
        assertEquals(30_000L, playback.state.value.seekTo)
        playback.acknowledgeSeek(request, 888L)
        assertEquals(30_000L, playback.state.value.seekTo)
        playback.acknowledgeSeek(request, 30_000)
        assertNull(playback.state.value.seekTo)
        playback.stop(request)
        assertTrue(playback.offer(link, sender))
        playback.accept(request)
        playback.stop(request)
        playback.snapshot(request, 1111, 9999, false)
        assertFalse(playback.control(request, "Stop"))
        assertNotSame(request, playback.state.value.request)
        assertFalse(playback.state.value.accepted)
        assertEquals(0L, playback.state.value.duration)
        playback.retire()
        assertFalse(playback.offer(link, sender))
        assertEquals("NO_MEDIA_PRESENT", playback.state.value.transport)
    }

    @Test fun discoveryMatchesRendererAndSendsByebyeForEveryRecord() {
        val location = "http://$sender:2222/device.xml"
        val discovery = RendererDiscovery(uuid, location)
        fun matches(type: String) = discovery.replies("M-SEARCH * HTTP/1.1\r\nMAN: \"ssdp:discover\"\r\nST: $type\r\n\r\n")
        val all = matches("ssdp:all")
        assertEquals(6, all.size)
        assertTrue(all.all { "LOCATION: $location\r\n" in it && it.endsWith("\r\n\r\n") })
        assertTrue("USN: $uuid::$RENDERER_URN" in matches(RENDERER_URN).single())
        assertTrue("USN: $uuid\r\n" in matches(uuid).single())
        assertEquals(1, matches(avt.urn).size)
        assertTrue(matches("urn:schemas-upnp-org:device:MediaServer:1").isEmpty())
        assertTrue(discovery.replies("M-SEARCH * HTTP/1.1\r\nST: ssdp:all\r\n").isEmpty())
        assertEquals(6, discovery.announcements(true).count { "ssdp:alive" in it })
        assertEquals(6, discovery.announcements(false).count { "ssdp:byebye" in it })
    }

    private fun body(service: RendererService, action: String, args: String = "") =
        """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><u:$action xmlns:u="${service.urn}">$args</u:$action></s:Body></s:Envelope>"""

    @Test fun soapValidatesMethodAndScalarArguments() {
        val action = "Play"
        val valid = body(avt, action, "<InstanceID>0</InstanceID><Speed>1</Speed>")
        assertEquals("1", soapArgs(valid, avt, action)?.get("Speed"))
        assertNull(soapArgs(valid, rc, action))
        assertNull(soapArgs(valid, avt, "Stop"))
        assertNull(soapArgs(body(avt, action, "<Speed>1</Speed><Speed>2</Speed>"), avt, action))
        assertNull(soapArgs(body(avt, action, "<Speed><Value>1</Value></Speed>"), avt, action))
        assertNull(soapArgs("<!DOCTYPE doc>$valid", avt, action))
        assertNull(soapArgs(body(avt, action, " ".repeat(32768)), avt, action))
        assertEquals("01:02:03", rendererTime(3_723_444))
        assertEquals(3_723_400L, parseRendererTime("1:02:03.4"))
        assertEquals(3_723_404L, parseRendererTime("01:02:03.404"))
        assertEquals(6_000L, parseRendererTime("0:0:6"))
        assertEquals(3_723_404L, parseRendererTime("1:2:3.404789"))
        assertNull(parseRendererTime("00:60:00"))
        assertNull(parseRendererTime("0:0:60"))
        assertNull(parseRendererTime("00:000:00"))
        assertNull(parseRendererTime("-1:00:00"))
    }

    @Test fun realHttpDescriptionsAndControlRoundTrip() {
        val session = NetworkSession()
        RendererServer(LOOPBACK, "家里 & 电视 <A>", uuid, "http://$LOOPBACK:9000", session).local {
            val device = http(location, "/device.xml")
            assertEquals(200, device.code)
            assertEquals("no-store", device.cache)
            val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            val root = parser.parse(device.text.byteInputStream())
            assertTrue(root.getElementsByTagName("friendlyName").item(0).textContent.contains("家里 & 电视 <A>"))
            assertEquals(3, root.getElementsByTagName("service").length)
            assertEquals(404, http(location, "/files").code)
            for (service in RendererService.entries) {
                val scpd = http(location, "/${service.label}.xml")
                assertEquals(200, scpd.code)
                val doc = parser.parse(scpd.text.byteInputStream())
                assertEquals(service.actions.size, doc.getElementsByTagName("action").length)
                val variables = doc.getElementsByTagName("stateVariable")
                val names = (0 until variables.length).map { variables.item(it).firstChild.textContent }.toSet()
                for (action in service.actions) {
                    (action.args(true).values + action.args(false).values).forEach { assertTrue(it, it in names) }
                }
            }
            fun send(action: String, args: String = "", service: RendererService = avt, expected: Int = 200): String {
                val response = http(location, "/control/${service.label}", body(service, action, args),
                    "Content-Type" to "text/xml", "SOAPAction" to "\"${service.urn}#$action\"")
                assertEquals("$action ${response.text}", expected, response.code)
                parser.parse(response.text.byteInputStream())
                return response.text
            }
            assertTrue("video/mp4" in send("GetProtocolInfo", service = cm))
            send("GetCurrentConnectionIDs", service = cm)
            send("GetCurrentConnectionInfo", "<ConnectionID>0</ConnectionID>", cm)
            assertTrue("NO_MEDIA_PRESENT" in send("GetTransportInfo"))
            send("GetMediaInfo")
            send("GetTransportSettings")
            send("GetDeviceCapabilities")
            send("GetCurrentTransportActions")
            send("ListPresets", service = rc)
            send("SetNextAVTransportURI", expected = 500)
            send("Play", expected = 500)
            send("SetAVTransportURI", "<CurrentURI>file:///temp</CurrentURI>", expected = 500)
            assertNull(session.state.value.request)
            send("SetAVTransportURI", "<InstanceID>0</InstanceID><CurrentURI>${xml(media)}</CurrentURI>" +
                "<CurrentURIMetaData><![CDATA[<DIDL-Lite>Ignored</DIDL-Lite>]]></CurrentURIMetaData>")
            val request = session.state.value.request!!
            assertEquals(media, request.link.raw)
            send("Play", "<Speed>1</Speed>")
            assertFalse(session.state.value.accepted)
            assertTrue("TRANSITIONING" in send("GetTransportInfo"))
            session.accept(request)
            session.snapshot(request, 3234, 20_130, false)
            assertTrue("PLAYING" in send("GetTransportInfo"))
            assertTrue("<RelTime>00:00:03</RelTime>" in send("GetPositionInfo"))
            send("Pause")
            assertTrue("PAUSED_PLAYBACK" in send("GetTransportInfo"))
            send("Seek", "<Unit>REL_TIME</Unit><Target>00:00:16.5</Target>")
            assertEquals(16_500L, session.state.value.seekTo)
            send("Seek", "<Unit>REL_TIME</Unit><Target>00:60:16</Target>", expected = 500)
            send("SetVolume", "<DesiredVolume>38</DesiredVolume>", rc)
            assertTrue("<CurrentVolume>38</CurrentVolume>" in send("GetVolume", service = rc))
            send("SetVolume", "<DesiredVolume>101</DesiredVolume>", rc, 500)
            send("SetMute", "<DesiredMute>1</DesiredMute>", rc)
            assertTrue("<CurrentMute>1</CurrentMute>" in send("GetMute", service = rc))
            send("SelectPreset", "<PresetName>FactoryDefaults</PresetName>", rc)
            assertFalse(session.state.value.mute)
            assertEquals(100, session.state.value.volume)
            send("Stop")
            assertNull(session.state.value.request)
            assertTrue(session.offer(VideoLink.parse(media)!!, sender))
            assertFalse("one=a" in send("GetPositionInfo", expected = 500))
            send("Stop", expected = 500)
            assertNotNull(session.state.value.request)
        }
    }

    @Test fun realSubscriptionDeliversOnlyStatesToItsOwnController() = runBlocking {
        val session = NetworkSession()
        RendererEvents(LOOPBACK, session).use { events ->
            val port = URI(events.base).port
            val worker = launch(Dispatchers.IO) { events.listen() }
            fun call(arg: String, method: String = "SUBSCRIBE") = Socket(LOOPBACK, port).use { client ->
                client.soTimeout = 10_000
                val msg = "$method /event/AVTransport HTTP/1.1\r\nHost: $LOOPBACK:$port\r\n$arg\r\n\r\n"
                client.getOutputStream().write(msg.toByteArray())
                client.getInputStream().bufferedReader().readText()
            }
            try {
                ServerSocket(0, 2, InetAddress.getByName(LOOPBACK)).use { listener ->
                    listener.soTimeout = 10_000
                    fun notifyMessage() = listener.accept().use { client ->
                        client.soTimeout = 10_000
                        val reader = client.getInputStream().bufferedReader()
                        assertEquals("NOTIFY /control HTTP/1.1", reader.readLine())
                        val headers = generateSequence { reader.readLine() }.takeWhile { it.isNotBlank() }.toList()
                        val size = headers.single { it.startsWith("Content-Length:") }.substringAfter(": ").toInt()
                        val msg = buildString { repeat(size) { append(reader.read().toChar()) } }
                        client.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".toByteArray())
                        assertFalse(msg.contains("example.com"))
                        assertFalse(msg.contains("one=a"))
                        msg
                    }
                    fun subscribe(host: String) =
                        call("NT: upnp:event\r\nCallback: <http://$host:${listener.localPort}/control>")
                    assertTrue(subscribe("192.168.0.30").startsWith("HTTP/1.1 412"))
                    val result = subscribe(LOOPBACK)
                    assertTrue(result.startsWith("HTTP/1.1 200"))
                    val id = result.lines().single { it.startsWith("SID: uuid:") }
                    assertTrue("NO_MEDIA_PRESENT" in notifyMessage())
                    session.offer(VideoLink.parse(media)!!, LOOPBACK)
                    assertTrue("TRANSITIONING" in notifyMessage())
                    assertTrue(call(id).startsWith("HTTP/1.1 200"))
                    assertTrue(call(id, "UNSUBSCRIBE").startsWith("HTTP/1.1 200"))
                    assertTrue(call(id).startsWith("HTTP/1.1 412"))
                }
            } finally { worker.cancelAndJoin() }
        }
    }
}
