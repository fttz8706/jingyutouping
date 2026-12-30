// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.LibraryBrowser
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class MovieSearchTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val field = "片名、集号或拼音首字母"
    private val first = Entry("旅行01.mp4", false, 1024, 1)
    private val second = first.copy(name = "旅行02.mp4")
    private val queue = mutableStateOf(MovieQueue())
    private var opened: Entry? = null

    private fun browse(
        catalog: Catalog = Catalog(listOf(first, second)), queueOnly: Boolean = false,
        action: (MainActivity) -> Unit
    ) {
        val app = RuntimeEnvironment.getApplication()
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val store = LibraryStore(app)
        val folder = Folder.parse("192.168.1.23", "家庭视频")
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            val tv = controller.get()
            compose.runOnIdle {
                tv.setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            LibraryBrowser(folder, catalog, store, "home", null, false, false,
                                queue.value, queueOnly, { queue.value = it }, {}, { opened = it },
                                {}, {}, {}, {}, {})
                        }
                    }
                }
            }
            compose.waitForIdle()
            action(tv)
        } finally { controller.pause().stop().destroy() }
    }

    private fun key(label: String, key: Key) {
        compose.onNodeWithText(label).assertIsFocused().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun click(label: String) {
        compose.onNodeWithText(label).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun query(value: String, expected: String) {
        compose.onNodeWithText(field).assertIsFocused().performTextReplacement(value)
        compose.waitUntil(60_000) {
            compose.onAllNodesWithText(expected).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText(first.name).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test fun clearAndBackRestoreThePreviousDirectoryRowEvenAfterNoMatches() =
        browse(Catalog(listOf(first, second), limited = true)) { tv ->
            key(first.name, Key.DirectionDown)
            compose.onNodeWithText(second.name).assertIsFocused()
            click("搜索影片")
            query("不存在", "没有匹配的影片")
            compose.onNodeWithText("只搜索已读取的影片", substring = true).assertIsDisplayed()
            click("清空并返回")
            key(second.name, Key.Search)
            query("02", second.name)
            key(field, Key.DirectionDown)
            compose.onNodeWithText(second.name).assertIsFocused()
            compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithText(field).assertDoesNotExist()
            compose.onNodeWithText(first.name).assertIsDisplayed()
            compose.onNodeWithText(second.name).assertIsFocused()
            assertNull(opened)
        }

    @Test fun imeSearchEnqueuesAndOpensTheMatchedEntryRatherThanTheOriginalFirstRow() = browse {
        key(first.name, Key.DirectionLeft)
        key("搜索影片", Key.DirectionCenter)
        compose.onNodeWithText(field).assertIsFocused().performTextReplacement("01")
        compose.onNodeWithText(field).performTextReplacement("02")
        // Submit immediately, without waiting for the asynchronous filtering to finish.
        compose.onNodeWithText(field).performImeAction()
        compose.waitUntil(60_000) {
            compose.onAllNodes(hasText(second.name) and isFocused()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(first.name).assertDoesNotExist()
        key(second.name, Key.DirectionRight)
        assertSame(second, queue.value.entries.single())
        key(second.name, Key.DirectionCenter)
        assertSame(second, opened)
    }

    @Test fun queueDoesNotOfferDirectorySearch() {
        queue.value = MovieQueue(listOf(second))
        browse(queueOnly = true) {
            compose.onNodeWithText("搜索影片").assertDoesNotExist()
            compose.onNodeWithText(second.name).assertIsFocused()
        }
    }

    @Test fun emptyDirectoryStillFocusesRefresh() = browse(Catalog(emptyList())) {
        compose.onNodeWithText("刷新目录").assertIsFocused()
    }
}
