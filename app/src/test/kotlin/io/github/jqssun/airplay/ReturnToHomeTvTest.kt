// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import androidx.lifecycle.Lifecycle
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.service.AirPlayService.ServerState
import java.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
class ReturnToHomeTvTest {
    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun withTv(
        seconds: Int? = 15, check: (ActivityController<MainActivity>, AirPlayService) -> Unit
    ) {
        val app: Application = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences(Prefs.NAME, 0)
        Prefs.AUTO_START.write(prefs, false)
        Prefs.RUN_IN_BACKGROUND.write(prefs, false)
        if (seconds != null) assertTrue(Prefs.RETURN_HOME_SECONDS.write(prefs, seconds))
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val receiver = Robolectric.buildService(AirPlayService::class.java).create()
        val service = receiver.get()
        // Skip JNI startup, but bind through MainActivity's own ServiceConnection so
        // its onStop sees the same receiver as the view model.
        ReflectionHelpers.getField<MutableStateFlow<ServerState>>(service, "_serverState").value = ServerState.RUNNING
        val intent = Intent(app, AirPlayService::class.java)
        shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(
            intent, ComponentName(app, AirPlayService::class.java), service.onBind(intent))
        val host = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            advance(250)
            assertTrue(service.hostVisible)
            check(host, service)
        } finally {
            val lifecycle = host.get().lifecycle
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) host.pause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) host.stop()
            host.destroy()
            receiver.destroy()
        }
    }

    private fun play(service: AirPlayService) {
        service.onConnectionInit()
        service.onAudioFormat(2, 352, false)
        advance(250)
        assertNotNull(service.casting.value)
    }

    private fun assertHomeOnce(tv: MainActivity) {
        val home = checkNotNull(shadowOf(tv).nextStartedActivity)
        assertEquals(Intent.ACTION_MAIN, home.action)
        assertTrue(home.hasCategory(Intent.CATEGORY_HOME))
        assertTrue(home.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        advance(2000)
        assertNull(shadowOf(tv).nextStartedActivity)
    }

    @Test fun onlyLastDisconnectStartsCountdownAndStopReleasesIdleReceiver() = withTv { host, service ->
        play(service)
        service.onConnectionInit()
        service.onConnectionDestroy()
        advance(16_000)
        assertEquals(1, service.connectionCount.value)
        assertNull(shadowOf(host.get()).nextStartedActivity)
        service.onConnectionDestroy()
        advance(14_000)
        assertNull(shadowOf(host.get()).nextStartedActivity)
        advance(2000)
        assertHomeOnce(host.get())
        assertEquals(ServerState.RUNNING, service.serverState.value)
        host.pause().stop()
        assertEquals(ServerState.STOPPED, service.serverState.value)
    }

    @Test fun temporaryReceptionStartsItsOwnWindowOnlyAfterGoingHome() = withTv(30) { host, service ->
        assertTrue(service.setBackgroundWindow(30))
        play(service)
        service.onConnectionDestroy()
        advance(29_000)
        assertNull(shadowOf(host.get()).nextStartedActivity)
        advance(2000)
        assertHomeOnce(host.get())
        assertFalse(service.keepInBackground)
        host.pause().stop()
        assertTrue(service.keepInBackground)
        assertEquals(ServerState.RUNNING, service.serverState.value)
    }

    @Test fun recreatingTheVisibleActivityDoesNotSpendTheBackgroundWindow() = withTv { host, service ->
        assertTrue(service.setBackgroundWindow(60))
        host.recreate()
        host.windowFocusChanged(true)
        advance(250)
        assertTrue(service.hostVisible)
        assertFalse(service.backgroundWindow.value.started)
        assertEquals(60, service.backgroundWindow.value.minutes)
        host.pause().stop()
        assertTrue(service.backgroundWindow.value.started)
        assertTrue(service.keepInBackground)
    }

    @Test fun remoteInputCancelsTheCountdownUntilAnotherCastEnds() = withTv { host, service ->
        play(service)
        service.onConnectionDestroy()
        advance(12_000)
        val tv = host.get()
        tv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
        tv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT))
        advance(17_000)
        assertNull(shadowOf(tv).nextStartedActivity)
        play(service)
        service.onConnectionDestroy()
        advance(16_000)
        assertHomeOnce(tv)
    }

    @Test fun reconnectionCancelsEvenWhenTheNewClientNeverPlays() = withTv { host, service ->
        play(service)
        service.onConnectionDestroy()
        advance(12_000)
        service.onConnectionInit()
        advance(4000)
        assertNull(shadowOf(host.get()).nextStartedActivity)
        service.onConnectionDestroy()
        advance(16_000)
        assertNull(shadowOf(host.get()).nextStartedActivity)
    }

    @Test fun mirrorEndWaitsForTheLastSocketAndBackCancelsOnlyThisExit() = withTv { host, service ->
        service.onConnectionInit()
        service.onMirrorRunning(true)
        service.onVideoSize(1280f, 720f, 1280f, 720f)
        service.onMirrorRunning(false)
        advance(16_000)
        assertNull(shadowOf(host.get()).nextStartedActivity)
        service.onConnectionDestroy()
        advance(14_000)
        assertNotNull(service.endedCast.value)
        host.get().onBackPressedDispatcher.onBackPressed()
        advance(2000)
        assertNull(service.endedCast.value)
        assertFalse(host.get().isFinishing)
        assertNull(shadowOf(host.get()).nextStartedActivity)
    }

    @Test fun losingFocusOrDisablingNeverReplaysAnOldCountdown() = withTv { host, service ->
        play(service)
        service.onConnectionDestroy()
        advance(12_000)
        host.windowFocusChanged(false)
        host.windowFocusChanged(true)
        advance(16_000)
        assertNull(shadowOf(host.get()).nextStartedActivity)
        play(service)
        service.onConnectionDestroy()
        advance(12_000)
        Prefs.RETURN_HOME_SECONDS.write(host.get().getSharedPreferences(Prefs.NAME, 0), 0)
        advance(5000)
        assertNull(shadowOf(host.get()).nextStartedActivity)
    }

    @Test fun pairingAndAnExpiredVideoRequestInvalidateThePreviousCountdown() = withTv { host, service ->
        play(service)
        service.onConnectionDestroy()
        advance(10_000)
        service.onDisplayPin("1234")
        service.answerPin(checkNotNull(service.prompt.value), false)
        advance(16_000)
        assertNull(shadowOf(host.get()).nextStartedActivity)
        play(service)
        service.onConnectionDestroy()
        advance(10_000)
        service.onVideoSessionPoll()
        advance(20_000)
        assertNull(shadowOf(host.get()).nextStartedActivity)
    }

    @Test fun startupAndConnectionWithoutMediaNeverScheduleHome() = withTv { host, service ->
        advance(16_000)
        assertNull(shadowOf(host.get()).nextStartedActivity)
        service.onConnectionInit()
        advance(250)
        service.onConnectionDestroy()
        advance(16_000)
        assertNull(shadowOf(host.get()).nextStartedActivity)
    }

    @Test fun stoppingTheReceiverDiscardsThePendingExit() = withTv { host, service ->
        play(service)
        service.onConnectionDestroy()
        advance(5000)
        assertNotNull(service.endedCast.value)
        service.stopServer()
        assertNull(service.endedCast.value)
        advance(16_000)
        assertNull(shadowOf(host.get()).nextStartedActivity)
    }

    @Test fun featureIsOffByDefaultEvenAfterARealCast() = withTv(seconds = null) { host, service ->
        play(service)
        service.onConnectionDestroy()
        advance(61_000)
        assertNull(shadowOf(host.get()).nextStartedActivity)
    }
}
