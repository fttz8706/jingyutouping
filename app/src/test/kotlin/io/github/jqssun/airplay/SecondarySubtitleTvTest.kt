// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.jqssun.airplay.library.MovieStats
import io.github.jqssun.airplay.ui.MovieMenu
import io.github.jqssun.airplay.ui.RemoteLink
import io.github.jqssun.airplay.ui.SecondarySubtitleOption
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
class SecondarySubtitleTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val labels = listOf("关闭", "外挂 SRT · 英语", "字幕不可用", "外挂 WebVTT · 日语")
    private var choice by mutableIntStateOf(0)
    private var offset by mutableIntStateOf(0)
    private var primaryClicks = 0

    private fun menu(check: () -> Unit) {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val remote = RemoteLink()
        try {
            host.windowFocusChanged(true)
            compose.runOnIdle {
                host.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            MovieMenu(remote, "中文", "外挂 ASS · 中文", 1, true, MovieStats(12, 0, 0, 0, 0, 0),
                                {}, { primaryClicks++ }, {}, {}, {}, extras = {
                                    SecondarySubtitleOption(labels[choice], offset, choice == 1 || choice == 3,
                                        onNext = { choice = (choice + 1) % labels.size },
                                        onOffset = { offset = it })
                                })
                        }
                    }
                }
            }
            for (label in listOf("开启手机遥控", "音轨", "字幕")) press(label, Key.DirectionDown)
            check()
        } finally { host.pause().stop().destroy() }
    }

    private fun press(label: String, key: Key = Key.DirectionCenter) {
        compose.onNodeWithText(label).assertIsFocused().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test fun switchingAndClosingDoNotMoveFocusOrChangeThePrimary() = menu {
        for (index in labels.indices) {
            compose.onNode(hasText("副字幕") and hasText(labels[index])).assertIsFocused().assertIsDisplayed()
            val timing = compose.onNodeWithText("副字幕校时", substring = true)
            if (index == 1 || index == 3) timing.assertExists() else timing.assertDoesNotExist()
            press("副字幕")
        }
        compose.onNode(hasText("副字幕") and hasText("关闭")).assertIsFocused()
        assertEquals(0, primaryClicks)
        press("副字幕", Key.DirectionDown)
        press("字幕大小    标准", Key.DirectionUp)
        press("副字幕", Key.DirectionUp)
        press("字幕")
        assertEquals(1, primaryClicks)
        assertEquals(0, choice)
    }

    @Test fun timingUsesTenthsOfASecondAndKeepsTheMenuNavigable() = menu {
        press("副字幕")
        press("副字幕", Key.DirectionDown)
        press("副字幕校时    同步", Key.DirectionLeft)
        assertEquals(-100, offset)
        press("副字幕校时    提前 0.1 秒")
        assertEquals(0, offset)
        press("副字幕校时    同步", Key.DirectionRight)
        assertEquals(100, offset)
        press("副字幕校时    延后 0.1 秒", Key.DirectionDown)
        press("字幕大小    标准", Key.DirectionDown)
        press("字幕背景    深色", Key.DirectionDown)
        press("返回影片", Key.DirectionUp)
        press("字幕背景    深色", Key.DirectionUp)
        press("字幕大小    标准", Key.DirectionUp)
        press("副字幕校时    延后 0.1 秒", Key.DirectionUp)
        compose.onNodeWithText("副字幕").assertIsFocused()
        assertEquals(1, choice)
        assertEquals(0, primaryClicks)
    }

    @Test fun offsetStopsAtBothLimitsAndCanStillBeReset() = menu {
        press("副字幕")
        press("副字幕", Key.DirectionDown)
        compose.runOnIdle { offset = 59_900 }
        press("副字幕校时    延后 59.9 秒", Key.DirectionRight)
        press("副字幕校时    延后 60.0 秒", Key.DirectionRight)
        assertEquals(60_000, offset)
        compose.runOnIdle { offset = -59_900 }
        press("副字幕校时    提前 59.9 秒", Key.DirectionLeft)
        press("副字幕校时    提前 60.0 秒", Key.DirectionLeft)
        assertEquals(-60_000, offset)
        press("副字幕校时    提前 60.0 秒")
        assertEquals(0, offset)
        compose.onNodeWithText("副字幕校时    同步").assertIsFocused()
    }
}
