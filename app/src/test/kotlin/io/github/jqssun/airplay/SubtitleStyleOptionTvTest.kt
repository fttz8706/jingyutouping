// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.jqssun.airplay.library.MovieStats
import io.github.jqssun.airplay.library.SubtitleColor
import io.github.jqssun.airplay.library.SubtitlePosition
import io.github.jqssun.airplay.library.SubtitleStyle
import io.github.jqssun.airplay.ui.MovieMenu
import io.github.jqssun.airplay.ui.RemoteLink
import io.github.jqssun.airplay.ui.SubtitleStyleOption
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class SubtitleStyleOptionTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val saved = mutableListOf<SubtitleStyle>()
    private val custom = SubtitleStyle(2, false, 100, SubtitleColor.CYAN, false, SubtitlePosition.HIGH)

    private fun panel(initial: SubtitleStyle = SubtitleStyle(), check: () -> Unit) {
        var style by mutableStateOf(initial)
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val remote = RemoteLink()
        try {
            host.windowFocusChanged(true)
            compose.runOnIdle {
                host.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            MovieMenu(remote, "中文", "外挂 ASS", style.size, style.background,
                                MovieStats(12, 0, 0, 0, 0, 0), {}, {}, {}, {}, {}, extras = {
                                    SubtitleStyleOption(style) {
                                        saved += it
                                        style = it
                                    }
                                })
                        }
                    }
                }
            }
            down("开启手机遥控", "音轨", "字幕")
            press("字幕样式")
            check()
        } finally { host.pause().stop().destroy() }
    }

    private fun press(label: String, key: Key = Key.DirectionCenter) {
        compose.onNodeWithText(label).assertIsFocused().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun down(vararg labels: String) = labels.forEach { press(it, Key.DirectionDown) }
    private fun choice(title: String, value: String) =
        compose.onNode(hasText(title) and hasText(value)).assertIsDisplayed()

    private fun returned() {
        compose.onNodeWithText("双语字幕预览").assertDoesNotExist()
        compose.onNodeWithText("字幕样式").assertIsFocused()
    }

    @Test fun dpadAdjustsBothCuesAndSavesOnlyOnConfirmation() = panel {
        choice("字号", "标准").assertIsFocused()
        press("字号")
        choice("字号", "大").assertIsFocused()
        down("字号")
        press("文字颜色", Key.DirectionLeft)
        choice("文字颜色", "青色").assertIsFocused()
        down("文字颜色")
        press("黑色描边")
        choice("黑色描边", "关闭").assertIsFocused()
        down("黑色描边")
        press("背景不透明度", Key.DirectionRight)
        choice("背景不透明度", "100%").assertIsFocused()
        press("背景不透明度")
        choice("背景不透明度", "透明").assertIsFocused()
        down("背景不透明度")
        press("垂直位置", Key.DirectionLeft)
        choice("垂直位置", "高").assertIsFocused()
        down("垂直位置", "恢复默认")
        compose.onNodeWithText("山海之间").assertIsDisplayed()
        compose.onNodeWithText("Between sea and sky").assertIsDisplayed()
        assertTrue(saved.isEmpty())
        press("确认保存")
        returned()
        assertEquals(listOf(custom), saved)
        compose.onNodeWithText("字幕大小    大").assertExists()
        compose.onNodeWithText("字幕背景    透明").assertExists()
    }

    @Test fun restoringDefaultsIsAPreviewUntilSaved() = panel(custom) {
        down("字号", "文字颜色", "黑色描边", "背景不透明度", "垂直位置")
        press("恢复默认")
        choice("字号", "标准")
        choice("文字颜色", "默认 · 主白副杏")
        choice("黑色描边", "开启")
        choice("背景不透明度", "70%")
        choice("垂直位置", "低")
        assertTrue(saved.isEmpty())
        down("恢复默认")
        press("确认保存")
        returned()
        assertEquals(listOf(SubtitleStyle()), saved)
    }

    @Test fun backAndCancelDiscardDraftAndRestoreMenuFocus() = panel(custom) {
        press("字号")
        choice("字号", "小")
        compose.runOnIdle {
            val dialog = ShadowDialog.getLatestDialog() as ComponentDialog
            dialog.onBackPressedDispatcher.onBackPressed()
        }
        returned()
        press("字幕样式")
        choice("字号", "大").assertIsFocused()
        down("字号", "文字颜色", "黑色描边")
        press("背景不透明度")
        choice("背景不透明度", "40%").assertIsFocused()
        down("背景不透明度", "垂直位置", "恢复默认", "确认保存")
        press("取消")
        returned()
        assertTrue(saved.isEmpty())
    }
}
