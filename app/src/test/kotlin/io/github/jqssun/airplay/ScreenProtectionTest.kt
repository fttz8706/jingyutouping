// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import android.os.Looper
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.Player
import io.github.jqssun.airplay.ui.*
import io.github.jqssun.airplay.viewmodel.MainViewModel
import java.lang.reflect.Proxy
import java.time.Duration
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class ScreenProtectionTest {
    @get:Rule val compose = createEmptyComposeRule()

    // Waiting for a Compose frame also advances time. Use the looper alone at exact boundaries.
    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun render() {
        compose.waitForIdle()
        advance(250)
        compose.waitForIdle()
    }

    private fun withWindow(check: ComponentActivity.(ScreenProtection) -> Unit) {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val tv = host.get()
        val screen = ScreenProtection(ViewModelProvider(tv)[MainViewModel::class.java], tv.window, tv.onBackPressedDispatcher)
        screen.foreground = true
        try {
            tv.check(screen)
        } finally {
            screen.foreground = false
            host.pause().stop().destroy()
        }
    }

    private val ComponentActivity.held get() = window.attributes.flags and FLAG_KEEP_SCREEN_ON != 0

    @Test fun replacingTheOwnerDiscardsItsTimeoutAndLateDisposal() = withWindow { screen ->
        val first = Any()
        val next = Any()
        screen.update(first, true, 5, null, false)
        advance(299_999)
        assertTrue(held)
        screen.update(next, true, 10, null, false)
        screen.leave(first)
        advance(599_999)
        assertTrue(held)
        assertFalse(screen.covered)
        advance(1)
        assertFalse(held)
        assertTrue(screen.covered)
        onBackPressedDispatcher.onBackPressed()
        assertFalse(isFinishing)
        assertTrue(held)
        assertFalse(screen.covered)
        screen.leave(next)
        assertFalse(held)
        advance(600_000)
        assertFalse(screen.covered)
    }

    @Test fun existingWindowFlagSurvivesProtectionAndExit() = withWindow { screen ->
        window.addFlags(FLAG_KEEP_SCREEN_ON)
        val token = Any()
        screen.update(token, true, 5, null, false)
        advance(300_000)
        assertTrue(screen.covered)
        assertTrue(held)
        screen.leave(token)
        assertTrue(held)
        assertFalse(screen.covered)
    }

    @Test fun changingSlidesAndInputRestartTheTimerButTheSamePhotoDoesNot() = withWindow { screen ->
        var slide by mutableIntStateOf(1)
        setContent {
            CompositionLocalProvider(LocalScreenProtection provides screen) {
                ScreenOn(ScreenScene.PHOTOS, content = slide)
            }
        }
        render()
        assertTrue(held)
        advance(290_000)
        slide++
        render()
        advance(290_000)
        assertTrue(held)
        assertFalse(screen.interact())
        advance(299_999)
        assertTrue(held)
        advance(1)
        assertTrue(screen.covered)
        assertFalse(held)
        slide++
        render()
        assertTrue(held)
        assertFalse(screen.covered)
        screen.vm.set(Prefs.KEEP_PHOTOS_ON, false)
        render()
        assertFalse(held)
    }

    @Test fun musicCoverReleasesTheFlagWithoutRequiringTwoWakePresses() = withWindow { screen ->
        val token = Any()
        screen.update(token, true, 5, null, false)
        advance(60_000)
        screen.update(token, true, 5, null, true)
        assertTrue(held)
        advance(240_000)
        assertFalse(held)
        assertFalse(screen.covered)
        // A gesture or system Back can leave the music cover without a physical key.
        screen.update(token, true, 5, null, false)
        assertTrue(held)
        advance(300_000)
        assertTrue(screen.covered)
        assertTrue(screen.interact())
        assertTrue(held)
    }

    @Test fun playingVideoStaysVisibleAndPausingDoesNotChangePlayback() = withWindow { screen ->
        var listener: Player.Listener? = null
        // The screen policy may observe playback but must never play, pause or seek.
        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { p, method, args ->
            when (method.name) {
                "isPlaying" -> true
                "addListener" -> { listener = args!!.single() as Player.Listener; null }
                "removeListener" -> { assertSame(listener, args!!.single()); listener = null; null }
                "equals" -> p === args!!.single()
                "hashCode" -> System.identityHashCode(p)
                else -> error("Unexpected player call: ${method.name}")
            }
        } as Player
        var visible by mutableStateOf(true)
        setContent {
            CompositionLocalProvider(LocalScreenProtection provides screen) {
                if (visible) VideoScreenOn(player)
            }
        }
        render()
        advance(900_000)
        assertTrue(held)
        checkNotNull(listener).onIsPlayingChanged(false)
        render()
        advance(301_000)
        assertFalse(held)
        assertTrue(screen.covered)
        checkNotNull(listener).onIsPlayingChanged(true)
        render()
        assertTrue(held)
        assertFalse(screen.covered)
        visible = false
        render()
        assertFalse(held)
        assertNull(listener)
    }
}
