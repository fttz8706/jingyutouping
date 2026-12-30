// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.discovery.LinkProbe
import io.github.jqssun.airplay.discovery.LinkRecovery
import io.github.jqssun.airplay.renderer.AudioRenderer
import io.github.jqssun.airplay.service.CastControl
import io.github.jqssun.airplay.service.CastMode
import io.github.jqssun.airplay.service.PairingRequests
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

class DeviceManagementTest {
    @Test fun hidingSurvivesRotationAndVolumeChangesButEndsWithTheStream() {
        val renderer = AudioRenderer()
        val control = CastControl({ 400L }, renderer::muteMirror)
        renderer.setClientGain(.5f)
        control.start(CastMode.MIRROR)
        val initial = control.session.value!!
        assertTrue(control.toggle(initial))
        val hidden = control.session.value!!
        assertTrue(hidden.hidden)
        assertFalse(control.toggle(initial))
        renderer.setClientGain(.8f)
        assertEquals(0f, renderer.outputGain, 0f)
        control.start(CastMode.MIRROR)
        assertSame(hidden, control.session.value)
        control.end(CastMode.MUSIC)
        assertSame(hidden, control.session.value)
        assertTrue(control.toggle(hidden))
        assertEquals(.8f, renderer.outputGain, 0f)
        control.toggle(control.session.value!!)
        control.end()
        assertNull(control.session.value)
        assertEquals(.8f, renderer.outputGain, 0f)
    }

    @Test fun oldActionsCannotHideAnotherSenderEvenAtTheSameClockTick() {
        var masked = false
        val control = CastControl({ 10L }) { masked = it }
        repeat(10_000) {
            control.start(CastMode.MIRROR)
            val active = control.session.value!!
            control.toggle(active)
            val hidden = control.session.value!!
            assertTrue(masked)
            control.start(if (it % 2 == 0) CastMode.VIDEO else CastMode.MUSIC)
            assertFalse(masked)
            assertFalse(control.toggle(control.session.value!!))
            control.end()
            control.start(CastMode.MIRROR)
            assertFalse(control.toggle(active))
            assertFalse(control.toggle(hidden))
            control.end()
        }
    }

    @Test fun onlyCurrentRequestMayRevealOrClearCode() {
        val pairing = PairingRequests()
        pairing.request("1234", true)
        val old = pairing.prompt.value!!
        assertNull(old.digits)
        pairing.clear()
        pairing.request("1234", true)
        val next = pairing.prompt.value!!
        assertFalse(pairing.reveal(old))
        assertFalse(pairing.clear(old))
        assertNull(next.digits)
        assertTrue(pairing.reveal(next))
        assertFalse(pairing.clear(next))
        assertEquals("1234", pairing.prompt.value!!.digits)
        pairing.clear()
        pairing.request("5678", false)
        assertEquals("5678", pairing.prompt.value!!.digits)
    }

    private class Network(var address: String? = null) {
        val events = mutableListOf<Boolean>()
        var switches = 0
        var pending: (() -> Unit)? = null
        var delay = 0L
        val link = LinkRecovery({ address }, { ms, task ->
            assertNull(pending)
            pending = task
            delay = ms
            val cancel: () -> Unit = { pending = null }
            cancel
        }) { online, switched ->
            events.add(online)
            if (switched) {
                assertTrue(online)
                switches++
            }
        }

        fun run() {
            val task = pending!!
            pending = null
            task()
        }
    }

    @Test fun waitForDhcpThenRefreshOnlyOnceOnWake() {
        val net = Network()
        net.link.start()
        for (seconds in listOf(1, 2, 4, 8, 16, 30, 30)) {
            assertEquals(seconds * 1000L, net.delay)
            net.run()
        }
        assertTrue(net.events.isEmpty())
        val stale = net.pending!!
        net.address = "101/192.168.1.2"
        repeat(100) { net.link.changed() }
        assertEquals(900L, net.delay)
        stale()
        net.run()
        assertEquals(listOf(true), net.events)
        net.link.changed()
        net.run()
        assertEquals(1, net.events.size)
        net.link.changed(force = true)
        repeat(100) { net.link.changed() }
        net.run()
        assertEquals(listOf(true, true), net.events)
        assertEquals(0, net.switches)
        assertNull(net.pending)
    }

