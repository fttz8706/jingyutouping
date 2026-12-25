package io.github.jqssun.airplay

import android.app.Application
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.photo.PhotoAlbum
import io.github.jqssun.airplay.ui.PhotoViewer
import io.github.jqssun.airplay.ui.LibraryBrowser
import io.github.jqssun.airplay.ui.MovieMenu
import io.github.jqssun.airplay.ui.RemoteLink
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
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

    @Test fun albumControlsWorkWithRemoteAndRequireRemovalConfirmation() {
        val app = RuntimeEnvironment.getApplication() as Application
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            val tv = controller.get()
            val album = PhotoAlbum(1024 * 1024)
            val jpeg = java.io.ByteArrayOutputStream().use { out ->
                android.graphics.Bitmap.createBitmap(64, 40, android.graphics.Bitmap.Config.ARGB_8888)
                    .compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out)
                out.toByteArray()
            }
            repeat(3) { album.append(jpeg.clone(), 0) }
            compose.runOnIdle {
                tv.setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            PhotoViewer(album, album.slide.collectAsState().value)
                        }
                    }
                }
            }
            fun key(button: Key) {
                compose.onRoot().performKeyInput { pressKey(button) }
                compose.waitForIdle()
            }
            fun select(label: String, button: Key) {
                compose.onNodeWithText(label).assertIsFocused().performKeyInput { pressKey(button) }
            }
            key(Key.DirectionRight)
            assertEquals(1, album.slide.value.index)
            key(Key.DirectionCenter)
            assertTrue(album.slide.value.auto)
            key(Key.DirectionUp)
            assertFalse(album.slide.value.auto)
            select("切换间隔    5 秒", Key.DirectionCenter)
            select("切换间隔    10 秒", Key.DirectionDown)
            select("播放顺序    按添加顺序", Key.DirectionCenter)
            select("播放顺序    随机", Key.DirectionDown)
            select("播到最后    循环播放", Key.DirectionCenter)
            select("播到最后    停在末张", Key.DirectionDown)
            select("向右旋转 90°", Key.DirectionCenter)
            assertEquals(90, album.slide.value.rotation)
            select("向右旋转 90°", Key.DirectionDown)
            select("移除当前照片", Key.DirectionCenter)
            assertEquals(3, album.slide.value.count)
            select("再按确认移除这张", Key.DirectionCenter)
            compose.onNodeWithText("轮播设置").assertDoesNotExist()
            assertEquals(2, album.slide.value.count)
            assertEquals(0, album.slide.value.rotation)
            key(Key.DirectionUp)
            compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithText("轮播设置").assertDoesNotExist()
            key(Key.DirectionRight)
            assertEquals(1, album.slide.value.index)
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun queueAndPlayerSettingsCanBeUsedWithDpad() {
        val app = RuntimeEnvironment.getApplication() as Application
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            val tv = controller.get()
            val library = LibraryStore(app)
            val folder = Folder.parse("192.168.1.23", "家庭视频")
            val film = Entry("旅行录像.mp4", false, 999, 11)
            val catalog = Catalog(listOf(film))
            val queue = mutableStateOf(MovieQueue())
            val remote = RemoteLink()
            val menu = mutableStateOf(false)
            val audio = mutableStateOf("中文")
            val caption = mutableStateOf("外挂 SRT")
            compose.runOnIdle {
                tv.setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            if (!menu.value) {
                                LibraryBrowser(folder, catalog, library, "home", null, false, false,
                                    queue.value, false, { queue.value = it }, {}, { menu.value = true },
                                    {}, {}, {}, {}, {})
                            } else {
                                MovieMenu(remote, audio.value, caption.value, 1, true,
                                    MovieStats(12, 3, 5, 0, 0, 1),
                                    { audio.value = "英语" }, { caption.value = "关闭" }, {}, {},
                                    { menu.value = false })
                            }
                        }
                    }
                }
            }
            fun key(label: String, key: Key) = compose.onNodeWithText(label)
                .assertIsFocused().performKeyInput { pressKey(key) }
            key(film.name, Key.DirectionRight)
            compose.onNodeWithText("队列 1").assertExists()
            assertEquals(listOf(film), queue.value.entries)
            key(film.name, Key.DirectionRight)
            compose.onNodeWithText("队列 1").assertDoesNotExist()
            assertTrue(queue.value.entries.isEmpty())
            key(film.name, Key.DirectionCenter)
            compose.onNodeWithText("已缓冲  12 秒").assertIsDisplayed()
            compose.onNodeWithText("视频丢帧").assertIsDisplayed()
            compose.onNodeWithText("自动恢复读取").assertIsDisplayed()
            key("开启手机遥控", Key.DirectionDown)
            key("音轨", Key.DirectionCenter)
            compose.onNodeWithText("英语").assertExists()
            key("音轨", Key.DirectionDown)
            key("字幕", Key.DirectionCenter)
            compose.onNodeWithText("关闭").assertExists()
            compose.onNodeWithText("返回影片").assertIsDisplayed()
            compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithText(film.name).assertIsFocused()
        } finally {
            controller.pause().stop().destroy()
        }
    }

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

    @Test fun abnormalVolumeAndDimensionsDoNotCorruptTheLastGoodState() {
        val controller = Robolectric.buildService(io.github.jqssun.airplay.service.AirPlayService::class.java)
            .create()
        val service = controller.get()
        try {
            service.onClientVolume(-15f)
            service.onVideoSize(1920f, 1080f, 1920f, 1080f)
            for (value in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
                service.onClientVolume(value)
                service.onVideoSize(1920f, 1080f, value, 1080f)
                service.onVideoSize(1920f, 1080f, 1920f, value)
            }
            service.onVideoSize(1920f, 1080f, 100000f, 100000f)
            service.onVideoSize(1920f, 1080f, 0.5f, 1080f)
            assertEquals("1920x1080", service.videoResolution.value)
            assertEquals(0.5f, service.clientVolume(), 0.001f)
            settle()
        } finally { controller.destroy() }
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
