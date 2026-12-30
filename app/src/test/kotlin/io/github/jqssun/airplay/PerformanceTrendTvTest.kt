// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import android.app.Application
import androidx.activity.ComponentDialog
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.jqssun.airplay.service.*
import io.github.jqssun.airplay.ui.CastActions
import io.github.jqssun.airplay.ui.ReportScreen
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class PerformanceTrendTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var now = 0L
    private val diagnostics = CastDiagnostics({ now }, { 0L })

    private fun onTv(content: @Composable () -> Unit, check: () -> Unit) {
        val app: Application = RuntimeEnvironment.getApplication()
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            compose.runOnIdle {
                controller.get().setContent { AirPlayTheme { TelevisionFrame { content() } } }
            }
            compose.waitForIdle()
            check()
        } finally { controller.pause().stop().destroy() }
    }

    private fun click(label: String) {
        compose.onNodeWithText(label).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun openTrend() {
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("性能趋势").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("投屏性能趋势").assertIsDisplayed()
        compose.onNodeWithText("返回报告").assertIsFocused()
    }

    private fun dialogText(label: String) =
        compose.onNode(hasAnyAncestor(isDialog()) and hasText(label, substring = true))

    private fun backFromTrend() {
        compose.runOnIdle {
            val dialog = ShadowDialog.getLatestDialog() as ComponentDialog
            dialog.onBackPressedDispatcher.onBackPressed()
        }
        compose.onNodeWithText("投屏性能趋势").assertDoesNotExist()
    }

    private fun sample(session: CastSession) {
        repeat(3) { index ->
            now += 2_000L
            val frames = 60L * (index + 1)
            val counts = if (session.mode == CastMode.MIRROR) MirrorCounts(frames, frames - 1, 1) else null
            if (session.mode == CastMode.VIDEO) diagnostics.tickVideo(session)
            else diagnostics.sample(session, counts, 0, 0, audioBufferMs = 25, pictureBufferMs = 3)
            diagnostics.resources(session, TvResources(40L + index, 256, 720L - index))
        }
    }

    @Test fun historyUsesSelectedReportAndKeepsSelectionOnBack() {
        val mirror = CastSession(CastMode.MIRROR, now)
        diagnostics.transition(mirror, 1L)
        sample(mirror)
        diagnostics.transition(null, 1L)
        val video = CastSession(CastMode.VIDEO, now)
        diagnostics.transition(video, 1L)
        diagnostics.video(video, waiting = true, playing = false)
        sample(video)
        diagnostics.transition(null, 1L)
        val reports = diagnostics.recent() + CastReport(99, CastMode.MUSIC, 0)

        onTv({ ReportScreen(reports, {}, ip = "", onTrial = { true }) {} }) {
            compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithText("输入 180 帧", substring = true).assertIsDisplayed()
            openTrend()
            listOf("输入帧率", "输入丢帧", "画面缓冲", "音频缓冲", "应用堆", "可用内存").forEach {
                dialogText(it).assertIsDisplayed()
            }
            dialogText("缓冲等待").assertDoesNotExist()
            backFromTrend()
            compose.onNodeWithText("输入 180 帧", substring = true).assertIsDisplayed()

            compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionUp) }
            openTrend()
            dialogText("缓冲等待").assertIsDisplayed()
            compose.onNodeWithText("2000 ms").assertIsDisplayed()
            dialogText("输入帧率").assertDoesNotExist()
            compose.onNodeWithText("返回报告").performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("投屏性能趋势").assertDoesNotExist()
            compose.onNodeWithText("缓冲及等待", substring = true).assertIsDisplayed()
        }
    }

    @Test fun liveTrendRefreshesAndDoesNotFollowAReplacementSession() {
        val session = mutableStateOf(CastSession(CastMode.MUSIC, now))
        diagnostics.transition(session.value, 1L)
        onTv({
            val current = session.value
            CastActions(current, "客厅电视", {}, {}, {}) { diagnostics.current(current) }
        }) {
            click("实时投屏报告")
            openTrend()
            dialogText("暂无趋势数据").assertIsDisplayed()
            compose.runOnIdle { sample(session.value) }
            compose.mainClock.advanceTimeBy(2_100L)
            dialogText("暂无趋势数据").assertDoesNotExist()
            dialogText("音频缓冲").assertIsDisplayed()
            dialogText("应用堆").assertIsDisplayed()
            dialogText("输入帧率").assertDoesNotExist()
            backFromTrend()
            compose.onNodeWithText("返回本次投屏").assertIsFocused()

            openTrend()
            compose.runOnIdle {
                session.value = CastSession(CastMode.MUSIC, now)
                diagnostics.transition(session.value, 2L)
            }
            compose.onNodeWithText("投屏性能趋势").assertDoesNotExist()
            compose.onNodeWithText("继续投屏").assertIsFocused()
            click("实时投屏报告")
            openTrend()
            dialogText("暂无趋势数据").assertIsDisplayed()
        }
    }

    @Test fun networkAndPlaybackRecoverIndependentlyInLiveAndSavedReports() {
        val video = CastSession(CastMode.VIDEO, now)
        val live = mutableStateOf(true)
        diagnostics.network(true)
        diagnostics.transition(video, 1L)
        diagnostics.video(video, waiting = false, playing = true)
        diagnostics.network(false)
        diagnostics.video(video, waiting = true, playing = false)
        now += 500
        onTv({
            if (live.value) CastActions(video, "电视", {}, {}, {}) { diagnostics.current(video) }
            else ReportScreen(diagnostics.recent(), {}) {}
        }) {
            click("实时投屏报告")
            compose.onNodeWithText("电视默认网络已中断").assertIsDisplayed()
            compose.runOnIdle {
                diagnostics.network(true)
                now += 4000
            }
            compose.mainClock.advanceTimeBy(2100L)
            compose.onNodeWithText("直投持续缓冲", substring = true).assertIsDisplayed()
            compose.onNodeWithText("网络中断 1 次，恢复 1 次", substring = true).assertIsDisplayed()
            compose.onNodeWithText("持续缓冲 1 次，恢复播放 0 次", substring = true).assertIsDisplayed()
            compose.runOnIdle {
                diagnostics.video(video, waiting = false, playing = true)
                diagnostics.transition(null, 1L)
                live.value = false
            }
            compose.onNodeWithText("持续缓冲 1 次，恢复播放 1 次", substring = true).assertIsDisplayed()
            compose.onNodeWithText("缓冲原因未知", substring = true).assertIsDisplayed()
        }
    }
}