    @Test fun seamlessHandoverDoesNotPublishAnOutageInEitherCallbackOrder() {
        for (availableFirst in listOf(true, false)) {
            val net = Network("1/10.0.0.1")
            net.link.start()
            net.address = "2/10.0.0.1"
            if (availableFirst) net.link.changed()
            net.link.lost("1")
            if (!availableFirst) net.link.changed()
            net.run()
            net.link.lost("1")
            assertEquals(listOf(true, true), net.events)
            assertEquals(1, net.switches)
            assertNull(net.pending)
        }
    }

    @Test fun newAddressIsOneChangeEvenWithForcedRefreshAndLateLoss() {
        val net = Network("1/10.0.0.1")
        net.link.start()
        net.address = "1/10.0.0.2"
        net.link.changed(force = true)
        net.link.changed()
        net.run()
        assertEquals(1, net.switches)
        net.address = "2/10.0.0.3"
        net.link.changed()
        net.run()
        net.link.lost("1")
        net.link.changed(force = true)
        net.run()
        assertEquals(listOf(true, true, true, true), net.events)
        assertEquals(2, net.switches)
        net.link.release()
        net.address = "3/10.0.0.4"
        net.link.lost("2")
        assertEquals(2, net.switches)
        assertNull(net.pending)
    }

    @Test fun briefOutageWithNoDefaultStillReportsOneLossAndRecovery() {
        val net = Network("1/10.0.0.1")
        net.link.start()
        net.address = null
        net.link.lost("1")
        net.link.lost("1")
        assertEquals(listOf(true, false), net.events)
        net.address = "2/10.0.0.2"
        net.link.changed()
        net.run()
        assertEquals(listOf(true, false, true), net.events)
        assertEquals(0, net.switches)
        assertNull(net.pending)
    }

    @Test fun networkReplacementAndReleaseIgnoreLateCallbacks() {
        val net = Network("1/10.0.0.1")
        net.link.start()
        net.link.lost("1")
        net.address = null
        net.run()
        net.address = "2/10.0.0.2"
        net.run()
        net.link.lost("1")
        assertNull(net.pending)
        assertEquals(listOf(true, false, true), net.events)
        net.link.changed(force = true)
        val delayed = net.pending!!
        net.link.release()
        delayed()
        net.link.changed()
        net.link.lost("2")
        assertNull(net.pending)
        assertEquals(3, net.events.size)
        assertEquals(0, net.switches)
    }

    @Test fun diagnosisLimitsSamplesAndRevokesTheEndpointBeforeTheSocketCloses() {
        val probe = LinkProbe("127.0.0.1", "test:__NONCE__")
        probe.start(5000, true)
        try {
            fun load(path: String, expected: Int, method: String = "GET"): ByteArray {
                val c = URL(probe.address + path).openConnection() as HttpURLConnection
                c.connectTimeout = 5000
                c.readTimeout = 5000
                c.requestMethod = method
                return try {
                    assertEquals(expected, c.responseCode)
                    assertEquals("no-store", c.getHeaderField("Cache-Control"))
                    if (expected == 200) c.inputStream.use { it.readBytes() } else byteArrayOf()
                } finally { c.disconnect() }
            }
            assertFalse(String(load("", 200)).contains("__NONCE__"))
            assertEquals("ok", String(load("/ping", 200)))
            load("/sample", 404, "POST")
            load("/other", 404)
            repeat(24) { assertEquals(262144, load("/sample", 200).size) }
            load("/sample", 403)
            load("/ping", 200)
            probe.retire()
            load("", 410)
            load("/ping", 410)
            load("/up", 410, "POST")
        } finally { probe.stop() }
    }
}
