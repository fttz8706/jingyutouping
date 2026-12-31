// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.jqssun.airplay.renderer.*
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.service.AirPlayService.ServerState
import io.github.jqssun.airplay.service.readAudioConfig
import io.github.jqssun.airplay.viewmodel.MainViewModel
import java.time.Duration
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MirrorPresetTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences(Prefs.NAME, 0)
    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun withReceiver(check: (MainViewModel, AirPlayService) -> Unit) {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        // As in MainActivity, avoid a factory caching a previous test application's preferences.
        val factory = viewModelFactory { initializer { MainViewModel(host.get().application) } }
        val vm = ViewModelProvider(host.get(), factory)[MainViewModel::class.java]
        assertSame(app, vm.getApplication<Application>())
        val receiver = Robolectric.buildService(AirPlayService::class.java).create()
        try {
            receiver.get().hostVisible = true
            vm.bindService(receiver.get())
            advance(10)
            check(vm, receiver.get())
        } finally {
            vm.unbindService()
            receiver.destroy()
            host.pause().stop().destroy()
        }
    }

    private fun decoder(service: AirPlayService): DecoderSelector.Request {
        val settings = ReflectionHelpers.callInstanceMethod<Any>(service, "startSettings")
        return ReflectionHelpers.getField(settings, "decoder")
    }

    @Test fun missingOrUnknownChoiceUsesTheExistingManualSettings() {
        Prefs.RESOLUTION.write(prefs, "1600x900")
        Prefs.MAX_FPS.write(prefs, 25)
        Prefs.H265.write(prefs, Prefs.ON)
        val manual = MirrorSettings("1600x900", 25, Prefs.ON, true, false)
        assertEquals(manual, prefs.mirrorSettings())
        assertTrue(Prefs.MIRROR_PRESET.restart)
        assertFalse(Prefs.MIRROR_PRESET.write(prefs, "unknown"))
        prefs.edit().putString(Prefs.MIRROR_PRESET.key, "retired").apply()
        assertNull(prefs.mirrorPreset)
        assertEquals(manual, prefs.mirrorSettings())
    }

    @Test fun movieCanStepDownButOfficeAndGameKeepTheirCeilings() = withReceiver { vm, svc ->
        for ((mode, expected) in listOf(
            MirrorPreset.MOVIE to MirrorSettings("1920x1080", 30, Prefs.AUTO, true, true),
            MirrorPreset.OFFICE to MirrorSettings("1920x1080", 30, Prefs.AUTO, true, false),
            MirrorPreset.GAME to MirrorSettings("1920x1080", 60, Prefs.AUTO, false, false)
        )) {
            assertTrue(vm.selectMirrorPreset(mode))
            assertEquals(expected, prefs.mirrorSettings())
            assertEquals(DecoderSelector.Request(1920, 1080, expected.fps, null), decoder(svc))
            advance(600)
            assertEquals(expected.protect, svc.videoRenderer.protect)
            assertEquals(if (mode == MirrorPreset.GAME) 90 else 95, svc.audioRenderer.config.percentilePct)
            assertFalse(svc.audioRenderer.config.lowLatency)
        }
    }

    @Test fun switchesAndRestoreLeaveAllManualValuesIncludingCalibrationIntact() = withReceiver { vm, svc ->
        vm.applyProfile("1280x720", 30, 4, Prefs.OFF)
        vm.set(Prefs.AUDIO_AUTO_BUFFER, false)
        vm.set(Prefs.AUDIO_CUSHION_MS, 85)
        vm.set(Prefs.AUDIO_LATENCY_MS, 325)
        vm.set(Prefs.MIRROR_PROTECT, false)
        vm.set(Prefs.AUTO_QUALITY, true)
        val before = prefs.all
        val manual = prefs.mirrorSettings()
        for (mode in listOf(MirrorPreset.GAME, MirrorPreset.OFFICE, MirrorPreset.MOVIE)) {
            assertTrue(vm.selectMirrorPreset(mode))
            assertEquals(0, readAudioConfig(prefs).cushionMs)
            assertEquals(before, prefs.all - Prefs.MIRROR_PRESET.key)
        }
        assertTrue(vm.selectMirrorPreset(null))
        advance(600)
        assertEquals(manual, prefs.mirrorSettings())
        assertEquals(85, svc.audioRenderer.config.cushionMs)
        assertEquals(99, svc.audioRenderer.config.percentilePct)
        assertFalse(svc.videoRenderer.protect)
        assertEquals(325, prefs[Prefs.AUDIO_LATENCY_MS])
        assertEquals(DecoderSelector.Request(1280, 720, 30, false), decoder(svc))
    }

    @Test fun trialWinsOnlyForNegotiationAndRestartLoadsTheLatestChoice() {
        withReceiver { vm, svc ->
            assertTrue(vm.selectMirrorPreset(MirrorPreset.MOVIE))
            val trial = ReflectionHelpers.getField<MutableStateFlow<Boolean>>(svc, "trial")
            trial.value = true
            assertFalse(prefs.mirrorSettings(compatibility = true).automatic)
            assertTrue(vm.selectMirrorPreset(MirrorPreset.GAME))
            assertEquals(DecoderSelector.Request(1280, 720, 30, false), decoder(svc))
            assertEquals(90, readAudioConfig(prefs).percentilePct)
            assertTrue(svc.compatibility.value)
            svc.stopServer()
            assertFalse(svc.compatibility.value)
        }
        withReceiver { vm, svc ->
            assertEquals("game", vm.pref(Prefs.MIRROR_PRESET).value)
            assertEquals(DecoderSelector.Request(1920, 1080, 60, null), decoder(svc))
            advance(600)
            assertFalse(svc.videoRenderer.protect)
            assertEquals(90, svc.audioRenderer.config.percentilePct)
        }
    }

    private fun running(svc: AirPlayService) {
        // Exercise the real preference observer without starting the native receiver.
        ReflectionHelpers.setField(svc, "startupJob", Job().apply { complete() })
        ReflectionHelpers.getField<MutableStateFlow<ServerState>>(svc, "_serverState").value = ServerState.RUNNING
    }

    private fun pending(svc: AirPlayService) = ReflectionHelpers.getField<Boolean>(svc, "pendingSettings")

    @Test fun requestsArrivingDuringTheRestartDelayAreNotDismissed() = withReceiver { vm, svc ->
        running(svc)
        assertTrue(vm.selectMirrorPreset(MirrorPreset.MOVIE))
        advance(200)
        svc.onDisplayPin("1234")
        val pin = checkNotNull(svc.prompt.value)
        advance(400)
        assertSame(pin, svc.prompt.value)
        assertTrue(pending(svc))
        assertEquals(ServerState.RUNNING, svc.serverState.value)
        svc.answerPin(pin, false)
        svc.onVideoSessionPoll()
        advance(2_000)
        svc.onVideoSessionPoll()
        advance(1_500)
        assertTrue(svc.videoSessionPending())
        assertTrue(pending(svc))
        assertEquals(ServerState.RUNNING, svc.serverState.value)
        svc.stopServer()
        advance(4_000)
        assertFalse(pending(svc))
        assertEquals(ServerState.STOPPED, svc.serverState.value)
    }

    @Test fun comingBackBeforeBackgroundStopRestoresThePresetAfterATrial() = withReceiver { vm, svc ->
        assertTrue(vm.selectMirrorPreset(MirrorPreset.GAME))
        advance(600)
        running(svc)
        ReflectionHelpers.getField<MutableStateFlow<Boolean>>(svc, "trial").value = true
        svc.onConnectionInit()
        svc.onMirrorRunning(true)
        svc.onVideoSize(1280f, 720f, 1280f, 720f)
        svc.hostVisible = false
        svc.onConnectionDestroy()
        advance(100)
        assertFalse(svc.compatibility.value)
        assertTrue(pending(svc))
        assertEquals(ServerState.RUNNING, svc.serverState.value)
        // Queue the restart without leaving a native startup worker in the next test.
        withReceiverStartupBlocked {
            svc.hostVisible = true
            advance(50)
            assertFalse(pending(svc))
            assertEquals(ServerState.STARTING, svc.serverState.value)
            assertEquals(DecoderSelector.Request(1920, 1080, 60, null), decoder(svc))
            svc.stopServer()
        }
    }

    @Test fun busyReceiverRejectsSwitchAndRestoreUntilItIsIdle() = withReceiver { vm, svc ->
        assertTrue(vm.selectMirrorPreset(MirrorPreset.OFFICE))
        fun blocked() {
            assertFalse(vm.selectMirrorPreset(null))
            assertFalse(vm.selectMirrorPreset(MirrorPreset.GAME))
            assertEquals(MirrorPreset.OFFICE, prefs.mirrorPreset)
        }
        val local = checkNotNull(svc.suspendForLocal())
        blocked()
        svc.resumeAfterLocal(local)
        svc.onDisplayPin("1234")
        blocked()
        svc.answerPin(checkNotNull(svc.prompt.value), false)
        svc.onVideoSessionPoll()
        blocked()
        svc.onVideoStop()
        svc.onConnectionInit()
        blocked()
        svc.onMirrorRunning(true)
        svc.onVideoSize(1280f, 720f, 1280f, 720f)
        val session = checkNotNull(svc.casting.value)
        session.adjustment.nudge(true)
        blocked()
        assertSame(session, svc.casting.value)
        assertEquals(20, session.adjustment.delayMs.value)
        svc.onConnectionDestroy()
        assertTrue(vm.selectMirrorPreset(null))
    }
}
