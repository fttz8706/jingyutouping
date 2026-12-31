// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import io.github.jqssun.airplay.discovery.OneTimeReport
import io.github.jqssun.airplay.discovery.QuickGate
import io.github.jqssun.airplay.discovery.QuickTask
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.service.*
import io.github.jqssun.airplay.ui.*
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import io.github.jqssun.airplay.viewmodel.MainViewModel
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class HomeTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app: Application get() = RuntimeEnvironment.getApplication()

    private fun launchTv(action: (MainActivity) -> Unit) {
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            action(controller.get())
        } finally { controller.pause().stop().destroy() }
    }

    private fun install(tv: MainActivity, content: @Composable () -> Unit) {
        compose.runOnIdle { tv.setContent { AirPlayTheme { TelevisionFrame { content() } } } }
        compose.waitForIdle()
    }

    private fun key(label: String, key: Key) {
        compose.onNodeWithText(label).assertIsFocused().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun click(label: String) {
        compose.onNodeWithText(label).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun back(tv: MainActivity) {
        compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test fun moreToolsAndSingleUseQuietOptionRemainReachableWithOnlyADpad() = launchTv { tv ->
        click("设置")
        key("电视名称", Key.DirectionDown)
        key("设备切换与配对", Key.DirectionDown)
        key("播放信息", Key.DirectionDown)
        key("连接诊断", Key.DirectionDown)
        key("启动接收", Key.DirectionDown)
        key("更多工具", Key.DirectionCenter)
        key("手机工具    ·    统一扫码", Key.DirectionDown)
        key("播放视频直链", Key.DirectionDown)
        key("DLNA 接收    ·    试用", Key.DirectionDown)
        key("本地播放免打扰", Key.DirectionCenter)
        compose.onNodeWithText("仅下次").assertIsDisplayed()
        assertFalse(app.getSharedPreferences(Prefs.NAME, 0)[Prefs.QUIET_LOCAL])
        back(tv)
        compose.onNodeWithText("更多工具").assertIsFocused()
        back(tv)
        compose.onNodeWithText("设置").assertIsFocused()
        click("家庭媒体库")
        compose.onNodeWithText("自动查找 Mac").assertIsDisplayed()
        back(tv)
        compose.onNodeWithText("家庭媒体库").assertIsFocused()
        click("设置")
        key("电视名称", Key.DirectionDown)
        key("设备切换与配对", Key.DirectionDown)
        key("播放信息", Key.DirectionDown)
        key("连接诊断", Key.DirectionDown)
        key("启动接收", Key.DirectionDown)
        key("更多工具", Key.DirectionCenter)
        compose.onNodeWithText("仅下次").assertDoesNotExist()
        click("本地播放免打扰")
        click("本地播放免打扰")
        assertTrue(app.getSharedPreferences(Prefs.NAME, 0)[Prefs.QUIET_LOCAL])
        click("本地播放免打扰")
        assertFalse(app.getSharedPreferences(Prefs.NAME, 0)[Prefs.QUIET_LOCAL])
    }

    @Test fun homeReturnCyclesOnlySupportedDelaysWithRemote() = launchTv { tv ->
        val prefs = app.getSharedPreferences(Prefs.NAME, 0)
        val setting = Prefs.RETURN_HOME_SECONDS
        assertEquals(0, prefs[setting])
        assertFalse(setting.restart)
        assertFalse(setting.write(prefs, 25))
        prefs.edit().putInt(setting.key, 25).apply()
        assertEquals(0, prefs[setting])

        click("设置")
        click("更多工具")
        key("手机工具    ·    统一扫码", Key.DirectionDown)
        key("播放视频直链", Key.DirectionDown)
        key("DLNA 接收    ·    试用", Key.DirectionDown)
        key("本地播放免打扰", Key.DirectionDown)
        key("离开后保留接收", Key.DirectionDown)
        val title = "投屏结束返回桌面"
        compose.onNode(hasText(title) and hasText("关")).assertIsFocused().assertIsDisplayed()
        for (seconds in listOf(15, 30, 60, 0)) {
            key(title, Key.DirectionCenter)
            val label = if (seconds == 0) "关" else "$seconds 秒"
            compose.onNode(hasText(title) and hasText(label)).assertIsFocused().assertIsDisplayed()
            assertEquals(seconds, prefs[setting])
        }
        back(tv)
        compose.onNodeWithText("更多工具").assertIsFocused()
    }

    @Test fun screenChoicesAndStaticProtectionAreIndependentAndReachableByRemote() = launchTv { tv ->
        val prefs = app.getSharedPreferences(Prefs.NAME, 0)
        val minutes = Prefs.STATIC_SCREEN_MINUTES
        assertEquals(5, prefs[minutes])
        assertFalse(minutes.restart)
        assertFalse(minutes.write(prefs, 7))
        prefs.edit().putInt(minutes.key, 7).apply()
        assertEquals(5, prefs[minutes])

        click("设置")
        click("更多工具")
        key("手机工具    ·    统一扫码", Key.DirectionDown)
        key("播放视频直链", Key.DirectionDown)
        key("DLNA 接收    ·    试用", Key.DirectionDown)
        key("本地播放免打扰", Key.DirectionDown)
        key("离开后保留接收", Key.DirectionDown)
        key("投屏结束返回桌面", Key.DirectionDown)
        key("常亮与画面保护", Key.DirectionCenter)
        val choices = listOf(
            "镜像与 AirPlay 视频" to Prefs.KEEP_SCREEN_ON,
            "本地与网络视频" to Prefs.KEEP_VIDEO_ON,
            "照片轮播" to Prefs.KEEP_PHOTOS_ON,
            "AirPlay 音乐" to Prefs.KEEP_MUSIC_ON
        )
        for ((label, setting) in choices) {
            assertTrue(prefs[setting])
            assertFalse(setting.restart)
            compose.onNode(hasText(label) and hasText("常亮")).assertIsFocused().assertIsDisplayed()
            key(label, Key.DirectionCenter)
            compose.onNode(hasText(label) and hasText("跟随系统")).assertIsFocused().assertIsDisplayed()
            assertFalse(prefs[setting])
            key(label, Key.DirectionDown)
        }
        val protection = "静态画面保护"
        for (value in listOf(10, 15, 0, 5)) {
            key(protection, Key.DirectionCenter)
            val label = if (value == 0) "关" else "$value 分钟"
            compose.onNode(hasText(protection) and hasText(label)).assertIsFocused().assertIsDisplayed()
            assertEquals(value, prefs[minutes])
        }
        back(tv)
        compose.onNodeWithText("常亮与画面保护").assertIsFocused().assertIsDisplayed()
        key("常亮与画面保护", Key.DirectionCenter)
        for ((label, _) in choices) compose.onNode(hasText(label) and hasText("跟随系统")).assertExists()
        back(tv)
        back(tv)
        compose.onNodeWithText("更多工具").assertIsFocused()
    }

    @Test fun musicInheritsThePreviousAirPlayChoiceOnlyOnce() {
        val prefs = app.getSharedPreferences(Prefs.NAME, 0)
        Prefs.KEEP_SCREEN_ON.write(prefs, false)
        launchTv {
            assertFalse(prefs[Prefs.KEEP_MUSIC_ON])
            assertTrue(prefs[Prefs.KEEP_VIDEO_ON])
            assertTrue(prefs[Prefs.KEEP_PHOTOS_ON])
            Prefs.KEEP_SCREEN_ON.write(prefs, true)
        }
        launchTv {
            assertTrue(prefs[Prefs.KEEP_SCREEN_ON])
            assertFalse(prefs[Prefs.KEEP_MUSIC_ON])
        }
    }

    @Test fun openingLibraryOrUploadScreenSpendsThePendingHomeReturn() = launchTv { tv ->
        val vm = ViewModelProvider(tv)[MainViewModel::class.java]
        val receiver = Robolectric.buildService(AirPlayService::class.java).create()
        val svc = receiver.get()
        try {
            compose.runOnIdle {
                vm.set(Prefs.RETURN_HOME_SECONDS, 15)
                svc.hostVisible = true
                ReflectionHelpers.getField<MutableStateFlow<AirPlayService.ServerState>>(svc, "_serverState").value =
                    AirPlayService.ServerState.RUNNING
                vm.bindService(svc)
            }
            for (tool in listOf("家庭媒体库", "扫码发视频")) {
                compose.runOnIdle {
                    svc.onConnectionInit()
                    svc.onAudioFormat(2, 352, false)
                }
                compose.waitForIdle()
                compose.runOnIdle { svc.onConnectionDestroy() }
                compose.onNodeWithText("秒后返回电视桌面", substring = true).assertIsDisplayed()
                // Invoke the action directly to check page ownership without a remote key.
                click(tool)
                compose.onNodeWithText("秒后返回电视桌面", substring = true).assertDoesNotExist()
                assertNull(svc.endedCast.value)
                back(tv)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(16))
                assertFalse(generateSequence { shadowOf(tv).nextStartedActivity }
                    .any { it.hasCategory(Intent.CATEGORY_HOME) })
            }
        } finally {
            vm.unbindService()
            receiver.destroy()
        }
    }

    @Test fun healthAndLocalProblemsReturnFocusToTheCorrectAction() = launchTv { tv ->
        click("设置")
        click("连接诊断")
        key("扫码测试连接", Key.DirectionDown)
        key("投屏报告与电视资源", Key.DirectionDown)
        key("本机音画体检", Key.DirectionCenter)
        key("音画与字幕    ·    20 秒", Key.DirectionDown)
        key("双音轨试播", Key.DirectionDown)
        key("返回连接诊断", Key.DirectionCenter)
        key("本机音画体检", Key.DirectionDown)
        key("本地播放问题", Key.DirectionCenter)
        compose.onNodeWithText("暂无本地播放问题记录。").assertIsDisplayed()
        key("返回连接诊断", Key.DirectionCenter)
        compose.onNodeWithText("本地播放问题").assertIsFocused()
        back(tv)
        compose.onNodeWithText("连接诊断").assertIsFocused()
    }

    @Test fun playerCanAdjustAndResetSubtitleTimeAndInterruptCountdown() = launchTv { tv ->
        val options = ViewingControls(1f, true) {}.apply { canAdjust = true }
        val sleep = MovieSleepTimer { 0L }
        val remote = RemoteLink()
        var selectedAudio: String? by mutableStateOf(null)
        var selectedText: String? by mutableStateOf(null)
        var cancelled = false
        install(tv) {
            MovieMenu(remote, "英语", "外挂", 1, true, MovieStats(12, 0, 0, 0, 0, 0),
                {}, {}, {}, {}, {}, extras = {
                    ViewingOptions(options, sleep, SkipSettings(), false, {}, {}, selectedAudio, selectedText,
                        { options.apply(it, 0) }) { audio, tag ->
                        if (audio) selectedAudio = tag else selectedText = tag
                    }
                })
        }
        key("开启手机遥控", Key.DirectionDown)
        key("音轨", Key.DirectionDown)
        key("字幕", Key.DirectionDown)
        key("本集播完停    关", Key.DirectionCenter)
        assertTrue(options.stopAfter)
        key("本集播完停    开", Key.DirectionDown)
        key("睡眠定时    关", Key.DirectionDown)
        key("播放速度    1×", Key.DirectionCenter)
        key("播放速度    1.25×", Key.DirectionDown)
        key("A–B 循环", Key.DirectionDown)
        key("跳过片头片尾", Key.DirectionDown)
        key("字幕校时    同步", Key.DirectionRight)
        assertEquals(100, options.offset)
        key("字幕校时    延后 0.1 秒", Key.DirectionCenter)
        assertEquals(0, options.offset)
        key("字幕校时    同步", Key.DirectionDown)
        key("首选音轨    自动", Key.DirectionCenter)
        assertEquals("zh", selectedAudio)
        key("首选音轨    " + languageName("zh"), Key.DirectionDown)
        key("首选字幕    自动", Key.DirectionCenter)
        assertEquals("zh", selectedText)
        install(tv) {
            NextEpisode("第 2 集", 8, { fail("Unexpected autoplay") }, { cancelled = true }, skippedCredits = true)
        }
        compose.onNodeWithText("已跳过片尾    /    8 秒后继续").assertIsDisplayed()
        compose.onNodeWithText("停在这里").assertIsFocused()
        back(tv)
        assertTrue(cancelled)
    }

    @Test fun movieTimerCanBeSetRestartedAndCancelledWithoutChangingStopAfter() = launchTv { tv ->
        var now = 0L
        val sleep = MovieSleepTimer { now }
        val options = ViewingControls(1f, true) {}.apply { stopAfter = true }
        val remote = RemoteLink()
        install(tv) {
            MovieMenu(remote, "英语", "外挂", 1, true, MovieStats(12, 0, 0, 0, 0, 0),
                {}, {}, {}, {}, {}, extras = {
                    ViewingOptions(options, sleep, SkipSettings(), false, {}, {}, null, null,
                        { options.apply(it, 0) }) { _, _ -> }
                })
        }
        key("开启手机遥控", Key.DirectionDown)
        key("音轨", Key.DirectionDown)
        key("字幕", Key.DirectionDown)
        key("本集播完停    开", Key.DirectionDown)
        key("睡眠定时    关", Key.DirectionCenter)
        for (minutes in listOf(15, 30, 45, 60)) key("$minutes 分钟", Key.DirectionDown)
        key("90 分钟", Key.DirectionCenter)
        val initial = requireNotNull(sleep.alarm)
        assertEquals(90, initial.minutes)
        key("睡眠定时    剩 90 分钟", Key.DirectionCenter)
        key("取消定时", Key.DirectionDown)
        key("15 分钟", Key.DirectionCenter)
        val shorter = requireNotNull(sleep.alarm)
        now += 30_000L
        key("睡眠定时    剩 15 分钟", Key.DirectionCenter)
        key("取消定时", Key.DirectionDown)
        key("重新定时 15 分钟", Key.DirectionCenter)
        assertNotSame(shorter, sleep.alarm)
        assertEquals(15 * 60_000L, requireNotNull(sleep.alarm).remainingMs())
        key("睡眠定时    剩 15 分钟", Key.DirectionCenter)
        key("取消定时", Key.DirectionCenter)
        assertNull(sleep.alarm)
        key("睡眠定时    关", Key.DirectionUp)
        compose.onNodeWithText("本集播完停    开").assertIsFocused()
        assertTrue(options.autoplay)
    }

    @Test fun skipTimesCanBeEditedCancelledForOneEpisodeAndResetForThisFolder() = launchTv { tv ->
        var saved by mutableStateOf(SkipSettings())
        var disabled by mutableStateOf(false)
        val options = ViewingControls(1f, true) {}
        val sleep = MovieSleepTimer { 0L }
        val remote = RemoteLink()
        install(tv) {
            MovieMenu(remote, "英语", "外挂", 1, true, MovieStats(12, 0, 0, 0, 0, 0),
                {}, {}, {}, {}, {}, extras = {
                    ViewingOptions(options, sleep, saved, disabled, { saved = it }, { disabled = true },
                        null, null, {}) { _, _ -> }
                })
        }
        for (label in listOf("开启手机遥控", "音轨", "字幕", "本集播完停    关", "睡眠定时    关", "播放速度    1×", "A–B 循环"))
            key(label, Key.DirectionDown)
        key("跳过片头片尾", Key.DirectionCenter)
        compose.onNodeWithText("片头（秒）").assertIsFocused().performTextReplacement("1000")
        key("片头（秒）", Key.DirectionDown)
        compose.onNodeWithText("片尾（秒）").assertIsFocused().performTextReplacement("65")
        key("片尾（秒）", Key.DirectionDown)
        key("保存到本目录", Key.DirectionCenter)
        assertFalse(saved.enabled)
        key("保存到本目录", Key.DirectionUp)
        key("片尾（秒）", Key.DirectionUp)
        compose.onNodeWithText("片头（秒）").assertIsFocused().performTextReplacement("40")
        key("片头（秒）", Key.DirectionDown)
        key("片尾（秒）", Key.DirectionDown)
        key("保存到本目录", Key.DirectionCenter)
        assertEquals(SkipSettings(40, 65), saved)
        key("跳过片头片尾", Key.DirectionCenter)
        key("本集不跳过", Key.DirectionCenter)
        assertTrue(disabled)
        assertEquals(SkipSettings(40, 65), saved)
        key("跳过片头片尾", Key.DirectionCenter)
        compose.onNodeWithText("片头（秒）").assertIsFocused().performTextReplacement("0")
        click("不保存，返回")
        assertEquals(SkipSettings(40, 65), saved)
        key("跳过片头片尾", Key.DirectionCenter)
        click("重置本目录")
        assertFalse(saved.enabled)
        compose.onNodeWithText("跳过片头片尾").assertIsFocused()
    }

    @Test fun sleepDeadlineDismissesCountdownAndKeepsFinishedEpisodeAndAutoplay() = launchTv { tv ->
        val store = LibraryStore(app).apply { autoplay = true }
        val item = Entry("01.mp4", false, 1024, 1)
        val id = item.identity(Folder.parse("192.168.1.6", "家庭"), "viewer")
        store.complete(id)
        var now = 0L
        val playback = MoviePlayback(item) { now }
        playback.sleep.set(15)
        now = 899_000L
        install(tv) {
            if (playback.current != null) {
                MovieSleepEffect(playback)
                NextEpisode("02.mp4", NEXT_SECONDS, { fail("Unexpected autoplay") }, { fail("Manual stop") },
                    skippedCredits = false)
            }
        }
        compose.onNodeWithText("本集已看完    /    $NEXT_SECONDS 秒后继续").assertIsDisplayed()
        compose.onNodeWithText("停在这里").assertIsFocused()
        now = 900_000L
        compose.mainClock.advanceTimeBy(1_100L)
        compose.onNodeWithText("立即播放").assertDoesNotExist()
        assertNull(playback.current)
        assertNull(playback.sleep.alarm)
        assertTrue(store.finished(id))
        assertEquals(0L, store.point(id))
        assertTrue(store.autoplay)
    }

    @Test fun reportActionsRetainTheSelectedEntryAfterClosingTheCode() = launchTv { tv ->
        val first = CastReport(5, CastMode.VIDEO, 100_000)
        val second = CastReport(4, CastMode.MIRROR, 10_000)
        fun row(item: CastReport) = android.text.format.DateFormat.format("MM-dd HH:mm", item.startedAt).toString() +
            "     " + item.mode.label
        var trial = false
        install(tv) {
            ReportScreen(listOf(first, second), {}, ip = "", onTrial = { trial = it; true }) {}
        }
        key(row(first), Key.DirectionDown)
        key(row(second), Key.DirectionCenter)
        compose.onNodeWithText("带走这份报告").assertIsDisplayed()
        back(tv)
        compose.onNodeWithText(row(second)).assertIsFocused()
        click("下次试兼容模式")
        assertTrue(trial)
        val history = LocalChecks()
        history.record(Source.LIBRARY, LocalProblem.SMB_READ)
        history.record(Source.CLIP, LocalProblem.VIDEO)
        install(tv) { LocalIssues(history, "") {} }
        val last = "媒体库    ·    影片读取"
        click(last)
        key("返回报告", Key.DirectionCenter)
        compose.onNodeWithText(last).assertIsFocused()
    }

    @Test fun taskApprovalStartsWithCancelAndNeverOpensTheFileBrowser() = launchTv { tv ->
        var selected: QuickTask? = null
        QuickGate(LOOPBACK, "choose").local {
            val gate = this
            val result = http(address, "/request", "", "X-Ticket" to address.substringAfter('#'), "X-Task" to "PHOTO")
            assertEquals(200, result.code)
            install(tv) { QuickScreen(gate, LOOPBACK, { fail("Unexpected dismissal") }) { selected = it } }
            compose.onNodeWithText("允许「照片轮播」？").assertIsDisplayed()
            key("取消", Key.DirectionRight)
            assertNull(selected)
            key("允许", Key.DirectionCenter)
            assertEquals(QuickTask.PHOTO, selected)
        }
    }

    @Test fun lifecycleStopsToolsBeforeAnotherFrameAndNeverRestartsAnOldAuthorization() {
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val started = AtomicBoolean()
        val closed = AtomicBoolean()
        try {
            controller.windowFocusChanged(true)
            OneTimeReport(LOOPBACK, "report", "not shared").local {
                val endpoint = this
                install(controller.get()) {
                    WhileToolOpen(Unit) {
                        assertFalse(started.getAndSet(true))
                        try { awaitCancellation() } finally {
                            endpoint.retire()
                            closed.set(true)
                        }
                    }
                }
                fun read() = http(address, "/report", "", "X-Ticket" to address.substringAfter('#'))
                assertTrue(started.get())
                controller.pause().stop()
                assertTrue(closed.get())
                // Keep the socket open to ensure ticket revocation precedes asynchronous shutdown.
                assertEquals(410, read().code)
                controller.restart().start().resume().visible()
                compose.waitForIdle()
                assertEquals(410, read().code)
            }
        } finally { controller.destroy() }
    }
}
