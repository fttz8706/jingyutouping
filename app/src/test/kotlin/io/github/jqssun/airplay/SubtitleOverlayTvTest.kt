// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import io.github.jqssun.airplay.library.SubtitleColor
import io.github.jqssun.airplay.library.SubtitlePosition
import io.github.jqssun.airplay.library.SubtitleStyle
import io.github.jqssun.airplay.ui.SubtitleOverlay
import io.github.jqssun.airplay.ui.SubtitleStylePreview
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import io.github.jqssun.airplay.ui.theme.Apricot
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
    private val style = mutableStateOf(SubtitleStyle(size = 2))

    private fun render(first: String?, second: String?, check: () -> Unit) {
        primary.value = first
        secondary.value = second
        frame(Modifier.fillMaxSize(), {
            SubtitleOverlay(primary.value, secondary.value, style.value, controls.value)
        }, check)
    }

    private fun frame(modifier: Modifier, content: @Composable BoxScope.() -> Unit, check: () -> Unit) {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            compose.runOnIdle {
                host.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            Box(modifier.testTag("frame"), content = content)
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

    private fun layout(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get ->
            assertTrue(get(results))
        }
        return results.single()
    }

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
                val layout = layout(text)
                assertEquals(3, layout.lineCount)
                assertTrue(layout.isLineEllipsized(2))
                assertTrue(layout.getLineBottom(2) <= area.height + 1)
            }
        }
    }

    @Config(sdk = [34], qualifiers = "zh-rCN-w640dp-h360dp-land-television-mdpi-notouch-dpad")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun compactScreenKeepsBothLargeCuesInsideTheSafeAreaAtEveryPosition() {
        val first = "穿过山海之间".repeat(100)
        val second = "Walking through the mountains ".repeat(30).trim()
        render(first, second) {
            val frame = compose.onNodeWithTag("frame").fetchSemanticsNode().boundsInRoot
            val scale = minOf(frame.width / 960f, frame.height / 540f)
            for (position in SubtitlePosition.entries) {
                compose.runOnIdle { style.value = style.value.copy(position = position) }
                assertTrue(bounds(first).top >= frame.top + 75 * scale)
                assertTrue(bounds(first).bottom < bounds(second).top)
                assertTrue(bounds(second).bottom <= frame.bottom - 145 * scale)
                for (text in listOf(first, second)) {
                    val area = bounds(text)
                    val layout = layout(text)
                    assertTrue(area.left > frame.left && area.right < frame.right)
                    assertTrue(layout.isLineEllipsized(layout.lineCount - 1))
                    assertTrue(layout.getLineBottom(layout.lineCount - 1) <= area.height + 1)
                }
            }
        }
    }

    @Test fun bothTracksFollowTheSelectedHeightAndTextColor() = render("原文", "译文") {
        compose.runOnIdle { controls.value = false }
        assertEquals(Color.White, layout("原文").layoutInput.style.color)
        assertEquals(Apricot, layout("译文").layoutInput.style.color)
        val low = bounds("译文")
        compose.runOnIdle { style.value = style.value.copy(position = SubtitlePosition.MIDDLE) }
        val middle = bounds("译文")
        compose.runOnIdle { style.value = style.value.copy(position = SubtitlePosition.HIGH) }
        val high = bounds("译文")
        assertTrue(low.bottom > middle.bottom && middle.bottom > high.bottom)
        assertTrue(bounds("原文").bottom < high.top)
        compose.runOnIdle { style.value = style.value.copy(size = 1, color = SubtitleColor.WHITE) }
        for (text in listOf("原文", "译文")) assertEquals(Color.White, layout(text).layoutInput.style.color)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun previewFitsBothSampleLinesAndUpdatesTheirPosition() {
        frame(Modifier.width(480.dp).aspectRatio(16f / 9f), { SubtitleStylePreview(style.value) }) {
            val frame = compose.onNodeWithTag("frame").fetchSemanticsNode().boundsInRoot
            val low = bounds("Between sea and sky")
            assertTrue(low.bottom < frame.bottom)
            compose.runOnIdle { style.value = style.value.copy(position = SubtitlePosition.HIGH) }
            val first = bounds("山海之间")
            val second = bounds("Between sea and sky")
            assertTrue(first.top > frame.top && first.bottom < second.top)
            assertTrue(second.bottom < low.bottom)
            for (line in listOf(first, second)) {
                assertTrue(line.left > frame.left && line.right < frame.right)
                assertEquals(frame.center.x, line.center.x, 2f)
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
