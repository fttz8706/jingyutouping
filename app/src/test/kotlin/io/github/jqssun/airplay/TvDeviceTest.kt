// Jingyu Cast · GPL-3.0
@file:Suppress("DEPRECATION") // ShadowNetworkInfo requires the legacy network constants.
package io.github.jqssun.airplay

import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaFormat
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import android.os.Build
import android.util.TypedValue
import android.view.ContextThemeWrapper
import io.github.jqssun.airplay.renderer.DecoderSelector
import io.github.jqssun.airplay.ui.Link
import io.github.jqssun.airplay.ui.linkUpdates
import java.net.InetAddress
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowMediaCodecList
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TvDeviceTest {
    @Config(sdk = [24, 34])
    @Test fun launchWindowUsesTheSameDarkBackgroundOnOrdinaryAndroidAndTv() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_AirPlayServer)
        fun resource(key: Int) = TypedValue().also { assertTrue(context.theme.resolveAttribute(key, it, true)) }.resourceId
        assertEquals(R.color.window_ink, resource(android.R.attr.colorBackground))
        if (Build.VERSION.SDK_INT >= 31) {
            assertEquals(R.color.window_ink, resource(android.R.attr.windowSplashScreenBackground))
            assertEquals(R.drawable.ic_launcher_foreground, resource(android.R.attr.windowSplashScreenAnimatedIcon))
        } else {
            assertEquals(R.drawable.launch_window, resource(android.R.attr.windowBackground))
        }
    }

    @Test fun handoverUsesLatestDefaultAndAlwaysReleasesCallback() = runBlocking {
        val manager = RuntimeEnvironment.getApplication().getSystemService(ConnectivityManager::class.java)!!
        val shadow = shadowOf(manager)
        val before = shadow.networkCallbacks.toSet()
        fun network(type: Int, transport: Int, ip: String): android.net.Network {
            shadow.setActiveNetworkInfo(ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED,
                type, 0, true, NetworkInfo.State.CONNECTED))
            val active = checkNotNull(manager.activeNetwork)
            val props = LinkProperties()
            // The framework constructor is hidden in the public SDK stubs.
            val address = LinkAddress::class.java.getConstructor(InetAddress::class.java, Integer.TYPE)
                .newInstance(InetAddress.getByName(ip), 24)
            props.setLinkAddresses(listOf(address))
            shadow.setLinkProperties(active, props)
            val capabilities = ShadowNetworkCapabilities.newInstance()
            shadowOf(capabilities).addTransportType(transport)
            shadow.setNetworkCapabilities(active, capabilities)
            return active
        }
        val wifi = network(ConnectivityManager.TYPE_WIFI, NetworkCapabilities.TRANSPORT_WIFI, "192.168.1.8")
        val readings = Channel<Link>(Channel.UNLIMITED)
        val watcher = launch { linkUpdates(manager).collect { readings.send(it) } }
        suspend fun read() = withTimeout(30_000) { readings.receive() }
        try {
            assertEquals(Link("192.168.1.8", false), read())
            val callback = (shadow.networkCallbacks - before).single()
            // During a brief Wi-Fi handover, retain the paired session on the same address.
            shadow.setActiveNetworkInfo(null)
            callback.onLost(wifi)
            delay(100)
            val restored = network(ConnectivityManager.TYPE_WIFI, NetworkCapabilities.TRANSPORT_WIFI, "192.168.1.8")
            callback.onAvailable(restored)
            assertNull(withTimeoutOrNull(900) { readings.receive() })
            val wired = network(ConnectivityManager.TYPE_ETHERNET,
                NetworkCapabilities.TRANSPORT_ETHERNET, "192.168.1.22")
            callback.onAvailable(wired)
            callback.onLost(wifi)
            assertEquals(Link("192.168.1.22", true), read())
            val unassigned = network(ConnectivityManager.TYPE_ETHERNET,
                NetworkCapabilities.TRANSPORT_ETHERNET, "0.0.0.0")
            callback.onAvailable(unassigned)
            assertEquals(Link("", wired = true), read())
            shadow.setActiveNetworkInfo(null)
            callback.onLost(unassigned)
            assertEquals(Link(), read())
        } finally {
            watcher.cancelAndJoin()
        }
        assertEquals(before, shadow.networkCallbacks)
    }

    @Test fun validAvcSelectionIsReusedAcrossRestartsButNotAcrossProfileChanges() {
        val format = MediaFormat.createVideoFormat(DecoderSelector.AVC, 1920, 1080)
        val caps = MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder()
            .setMediaFormat(format)
            .setIsEncoder(false)
            .setColorFormats(intArrayOf(CodecCapabilities.COLOR_FormatSurface))
            .setProfileLevels(arrayOf(CodecProfileLevel().apply {
                profile = CodecProfileLevel.AVCProfileHigh
                level = CodecProfileLevel.AVCLevel41
            })).build()
        val hardware = MediaCodecInfoBuilder.newBuilder().setName("OMX.tv.decoder.avc")
            .setIsEncoder(false).setIsHardwareAccelerated(true).setIsSoftwareOnly(false)
            .setCapabilities(caps).build()
        ShadowMediaCodecList.addCodec(hardware)
        val selector = DecoderSelector(RuntimeEnvironment.getApplication())
        val full = DecoderSelector.Request(1920, 1080, 30, null)
        val first = selector.probe(full)
        assertEquals("OMX.tv.decoder.avc", first.avc?.name)
        repeat(100) { assertSame(first, selector.probe(full)) }
        val second = selector.probe(DecoderSelector.Request(1280, 720, 30, false))
        assertNotSame(first, second)
        assertNull(second.hevc)
        assertEquals(1280, second.request.w)
    }
}
