// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import android.os.Looper
import android.os.SystemClock
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.service.AirPlayService.ServerState
import io.github.jqssun.airplay.service.BackgroundWindow
import java.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackgroundWindowTest {
    private fun advance(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun withReceiver(check: (AirPlayService) -> Unit) {
        val receiver = Robolectric.buildService(AirPlayService::class.java).create()
        val service = receiver.get()
        val prefs = service.getSharedPreferences(Prefs.NAME, 0)
        Prefs.RUN_IN_BACKGROUND.write(prefs, false)
        try {
            service.hostVisible = true
            // Exercise the real lifecycle, timers and wake locks without starting JNI.
            ReflectionHelpers.getField<MutableStateFlow<ServerState>>(service, "_serverState").value = ServerState.RUNNING
            advance()
            assertEquals(BackgroundWindow(), service.backgroundWindow.value)
            check(service)
            assertFalse(prefs[Prefs.RUN_IN_BACKGROUND])
        } finally {
            receiver.destroy()
            advance()
        }
    }

    @Test fun allDurationsBeginOnFirstExitAndStopTheIdleReceiverAtTheDeadline() {
        for (minutes in listOf(15, 30, 60, 120)) withReceiver { svc ->
            assertTrue(svc.setBackgroundWindow(minutes))
            advance(121 * 60_000L)
            assertEquals(BackgroundWindow(minutes), svc.backgroundWindow.value)
            assertFalse(svc.keepInBackground)
            val duration = minutes * 60_000L
            val deadline = SystemClock.elapsedRealtime() + duration
            svc.hostVisible = false
            assertEquals(deadline, svc.backgroundWindow.value.deadlineMs)
            advance(duration - 1)
            assertTrue(svc.keepInBackground)
            assertEquals(ServerState.RUNNING, svc.serverState.value)
            advance(1)
            assertEquals(BackgroundWindow(), svc.backgroundWindow.value)
            assertFalse(svc.keepInBackground)
            assertEquals(ServerState.STOPPED, svc.serverState.value)
        }
    }

    @Test fun invalidOrRepeatedChoicesAndReentryCannotExtendTheOriginalDeadline() = withReceiver { svc ->
        assertTrue(svc.setBackgroundWindow(120))
        assertTrue(svc.setBackgroundWindow(15))
        for (minutes in listOf(-1, 1, 45, 121, Int.MAX_VALUE)) assertFalse(svc.setBackgroundWindow(minutes))
        assertEquals(15, svc.backgroundWindow.value.minutes)
        svc.hostVisible = false
        val first = svc.backgroundWindow.value
        assertFalse(svc.setBackgroundWindow(60))
        advance(5 * 60_000L)
        svc.hostVisible = true
        advance(8 * 60_000L)
        assertTrue(svc.setBackgroundWindow(15))
        assertFalse(svc.setBackgroundWindow(120))
        svc.hostVisible = false
        svc.hostVisible = false
        assertEquals(first, svc.backgroundWindow.value)
        advance(2 * 60_000L)
        assertEquals(ServerState.STOPPED, svc.serverState.value)
    }

    @Test fun expiryWhileVisibleKeepsForegroundReceptionAndReleasesTheTemporaryWakeLock() = withReceiver { svc ->
        ShadowPowerManager.clearWakeLocks()
        assertTrue(svc.setBackgroundWindow(60))
        svc.hostVisible = false
        advance(21 * 60_000L)
        val lock = checkNotNull(ShadowPowerManager.getLatestWakeLock())
        assertTrue(lock.isHeld)
        assertEquals(3, shadowOf(lock).timesHeld)
        svc.hostVisible = true
        advance()
        assertFalse(lock.isHeld)
        advance(39 * 60_000L)
        assertEquals(BackgroundWindow(), svc.backgroundWindow.value)
        assertEquals(ServerState.RUNNING, svc.serverState.value)
        assertFalse(svc.keepInBackground)
    }

    @Test fun suspendedTimerIsRecheckedAgainstElapsedTimeOnWake() = withReceiver { svc ->
        assertTrue(svc.setBackgroundWindow(15))
        svc.hostVisible = false
        ShadowSystemClock.simulateDeepSleep(Duration.ofMinutes(16))
        svc.hostVisible = true
        assertEquals(BackgroundWindow(), svc.backgroundWindow.value)
        assertEquals(ServerState.RUNNING, svc.serverState.value)
        svc.hostVisible = false
        assertFalse(svc.keepInBackground)
    }

    @Test fun cancelledTimerCannotStopAReplacementWindow() = withReceiver { svc ->
        assertTrue(svc.setBackgroundWindow(15))
        svc.hostVisible = false
        advance(14 * 60_000L)
        svc.hostVisible = true
        assertTrue(svc.setBackgroundWindow(0))
        assertTrue(svc.setBackgroundWindow(120))
        svc.hostVisible = false
        advance(2 * 60_000L)
        assertTrue(svc.keepInBackground)
        assertEquals(120, svc.backgroundWindow.value.minutes)
        assertEquals(ServerState.RUNNING, svc.serverState.value)
        assertTrue(svc.setBackgroundWindow(0))
        assertEquals(BackgroundWindow(), svc.backgroundWindow.value)
        assertEquals(ServerState.STOPPED, svc.serverState.value)
    }

    @Test fun cancellationAndExpiryWaitForTheLastSenderBeforeStopping() {
        for (cancel in listOf(true, false)) withReceiver { svc ->
            assertTrue(svc.setBackgroundWindow(15))
            svc.hostVisible = false
            advance(15 * 60_000L - 500)
            svc.hostVisible = true
            svc.onConnectionInit()
            svc.onConnectionInit()
            svc.onMirrorRunning(true)
            svc.onVideoSize(1280f, 720f, 1280f, 720f)
            val session = checkNotNull(svc.casting.value)
            svc.hostVisible = false
            if (cancel) assertTrue(svc.setBackgroundWindow(0)) else advance(500)
            assertFalse(svc.keepInBackground)
            assertSame(session, svc.casting.value)
            svc.onConnectionDestroy()
            advance(3_000)
            assertEquals(1, svc.connectionCount.value)
            assertEquals(ServerState.RUNNING, svc.serverState.value)
            svc.onConnectionDestroy()
            advance(2_999)
            assertEquals(ServerState.RUNNING, svc.serverState.value)
            advance(1)
            assertEquals(ServerState.STOPPED, svc.serverState.value)
        }
    }

    @Test fun explicitStopClearsTheWindowAndDoesNotPersistItAcrossServices() {
        withReceiver { svc ->
            assertTrue(svc.setBackgroundWindow(120))
            svc.hostVisible = false
            svc.stopServer()
            assertEquals(BackgroundWindow(), svc.backgroundWindow.value)
            assertFalse(svc.keepInBackground)
            assertFalse(svc.setBackgroundWindow(30))
        }
        withReceiver { svc ->
            svc.hostVisible = false
            assertFalse(svc.keepInBackground)
            assertFalse(svc.setBackgroundWindow(30))
        }
    }
}
