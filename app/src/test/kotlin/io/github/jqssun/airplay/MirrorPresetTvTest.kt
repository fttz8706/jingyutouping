// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import android.app.Application
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class MirrorPresetTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences(Prefs.NAME, 0)

    private fun launchTv(action: (MainActivity) -> Unit) {
        Prefs.AUTO_START.write(prefs, false)
        val host = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            action(host.get())
        } finally { host.pause().stop().destroy() }
    }

    private fun key(label: String, button: Key) {
        compose.onNode(hasText(label) and isFocused()).assertIsDisplayed().performKeyInput { pressKey(button) }
        compose.waitForIdle()
    }

    private fun back(tv: MainActivity) {
        compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun openQuality(label: String) {
        key("启动接收", Key.DirectionRight)
        key("照片轮播", Key.DirectionRight)
        key("画质 · $label", Key.DirectionCenter)
    }

    private fun openPresetsFromBalanced() {
        openQuality("均衡")
        key("均衡    1080p · 30 帧", Key.DirectionDown)
        key("高帧率    1080p · 60 帧", Key.DirectionDown)
        key("音画校准", Key.DirectionDown)
        key("镜像优化", Key.DirectionDown)
        key("使用预设", Key.DirectionCenter)
    }

    @Test fun remoteSwitchesAllThreePresetsAndBackReturnsToTheEntry() = launchTv { tv ->
        openPresetsFromBalanced()
        assertEquals("", prefs[Prefs.MIRROR_PRESET])
        for ((label, id) in listOf("电影" to "movie", "办公" to "office", "游戏" to "game")) {
            key(label, Key.DirectionCenter)
            compose.onNode(hasText(label) and hasText("当前")).assertIsFocused().assertIsDisplayed()
            assertEquals(id, prefs[Prefs.MIRROR_PRESET])
            if (id != "game") key(label, Key.DirectionDown)
            // Moving focus alone must not apply the next preset.
            assertEquals(id, prefs[Prefs.MIRROR_PRESET])
        }
        back(tv)
        compose.onNodeWithText("使用预设").assertIsFocused()
        back(tv)
        compose.onNodeWithText("画质 · 游戏").assertIsFocused()
    }

    @Test fun reopeningKeepsThePresetAndRestoresTheOriginalManualSettings() {
        Prefs.AUDIO_LATENCY_MS.write(prefs, 275)
        Prefs.H265.write(prefs, Prefs.OFF)
        Prefs.AUDIO_AUTO_BUFFER.write(prefs, false)
        Prefs.AUDIO_CUSHION_MS.write(prefs, 85)
        Prefs.AUDIO_ADAPTIVE_STEP.write(prefs, 4)
        Prefs.MIRROR_PROTECT.write(prefs, false)
        Prefs.AUTO_QUALITY.write(prefs, true)
        launchTv {
            openPresetsFromBalanced()
            key("电影", Key.DirectionCenter)
            key("电影", Key.DirectionDown)
            key("办公", Key.DirectionCenter)
            assertEquals("office", prefs[Prefs.MIRROR_PRESET])
        }
        launchTv { tv ->
            openQuality("办公")
            key("使用预设", Key.DirectionCenter)
            compose.onNode(hasText("办公") and hasText("当前")).assertIsFocused()
            key("办公", Key.DirectionDown)
            key("游戏", Key.DirectionDown)
            key("恢复自定义", Key.DirectionCenter)
            compose.onNodeWithText("恢复自定义").assertIsFocused()
            assertEquals("", prefs[Prefs.MIRROR_PRESET])
            assertEquals(Prefs.OFF, prefs[Prefs.H265])
            assertFalse(prefs[Prefs.AUDIO_AUTO_BUFFER])
            assertEquals(85, prefs[Prefs.AUDIO_CUSHION_MS])
            assertEquals(4, prefs[Prefs.AUDIO_ADAPTIVE_STEP])
            assertFalse(prefs[Prefs.MIRROR_PROTECT])
            assertTrue(prefs[Prefs.AUTO_QUALITY])
            back(tv)
            compose.onNodeWithText("使用预设").assertIsFocused()
            compose.onNode(hasText("音画校准") and hasText("275 ms")).assertExists()
            compose.onNode(hasText("镜像优化") and hasText("自动")).assertExists()
            back(tv)
            compose.onNodeWithText("画质 · 均衡").assertIsFocused()
        }
    }

    @Test fun restoreFromQualityReturnsToTheSavedBandwidthLimit() {
        Prefs.RESOLUTION.write(prefs, "1280x720")
        Prefs.MIRROR_PRESET.write(prefs, "game")
        launchTv {
            openQuality("游戏")
            key("使用预设", Key.DirectionDown)
            key("恢复自定义", Key.DirectionCenter)
            assertEquals("", prefs[Prefs.MIRROR_PRESET])
            key("画质 · 省带宽", Key.DirectionCenter)
            compose.onNodeWithText("省带宽    720p · 30 帧").assertIsFocused()
        }
    }
}
