// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.DirectoryCursor
import io.github.jqssun.airplay.ui.LibraryBrowser
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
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
class MovieOrderTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val folder = Folder.parse("192.168.1.23", "家庭视频")
    private val one = Entry("旅行1.mp4", false, 1024, 2)
    private val two = Entry("旅行2.mp4", false, 4096, 3)
    private val ten = Entry("旅行10.mp4", false, 2048, 1)
    private val queue = mutableStateOf(MovieQueue())
    private val refresh = mutableStateOf<Catalog?>(null)
    private var opened: Entry? = null

    private fun browse(
        files: List<Entry> = listOf(one, two, ten),
        watched: List<Entry> = emptyList(), unfinished: List<Entry> = emptyList(),
        check: () -> Unit
    ) {
        val catalog = Catalog(files)
        val queueOnly = mutableStateOf(false)
        val cursor = DirectoryCursor()
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            val tv = host.get()
            val store = LibraryStore(tv)
            watched.forEach { store.complete(it.identity(folder, "home")) }
            unfinished.forEach { store.record(it.identity(folder, "home"), 12_000, 120_000) }
            compose.runOnIdle {
                tv.setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            Box(Modifier.fillMaxSize().padding(horizontal = 54.dp, vertical = 36.dp)) {
                                key(queueOnly.value) {
                                    LibraryBrowser(folder, refresh.value ?: catalog, store, "home", null, false, false,
                                        queue.value, queueOnly.value, { queue.value = it },
                                        { queueOnly.value = !queueOnly.value }, { opened = it },
                                        {}, {}, {}, {}, {}, cursor = cursor)
                                }
                            }
                        }
                    }
                }
            }
            compose.waitForIdle()
            check()
        } finally { host.pause().stop().destroy() }
    }

    private fun focus(label: String): SemanticsNodeInteraction {
        val match = hasText(label) and isFocused()
        compose.waitUntil(60_000) { compose.onAllNodes(match).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(match).assertIsDisplayed()
    }

    private fun press(label: String, button: Key) {
        focus(label).performKeyInput { pressKey(button) }
        compose.waitForIdle()
    }

    private fun click(label: String) {
        compose.onNode(hasText(label) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun choose(vararg options: String) {
        click("排序与筛选")
        options.forEach(::click)
        click("应用")
    }

    @Test fun newestFirstKeepsTheMovieAndPlaysItsNewNeighbour() = browse {
        press(one.name, Key.DirectionDown)
        choose("最新修改")
        press(two.name, Key.DirectionDown)
        press(one.name, Key.DirectionCenter)
        assertSame(one, opened)
    }

    @Test fun clearingWatchedRestoresTheMovieHiddenByTheFilter() = browse(watched = listOf(ten)) {
        press(one.name, Key.DirectionDown)
        choose("已看")
        focus(ten.name)
        compose.onNodeWithText(two.name).assertDoesNotExist()
        click("清除筛选")
        focus(two.name)
        assertNull(opened)
    }

    @Test fun neverStartedMoviesLeaveAReachableClearAction() = browse {
        press(one.name, Key.DirectionDown)
        choose("未完成")
        press("清除筛选", Key.DirectionCenter)
        focus(two.name)
        compose.onNodeWithText("清除筛选").assertDoesNotExist()
    }

    @Test fun anEmptyRefreshKeepsClearReachableAndThenFocusesRefresh() = browse(watched = listOf(two)) {
        choose("已看")
        focus(two.name)
        compose.runOnIdle { refresh.value = Catalog(emptyList()) }
        press("清除筛选", Key.DirectionCenter)
        focus("刷新目录")
        compose.onNodeWithText(two.name).assertDoesNotExist()
    }

    @Test fun filterDoesNotHideSubfoldersOrTreatThemAsMovieMatches() {
        val folder = Entry("相册", true, 0, 0)
        browse(listOf(folder, one, two)) {
            press(folder.name, Key.DirectionDown)
            choose("未完成")
            focus("清除筛选")
            compose.onNodeWithText(folder.name).assertIsDisplayed()
            compose.onNodeWithText(one.name).assertDoesNotExist()
            click("清除筛选")
            focus(one.name)
        }
    }

    @Test fun gridAndSearchUseOnlyResumableMoviesInSizeOrder() = browse(unfinished = listOf(one, ten)) {
        press(one.name, Key.DirectionDown)
        press(two.name, Key.DirectionDown)
        choose("从大到小", "未完成")
        focus(ten.name)
        compose.onNode(hasText(ten.name) and hasText("2.0 KiB", substring = true)).assertIsDisplayed()
        compose.onNodeWithText(two.name).assertDoesNotExist()
        click("海报墙")
        compose.onNode(hasText(ten.name) and hasText("2.0 KiB")).assertIsDisplayed()
        press(ten.name, Key.DirectionRight)
        compose.onNodeWithText(two.name).assertDoesNotExist()
        press(one.name, Key.Search)
        val field = focus("片名、集号或拼音首字母")
        field.performTextReplacement("旅行")
        field.performImeAction()
        focus(ten.name)
        compose.onNodeWithText(two.name).assertDoesNotExist()
        press(ten.name, Key.DirectionDown)
        press(one.name, Key.DirectionCenter)
        assertSame(one, opened)
    }

    @Test fun aSeriesKeepsItsGroupButOnlyShowsMatchingEpisodes() {
        val first = one.copy(name = "星河.S01E01.mkv")
        val second = two.copy(name = "星河.S01E02.mkv")
        browse(listOf(first, second), watched = listOf(second)) {
            choose("已看")
            press("星河", Key.DirectionCenter)
            focus(second.name)
            compose.onNodeWithText(first.name).assertDoesNotExist()
            press(second.name, Key.DirectionCenter)
            assertSame(second, opened)
        }
    }

    @Test fun clearingInsideASeriesRestoresTheHiddenEpisodeInTheChosenOrder() {
        val first = one.copy(name = "星河.S01E01.mkv")
        val second = two.copy(name = "星河.S01E02.mkv")
        browse(listOf(first, second), watched = listOf(first)) {
            press("星河", Key.DirectionCenter)
            press(first.name, Key.DirectionDown)
            choose("从大到小", "已看")
            focus(first.name)
            compose.onNodeWithText(second.name).assertDoesNotExist()
            click("清除筛选")
            press(second.name, Key.DirectionDown)
            focus(first.name)
            click("返回剧集目录")
            focus("星河")
            click("全部文件")
            focus(second.name)
        }
    }

    @Test fun manualQueueIgnoresBothDirectoryOrderAndFilter() {
        val original = MovieQueue(listOf(two, ten, one))
        queue.value = original
        browse(watched = listOf(ten)) {
            choose("名称降序", "已看")
            focus(ten.name)
            click("播放队列  ·  3")
            focus(two.name)
            compose.onNodeWithText("排序与筛选").assertDoesNotExist()
            compose.onNodeWithText("清除筛选").assertDoesNotExist()
            press(two.name, Key.DirectionDown)
            press(ten.name, Key.DirectionDown)
            press(one.name, Key.DirectionCenter)
            assertSame(one, opened)
            assertEquals(original, queue.value)
        }
    }
}
