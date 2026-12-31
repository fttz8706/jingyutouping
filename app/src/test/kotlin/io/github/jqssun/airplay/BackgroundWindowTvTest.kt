// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.service.AirPlayService.ServerState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class BackgroundWindowTvTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun withTv(
        running: Boolean = true, check: (ActivityController<MainActivity>, AirPlayService) -> Unit
    ) {
        val app: Application = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences(Prefs.NAME, 0)
        Prefs.AUTO_START.write(prefs, false)
        Prefs.RUN_IN_BACKGROUND.write(prefs, false)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val receiver = Robolectric.buildService(AirPlayService::class.java).create()
        val service = receiver.get()
        // Bind through MainActivity so onStop and the remote control share one receiver.
        if (running) {
            ReflectionHelpers.getField<MutableStateFlow<ServerState>>(service, "_serverState").value = ServerState.RUNNING
        }
        val intent = Intent(app, AirPlayService::class.java)
        shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(
            intent, ComponentName(app, AirPlayService::class.java), service.onBind(intent))
        val host = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            compose.waitForIdle()
            assertTrue(service.hostVisible)
            check(host, service)
            assertFalse(prefs[Prefs.RUN_IN_BACKGROUND])
        } finally {
            val lifecycle = host.get().lifecycle
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) host.pause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) host.stop()
            host.destroy()
            receiver.destroy()
        }
    }

    private fun key(label: String, button: Key) {
        compose.onNode(hasText(label) and isFocused()).assertIsDisplayed().performKeyInput { pressKey(button) }
        compose.waitForIdle()
    }

    private fun click(label: String) {
        compose.onNodeWithText(label).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun back(tv: MainActivity) {
        compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun openWindow() {
        click("设置")
        click("更多工具")
        key("手机工具    ·    统一扫码", Key.DirectionDown)
        key("播放视频直链", Key.DirectionDown)
        key("DLNA 接收    ·    试用", Key.DirectionDown)
        key("本地播放免打扰", Key.DirectionDown)
        key("离开后保留接收", Key.DirectionCenter)
    }

    private fun leaveAndReturn(host: ActivityController<MainActivity>, service: AirPlayService) {
        host.pause().stop()
        assertTrue(service.keepInBackground)
        assertTrue(service.backgroundWindow.value.started)
        host.restart().start().resume().visible().windowFocusChanged(true)
        compose.waitForIdle()
        assertTrue(service.hostVisible)
        assertEquals(ServerState.RUNNING, service.serverState.value)
    }

    @Test fun focusDoesNotArmAndAllDurationsAreReachableBeforeLeaving() = withTv { host, service ->
        openWindow()
        key("30 分钟", Key.DirectionUp)
        assertEquals(0, service.backgroundWindow.value.minutes)
        for (minutes in listOf(15, 30, 60, 120)) {
            val label = "$minutes 分钟"
            key(label, Key.DirectionCenter)
            compose.onNode(hasText(label) and hasText("当前")).assertIsFocused().assertIsDisplayed()
            assertEquals(minutes, service.backgroundWindow.value.minutes)
            assertFalse(service.backgroundWindow.value.started)
            if (minutes != 120) key(label, Key.DirectionDown)
        }
        back(host.get())
        compose.onNode(hasText("离开后保留接收") and hasText("120 分钟")).assertIsFocused()
        key("离开后保留接收", Key.DirectionCenter)
        compose.onNodeWithText("120 分钟").assertIsFocused()
        back(host.get())
        back(host.get())
        compose.onNodeWithText("更多工具").assertIsFocused()
    }

    @Test fun changingAStartedWindowRequiresClosingItFirst() = withTv { host, service ->
        openWindow()
        key("30 分钟", Key.DirectionCenter)
        back(host.get())
        leaveAndReturn(host, service)
        key("离开后保留接收", Key.DirectionCenter)
        key("30 分钟", Key.DirectionDown)
        key("60 分钟", Key.DirectionCenter)
        compose.onNodeWithText("已开始计时，调整时长请先关闭。").assertExists()
        assertEquals(30, service.backgroundWindow.value.minutes)
        assertTrue(service.backgroundWindow.value.started)
        key("60 分钟", Key.DirectionDown)
        key("120 分钟", Key.DirectionDown)
        key("关闭", Key.DirectionCenter)
        assertEquals(0, service.backgroundWindow.value.minutes)
        assertFalse(service.backgroundWindow.value.started)
        key("关闭", Key.DirectionUp)
        key("120 分钟", Key.DirectionCenter)
        assertEquals(120, service.backgroundWindow.value.minutes)
        assertFalse(service.backgroundWindow.value.started)
    }

    @Test fun pausedReceiverStaysOffWhenSelectingADuration() = withTv(running = false) { _, service ->
        openWindow()
        key("30 分钟", Key.DirectionCenter)
        compose.onNodeWithText("请先回到首页启动接收。").assertExists()
        assertEquals(0, service.backgroundWindow.value.minutes)
        assertEquals(ServerState.STOPPED, service.serverState.value)
    }

    @Test fun leavingClosesPhotosAndTheLibraryEvenWithTwoHoursOfAirPlay() = withTv { host, service ->
        assertTrue(service.setBackgroundWindow(120))
        for ((entry, content) in listOf("照片轮播" to "投放到大屏", "家庭媒体库" to "自动查找 Mac")) {
            click(entry)
            compose.onNodeWithText(content).assertIsDisplayed()
            leaveAndReturn(host, service)
            compose.onNodeWithText(content).assertDoesNotExist()
            compose.onNodeWithText(entry).assertIsFocused()
            assertEquals(120, service.backgroundWindow.value.minutes)
        }
    }
}
