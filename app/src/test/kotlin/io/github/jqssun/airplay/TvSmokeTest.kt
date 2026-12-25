package io.github.jqssun.airplay

import android.app.Application
import android.os.Looper
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.ViewModelProvider
import io.github.jqssun.airplay.viewmodel.MainViewModel
import org.junit.Rule
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class TvSmokeTest {
    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250))

    @get:Rule val compose = createEmptyComposeRule()

    @Test fun remoteOpensLibraryAndInvalidAddressesStayLocal() {
        val app = RuntimeEnvironment.getApplication() as Application
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            fun node(label: String) = compose.onNodeWithText(label, substring = true)
            compose.onNodeWithText("启动接收").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
            for (label in listOf("照片轮播", "画质 ·")) {
                node(label).assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
            }
            node("家庭媒体库").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            node("连接并浏览").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
            node("请输入 Mac 的局域网").assertIsDisplayed()
            node("Mac 地址").performTextReplacement("192.168.1.32")
            node("共享名称，例如").performTextReplacement("旅行/../其他")
            node("连接并浏览").performSemanticsAction(SemanticsActions.OnClick)
            node("请输入共享名称").assertIsDisplayed()
            node("共享名称，例如").performTextReplacement("旅行")
            node("连接并浏览").performSemanticsAction(SemanticsActions.OnClick)
            node("请输入有读取权限").assertIsDisplayed()
            compose.runOnIdle { controller.get().onBackPressedDispatcher.onBackPressed() }
            node("家庭媒体库").assertIsFocused()
            node("照片轮播").assertExists()
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun navigateDiagnosticsAndCalibration() {
        val app = RuntimeEnvironment.getApplication() as Application
        val prefs = app.getSharedPreferences(Prefs.NAME, 0)
        Prefs.AUTO_START.write(prefs, false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            val tv = controller.get()
            val model = ViewModelProvider(tv)[MainViewModel::class.java]
            fun node(label: String) = compose.onNodeWithText(label, substring = true)
            fun press(label: String) {
                node(label).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
            }
            fun key(label: String, button: Key) {
                node(label).assertIsFocused().performKeyInput { pressKey(button) }
            }
            fun back() {
                compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
                compose.waitForIdle()
            }
            node("已暂停接收").assertExists()
            compose.onNodeWithText("启动接收").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
            node("照片轮播").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
            node("画质 ·").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            node("镜像画质").assertExists()
            key("均衡    ", Key.DirectionDown)
            key("高帧率    ", Key.DirectionDown)
            key("音画校准", Key.DirectionCenter)
            node("250 ms").assertExists()
            key("减 25 ms", Key.DirectionRight)
            key("加 25 ms", Key.DirectionCenter)
            node("275 ms").assertExists()
            key("加 25 ms", Key.DirectionDown)
            key("保存", Key.DirectionCenter)
            node("镜像画质").assertExists()
            compose.waitForIdle()
            node("275 ms").assertExists()
            assertEquals(275, model.pref(Prefs.AUDIO_LATENCY_MS).value)
            press("音画校准")
            node("275 ms").assertExists()
            press("恢复默认")
            compose.waitForIdle()
            assertEquals(-1, model.pref(Prefs.AUDIO_LATENCY_MS).value)
            node("默认").assertExists()
            press("省带宽")
            compose.waitForIdle()
            node("画质 · 省带宽").assertExists()
            assertEquals("1280x720", model.pref(Prefs.RESOLUTION).value)
            assertEquals(Prefs.OFF, model.pref(Prefs.H265).value)
            press("设置")
            press("连接诊断")
            node("音乐接收").assertExists()
            press("扫码测试连接")
            node("连接诊断   /   局域网").assertExists()
            back()
            node("镜像解码").assertExists()
            back()
            node("投屏设置").assertExists()
            back()
            node("照片轮播").assertExists()
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun repeatedSessionCallbacksClearMediaStateWithoutNativeReceiver() {
        val controller = Robolectric.buildService(io.github.jqssun.airplay.service.AirPlayService::class.java)
            .create()
        val service = controller.get()
        try {
            repeat(10) {
                service.onConnectionInit()
                service.onAudioFormat(2, 352, false)
                service.onProgress(0, 44100, 441000)
                assertTrue(service.audioOnly.value)
                assertEquals(10000L, service.durationMs.value)
                service.onConnectionDestroy()
                assertFalse(service.audioOnly.value)
                assertEquals(0L, service.durationMs.value)
                service.onConnectionInit()
                service.onMirrorRunning(true)
                service.onVideoSize(1280f, 720f, 1280f, 720f)
                assertTrue(service.mirroringActive.value)
                service.onMirrorRunning(false)
                service.onConnectionDestroy()
                assertFalse(service.mirroringActive.value)
                assertFalse(service.audioOnly.value)
                assertEquals(0, service.connectionCount.value)
                settle()
            }
        } finally {
            controller.destroy()
        }
    }

    @Test fun activityCanOpenAndResumeWithoutNativeReceiver() {
        val app = RuntimeEnvironment.getApplication() as Application
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350))
            val tv = controller.get()
            assertEquals("镜屿投屏预览", tv.getString(R.string.app_name))
            assertFalse(tv.isFinishing)
            assertTrue(tv.window.decorView.isAttachedToWindow)
            controller.pause().stop().restart().start().resume().visible()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            assertFalse(tv.isDestroyed)
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
