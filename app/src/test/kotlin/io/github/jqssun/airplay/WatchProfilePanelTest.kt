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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import io.github.jqssun.airplay.library.WatchProfile
import io.github.jqssun.airplay.library.WatchProfiles
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.WatchProfilePanel
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import java.util.UUID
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
class WatchProfilePanelTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val active = WatchProfile(UUID.randomUUID(), "春天")
    private val other = WatchProfile(UUID.randomUUID(), "秋天")
    private val profiles = mutableStateOf(listOf(WatchProfile.DEFAULT, active, other))
    private val busy = mutableStateOf(false)
    private val error = mutableStateOf<String?>(null)
    private val created = mutableListOf<String>()
    private val switched = mutableListOf<WatchProfile>()
    private val deleted = mutableListOf<WatchProfile>()
    private var closed = false

    private fun panel(check: (ComponentActivity) -> Unit) {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            val tv = host.get()
            compose.runOnIdle {
                tv.setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            Box(Modifier.fillMaxSize().padding(horizontal = 54.dp, vertical = 36.dp)) {
                                WatchProfilePanel(profiles.value, active, busy.value, error.value,
                                    onCreate = { created.add(it) },
                                    onSwitch = { switched.add(it) },
                                    onRename = { profile, name ->
                                        profiles.value = profiles.value.map { if (it == profile) it.copy(name = name) else it }
                                    },
                                    onDelete = {
                                        deleted.add(it)
                                        profiles.value -= it
                                    }, onClose = { closed = true })
                            }
                        }
                    }
                }
            }
            compose.waitForIdle()
            check(tv)
        } finally { host.pause().stop().destroy() }
    }

    private fun click(label: String) {
        compose.onNode(hasText(label) and hasClickAction()).assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun press(label: String, button: Key) {
        compose.onNodeWithText(label).assertIsFocused().performKeyInput { pressKey(button) }
        compose.waitForIdle()
    }

    @Test fun onlyAnExplicitSwitchChangesProfilesAndProtectedProfilesCannotBeDeleted() = panel { tv ->
        press(active.name, Key.DirectionCenter)
        compose.onNodeWithText("删除档案").assertDoesNotExist()
        compose.onNodeWithText("切换档案").assertDoesNotExist()
        compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
        press(active.name, Key.DirectionUp)
        press(WatchProfile.DEFAULT.name, Key.DirectionCenter)
        compose.onNodeWithText("删除档案").assertDoesNotExist()
        assertTrue(switched.isEmpty())
        press("切换档案", Key.DirectionCenter)
        assertEquals(listOf(WatchProfile.DEFAULT), switched)
        assertFalse(closed)
    }

    @Test fun inputSupportsRetryAndBusyBlocksRepeatedCreationAndBack() = panel { tv ->
        click("新建档案")
        val field = compose.onNodeWithText("档案名称")
        field.assertIsFocused().performTextReplacement("  夏天  ")
        field.performImeAction()
        assertEquals(listOf("夏天"), created)
        compose.runOnIdle { busy.value = true }
        click("创建并使用")
        compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
        assertEquals(1, created.size)
        compose.runOnIdle {
            busy.value = false
            error.value = "保存失败，请重试"
        }
        compose.onNodeWithText("保存失败，请重试").assertIsDisplayed()
        field.performTextReplacement("冬天")
        click("创建并使用")
        assertEquals(listOf("夏天", "冬天"), created)
        assertFalse(closed)
    }

    @Test fun renameKeepsTheSameSelectionAndFullListRemainsReachable() {
        profiles.value += (profiles.value.size until WatchProfiles.MAX_PROFILES).map {
            WatchProfile(UUID.randomUUID(), "家庭成员$it")
        }
        panel {
            compose.onNodeWithText("新建档案").assertDoesNotExist()
            val last = profiles.value.last()
            click(last.name)
            click("重命名")
            val name = "夏".repeat(WatchProfiles.MAX_NAME)
            compose.onNodeWithText("档案名称").assertIsFocused().performTextReplacement(name)
            click("保存名称")
            compose.onNodeWithText(name).assertIsDisplayed().assertIsFocused()
            assertEquals(last.id, profiles.value.last().id)
            assertTrue(switched.isEmpty())
        }
    }

    @Test fun deleteRequiresConfirmationDefaultsToCancelAndReturnsToTheActiveProfile() = panel { tv ->
        press(active.name, Key.DirectionDown)
        press(other.name, Key.DirectionCenter)
        click("删除档案")
        compose.onNodeWithText("永久删除", substring = true).assertIsDisplayed()
        press("取消", Key.DirectionCenter)
        assertTrue(deleted.isEmpty())
        click("删除档案")
        press("取消", Key.DirectionDown)
        press("确认删除", Key.DirectionCenter)
        assertEquals(listOf(other), deleted)
        compose.onNodeWithText(other.name).assertDoesNotExist()
        compose.onNodeWithText(active.name).assertIsFocused()
        compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
        assertTrue(closed)
    }
}
