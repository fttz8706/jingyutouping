// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import io.github.jqssun.airplay.discovery.LocalShare
import io.github.jqssun.airplay.library.Folder
import io.github.jqssun.airplay.ui.FavoriteAddressPicker
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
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
class FavoriteAddressPickerTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val old = Folder.parse("192.168.1.10", "共享/旅行")
    private val duplicate = old.copy(host = "192.168.1.11")
    private val next = old.copy(host = "192.168.1.12")
    private val confirmed = mutableListOf<Folder>()
    private var exits = 0

    private fun launchTv(results: Flow<List<LocalShare>>, action: (MainActivity) -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            compose.runOnIdle {
                controller.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            Box(Modifier.fillMaxSize().padding(horizontal = 54.dp, vertical = 36.dp)) {
                                FavoriteAddressPicker(old, listOf(old, duplicate, next.child("冬季")),
                                    onClose = { exits++ }, discover = { results }) { confirmed.add(it) }
                            }
                        }
                    }
                }
            }
            compose.waitForIdle()
            action(controller.get())
        } finally { controller.pause().stop().destroy() }
    }

    private fun click(label: String) {
        compose.onNodeWithText(label).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun enter(address: String) {
        compose.onNodeWithText("新 Mac 地址").performTextReplacement(address)
        click("核对地址")
    }

    @Test fun sameNameSharesAreSeparateAndRequireExplicitConfirmationOfTheSelectedIp() {
        val other = "192.168.1.13"
        val results = listOf(old.host, duplicate.host, other, next.host, next.host, "203.0.113.1")
            .map { LocalShare("客厅 Mac", it) }
        launchTv(flowOf(results)) {
            compose.onAllNodesWithText("客厅 Mac").assertCountEquals(2)
            click(other)
            compose.onNodeWithText("新地址    $other").assertIsDisplayed()
            compose.onNodeWithText("取消").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            assertTrue(confirmed.isEmpty())
            click(next.host)
            compose.onNodeWithText(old.label).assertIsDisplayed()
            compose.onNodeWithText("原地址    ${old.host}").assertIsDisplayed()
            compose.onNodeWithText("新地址    ${next.host}").assertIsDisplayed()
            compose.onNodeWithText("取消").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            assertTrue(confirmed.isEmpty())
            compose.onNodeWithText("确认并填写登录信息").assertIsFocused()
                .performKeyInput { pressKey(Key.DirectionCenter) }
            compose.waitForIdle()
            assertEquals(listOf(next), confirmed)
            assertEquals(0, exits)
        }
    }

    @Test fun manualAddressRejectsPublicUnchangedAndDuplicateLocations() = launchTv(flowOf(emptyList())) {
        enter("203.0.113.1")
        compose.onNodeWithText("请输入 Mac 的局域网 IPv4 地址").assertIsDisplayed()
        enter(old.host)
        compose.onNodeWithText("新地址与原地址相同").assertIsDisplayed()
        enter(duplicate.host)
        compose.onNodeWithText("新地址的这个目录已收藏").assertIsDisplayed()
        compose.onNodeWithText("确认并填写登录信息").assertDoesNotExist()
        assertTrue(confirmed.isEmpty())
    }

    @Test fun manualInputSurvivesDiscoveryFailureAndBackCancelsWithoutUpdating() {
        launchTv(flow { throw IllegalStateException() }) { activity ->
            compose.onNodeWithText("无法自动查找", substring = true).assertIsDisplayed()
            enter(next.host)
            compose.onNodeWithText("取消").assertIsFocused()
            compose.runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithText("核对地址").assertIsDisplayed()
            assertEquals(0, exits)
            compose.runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
            assertEquals(1, exits)
            assertTrue(confirmed.isEmpty())
        }
    }
}
