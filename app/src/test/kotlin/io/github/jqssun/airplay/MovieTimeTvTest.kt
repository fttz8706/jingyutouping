// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.jqssun.airplay.library.MovieStats
import io.github.jqssun.airplay.library.RepeatRange
import io.github.jqssun.airplay.ui.MovieMenu
import io.github.jqssun.airplay.ui.MovieTimeOption
import io.github.jqssun.airplay.ui.RemoteLink
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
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
class MovieTimeTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val seeks = mutableListOf<Long>()
    private var allowed = true

    private fun openTime(duration: Long = 120_000L, action: () -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val remote = RemoteLink()
        try {
            controller.windowFocusChanged(true)
            compose.runOnIdle {
                controller.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            MovieMenu(remote, "英语", "外挂", 1, true, MovieStats(12, 0, 0, 0, 0, 0),
                                {}, {}, {}, {}, {}, extras = {
                                    MovieTimeOption(12_345L, duration, RepeatRange(10_000L, 20_000L)) {
                                        seeks += it
                                        allowed
                                    }
                                })
                        }
                    }
                }
            }
            for (label in listOf("开启手机遥控", "音轨", "字幕")) key(label, Key.DirectionDown)
            key("精确时间跳转")
            action()
        } finally { controller.pause().stop().destroy() }
    }

    private fun key(label: String, key: Key = Key.DirectionCenter) {
        compose.onNodeWithText(label).assertIsFocused().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun click(label: String) {
        compose.onNodeWithText(label).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test fun dpadPreviewsLoopExitAndKeepsTheTargetAfterARejectedSeek() = openTime {
        key("时", Key.DirectionDown)
        compose.onNodeWithText("分").assertIsFocused().performTextReplacement("1")
        key("分", Key.DirectionDown)
        compose.onNodeWithText("秒").assertIsFocused().performTextReplacement("2")
        key("秒", Key.DirectionDown)
        compose.onNodeWithText("目标  00:01:02", substring = true).assertIsDisplayed()
        compose.onNodeWithText("将解除 A–B 循环", substring = true).assertIsDisplayed()
        assertTrue(seeks.isEmpty())
        allowed = false
        key("确认跳转")
        compose.onNodeWithText("暂时无法跳转", substring = true).assertIsDisplayed()
        assertEquals(listOf(62_000L), seeks)
        allowed = true
        click("确认跳转")
        assertEquals(listOf(62_000L, 62_000L), seeks)
        compose.onNodeWithText("确认跳转").assertDoesNotExist()
    }

    @Test fun imeDoneOnlyFocusesConfirmationEvenForAVeryLongMovie() = openTime(3_700_000_000L) {
        compose.onNodeWithText("时").assertIsFocused().performTextReplacement("1000")
        compose.onNodeWithText("时").performImeAction()
        compose.onNodeWithText("分").assertIsFocused().performImeAction()
        compose.onNodeWithText("秒").assertIsFocused().performTextReplacement("5")
        compose.onNodeWithText("秒").performImeAction()
        compose.onNodeWithText("目标  1000:00:05", substring = true).assertIsDisplayed()
        assertTrue(seeks.isEmpty())
        key("确认跳转")
        assertEquals(listOf(3_600_005_000L), seeks)
    }

    @Test fun blankInvalidAndEndTimesDoNotSeekAndAValidPreviewCanBeCancelled() = openTime {
        click("确认跳转")
        compose.onNodeWithText("秒").performTextReplacement("60")
        click("确认跳转")
        compose.onNodeWithText("秒").performTextReplacement("0")
        compose.onNodeWithText("分").performTextReplacement("2")
        click("确认跳转")
        compose.onNodeWithText("分").performTextReplacement("0")
        compose.onNodeWithText("秒").performTextReplacement("15")
        compose.onNodeWithText("目标  00:00:15", substring = true).assertIsDisplayed()
        compose.onNodeWithText("将解除 A–B 循环", substring = true).assertDoesNotExist()
        click("取消")
        compose.onNodeWithText("精确时间跳转").assertIsFocused()
        assertTrue(seeks.isEmpty())
    }

    @Test fun unknownDurationExplainsTheProblemAndAllowsReturningToSettings() = openTime(0L) {
        compose.onNodeWithText("暂时无法获取影片时长", substring = true).assertIsDisplayed()
        click("取消")
        compose.onNodeWithText("精确时间跳转").assertIsFocused()
        assertTrue(seeks.isEmpty())
    }
}
