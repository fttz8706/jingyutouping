// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.jqssun.airplay.library.Folder
import io.github.jqssun.airplay.library.LibraryStore
import io.github.jqssun.airplay.library.MacWakeResult
import io.github.jqssun.airplay.ui.MacWakeOption
import io.github.jqssun.airplay.ui.SavedFolders
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class MacWakeTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val folder = Folder.parse("192.168.1.23", "家庭视频")
    private var attempts = 0
    private var logins = 0

    private fun launchTv(content: @Composable () -> Unit, action: (ActivityController<MainActivity>) -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        LibraryStore(app).favorites = listOf(folder)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            compose.runOnIdle {
                controller.get().setContent { AirPlayTheme { TelevisionFrame { content() } } }
            }
            compose.waitForIdle()
            action(controller)
        } finally { controller.pause().stop().destroy() }
    }

    @Composable
    private fun option(wake: suspend ((Int) -> Unit) -> MacWakeResult) {
        Column {
            MacWakeOption(folder, {}, { logins++ }) { progress ->
                attempts++
                wake(progress)
            }
        }
    }

    private fun key(label: String, key: Key = Key.DirectionCenter) {
        compose.onNodeWithText(label).assertIsFocused().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun click(label: String) {
        compose.onNodeWithText(label).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test fun favoriteKeepsUseAsDefaultAndWakeDefaultsToCancel() = launchTv({
        SavedFolders(listOf(folder), { fail("Unexpected edit") }, { fail("Unexpected exit") },
            { fail("Unexpected address change") }) { logins++ }
    }) {
        key(folder.label)
        key("使用此目录", Key.DirectionDown)
        key("尝试唤醒 Mac")
        key("取消")
        compose.onNodeWithText("尝试唤醒 Mac").assertIsFocused()
        assertEquals(0, logins)
    }

    @Test fun responseRequiresASeparateDecisionToOpenTheLoginForm() = launchTv({
        option { MacWakeResult.RESPONDED }
    }) {
        click("尝试唤醒 Mac")
        key("取消")
        click("尝试唤醒 Mac")
        assertEquals(0, attempts)
        key("取消", Key.DirectionDown)
        key("开始尝试")
        compose.onNodeWithText("端口已响应", substring = true).assertIsDisplayed()
        assertEquals(1, attempts)
        assertEquals(0, logins)
        key("返回目录设置", Key.DirectionDown)
        key("填写登录信息")
        assertEquals(1, logins)
    }

    @Test fun timeoutSuggestsManualWakeWithoutLoggingInOrRestarting() = launchTv({
        option { MacWakeResult.TIMEOUT }
    }) {
        click("尝试唤醒 Mac")
        click("开始尝试")
        compose.onNodeWithText("手动唤醒", substring = true).assertIsDisplayed()
        click("返回目录设置")
        assertEquals(1, attempts)
        assertEquals(0, logins)
    }

    @Test fun stoppingOrHidingCancelsThePendingAttemptAndResumeDoesNotRestartIt() {
        var cancelled = 0
        launchTv({
            option { progress ->
                progress(1)
                try { awaitCancellation() } finally { cancelled++ }
            }
        }) { controller ->
            click("尝试唤醒 Mac")
            key("取消", Key.DirectionDown)
            key("开始尝试")
            key("停止等待")
            assertEquals(1, cancelled)
            click("尝试唤醒 Mac")
            click("开始尝试")
            compose.onNodeWithText("停止等待").assertIsDisplayed()
            controller.pause().stop()
            assertEquals(2, cancelled)
            controller.restart().start().resume().visible()
            compose.waitForIdle()
            assertEquals(2, attempts)
            assertEquals(0, logins)
        }
    }
}
