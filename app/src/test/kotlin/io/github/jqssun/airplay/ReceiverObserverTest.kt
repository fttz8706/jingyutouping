// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import io.github.jqssun.airplay.discovery.Discovery
import io.github.jqssun.airplay.discovery.Publication
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.service.AirPlayService.ServerState
import io.github.jqssun.airplay.service.ReceiverStartup
import io.github.jqssun.airplay.service.VideoPlaybackInfo
import io.github.jqssun.airplay.viewmodel.MainViewModel
import java.time.Duration
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.util.ReflectionHelpers

// Simulate an older receiver finishing a blocking vendor call. The real startup job
// will stay queued even if the worker could otherwise finish before the first assertion.
internal fun withReceiverStartupBlocked(test: () -> Unit) {
    val startup = ReflectionHelpers.getStaticField<ReceiverStartup>(AirPlayService::class.java, "startup")
    val gate = ReflectionHelpers.getField<Mutex>(startup, "gate")
    assertTrue(gate.tryLock())
    try { test() } finally { gate.unlock() }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
class ReceiverObserverTest {
    private fun advance(ms: Long = 0L) =
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun activity() = run {
        val settings = RuntimeEnvironment.getApplication().getSharedPreferences(Prefs.NAME, 0)
        Prefs.AUTO_START.write(settings, false)
        Robolectric.buildActivity(MainActivity::class.java).setup()
    }

    @Config(sdk = [24, 34])
    @Test fun savedQualitySurvivesANewActivityAndViewModel() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences(Prefs.NAME, 0)
        val host = activity()
        val first = ViewModelProvider(host.get())[MainViewModel::class.java]
        try {
            assertSame(host.get().application, first.getApplication<android.app.Application>())
            val resolution = first.pref(Prefs.RESOLUTION)
            first.applyProfile("1280x720", 30, 4, Prefs.OFF)
            advance()
            assertEquals("1280x720", resolution.value)
            assertEquals("1280x720", Prefs.RESOLUTION.read(prefs))
            assertEquals(Prefs.OFF, Prefs.H265.read(prefs))
        } finally { host.pause().stop().destroy() }
        val reopened = activity()
        try {
            val second = ViewModelProvider(reopened.get())[MainViewModel::class.java]
            assertNotSame(first, second)
            assertSame(reopened.get().application, second.getApplication<android.app.Application>())
            assertEquals("1280x720", second.pref(Prefs.RESOLUTION).value)
            assertEquals(30, second.pref(Prefs.MAX_FPS).value)
            assertEquals(4, second.pref(Prefs.AUDIO_ADAPTIVE_STEP).value)
            assertEquals(Prefs.OFF, second.pref(Prefs.H265).value)
        } finally { reopened.pause().stop().destroy() }
    }

    @Test fun pendingVideoExpiresWithoutAnyOtherEventOrPeriodicUiPoll() {
        val host = activity()
        val client = Robolectric.buildService(AirPlayService::class.java).create()
        try {
            val model = ViewModelProvider(host.get())[MainViewModel::class.java]
            val svc = client.get()
            model.bindService(svc)
            advance()
            svc.onVideoSessionPoll()
            advance()
            assertTrue(model.videoSessionPending.value)
            advance(2300)
            svc.onVideoSessionPoll()
            advance(700)
            assertTrue(model.videoSessionPending.value)
            advance(2299)
            assertTrue(model.videoSessionPending.value)
            advance(1)
            assertFalse(model.videoSessionPending.value)
            svc.onConnectionInit()
            svc.onVideoSessionPoll()
            advance()
            assertTrue(model.videoSessionPending.value)
            svc.onVideoStop()
            advance()
            assertFalse(model.videoSessionPending.value)
            svc.onVideoSessionPoll()
            advance()
            assertFalse(model.videoSessionPending.value)
            svc.onConnectionDestroy()
            svc.onConnectionInit()
            svc.onVideoSessionPoll()
            advance()
            assertTrue(model.videoSessionPending.value)
            model.stopVideoPlayback()
            advance()
            assertFalse(model.videoSessionPending.value)
            svc.onConnectionDestroy()
            advance()
            assertFalse(model.videoSessionPending.value)
        } finally {
            host.pause().stop().destroy()
            client.destroy()
        }
    }

    @Test fun stopRebindAndResumeOnlyObserveTheVisibleReceiver() {
        val host = activity()
        val first = Robolectric.buildService(AirPlayService::class.java).create()
        val second = Robolectric.buildService(AirPlayService::class.java).create()
        try {
            val model = ViewModelProvider(host.get())[MainViewModel::class.java]
            model.bindService(first.get())
            advance(50)
            host.pause().stop()
            first.get().onDisplayPin("1234")
            advance(600)
            assertNull(model.pin.value)
            host.restart().start().resume().visible()
            advance()
            assertEquals("1234", model.pin.value?.digits)
            model.bindService(second.get())
            first.get().onDisplayPin("5678")
            first.get().onVideoSessionPoll()
            advance(200)
            assertNull(model.pin.value)
            assertFalse(model.videoSessionPending.value)
            second.get().onConnectionInit()
            second.get().onAudioFormat(2, 352, false)
            advance()
            assertTrue(model.audioOnly.value)
            second.get().onConnectionDestroy()
            advance()
            assertFalse(model.audioOnly.value)
            assertEquals(1, model.recentReports.value.size)
            model.clearReports()
            advance()
            assertTrue(model.recentReports.value.isEmpty())
            model.unbindService()
            second.get().onDisplayPin("9000")
            advance(3000)
            assertNull(model.pin.value)
            assertEquals(ServerState.STOPPED, model.serverState.value)
        } finally {
            host.pause().stop().destroy()
            second.destroy()
            first.destroy()
        }
    }

    @Test fun homeOnlyOpensPictureInPictureForVisibleVideo() {
        val host = activity()
        val client = Robolectric.buildService(AirPlayService::class.java).create()
        val svc = client.get()
        val model = ViewModelProvider(host.get())[MainViewModel::class.java]
        fun ready(): Boolean {
            advance()
            return ReflectionHelpers.callInstanceMethod(host.get(), "_shouldAutoPip")
        }
        try {
            model.bindService(svc)
            val state = ReflectionHelpers.getField<MutableStateFlow<ServerState>>(svc, "_serverState")
            state.value = ServerState.RUNNING
            svc.onConnectionInit()
            assertFalse(ready())
            svc.onDisplayPin("1234")
            assertFalse(ready())
            svc.onAudioFormat(2, 352, false)
            assertFalse(ready())
            svc.onMirrorRunning(true)
            svc.onVideoSize(1280f, 720f, 1280f, 720f)
            assertTrue(ready())
            model.togglePrivacy(checkNotNull(model.casting.value))
            assertFalse(ready())
            model.togglePrivacy(checkNotNull(model.casting.value))
            assertTrue(ready())
            svc.onMirrorRunning(false)
            assertFalse(ready())
            val active = ReflectionHelpers.getField<MutableStateFlow<Boolean>>(svc, "_videoPlaybackActive")
            active.value = true
            assertTrue(ready())
            svc.onConnectionDestroy()
            assertFalse(ready())
        } finally {
            host.pause().stop().destroy()
            client.destroy()
        }
    }

    @Test fun pausedVideoReconcilesAndReplacementCancelsOldActions() {
        val host = activity()
        val client = Robolectric.buildService(AirPlayService::class.java).create()
        try {
            val model = ViewModelProvider(host.get())[MainViewModel::class.java]
            val svc = client.get()
            val active = ReflectionHelpers.getField<MutableStateFlow<Boolean>>(svc, "_videoPlaybackActive")
            val seq = ReflectionHelpers.getField<MutableStateFlow<Long>>(svc, "_videoPlaySeq")
            val info = ReflectionHelpers.getField<MutableStateFlow<VideoPlaybackInfo>>(svc, "_videoPlaybackInfo")
            model.bindService(svc)
            active.value = true
            seq.value++
            info.value = VideoPlaybackInfo(1_000, 90_000, playing = false)
            advance(50)
            assertFalse(model.videoPlaying.value)
            model.setVideoPlaying(true)
            model.setVideoSpeed(2f)
            advance(699)
            assertTrue(model.videoPlaying.value)
            assertEquals(2f, model.videoSpeed.value, 0f)
            advance(1)
            assertFalse(model.videoPlaying.value)
            assertEquals(1f, model.videoSpeed.value, 0f)
            model.setVideoSkipSilence(true)
            model.startVideoScrub()
            model.scrubVideoTo(75_000)
            model.endVideoScrub()
            assertEquals(75_000L, model.videoScrubPositionMs.value)
            seq.value++
            info.value = VideoPlaybackInfo(100, 3000, playing = true)
            advance()
            assertNull(model.videoScrubPositionMs.value)
            assertFalse(model.videoSkipSilence.value)
            assertEquals(100L, model.videoPositionMs.value)
            advance(3_001)
            assertTrue(model.videoPlaying.value)
            active.value = false
            advance()
            assertEquals(0L, model.videoDurationMs.value)
        } finally {
            host.pause().stop().destroy()
            client.destroy()
        }
    }

    @Test fun pausedMusicPreservesElapsedPositionAndDropsDisconnectedArtwork() {
        val client = Robolectric.buildService(AirPlayService::class.java).create()
        val svc = client.get()
        try {
            svc.onConnectionInit()
            svc.onAudioFormat(2, 352, false)
            advance(100)
            svc.onProgress(0, 44100, 441000)
            advance(1500)
            val before = svc.currentPositionMs()
            assertTrue(before in 2490L..2510L)
            svc.onAudioTeardown()
            advance(1000)
            assertEquals(before, svc.currentPositionMs())
            repeat(50) { svc.onCoverArt(byteArrayOf(1, 2, 3, 4)) }
            svc.onConnectionDestroy()
            svc.onConnectionInit()
            advance(1500)
            assertNull(svc.trackInfo.value.coverArt)
            assertEquals(0L, svc.currentPositionMs())
        } finally { client.destroy() }
    }

    @Test fun idleReceiverReleasesCpuWhenTheLastSenderLeaves() {
        val controller = Robolectric.buildService(AirPlayService::class.java).create()
        val service = controller.get()
        val state = ReflectionHelpers.getField<MutableStateFlow<ServerState>>(service, "_serverState")
        val prefs = service.getSharedPreferences(Prefs.NAME, 0)
        try {
            service.hostVisible = true
            Prefs.RUN_IN_BACKGROUND.write(prefs, false)
            ShadowPowerManager.clearWakeLocks()
            state.value = ServerState.RUNNING
            advance(60_000)
            assertNull(ShadowPowerManager.getLatestWakeLock())
            service.onConnectionInit()
            advance()
            val lock = checkNotNull(ShadowPowerManager.getLatestWakeLock())
            assertTrue(lock.isHeld)
            assertFalse(shadowOf(lock).isReferenceCounted)
            service.onConnectionInit()
            advance()
            service.onConnectionDestroy()
            advance()
            assertTrue(lock.isHeld)
            assertSame(lock, ShadowPowerManager.getLatestWakeLock())
            assertEquals(1, shadowOf(lock).timesHeld)
            service.onConnectionDestroy()
            advance()
            assertFalse(lock.isHeld)
            advance(16 * 60_000L)
            assertEquals(1, shadowOf(lock).timesHeld)
            assertEquals(ServerState.RUNNING, service.serverState.value)
        } finally { controller.destroy() }
    }

    @Test fun backgroundCpuProtectionRenewsOnlyWhileNeeded() {
        val controller = Robolectric.buildService(AirPlayService::class.java).create()
        val service = controller.get()
        val prefs = service.getSharedPreferences(Prefs.NAME, 0)
        val state = ReflectionHelpers.getField<MutableStateFlow<ServerState>>(service, "_serverState")
        ShadowPowerManager.clearWakeLocks()
        try {
            Prefs.RUN_IN_BACKGROUND.write(prefs, true)
            state.value = ServerState.STARTING
            advance()
            assertNull(ShadowPowerManager.getLatestWakeLock())
            state.value = ServerState.RUNNING
            advance()
            val first = checkNotNull(ShadowPowerManager.getLatestWakeLock())
            assertTrue(first.isHeld)
            advance(21 * 60_000L)
            assertSame(first, ShadowPowerManager.getLatestWakeLock())
            assertEquals(3, shadowOf(first).timesHeld)
            assertTrue(first.isHeld)
            Prefs.RUN_IN_BACKGROUND.write(prefs, false)
            advance()
            assertFalse(first.isHeld)
            Prefs.RUN_IN_BACKGROUND.write(prefs, true)
            advance()
            val next = checkNotNull(ShadowPowerManager.getLatestWakeLock())
            assertNotSame(first, next)
            assertTrue(next.isHeld)
            service.stopServer()
            advance()
            assertFalse(next.isHeld)
            state.value = ServerState.RUNNING
            advance()
            assertTrue(checkNotNull(ShadowPowerManager.getLatestWakeLock()).isHeld)
        } finally { controller.destroy() }
        advance()
        assertFalse(checkNotNull(ShadowPowerManager.getLatestWakeLock()).isHeld)
    }

    @Test fun stoppingClearsBothPublicationsAndPairingBeforeRestart() {
        val client = Robolectric.buildService(AirPlayService::class.java).create()
        val svc = client.get()
        try {
            svc.discovery.value = Discovery(Publication("电视"), Publication("音乐"))
            svc.onDisplayPin("2345")
            assertTrue(svc.discovery.value.ready)
            assertNotNull(svc.prompt.value)
            svc.stopServer()
            assertEquals(Discovery(), svc.discovery.value)
            assertNull(svc.prompt.value)
            advance(4_000)
            assertEquals(ServerState.STOPPED, svc.serverState.value)
        } finally { client.destroy() }
    }

    @Test fun settingsDebounceOnlyAffectsTheReceiverThatWasRunningAtTheChange() {
        val controller = Robolectric.buildService(AirPlayService::class.java).create()
        val svc = controller.get()
        val prefs = svc.getSharedPreferences(Prefs.NAME, 0)
        val state = ReflectionHelpers.getField<MutableStateFlow<ServerState>>(svc, "_serverState")
        fun pending() = ReflectionHelpers.getField<Boolean>(svc, "pendingSettings")
        fun started() {
            ReflectionHelpers.setField(svc, "startupJob", Job().apply { complete() })
            state.value = ServerState.RUNNING
        }
        try {
            advance()
            Prefs.SERVER_NAME.write(prefs, "客厅")
            advance(100)
            started()
            svc.onConnectionInit()
            advance(600)
            assertFalse("initial settings already applied", pending())
            Prefs.SERVER_NAME.write(prefs, "客厅二")
            advance(100)
            started()
            advance(600)
            assertFalse("delayed restart crossed an explicit restart", pending())
            Prefs.SERVER_NAME.write(prefs, "客厅三")
            advance(400)
            assertFalse(pending())
            advance(100)
            assertTrue("current session must defer its restart until idle", pending())
            svc.stopServer()
            assertFalse(pending())
        } finally { controller.destroy() }
    }

    @Test fun unavailableAndroidLibraryReportsAnErrorAndAllowsRetry() = runBlocking {
        // Local JVM tests cannot load the Android receiver. The first attempt may fail
        // with UnsatisfiedLinkError and later attempts with NoClassDefFoundError.
        val controller = Robolectric.buildService(AirPlayService::class.java).create()
        val svc = controller.get()
        try {
            repeat(2) {
                svc.startServer()
                withTimeout(60_000L) {
                    while (svc.serverState.value == ServerState.STARTING) {
                        advance()
                        delay(5)
                    }
                }
                assertEquals(ServerState.ERROR, svc.serverState.value)
                assertTrue(svc.startupIssue.value.orEmpty().contains("无法加载接收组件"))
                assertEquals(0L, ReflectionHelpers.getField<Long>(svc, "nativeHandle"))
                assertNull(ReflectionHelpers.getField<Job?>(svc, "startupJob"))
            }
            withReceiverStartupBlocked {
                svc.startServer()
                assertEquals(ServerState.STARTING, svc.serverState.value)
                assertNull(svc.startupIssue.value)
                svc.stopServer()
            }
            advance(1_000)
            assertEquals(ServerState.STOPPED, svc.serverState.value)
            assertNull(svc.startupIssue.value)
        } finally { controller.destroy() }
    }

    @Test fun repeatedStartIsIdempotentAndPauseInvalidatesPendingWork() {
        val controller = Robolectric.buildService(AirPlayService::class.java).create()
        val svc = controller.get()
        try {
            withReceiverStartupBlocked {
                repeat(10) {
                    svc.startServer()
                    val first = ReflectionHelpers.getField<Job>(svc, "startupJob")
                    advance(20)
                    svc.startServer()
                    assertSame(first, ReflectionHelpers.getField<Job>(svc, "startupJob"))
                    assertTrue(first.isActive)
                    assertEquals(ServerState.STARTING, svc.serverState.value)
                    svc.stopServer()
                    assertTrue(first.isCancelled)
                    advance(20)
                    assertEquals(ServerState.STOPPED, svc.serverState.value)
                    assertNull(svc.startupIssue.value)
                    assertEquals(0L, ReflectionHelpers.getField<Long>(svc, "nativeHandle"))
                }
            }
            advance(1_000)
            assertEquals(ServerState.STOPPED, svc.serverState.value)
            assertNull(svc.startupIssue.value)
            assertEquals(0L, ReflectionHelpers.getField<Long>(svc, "nativeHandle"))
        } finally { controller.destroy() }
    }
}
