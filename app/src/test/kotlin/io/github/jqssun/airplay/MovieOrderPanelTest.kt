// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import io.github.jqssun.airplay.library.MovieFilter
import io.github.jqssun.airplay.library.MovieOrder
import io.github.jqssun.airplay.ui.MovieOrderPanel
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
class MovieOrderPanelTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val applied = mutableListOf<Pair<MovieOrder, MovieFilter>>()
    private var closed = false

    private fun panel(
        order: MovieOrder, filter: MovieFilter, check: (ComponentActivity) -> Unit
    ) {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            val tv = host.get()
            compose.runOnIdle {
                tv.setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            Box(Modifier.fillMaxSize().padding(horizontal = 54.dp, vertical = 36.dp)) {
                                MovieOrderPanel(order, filter, { sort, state -> applied.add(sort to state) },
                                    { closed = true })
                            }
                        }
                    }
                }
            }
            compose.waitForIdle()
            check(tv)
        } finally { host.pause().stop().destroy() }
    }

    private fun press(label: String, key: Key) {
        compose.onNodeWithText(label).assertIsDisplayed().assertIsFocused().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test fun remoteStagesBothChoicesAndAppliesOnlyOnConfirmation() = panel(MovieOrder.NAME, MovieFilter.ALL) {
        compose.onNodeWithText("名称升序").assertIsSelected()
        compose.onNodeWithText("全部影片").assertIsSelected()
        press("名称升序", Key.DirectionRight)
        press("最新修改", Key.DirectionCenter)
        compose.onNodeWithText("最新修改").assertIsSelected()
        compose.onNodeWithText("名称升序").assertIsNotSelected()
        press("最新修改", Key.DirectionDown)
        press("最早修改", Key.DirectionDown)
        press("已看", Key.DirectionRight)
        press("未完成", Key.DirectionCenter)
        compose.onNodeWithText("未完成").assertIsSelected()
        compose.onNodeWithText("全部影片").assertIsNotSelected()
        press("未完成", Key.DirectionDown)
        press("取消", Key.DirectionLeft)
        press("清除筛选", Key.DirectionLeft)
        assertTrue(applied.isEmpty())
        press("应用", Key.DirectionCenter)
        assertEquals(listOf(MovieOrder.NEWEST to MovieFilter.UNFINISHED), applied)
        assertFalse(closed)
    }

    @Test fun clearShowsAllAndKeepsTheNewlyChosenOrder() = panel(MovieOrder.LARGEST, MovieFilter.WATCHED) {
        compose.onNodeWithText("已看").assertIsSelected()
        press("从大到小", Key.DirectionDown)
        press("从小到大", Key.DirectionCenter)
        press("从小到大", Key.DirectionDown)
        press("未完成", Key.DirectionDown)
        press("取消", Key.DirectionLeft)
        press("清除筛选", Key.DirectionCenter)
        assertEquals(listOf(MovieOrder.SMALLEST to MovieFilter.ALL), applied)
        assertFalse(closed)
    }

    @Test fun systemBackDiscardsPendingChanges() = panel(MovieOrder.NAME_DESC, MovieFilter.UNFINISHED) { tv ->
        press("名称降序", Key.DirectionDown)
        press("全部影片", Key.DirectionCenter)
        compose.onNodeWithText("全部影片").assertIsSelected()
        compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
        assertTrue(closed)
        assertTrue(applied.isEmpty())
    }
}
