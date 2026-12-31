// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.service.AirPlayService.ServerState
import java.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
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
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class ScreenProtectionTvTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun settle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250))
        compose.waitForIdle()
    }

    // The window timeout uses the main looper. Compose controls the frame sampler.
    private fun skipSeconds(seconds: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))
        settle()
    }

    private fun withTv(check: (ActivityController<MainActivity>, AirPlayService) -> Unit) {
        val app: Application = RuntimeEnvironment.getApplication()
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val receiver = Robolectric.buildService(AirPlayService::class.java).create()
        val service = receiver.get()
        // Exercise the real activity, lifecycle and window without starting JNI.
        ReflectionHelpers.getField<MutableStateFlow<ServerState>>(service, "_serverState").value = ServerState.RUNNING
        val intent = Intent(app, AirPlayService::class.java)
        shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(
            intent, ComponentName(app, AirPlayService::class.java), service.onBind(intent))
        val host = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            settle()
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

    private val MainActivity.keepsScreenOn: Boolean
        get() = window.attributes.flags and FLAG_KEEP_SCREEN_ON != 0

    private fun AirPlayService.startMirror() {
        onMirrorRunning(true)
        onVideoSize(1280f, 720f, 1280f, 720f)
        settle()
    }

    @Test fun idleAndBareConnectionsNeverHoldTheWindow() = withTv { host, service ->
        val tv = host.get()
        assertFalse(tv.keepsScreenOn)
        service.onConnectionInit()
        settle()
        assertFalse(tv.keepsScreenOn)
        service.startMirror()
        assertTrue(tv.keepsScreenOn)
        service.onMirrorRunning(false)
        settle()
        assertEquals(1, service.connectionCount.value)
        assertFalse(tv.keepsScreenOn)
        service.startMirror()
        assertTrue(tv.keepsScreenOn)
        service.onConnectionDestroy()
        settle()
        assertFalse(tv.keepsScreenOn)
    }

    @Test fun stoppedWindowReleasesAndRechecksTheActiveSessionOnResume() = withTv { host, service ->
        val tv = host.get()
        service.onConnectionInit()
        service.startMirror()
        assertTrue(tv.keepsScreenOn)
        host.pause().stop()
        settle()
        assertFalse(tv.keepsScreenOn)
        assertNotNull(service.casting.value)
        host.restart().start().resume().visible().windowFocusChanged(true)
        settle()
        assertTrue(tv.keepsScreenOn)
    }

    @Test fun musicUsesItsOwnSettingAndKeepsItsOneMinuteDimMode() = withTv { host, service ->
        val tv = host.get()
        val prefs = tv.getSharedPreferences(Prefs.NAME, 0)
        Prefs.KEEP_SCREEN_ON.write(prefs, false)
        service.onConnectionInit()
        service.startMirror()
        assertFalse(tv.keepsScreenOn)
        service.onMirrorRunning(false)
        service.onAudioFormat(2, 352, false)
        settle()
        assertTrue(tv.keepsScreenOn)
        compose.mainClock.advanceTimeBy(65_000)
        skipSeconds(65)
        assertTrue(tv.keepsScreenOn)
        Prefs.KEEP_MUSIC_ON.write(prefs, false)
        settle()
        assertFalse(tv.keepsScreenOn)
        assertTrue(service.audioOnly.value)
    }

    @Test fun staticMirrorReleasesAfterFiveMinutesAndAFrameWakesIt() = withTv { host, service ->
        val tv = host.get()
        service.onConnectionInit()
        service.startMirror()
        skipSeconds(295)
        assertTrue(tv.keepsScreenOn)
        skipSeconds(10)
        assertFalse(tv.keepsScreenOn)
        ReflectionHelpers.setField(service.videoRenderer, "outputFrames", 1L)
        compose.mainClock.advanceTimeBy(2_000)
        settle()
        assertTrue(tv.keepsScreenOn)
    }

    @Test fun wakingTheScreenWithOkDoesNotUnmaskTheMirror() = withTv { host, service ->
        val tv = host.get()
        service.onConnectionInit()
        service.startMirror()
        service.togglePrivacy(checkNotNull(service.casting.value))
        settle()
        val maskedSession = checkNotNull(service.casting.value)
        assertTrue(maskedSession.hidden)
        assertTrue(tv.keepsScreenOn)
        skipSeconds(305)
        assertFalse(tv.keepsScreenOn)
        compose.onNodeWithText("画面保护中", substring = true).assertIsDisplayed()
        // Decoding continues underneath the privacy cover. No frame can wake that cover.
        ReflectionHelpers.setField(service.videoRenderer, "outputFrames", 1L)
        compose.mainClock.advanceTimeBy(2_000)
        settle()
        assertFalse(tv.keepsScreenOn)
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            assertTrue(tv.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_DPAD_CENTER)))
        }
        settle()
        assertTrue(tv.keepsScreenOn)
        compose.onNodeWithText("画面保护中", substring = true).assertDoesNotExist()
        compose.onNodeWithText("画面已遮挡，声音已静音").assertIsDisplayed()
        assertSame(maskedSession, service.casting.value)
    }

    @Test fun playbackKeysOnlyWakeTheProtectedWindow() = withTv { host, service ->
        val tv = host.get()
        service.onConnectionInit()
        service.startMirror()
        skipSeconds(305)
        compose.onNodeWithText("画面保护中", substring = true).assertIsDisplayed()
        val key = KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
        assertTrue(tv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key)))
        assertTrue(tv.dispatchKeyEvent(KeyEvent(0, 1, KeyEvent.ACTION_DOWN, key, 1)))
        assertTrue(tv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key)))
        settle()
        assertTrue(tv.keepsScreenOn)
        compose.onNodeWithText("画面保护中", substring = true).assertDoesNotExist()
    }

    @Test fun disablingStaticProtectionPreservesTheMirrorPreference() = withTv { host, service ->
        val tv = host.get()
        val prefs = tv.getSharedPreferences(Prefs.NAME, 0)
        Prefs.STATIC_SCREEN_MINUTES.write(prefs, 0)
        service.onConnectionInit()
        service.startMirror()
        assertTrue(tv.keepsScreenOn)
        skipSeconds(305)
        assertTrue(tv.keepsScreenOn)
        Prefs.KEEP_SCREEN_ON.write(prefs, false)
        settle()
        assertFalse(tv.keepsScreenOn)
    }
}
