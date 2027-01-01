// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.*
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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
class DualSubtitleReadTvTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun replacingAPendingTranslationOnlyCancelsItsOwnReadAndNeverReplaysTheOldText() {
        fun file(lang: String) = CaptionFile(Entry("片段.$lang.srt", false, 80, 1), lang)
        fun text(value: String) = Subtitles.parse("00:00:01,000 --> 00:00:02,000\n$value".toByteArray())
        val main = file("zh")
        val slow = file("en")
        val second = mutableStateOf<CaptionFile?>(slow)
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val release = CountDownLatch(1)
        val mainReads = AtomicInteger()
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            compose.runOnIdle {
                host.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            val primary = rememberSubtitleRead(main) {
                                mainReads.incrementAndGet()
                                text("海边")
                            }
                            val translation = rememberSubtitleRead(second.value) { entry ->
                                when (entry) {
                                    slow.entry -> {
                                        started.countDown()
                                        try {
                                            release.await(120, TimeUnit.SECONDS)
                                        } catch (_: InterruptedException) {
                                            cancelled.countDown()
                                        }
                                        text("old")
                                    }
                                    else -> if (entry.name.endsWith(".ja.srt")) text("海辺") else throw IOException()
                                }
                            }
                            val pair = subtitlePairAt(primary.captions, translation.captions, 1_500, 0, 0)
                            SubtitleOverlay(pair.primary, pair.secondary,
                                SubtitleStyle(background = false), controlsVisible = false)
                        }
                    }
                }
            }
            fun showing(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            // Drive the composition before checking latches that depend on its effects.
            compose.waitForIdle()
            compose.waitUntil(60_000) { showing("海边") && started.count == 0L }
            compose.runOnIdle { second.value = file("ja") }
            compose.waitUntil(60_000) { showing("海辺") && cancelled.count == 0L }
            compose.onNodeWithText("old").assertDoesNotExist()
            compose.onNodeWithText("海边").assertIsDisplayed()
            compose.runOnIdle { second.value = file("fr") }
            compose.waitUntil(60_000) { !showing("海辺") }
            compose.runOnIdle { second.value = null }
            compose.onNodeWithText("海边").assertIsDisplayed()
            assertEquals(1, mainReads.get())
        } finally {
            release.countDown()
            host.pause().stop().destroy()
        }
    }
}
