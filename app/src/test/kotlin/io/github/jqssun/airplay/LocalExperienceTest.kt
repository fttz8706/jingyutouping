// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import android.app.Application
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.datasource.DataSpec
import io.github.jqssun.airplay.discovery.discoveredShare
import io.github.jqssun.airplay.discovery.shareAddresses
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.network.*
import io.github.jqssun.airplay.renderer.FirstFrames
import io.github.jqssun.airplay.renderer.DecoderSelector
import io.github.jqssun.airplay.service.*
import io.github.jqssun.airplay.service.AirPlayService.ServerState
import io.github.jqssun.airplay.ui.ViewingControls
import io.github.jqssun.airplay.ui.alternativeAudio
import io.github.jqssun.airplay.ui.tracksOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.net.InetAddress
import java.net.UnknownHostException
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalExperienceTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private fun file(name: String) = Entry(name, false, 2048, 12)

    @Test fun completedEpisodesHaveIndependentBoundedMarksAndPrivateSuggestions() = runBlocking {
        val store = LibraryStore(app)
        val folder = Folder.parse("192.168.2.3", "Share/家庭")
        val first = file("第1集.mp4")
        val second = file("第2集.mp4")
        val third = file("第10集.mp4")
        val catalog = Catalog(listOf(second, first, third))
        val queue = MovieQueue()
        val id = first.identity(folder, "viewer")
        store.record(id, 100_000, 600_000)
        assertNull(store.suggested(folder, "viewer", catalog, queue))
        store.complete(id)
        assertEquals(0L, store.point(id))
        assertTrue(store.finished(id))
        assertEquals(second, store.suggested(folder, "viewer", catalog, queue))
        assertEquals(third, store.suggested(folder, "viewer", catalog, queue.toggle(first).toggle(third)))
        assertNull(store.suggested(folder, "other", catalog, queue))
        assertNull(store.suggested(folder.copy(host = "192.168.2.9"), "viewer", catalog, queue))
        assertNull(store.suggested(folder, "viewer", Catalog(listOf(first.copy(size = 22), second)), queue))
        assertNull(store.suggested(folder, "viewer", Catalog(listOf(first, second), limited = true), queue))
        store.record(id, 120_000, 600_000)
        assertFalse(store.finished(id))
        repeat(111) { store.complete(file("旅行$it.mp4").identity(folder, "viewer")) }
        val saved = app.getSharedPreferences("finished", 0)
        assertEquals(100, saved.all.size)
        assertFalse(saved.all.toString().contains("旅行"))
        assertFalse(saved.all.toString().contains("viewer"))
        store.clearHistory()
        assertEquals(0L, store.point(id))
        assertTrue(saved.all.isEmpty())
    }

    @Test fun discoveryKeepsEachPrivateAddressEvenWhenTheFirstIsTheOldOne() {
        val addresses = listOf("192.168.0.5", "203.0.113.10", "192.168.0.7", "192.168.0.5", "::1")
        val candidates = shareAddresses("客厅 Mac", addresses, 445)
        assertEquals(listOf("192.168.0.5", "192.168.0.7"), candidates.map { it.host })
        assertTrue(candidates.all { it.name == "客厅 Mac" })
        assertTrue(shareAddresses("客厅 Mac", addresses, 139).isEmpty())
    }

    @Test fun discoveriesNeverChangeFavoritesAndAliasesNeverMoveCredentialsOrHistory() {
        val store = LibraryStore(app)
        val old = Folder.parse("192.168.1.6", "家庭")
        val other = old.copy(host = "192.168.1.7")
        store.favorites = listOf(old)
        store.rename(old, "  客厅 Mac  ")
        assertEquals("客厅 Mac", store.alias(old))
        assertEquals("客厅 Mac", discoveredShare("\u202e客厅\n Mac", other.host, 445)!!.name)
        assertEquals("共享电脑", discoveredShare("   ", other.host, 445)!!.name)
        assertNull(discoveredShare("Mac", "203.0.113.10", 445))
        assertNull(discoveredShare("Mac", old.host, 139))
        assertNull(discoveredShare("Mac", "127.0.0.1", 445))
        assertNull(store.alias(other))
        assertEquals(listOf(old), store.favorites)
        assertThrows(IllegalArgumentException::class.java) { store.rename(other, "另一个") }
        store.favorites = listOf(other, old)
        assertEquals("客厅 Mac", store.alias(old))
        store.favorites = listOf(other)
        assertNull(store.alias(old))
        store.rename(other, "书房")
        store.rename(other, "")
        assertNull(store.alias(other))
    }

    @Test fun skipsArePrivateToTheExactFolderAndAccountAndResetIndependently() {
        val store = LibraryStore(app)
        val folder = Folder.parse("192.168.1.6", "共享/家庭")
        val child = folder.child("旅行")
        val account = "viewer"
        val both = SkipSettings(90, 60)
        store.autoplay = true
        store.favorites = listOf(folder)
        store.setSkipSettings(folder, account, both)
        val reopened = LibraryStore(app)
        assertEquals(both, reopened.skipSettings(folder, account))
        assertEquals(SkipSettings(), reopened.skipSettings(folder, "guest"))
        assertEquals(SkipSettings(), reopened.skipSettings(folder.copy(host = "192.168.1.7"), account))
        assertEquals(SkipSettings(), reopened.skipSettings(child, account))
        assertEquals(SkipSettings(), reopened.skipSettings(Folder.parse(folder.host, "其他/家庭"), account))
        store.setSkipSettings(child, account, SkipSettings(0, 80))
        store.setSkipSettings(folder, "guest", SkipSettings(999, 0))
        store.setSkipSettings(folder, account, SkipSettings())
        assertEquals(SkipSettings(), reopened.skipSettings(folder, account))
        assertEquals(SkipSettings(0, 80), reopened.skipSettings(child, account))
        assertEquals(SkipSettings(999, 0), reopened.skipSettings(folder, "guest"))
        assertTrue(reopened.autoplay)
        assertEquals(listOf(folder), reopened.favorites)
        val entries = app.getSharedPreferences("episode_skips", 0).all
        assertEquals(2, entries.size)
        for (text in listOf(folder.host, "共享", "家庭", "旅行", account, "guest")) {
            assertFalse(entries.toString().contains(text))
        }
    }

    @Test fun malformedSkipRecordsAreIgnoredAndDirectoryCountIsBounded() {
        val store = LibraryStore(app)
        val folder = Folder.parse("192.168.1.6", "家庭")
        val prefs = app.getSharedPreferences("episode_skips", 0)
        val skip = SkipSettings(1, 2)
        store.setSkipSettings(folder, "viewer", skip)
        val key = prefs.all.keys.single()
        for (bad in listOf("", "1:2", "bad:1:2", "1:-1:2", "1:2:1000", "1:2:3:4")) {
            prefs.edit().putString(key, bad).apply()
            assertEquals(SkipSettings(), store.skipSettings(folder, "viewer"))
        }
        prefs.edit().putLong(key, 123L).apply()
        assertEquals(SkipSettings(), store.skipSettings(folder, "viewer"))
        repeat(105) { store.setSkipSettings(folder.child("系列$it"), "viewer", skip) }
        assertEquals(100, prefs.all.size)
        val newest = folder.child("系列104")
        assertEquals(skip, store.skipSettings(newest, "viewer"))
        store.setSkipSettings(newest, "viewer", SkipSettings(60, 0))
        assertEquals(100, prefs.all.size)
        assertEquals(SkipSettings(60, 0), store.skipSettings(newest, "viewer"))
    }

    @Test fun skippedCreditsClearResumeWithoutCreatingACompletionMark() {
        val store = LibraryStore(app)
        val id = file("第1集.mp4").identity(Folder.parse("192.168.1.2", "家庭"), "viewer")
        store.record(id, 500_000, 600_000)
        assertEquals(500_000L, store.point(id))
        store.finishEpisode(id, EpisodeEnd.SKIPPED_CREDITS)
        assertEquals(0L, store.point(id))
        assertFalse(store.finished(id))
        store.finishEpisode(id, EpisodeEnd.NATURAL)
        assertTrue(store.finished(id))
    }

    @Test fun episodeSettingsSyncWithMobileWithoutChangingAutoplay() {
        val store = LibraryStore(app)
        store.autoplay = true
        store.preferredAudio = "eng"
        store.preferredText = "zh_hans"
        val reopened = LibraryStore(app)
        assertEquals("en", reopened.preferredAudio)
        assertEquals("zh-Hans", reopened.preferredText)
        reopened.preferredText = "off"
        assertEquals("off", store.preferredText)
        var speed = 1f
        val options = ViewingControls(speed, store.autoplay) { speed = it }
        options.apply("stopAfter", 0)
        options.apply("speed", 0)
        options.apply("later", 0)
        assertEquals(0, options.offset)
        options.canAdjust = true
        options.apply("earlier", 0)
        options.apply("repeat", 2100)
        options.apply("repeat", 6600)
        assertEquals(RepeatRange(2100, 6600), options.range)
        val json = options.publish(JSONObject())
        assertTrue(json.getBoolean("stopAfter"))
        assertEquals("1.25×", json.getString("speed"))
        assertEquals("提前 0.1 秒", json.getString("offset"))
        repeat(800) { options.apply("later", 0) }
        assertEquals(60_000, options.offset)
        options.apply("resetOffset", 0)
        assertEquals(0, options.offset)
        val next = ViewingControls(speed, store.autoplay) {}
        assertTrue(next.autoplay)
        assertFalse(next.stopAfter)
        assertEquals(0, next.offset)
        assertEquals(RepeatRange(), next.range)
        assertEquals(1.25f, next.speed)
    }

    @Test fun compatibleAudioIsLimitedToOtherSupportedTracksInThisMovie() {
        fun track(id: String, language: String, mime: String, selected: Boolean, playable: Boolean) = Tracks.Group(
            TrackGroup(id, Format.Builder().setLanguage(language).setSampleMimeType(mime).build()),
            false, intArrayOf(if (playable) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_TYPE), booleanArrayOf(selected))
        val original = track("A", "eng", "audio/ac3", true, true)
        val alternate = track("B", "zh-Hans", "audio/mp4a-latm", false, true)
        val unavailable = track("C", "ja", "audio/ac3", false, false)
        assertNull(alternativeAudio(Tracks(listOf(original, unavailable))))
        assertNull(alternativeAudio(Tracks(listOf(alternate))))
        val tracks = Tracks(listOf(unavailable, alternate, original))
        assertEquals("zh-Hans", alternativeAudio(tracks)!!.language)
        assertEquals(listOf("zh-Hans", "en"), tracksOf(tracks, C.TRACK_TYPE_AUDIO).map { it.language })
    }

    @Test fun reportsRecordOrderedMilestonesWithoutClaimingThatAWindowIsVisibleToTheViewer() {
        val frame = FirstFrames(900)
        frame.decoded(912)
        frame.displayed(955)
        assertNull(frame.submitted)
        assertNull(frame.output)
        frame.received(900)
        frame.received(925)
        frame.decoded(943)
        frame.displayed(930)
        assertNull(frame.submitted)
        frame.displayed(967)
        frame.displayed(999)
        val counts = MirrorCounts(2, 1, firstInput = frame.input, firstDecoded = frame.output,
            firstSubmitted = frame.submitted)
        val report = CastReport(10, CastMode.MIRROR, 1234, mirror = counts)
        assertTrue("输入 0 ms" in report.summary())
        assertTrue("解码 43 ms" in report.summary())
        assertTrue("窗口提交 67 ms" in report.summary())
        assertFalse("窗口提交" in report.copy(mode = CastMode.MUSIC).summary())
        assertTrue("未记录" in MirrorCounts().timing)
        assertNull(FirstFrames(1_000).input)
        val unseen = report.copy(durationMs = 30_000, mirror = counts.copy(firstSubmitted = null))
        assertTrue("未记录到窗口提交" in unseen.summary())
        assertTrue("遮挡" in unseen.advice)
        val decoding = unseen.copy(mirror = MirrorCounts(input = 10, firstInput = 0))
        assertTrue("未记录到解码输出" in decoding.summary())
        assertNull(decoding.copy(durationMs = 150).issue)
        assertNull(decoding.copy(mode = CastMode.MUSIC).issue)
    }

    @Test fun localReportsContainOnlyTheSelectedTypeAndRecoverableAdvice() {
        val checks = LocalChecks()
        for (problem in LocalProblem.entries) checks.record(Source.CLIP, problem)
        assertEquals(5, checks.issues.value.size)
        checks.record(Source.CLIP, LocalProblem.AUDIO)
        checks.record(Source.CLIP, LocalProblem.AUDIO)
        assertEquals(1, checks.issues.value.count { it.problem == LocalProblem.AUDIO })
        val report = checks.issues.value.first().summary()
        assertTrue("声音输出" in report)
        assertFalse("https://" in report)
        assertFalse("共享登录" in report)
        checks.clear()
        assertTrue(checks.issues.value.isEmpty())
    }

    @Test fun videoDnsFiltersResolvedAddressesAtConnectionTime() {
        fun literal(ip: String) = InetAddress.getByName(ip)
        val restricted = listOf("0.0.0.0", "10.2.0.3", "100.64.1.1", "127.0.0.1", "169.254.1.1",
            "172.20.1.2", "192.0.2.1", "192.168.10.2", "198.19.1.2", "198.51.100.5",
            "203.0.113.5", "224.0.0.1", "240.0.0.1", "::1", "fe80::1").map(::literal)
        assertTrue(restricted.none(::publicV4))
        val public = literal("93.184.216.34")
        var answers = restricted + public
        val resolver = object : Dns {
            override fun lookup(hostname: String) = answers
        }
        val link = VideoLink.parse("https://example.com/a.mp4")!!
        val dns = VideoDns(link, resolver)
        assertEquals(listOf(public), dns.lookup(link.host))
        answers = restricted
        assertThrows(UnknownHostException::class.java) { dns.lookup(link.host) }
        assertThrows(UnknownHostException::class.java) { dns.lookup("other.example.com") }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun directMediaRangesKeepTheApprovedAddressAndRejectOtherPayloads() {
        val link = requireNotNull(VideoLink.parse("https://example.invalid/家庭.mp4?ticket=demo"))
        assertEquals(MEDIA_PLACEHOLDER, networkSource(link).mediaItem.localConfiguration?.uri.toString())
        val calls = mutableListOf<okhttp3.Request>()
        val sample = app.assets.open("demo/JingyuCast-Sync.mp4").use { it.readBytes() }
        val part = sample.copyOfRange(100, 2148)
        var type = "video/mp4"
        var status = 206
        val client = videoClient(link).newBuilder().addInterceptor { chain ->
            // Terminate in memory, after production URL selection but before any network access.
            val request = chain.request()
            calls.add(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(status).message("fixture")
                .header("Content-Type", type)
                .header("Location", "https://other.invalid/b.mp4")
                .header("Content-Range", "bytes 100-2147/${sample.size}")
                .body(part.toResponseBody()).build()
        }.build()
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        assertEquals(java.net.Proxy.NO_PROXY, client.proxy)
        val source = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(client).createDataSource()
        val data = DataSpec.Builder().setUri(MEDIA_PLACEHOLDER)
            .setPosition(100).setLength(part.size.toLong()).build()
        try {
            assertEquals(part.size.toLong(), source.open(data))
            val result = ByteArray(part.size)
            var offset = 0
            while (offset < result.size) {
                val n = source.read(result, offset, result.size - offset)
                assertTrue(n > 0)
                offset += n
            }
            assertArrayEquals(part, result)
        } finally { source.close() }
        assertEquals(link.raw, calls.single().url.toString())
        assertEquals("bytes=100-2147", calls.single().header("Range"))
        assertNull(calls.single().header("Cookie"))
        assertNull(calls.single().header("Authorization"))
        for (invalid in listOf("text/html", "application/vnd.apple.mpegurl", "application/dash+xml")) {
            type = invalid
            try { assertThrows(java.io.IOException::class.java) { source.open(data) } }
            finally { source.close() }
        }
        type = "video/mp4"
        status = 302
        try { assertThrows(java.io.IOException::class.java) { source.open(data) } }
        finally { source.close() }
        assertEquals(5, calls.size)
        assertTrue(calls.all { it.url.host == link.host })
    }

    private fun withReceiver(block: (AirPlayService, MutableStateFlow<ServerState>) -> Unit) {
        val prefs = app.getSharedPreferences(Prefs.NAME, 0)
        Prefs.AUTO_START.write(prefs, false)
        val receiver = Robolectric.buildService(AirPlayService::class.java).create()
        try {
            val service = receiver.get()
            val state = ReflectionHelpers.getField<MutableStateFlow<ServerState>>(service, "_serverState")
            block(service, state)
        } finally { receiver.destroy() }
    }

    @Test fun localPauseCannotReviveAnExplicitlyPausedReceiverOrInterruptAnActiveOne() = withReceiver { svc, state ->
        svc.hostVisible = true
        val token = requireNotNull(svc.suspendForLocal())
        assertNull(svc.suspendForLocal())
        svc.resumeAfterLocal(Any())
        assertNull(svc.suspendForLocal())
        svc.resumeAfterLocal(token)
        assertEquals(ServerState.STOPPED, state.value)
        state.value = ServerState.RUNNING
        svc.onConnectionInit()
        assertNull(svc.suspendForLocal())
        assertFalse(svc.setCompatibilityOnce(true))
        assertFalse(svc.compatibility.value)
        assertEquals(ServerState.RUNNING, state.value)
    }

    @Test fun compatibilityOverridesOnlyTheNextNegotiationAndLeavesQualityPreferencesAlone() = withReceiver { svc, _ ->
        val prefs = app.getSharedPreferences(Prefs.NAME, 0)
        Prefs.RESOLUTION.write(prefs, "1920x1080")
        Prefs.MAX_FPS.write(prefs, 60)
        Prefs.H265.write(prefs, Prefs.ON)
        Prefs.AUTO_QUALITY.write(prefs, true)
        fun request(): DecoderSelector.Request {
            val settings = ReflectionHelpers.callInstanceMethod<Any>(svc, "startSettings")
            return ReflectionHelpers.getField(settings, "decoder")
        }
        val regular = DecoderSelector.Request(1920, 1080, 60, true)
        assertEquals(regular, request())
        // Inspect what would be passed to JNI, without allocating a native receiver on this JVM.
        val flag = ReflectionHelpers.getField<MutableStateFlow<Boolean>>(svc, "trial")
        flag.value = true
        assertEquals(DecoderSelector.Request(1280, 720, 30, false), request())
        assertTrue(prefs[Prefs.AUTO_QUALITY])
        assertEquals(60, prefs[Prefs.MAX_FPS])
        assertEquals(Prefs.ON, prefs[Prefs.H265])
        svc.stopServer()
        assertFalse(svc.compatibility.value)
        assertEquals(regular, request())
    }

    @Test fun backgroundWindowStopsAnIdleReceiverAfterTheFirstExitOnly() = withReceiver { svc, state ->
        val main = shadowOf(Looper.getMainLooper())
        assertFalse(svc.setBackgroundWindow(30))
        svc.hostVisible = true
        state.value = ServerState.RUNNING
        assertTrue(svc.setBackgroundWindow(30))
        assertFalse(svc.keepInBackground)
        svc.hostVisible = false
        assertTrue(svc.keepInBackground)
        main.idleFor(Duration.ofMinutes(10))
        svc.hostVisible = true
        assertFalse(svc.keepInBackground)
        svc.hostVisible = false
        main.idleFor(Duration.ofMinutes(19))
        assertTrue(svc.keepInBackground)
        assertEquals(ServerState.RUNNING, state.value)
        main.idleFor(Duration.ofMinutes(1))
        assertEquals(0, svc.backgroundWindow.value.minutes)
        assertFalse(svc.keepInBackground)
        assertEquals(ServerState.STOPPED, state.value)
    }

    @Test fun expiryLeavesAnActiveSenderAndDoesNotPersistTheTemporaryWindow() = withReceiver { svc, state ->
        svc.hostVisible = true
        state.value = ServerState.RUNNING
        assertTrue(svc.setBackgroundWindow(30))
        svc.onConnectionInit()
        svc.hostVisible = false
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(31))
        assertFalse(svc.keepInBackground)
        assertEquals(ServerState.RUNNING, state.value)
        assertFalse(app.getSharedPreferences(Prefs.NAME, 0)[Prefs.RUN_IN_BACKGROUND])
    }
}
