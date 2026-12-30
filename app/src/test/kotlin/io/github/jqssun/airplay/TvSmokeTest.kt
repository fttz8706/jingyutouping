package io.github.jqssun.airplay

import android.app.Application
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.photo.PhotoAlbum
import io.github.jqssun.airplay.audio.MusicSleepTimer
import io.github.jqssun.airplay.audio.TrackInfo
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.service.CastMode
import io.github.jqssun.airplay.service.CastControl
import io.github.jqssun.airplay.service.CastReport
import io.github.jqssun.airplay.service.CastEnd
import io.github.jqssun.airplay.service.MirrorCounts
import io.github.jqssun.airplay.ui.ReportScreen
import io.github.jqssun.airplay.service.PairingRequests
import io.github.jqssun.airplay.ui.CastActions
import io.github.jqssun.airplay.ui.ClipProgress
import io.github.jqssun.airplay.ui.ClipScreen
import io.github.jqssun.airplay.clip.ClipState
import io.github.jqssun.airplay.ui.MirrorViewport
import io.github.jqssun.airplay.ui.PairingPanel
import io.github.jqssun.airplay.ui.MusicScreen
import io.github.jqssun.airplay.ui.PhotoViewer
import io.github.jqssun.airplay.ui.LibraryBrowser
import io.github.jqssun.airplay.ui.RecentBrowser
import io.github.jqssun.airplay.ui.ShareForm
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
import kotlinx.coroutines.Job
import org.junit.Rule
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class TvSmokeTest {
    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250))

    @get:Rule val compose = createEmptyComposeRule()

    @Test fun remoteCanHideRestoreAndChooseDeviceSwitch() {
        val app = RuntimeEnvironment.getApplication() as Application
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            var muted = false
            var switches = 0
            val control = CastControl(android.os.SystemClock::elapsedRealtime) { muted = it }
            control.start(CastMode.MIRROR)
            val menu = mutableStateOf(false)
            compose.runOnIdle {
                controller.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            val session = control.session.collectAsState().value!!
                            MirrorViewport(session, { control.toggle(session) }, { menu.value = true }) {
                                androidx.compose.material3.Text("镜像内容")
                            }
                            if (menu.value) CastActions(session, "客厅电视", { menu.value = false },
                                { switches++; menu.value = false }, { control.toggle(session) }) {
                                CastReport(5, CastMode.MIRROR, 0, 60000, mirror = MirrorCounts(600, 598, 2, 3, 0))
                            }
                        }
                    }
                }
            }
            fun key(button: Key) = compose.onRoot().performKeyInput { pressKey(button) }
            key(Key.DirectionCenter)
            compose.onNodeWithText("镜像内容").assertDoesNotExist()
            compose.onNodeWithText("画面已遮挡，声音已静音").assertIsDisplayed()
            assertTrue(muted)
            key(Key.DirectionCenter)
            compose.onNodeWithText("镜像内容").assertIsDisplayed()
            assertFalse(muted)
            key(Key.DirectionDown)
            compose.onNodeWithText("本次画面延时    ‹    0 ms    ›").assertIsDisplayed()
            key(Key.DirectionRight)
            compose.onNodeWithText("本次画面延时    ‹    20 ms    ›").assertIsDisplayed()
            key(Key.DirectionLeft)
            assertEquals(0, control.session.value!!.adjustment.delayMs.value)
            key(Key.DirectionCenter)
            compose.onNodeWithText("本次画面延时", substring = true).assertDoesNotExist()
            assertFalse(muted)
            key(Key.DirectionUp)
            compose.onNodeWithText("继续投屏").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithText("结束投屏，换设备").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithText("遮挡画面并静音").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithText("实时投屏报告").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("输入 600 帧", substring = true).assertIsDisplayed()
            compose.onNodeWithText("返回本次投屏").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            assertFalse(muted)
            compose.onNodeWithText("继续投屏").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithText("结束投屏，换设备").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("本次投屏").assertDoesNotExist()
            assertEquals(1, switches)
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun browseFiveReportsAndConfirmClearWithRemote() {
        val app = RuntimeEnvironment.getApplication() as Application
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            val reports = mutableStateOf((1L..5L).map {
                CastReport(it, if (it == 2L) CastMode.VIDEO else CastMode.MIRROR, it * 60000L, 10000,
                    CastEnd.DISCONNECTED, mirror = MirrorCounts(it * 100, 80), retries = 1,
                    peakHeap = 80, minAvailable = 450)
            })
            compose.runOnIdle {
                controller.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame { ReportScreen(reports.value, { reports.value = emptyList() }) {} }
                    }
                }
            }
            fun down() = compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
            fun select(label: String) = compose.onNodeWithText(label).assertIsFocused()
                .performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("输入 100 帧", substring = true).assertIsDisplayed()
            down()
            compose.onNodeWithText("直投已重试").assertIsDisplayed()
            repeat(3) { down() }
            compose.onNodeWithText("输入 500 帧", substring = true).assertIsDisplayed()
            down()
            select("清空报告")
            select("保留报告")
            assertEquals(5, reports.value.size)
            compose.onNodeWithText("清空报告").performSemanticsAction(SemanticsActions.OnClick)
            compose.onNodeWithText("保留报告").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            select("确认清空")
            compose.onNodeWithText("还没有投屏报告").assertIsDisplayed()
            compose.onNodeWithText("返回连接诊断").assertIsFocused()
            assertTrue(reports.value.isEmpty())
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun pairingStartsWithCancelAndOnlyRevealsAfterApproval() {
        val app = RuntimeEnvironment.getApplication() as Application
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            val pairing = PairingRequests()
            pairing.request("9876", true)
            compose.runOnIdle {
                controller.get().setContent {
                    AirPlayTheme {
                        pairing.prompt.collectAsState().value?.let { request ->
                            PairingPanel(request) { if (it) pairing.reveal(request) else pairing.clear(request) }
                        }
                    }
                }
            }
            compose.onNodeWithText("9876").assertDoesNotExist()
            compose.onNodeWithText("取消请求").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithText("允许显示").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("9876").assertIsDisplayed()
            compose.onNodeWithText("收起").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("9876").assertDoesNotExist()
            assertNull(pairing.prompt.value)
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun mirrorMuteAndPendingPairingRespectServiceBoundaries() {
        val controller = Robolectric.buildService(AirPlayService::class.java).create()
        val service = controller.get()
        try {
            Prefs.CONFIRM_PIN.write(service.getSharedPreferences(Prefs.NAME, 0), true)
            service.onDisplayPin("1234")
            assertNull(service.prompt.value!!.digits)
            val old = service.prompt.value!!
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(46))
            assertNull(service.prompt.value)
            service.onDisplayPin("5678")
            service.answerPin(old, true)
            assertNull(service.prompt.value!!.digits)
            repeat(50) {
                service.onConnectionInit()
                service.onMirrorRunning(true)
                service.onVideoSize(1280f, 720f, 1280f, 720f)
                assertNull(service.prompt.value)
                val mirror = service.casting.value!!
                service.togglePrivacy(mirror)
                service.onDisplayPin("7777")
                assertNull(service.prompt.value)
                repeat(50) { service.onClientVolume(-15f) }
                service.onVideoSize(720f, 1280f, 720f, 1280f)
                settle()
                assertTrue(service.casting.value!!.hidden)
                assertEquals(0f, service.audioRenderer.outputGain, 0f)
                service.onConnectionDestroy()
                assertNull(service.casting.value)
                service.onConnectionInit()
                service.onAudioFormat(2, 352, false)
                service.togglePrivacy(mirror)
                assertEquals(CastMode.MUSIC, service.casting.value!!.mode)
                assertEquals(1f, service.audioRenderer.outputGain, 0f)
                service.onClientVolume(-12f)
                settle()
                assertEquals(0.25119f, service.audioRenderer.outputGain, 0.0001f)
                service.onConnectionDestroy()
                service.onProgress(0, 44100, 441000)
                assertEquals(0L, service.durationMs.value)
            }
        } finally { controller.destroy() }
    }

    @Test fun musicRemoteChangesAndCancelsTimerAndWakesWithoutClickingThrough() {
        val app = RuntimeEnvironment.getApplication() as Application
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val music = Robolectric.buildService(AirPlayService::class.java).create()
        try {
            controller.windowFocusChanged(true)
            val service = music.get()
            service.onConnectionInit()
            service.onAudioFormat(2, 352, false)
            service.onProgress(0, 44100, 441000)
            settle()
            val timer = MusicSleepTimer(android.os.SystemClock::elapsedRealtime)
            timer.begin()
            val tv = controller.get()
            val track = mutableStateOf(TrackInfo("山间的夜晚", "我的录音", "旅行"))
            compose.runOnIdle {
                tv.setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            MusicScreen(track.value, service.dacpPlayer, timer.state.collectAsState().value,
                                { expected, minutes -> assertTrue(timer.set(expected, minutes)) })
                        }
                    }
                }
            }
            fun key(button: Key) {
                compose.onRoot().performKeyInput { pressKey(button) }
                compose.waitForIdle()
            }
            fun select(label: String, key: Key) = compose.onNodeWithText(label)
                .assertIsFocused().performKeyInput { pressKey(key) }
            compose.onNodeWithText("山间的夜晚").assertIsDisplayed()
            key(Key.DirectionDown)
            select("睡眠设置", Key.DirectionCenter)
            select("15 分钟", Key.DirectionRight)
            select("30 分钟", Key.DirectionCenter)
            compose.onNodeWithText("剩余 ", substring = true).assertIsFocused()
            assertEquals(30, timer.state.value!!.minutes)
            key(Key.DirectionCenter)
            select("15 分钟", Key.DirectionRight)
            select("30 分钟", Key.DirectionRight)
            select("60 分钟", Key.DirectionCenter)
            val active = timer.state.value!!
            assertEquals(60, active.minutes)
            key(Key.DirectionRight)
            select("立即暗屏", Key.DirectionCenter)
            compose.onNodeWithText("按方向键恢复", substring = true).assertIsDisplayed()
            compose.runOnIdle { track.value = TrackInfo("海边的夜晚", "第二段录音") }
            compose.onNodeWithText("海边的夜晚").assertIsDisplayed()
            key(Key.DirectionCenter)
            compose.onNodeWithText("按方向键恢复", substring = true).assertDoesNotExist()
            select("立即暗屏", Key.DirectionLeft)
            assertSame(active, timer.state.value)
            key(Key.DirectionCenter)
            select("15 分钟", Key.DirectionRight)
            select("30 分钟", Key.DirectionRight)
            select("60 分钟", Key.DirectionRight)
            select("取消定时", Key.DirectionCenter)
            assertFalse(timer.state.value!!.armed)
            select("睡眠设置", Key.DirectionCenter)
            select("15 分钟", Key.DirectionDown)
            select("自动暗屏", Key.DirectionCenter)
            compose.onNodeWithText("已关闭").assertIsDisplayed()
            compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithText("自动暗屏已关闭").assertIsDisplayed()
        } finally {
            controller.pause().stop().destroy()
            music.destroy()
        }
    }

    @Test fun idleCoverRespectsActivityAndCanBeDisabledWithoutRemotePlaybackControls() {
        val app = RuntimeEnvironment.getApplication() as Application
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            val tv = controller.get()
            compose.runOnIdle {
                tv.setContent {
                    AirPlayTheme {
                        TelevisionFrame { MusicScreen(TrackInfo(), null, null, { _, _ -> fail() }) }
                    }
                }
            }
            fun key(button: Key) = compose.onRoot().performKeyInput { pressKey(button) }
            fun waitFor(ms: Long) { compose.mainClock.advanceTimeBy(ms) }
            waitFor(45_000)
            key(Key.DirectionRight)
            waitFor(30_000)
            compose.onNodeWithText("立即暗屏").assertIsFocused()
            waitFor(31_000)
            compose.onNodeWithText("按方向键恢复").assertIsDisplayed()
            key(Key.DirectionLeft)
            compose.onNodeWithText("睡眠设置").assertIsFocused()
            key(Key.DirectionCenter)
            compose.onNodeWithText("自动暗屏").assertIsFocused()
            key(Key.DirectionCenter)
            compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
            waitFor(61_000)
            compose.onNodeWithText("自动暗屏已关闭").assertIsDisplayed()
            key(Key.DirectionRight)
            key(Key.DirectionCenter)
            compose.onNodeWithText("按方向键恢复").assertIsDisplayed()
            compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithText("隔空播放").assertIsDisplayed()
        } finally { controller.pause().stop().destroy() }
    }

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

    @Test fun choosingAnotherMacRequiresFreshCredentialsAndCanChangeDefault() {
        val app = RuntimeEnvironment.getApplication()
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            val a = Folder.parse("192.168.1.23", "家庭视频")
            val b = Folder.parse("192.168.1.24", "旅行")
            val favorites = mutableStateOf(listOf(a,b))
            compose.runOnIdle {
                controller.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            ShareForm(a, favorites.value, { favorites.value = it }, { fail("Unexpected address change") }) { _, _ ->
                                fail("Choosing an address must never connect automatically")
                            }
                        }
                    }
                }
            }
            fun click(label: String) = compose.onNodeWithText(label).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.OnClick)
            compose.onNodeWithText("Mac 账户名").performTextReplacement("viewer")
            compose.onNodeWithText("密码").performTextReplacement("sample")
            click("收藏目录  ·  2")
            compose.onNodeWithText(a.label).assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithText(b.label).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            click("设为默认目录")
            compose.onNodeWithText(b.label).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            assertEquals(listOf(b,a), favorites.value)
            click("使用此目录")
            compose.onNodeWithText(b.host).assertIsDisplayed()
            compose.onNodeWithText("Mac 账户名").assertIsFocused()
            compose.onNodeWithText("viewer").assertDoesNotExist()
            compose.onNodeWithText("Mac 账户名").performTextReplacement("newviewer")
            click("连接并浏览")
            compose.onNodeWithText("请输入有读取权限", substring = true).assertIsDisplayed()
            click("收藏目录  ·  2")
            click(b.label)
            click("移除收藏")
            assertEquals(2, favorites.value.size)
            click("再按确认移除收藏")
            click("返回登录页")
            compose.onNodeWithText(b.host).assertDoesNotExist()
            assertEquals(listOf(a), favorites.value)
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun recentAllowsDpadRemovalOfOneRecordAndConfirmsClearingAllAccounts() {
        val app = RuntimeEnvironment.getApplication()
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            val store = LibraryStore(app)
            val folder = Folder.parse("192.168.1.23", "家庭视频")
            val film = Entry("旅行录像.mp4", false, 999, 11)
            val other = film.copy(name = "晚会.mp4")
            val catalog = Catalog(listOf(film, other))
            val id = film.identity(folder, "home")
            val otherId = other.identity(folder, "home")
            store.record(id, 15000, 120000)
            store.record(otherId, 10000, 120000)
            store.record("elsewhere", 17000, 120000)
            var opened: Entry? = null
            compose.runOnIdle {
                controller.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            RecentBrowser(folder, catalog, store, "home", film.name, { opened = it }, {},
                                browse = { error("Unexpected SMB listing") },
                                openFavorite = { _, _ -> fail("Unexpected folder change") })
                        }
                    }
                }
            }
            compose.waitUntil(10000) { compose.onAllNodes(hasText(film.name) and isFocused())
                .fetchSemanticsNodes().isNotEmpty() }
            fun right() = compose.onNodeWithText(film.name).performKeyInput { pressKey(Key.DirectionRight) }
            right()
            compose.onNodeWithText("再按右键移除这条进度").assertIsDisplayed()
            assertEquals(15000L, store.point(id))
            right()
            compose.onNodeWithText(film.name).assertDoesNotExist()
            compose.onNodeWithText(other.name).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.runOnIdle { assertEquals(other, opened) }
            assertEquals(0L, store.point(id))
            assertEquals(10000L, store.point(otherId))
            compose.onNodeWithText("清除观看进度").performSemanticsAction(SemanticsActions.OnClick)
            assertEquals(17000L, store.point("elsewhere"))
            compose.onNodeWithText("确认清除全部进度").performSemanticsAction(SemanticsActions.OnClick)
            compose.onNodeWithText("返回影片目录").assertIsFocused()
            assertEquals(0L, store.point("elsewhere"))
            assertEquals(0L, store.point(otherId))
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

    @Test fun openVideoTransferAndRestoreHomeFocus() {
        val app = RuntimeEnvironment.getApplication() as Application
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            val tv = controller.get()
            compose.onNodeWithText("扫码发视频").assertIsDisplayed()
            compose.onNodeWithText("设置").assertIsDisplayed()
            compose.onNodeWithText("启动接收").performKeyInput { repeat(4) { pressKey(Key.DirectionRight) } }
            compose.onNodeWithText("扫码发视频").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("扫码发视频   /", substring = true).assertIsDisplayed()
            compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithText("扫码发视频").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
            compose.onNodeWithText("设置").assertIsFocused()
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun videoTransferOffersRetryAndShowsCommittedBytes() {
        val app = RuntimeEnvironment.getApplication() as Application
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            val state = mutableStateOf<ClipState?>(null)
            compose.runOnIdle {
                controller.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            val snapshot = state.value
                            if (snapshot == null) ClipScreen("", "客厅电视") {} else ClipProgress(snapshot)
                        }
                    }
                }
            }
            compose.onNodeWithText("重新连接").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("请先将电视接入局域网", substring = true).assertIsDisplayed()
            compose.runOnIdle { state.value = ClipState(paired = true, received = 524288L, total = 1048576L) }
            compose.onNodeWithText("50%    ·    512 / 1024 KiB").assertIsDisplayed()
            // Last block of the bundled sync clip ends partway through a KiB.
            compose.runOnIdle { state.value = ClipState(paired = true, received = 542491L, total = 542491L) }
            compose.onNodeWithText("100%    ·    530 / 530 KiB").assertIsDisplayed()
            compose.runOnIdle { state.value = ClipState(paired = true, error = "space") }
            compose.onNodeWithText("电视可用空间不足", substring = true).assertIsDisplayed()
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

    @Test fun remoteCanCancelAQueuedReceiverAndTryAgain() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences(Prefs.NAME, 0)
        Prefs.AUTO_START.write(prefs, false)
        val host = Robolectric.buildActivity(MainActivity::class.java).setup()
        val receiver = Robolectric.buildService(AirPlayService::class.java).create()
        val service = receiver.get()
        try {
            host.windowFocusChanged(true)
            val model = ViewModelProvider(host.get())[MainViewModel::class.java]
            compose.runOnIdle { model.bindService(service) }
            withReceiverStartupBlocked {
                repeat(2) {
                    compose.onNodeWithText("启动接收").assertIsFocused()
                        .performKeyInput { pressKey(Key.DirectionCenter) }
                    compose.onNodeWithText("取消启动").assertIsFocused()
                    assertTrue(Prefs.AUTO_START.read(prefs))
                    assertEquals(AirPlayService.ServerState.STARTING, service.serverState.value)
                    val pending = ReflectionHelpers.getField<Job>(service, "startupJob")
                    assertTrue(pending.isActive)
                    compose.onNodeWithText("取消启动").performKeyInput { pressKey(Key.DirectionCenter) }
                    compose.onNodeWithText("启动接收").assertIsFocused()
                    assertTrue(pending.isCancelled)
                    assertFalse(Prefs.AUTO_START.read(prefs))
                    assertEquals(AirPlayService.ServerState.STOPPED, service.serverState.value)
                }
            }
            settle()
            compose.onNodeWithText("已暂停接收").assertIsDisplayed()
            assertNull(service.startupIssue.value)
            assertEquals(0L, ReflectionHelpers.getField<Long>(service, "nativeHandle"))
        } finally {
            host.pause().stop().destroy()
            receiver.destroy()
        }
    }

    @Test fun pendingVideoHasOnlyACancelActionAndLingeringPollsCannotStealFocus() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences(Prefs.NAME, 0)
        Prefs.AUTO_START.write(prefs, false)
        val host = Robolectric.buildActivity(MainActivity::class.java).setup()
        val receiver = Robolectric.buildService(AirPlayService::class.java).create()
        try {
            host.windowFocusChanged(true)
            val model = ViewModelProvider(host.get())[MainViewModel::class.java]
            compose.runOnIdle { model.bindService(receiver.get()) }
            compose.onNodeWithText("设置").performSemanticsAction(SemanticsActions.OnClick)
            compose.onNodeWithText("电视名称").assertIsFocused()
            compose.runOnIdle { receiver.get().onVideoSessionPoll() }
            compose.onNodeWithText("正在等待视频").assertIsDisplayed()
            compose.onNodeWithText("取消等待").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("电视名称").assertIsFocused()
            compose.runOnIdle { receiver.get().onVideoSessionPoll() }
            compose.onNodeWithText("取消等待").assertDoesNotExist()
            compose.onNodeWithText("电视名称").assertIsFocused()
        } finally {
            host.pause().stop().destroy()
            receiver.destroy()
        }
    }

    @Config(sdk = [24], qualifiers = "zh-rCN-w640dp-h360dp-land-television-mdpi-notouch-dpad")
    @Test fun android7KeepsRemoteFocusWhileStarting() = checkCompactHome()

    @Config(sdk = [34], qualifiers = "zh-rCN-w640dp-h360dp-land-television-mdpi-notouch-dpad")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun compactHomeKeepsRemoteFocusWhileStartingAndFitsLongLabels() = checkCompactHome()

    private fun checkCompactHome() {
        val app = RuntimeEnvironment.getApplication()
        if (android.os.Build.VERSION.SDK_INT < 26) {
            // Robolectric on API 24 omits the signature grant from the AndroidX merged manifest.
            shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        }
        val prefs = app.getSharedPreferences(Prefs.NAME, 0)
        Prefs.AUTO_START.write(prefs, false)
        val host = Robolectric.buildActivity(MainActivity::class.java).setup()
        val receiver = Robolectric.buildService(AirPlayService::class.java).create()
        val state = ReflectionHelpers.getField<
            kotlinx.coroutines.flow.MutableStateFlow<AirPlayService.ServerState>>(receiver.get(), "_serverState")
        try {
            host.windowFocusChanged(true)
            val model = ViewModelProvider(host.get())[MainViewModel::class.java]
            compose.runOnIdle { model.bindService(receiver.get()) }
            fun right(label: String) = compose.onNodeWithText(label).assertIsFocused()
                .performKeyInput { pressKey(Key.DirectionRight) }
            right("启动接收")
            right("照片轮播")
            // Select the widest label through the same focus path as the TV remote.
            compose.onNodeWithText("画质 · 均衡").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("均衡    ", substring = true).assertIsFocused()
                .performKeyInput { pressKey(Key.DirectionUp) }
            compose.onNodeWithText("省带宽    ", substring = true).assertIsFocused()
                .performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("画质 · 省带宽").assertIsFocused()
            assertEquals("1280x720", model.pref(Prefs.RESOLUTION).value)
            assertEquals(30, model.pref(Prefs.MAX_FPS).value)
            assertEquals("1280x720", Prefs.RESOLUTION.read(prefs))
            compose.runOnIdle { state.value = AirPlayService.ServerState.STARTING }
            compose.onNodeWithText("取消启动").assertIsDisplayed()
            compose.onNodeWithText("画质 · 省带宽").assertIsFocused()
            compose.runOnIdle { state.value = AirPlayService.ServerState.RUNNING }
            compose.onNodeWithText("投屏指南").assertIsDisplayed()
            right("画质 · 省带宽")
            right("家庭媒体库")
            right("扫码发视频")
            compose.onNodeWithText("设置").assertIsFocused()
            for (text in listOf("投屏指南", "照片轮播", "画质 · 省带宽", "家庭媒体库", "扫码发视频", "设置")) {
                val label = compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
                val bounds = label.fetchSemanticsNode().boundsInRoot
                label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { getResult ->
                    val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                    assertTrue(getResult(results))
                    // Paragraph width includes rounding at fractional TV density. Compare the
                    // actual line to the visible label bounds and verify that all glyphs fit.
                    val layout = results.single()
                    assertEquals(text, 1, layout.lineCount)
                    assertFalse(text, layout.isLineEllipsized(0))
                    assertEquals(text, layout.layoutInput.text.text)
                    assertTrue(text, bounds.width > 0 && bounds.height > 0)
                    // API 24 legacy graphics simulates a 36 px line for every font and
                    // reports an empty visible range in a 32 px button. Measure the actual
                    // visible glyphs on the native renderer with exactly the same viewport.
                    if (android.os.Build.VERSION.SDK_INT >= 26) {
                        assertTrue(text, layout.getLineRight(0) > layout.getLineLeft(0))
                        assertTrue(text, layout.getLineLeft(0) >= -1f)
                        assertTrue(text, layout.getLineRight(0) <= bounds.width + 1f)
                        assertEquals(text, text.length, layout.getLineEnd(0, visibleEnd = true))
                        assertTrue(text, layout.getLineBottom(0) <= bounds.height + 1f)
                    }
                }
            }
        } finally {
            host.pause().stop().destroy()
            receiver.destroy()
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
            node("音画校准").assertIsFocused()
            assertEquals(275, model.pref(Prefs.AUDIO_LATENCY_MS).value)
            press("音画校准")
            node("275 ms").assertExists()
            press("恢复默认")
            compose.waitForIdle()
            assertEquals(-1, model.pref(Prefs.AUDIO_LATENCY_MS).value)
            node("默认").assertExists()
            press("镜像优化")
            assertTrue(model.pref(Prefs.MIRROR_PROTECT).value)
            assertFalse(model.pref(Prefs.AUTO_QUALITY).value)
            key("流畅保护", Key.DirectionCenter)
            key("流畅保护", Key.DirectionDown)
            key("自动画质", Key.DirectionCenter)
            compose.waitForIdle()
            assertFalse(model.pref(Prefs.MIRROR_PROTECT).value)
            assertTrue(model.pref(Prefs.AUTO_QUALITY).value)
            key("自动画质", Key.DirectionDown)
            key("返回画质设置", Key.DirectionCenter)
            node("镜像优化").assertIsFocused()
            press("省带宽")
            compose.waitForIdle()
            node("画质 · 省带宽").assertExists()
            assertEquals("1280x720", model.pref(Prefs.RESOLUTION).value)
            assertEquals(Prefs.OFF, model.pref(Prefs.H265).value)
            compose.onNodeWithText("设置").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
            press("设备切换与配对")
            compose.onNodeWithText("防抢投").assertIsFocused()
            val confirm = compose.onNodeWithText("显示前确认").assertIsDisplayed()
            val initial = model.pref(Prefs.CONFIRM_PIN).value
            confirm.performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
            assertEquals(!initial, model.pref(Prefs.CONFIRM_PIN).value)
            confirm.performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
            assertEquals(initial, model.pref(Prefs.CONFIRM_PIN).value)
            back()
            node("设备切换与配对").assertIsFocused()
            press("连接诊断")
            node("音乐接收").assertExists()
            press("投屏报告与电视资源")
            node("电视当前状态").assertIsDisplayed()
            node("还没有投屏报告").assertIsDisplayed()
            key("返回连接诊断", Key.DirectionCenter)
            node("投屏报告与电视资源").assertIsFocused()
            press("扫码测试连接")
            node("连接诊断   /   局域网").assertExists()
            back()
            node("镜像解码").assertExists()
            node("扫码测试连接").assertIsFocused()
            back()
            node("投屏设置").assertExists()
            node("连接诊断").assertIsFocused()
            back()
            node("照片轮播").assertExists()
            compose.onNodeWithText("设置").assertIsFocused()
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
            service.onVideoSize(1920f, 1080f, 100000f, 20f)
            service.onVideoSize(1920f, 1080f, 8192f, 8192f)
            assertEquals("1920x1080", service.videoResolution.value)
            assertEquals(0.5f, service.clientVolume(), 0.001f)
            settle()
        } finally { controller.destroy() }
    }

    @Test fun serviceSleepTimerExpiresInBackgroundAndDoesNotAffectReplacementStream() {
        val controller = Robolectric.buildService(AirPlayService::class.java).create()
        val service = controller.get()
        val main = shadowOf(Looper.getMainLooper())
        // Simulate a started receiver without loading JNI. Background expiry exercises stopServer().
        val server = ReflectionHelpers.getField<
            kotlinx.coroutines.flow.MutableStateFlow<AirPlayService.ServerState>>(service, "_serverState")
        try {
            server.value = AirPlayService.ServerState.RUNNING
            service.onConnectionInit()
            service.onAudioFormat(2, 352, false)
            fun arm(minutes: Int) = assertTrue(service.setMusicSleep(service.musicSleep.value!!, minutes))
            arm(15)
            val first = service.musicSleep.value!!
            main.idleFor(Duration.ofMinutes(14))
            service.onProgress(0, 44100, 441000)
            service.onConnectionInit()
            service.onConnectionDestroy()
            assertSame(first, service.musicSleep.value)
            service.onAudioFormat(2, 352, false)
            assertFalse(service.setMusicSleep(first, 30))
            assertFalse(service.musicSleep.value!!.armed)
            main.idleFor(Duration.ofMinutes(2))
            assertEquals(1, service.connectionCount.value)
            arm(15)
            service.onAudioTeardown()
            assertNull(service.musicSleep.value)
            service.onAudioFormat(2, 352, false)
            arm(15)
            service.onMirrorRunning(true)
            assertNull(service.musicSleep.value)
            service.onMirrorRunning(false)
            service.onAudioFormat(2, 352, false)
            arm(15)
            main.idleFor(Duration.ofMinutes(5))
            arm(0)
            main.idleFor(Duration.ofMinutes(11))
            assertEquals(1, service.connectionCount.value)
            arm(15)
            main.idleFor(Duration.ofSeconds(899))
            assertTrue(service.audioOnly.value)
            main.idleFor(Duration.ofSeconds(1))
            assertNull(service.musicSleep.value)
            assertFalse(service.audioOnly.value)
            assertEquals(0, service.connectionCount.value)
            assertEquals(AirPlayService.ServerState.STOPPED, server.value)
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
                assertNotNull(service.musicSleep.value)
                assertEquals(10000L, service.durationMs.value)
                service.onConnectionDestroy()
                assertNull(service.musicSleep.value)
                assertFalse(service.audioOnly.value)
                assertEquals(0L, service.durationMs.value)
                service.onConnectionInit()
                service.onMirrorRunning(true)
                service.onVideoSize(1280f, 720f, 1280f, 720f)
                assertTrue(service.mirroringActive.value)
                service.onMirrorRunning(false)
                assertFalse(service.audioOnly.value)
                assertNull(service.casting.value)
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

    @Config(sdk = [24, 27, 34])
    @Suppress("DEPRECATION")
    @Test fun activityCanOpenAndResumeWithoutNativeReceiver() {
        val app = RuntimeEnvironment.getApplication() as Application
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350))
            val tv = controller.get()
            assertEquals("镜屿投屏预览", tv.getString(R.string.app_name))
            assertFalse(tv.isFinishing)
            val decor = tv.window.decorView
            assertTrue(decor.isAttachedToWindow)
            val bars = android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            controller.windowFocusChanged(true)
            if (android.os.Build.VERSION.SDK_INT < 30) assertEquals(bars, decor.systemUiVisibility and bars)
            controller.windowFocusChanged(false)
            controller.pause().stop()
            // Some TV launchers clear immersive flags while the old window is not visible.
            if (android.os.Build.VERSION.SDK_INT < 30) decor.systemUiVisibility = decor.systemUiVisibility and bars.inv()
            controller.restart().start().resume().visible().windowFocusChanged(true)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            assertFalse(tv.isDestroyed)
            if (android.os.Build.VERSION.SDK_INT < 30) assertEquals(bars, decor.systemUiVisibility and bars)
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
