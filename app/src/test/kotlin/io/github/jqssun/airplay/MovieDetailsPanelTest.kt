// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.MovieDetailsPanel
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class MovieDetailsPanelTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val movie = Entry("海边散步.mkv", false, 1_610_612_736L, 0)
    private val caption = Entry("海边散步.zh.srt", false, 320, 0)
    private val loading = mutableStateOf(true)
    private val details = mutableStateOf<MovieDetails?>(null)
    private var played = false
    private var closed = false

    private fun panel(entry: Entry = movie, check: () -> Unit) {
        val sidecars = Catalog(listOf(entry, caption)).sidecars(entry)
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            compose.runOnIdle {
                host.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            Box(Modifier.fillMaxSize().padding(horizontal = 54.dp, vertical = 36.dp)) {
                                MovieDetailsPanel(entry, sidecars, details.value, loading.value,
                                    { played = true }, { closed = true })
                            }
                        }
                    }
                }
            }
            compose.waitForIdle()
            check()
        } finally { host.pause().stop().destroy() }
    }

    private fun press(button: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(button) }
        compose.waitForIdle()
    }

    @Test fun showsListingImmediatelyThenFillsTracksWithoutStealingFocus() = panel {
        compose.onNodeWithText("播放影片").assertIsFocused()
        for (text in listOf(movie.name, "1.50 GiB", caption.name, "正在读取媒体信息…")) {
            compose.onNodeWithText(text).assertIsDisplayed()
        }
        press(Key.DirectionDown)
        compose.runOnIdle {
            details.value = MovieDetails(3_723_400, 1920, 1080, "H.264", listOf("中文 AAC", "英语 AAC"), listOf("中文"))
            loading.value = false
        }
        for (text in listOf("1:02:03", "1920 × 1080", "H.264", "中文 AAC", "英语 AAC", "中文", caption.name)) {
            compose.onNodeWithText(text).assertIsDisplayed()
        }
        compose.onNodeWithText("返回").assertIsFocused()
        press(Key.DirectionCenter)
        assertTrue(closed)
        assertFalse(played)
    }

    @Test fun failedProbeKeepsSidecarAndPlaybackAvailable() {
        loading.value = false
        panel {
            compose.onNodeWithText("未能读取媒体信息", substring = true).assertIsDisplayed()
            compose.onNodeWithText(caption.name).assertIsDisplayed()
            compose.onAllNodesWithText("未知").assertCountEquals(5)
            press(Key.DirectionCenter)
            assertTrue(played)
            assertFalse(closed)
        }
    }

    @Test fun remotePagesThroughLongTitlesAndTracksWithoutLosingActions() {
        val longName = "海边散步".repeat(50) + ".mp4"
        loading.value = false
        details.value = MovieDetails(audio = (1..24).map { "AAC $it" })
        panel(movie.copy(name = longName)) {
            compose.onNodeWithText(longName).assertIsDisplayed()
            compose.onNodeWithText("按左右键翻页").assertIsDisplayed()
            repeat(5) { press(Key.DirectionRight) }
            compose.onNodeWithText("AAC 24").assertIsDisplayed()
            compose.onNodeWithText("未发现").assertIsDisplayed()
            repeat(5) { press(Key.DirectionLeft) }
            compose.onNodeWithText(longName).assertIsDisplayed()
            compose.onNodeWithText("播放影片").assertIsFocused()
            assertFalse(played)
        }
    }
}
