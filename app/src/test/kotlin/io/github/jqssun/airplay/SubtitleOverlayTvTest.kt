// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.text.TextLayoutResult
import io.github.jqssun.airplay.ui.SubtitleOverlay
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class SubtitleOverlayTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val primary = mutableStateOf<String?>(null)
    private val secondary = mutableStateOf<String?>(null)
    private val controls = mutableStateOf(true)

    private fun render(first: String?, second: String?, check: () -> Unit) {
        primary.value = first
        secondary.value = second
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            compose.runOnIdle {
                host.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            Box(Modifier.fillMaxSize().testTag("frame")) {
                                SubtitleOverlay(primary.value, secondary.value, 28, true, controls.value)
                            }
                        }
                    }
                }
            }
            compose.waitForIdle()
            check()
        } finally { host.pause().stop().destroy() }
    }

    private fun bounds(text: String) = compose.onNodeWithText(text)
        .assertIsDisplayed().fetchSemanticsNode().boundsInRoot

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun longCuesStaySeparateAndClearBothTheHintsAndThePlaybackControls() {
        val first = List(3) { "主字幕".repeat(80) }.joinToString("\n")
        val second = List(3) { "Translation ".repeat(20) }.joinToString("\n").trim()
        render(first, second) {
            val frame = compose.onNodeWithTag("frame").fetchSemanticsNode().boundsInRoot
            val scale = minOf(frame.width / 960f, frame.height / 540f)
            val top = bounds(first)
            val bottom = bounds(second)
            assertTrue(top.top >= frame.top + 75 * scale)
            assertTrue(top.bottom < bottom.top)
            assertTrue(bottom.bottom <= frame.bottom - 145 * scale)
            for (text in listOf(first, second)) {
                val area = bounds(text)
                assertEquals(frame.center.x, area.center.x, 2f)
                assertTrue(area.width <= 820 * scale + 2)
                assertTrue(area.height > 0)
                compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get ->
                    val results = mutableListOf<TextLayoutResult>()
                    assertTrue(get(results))
                    val layout = results.single()
                    assertEquals(3, layout.lineCount)
                    assertTrue(layout.isLineEllipsized(2))
                    assertTrue(layout.getLineBottom(2) <= area.height + 1)
                }
            }
        }
    }

    @Test fun hidingTheControlsLowersBothCuesAndKeepsTheirOrder() = render("原文", "译文") {
        val before = bounds("译文")
        assertTrue(bounds("原文").bottom < before.top)
        compose.runOnIdle { controls.value = false }
        val after = bounds("译文")
        assertTrue(after.bottom > before.bottom)
        assertTrue(bounds("原文").bottom < after.top)
        compose.runOnIdle { controls.value = true }
        assertEquals(before, bounds("译文"))
    }

    @Test fun identicalCuesAppearOnceAndEitherTrackCanContinueAlone() = render("海边", "  海边  ") {
        compose.onAllNodesWithText("海边", substring = true).assertCountEquals(1)
        compose.runOnIdle { secondary.value = null }
        val first = bounds("海边")
        compose.runOnIdle {
            primary.value = null
            secondary.value = "海边"
        }
        assertEquals(first, bounds("海边"))
        compose.runOnIdle { secondary.value = "  " }
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).assertCountEquals(0)
    }
}
