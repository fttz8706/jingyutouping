// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.MovieBookmarkOption
import io.github.jqssun.airplay.ui.MovieMenu
import io.github.jqssun.airplay.ui.RemoteLink
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class MovieBookmarkTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val id = Entry("旅行.mp4", false, 1024, 1).identity(Folder.parse("192.168.1.23", "家庭视频"), "home")
    private val store get() = BookmarkStore(RuntimeEnvironment.getApplication())
    private var position: Long? = null
    private var canSeek = true
    private val seeks = mutableListOf<Long>()

    private fun openBookmarks(action: () -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val remote = RemoteLink()
        try {
            controller.windowFocusChanged(true)
            compose.runOnIdle {
                controller.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            MovieMenu(remote, "英语", "外挂", 1, true, MovieStats(12, 0, 0, 0, 0, 0),
                                {}, {}, {}, {}, {}, extras = {
                                    MovieBookmarkOption(id, { position }) { target ->
                                        seeks += target
                                        canSeek
                                    }
                                })
                        }
                    }
                }
            }
            for (label in listOf("开启手机遥控", "音轨", "字幕")) key(label, Key.DirectionDown)
            key("影片书签")
            await(hasText("添加当前位置") and isFocused())
            action()
        } finally { controller.pause().stop().destroy() }
    }

    private fun await(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        compose.waitUntil(60_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(matcher).assertIsDisplayed()
    }

    private fun key(label: String, key: Key = Key.DirectionCenter) {
        // While a rename is being saved, the focused editor already contains the new label.
        await(hasText(label) and isFocused() and hasClickAction() and !hasSetTextAction())
            .performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun click(label: String) {
        await(hasText(label) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test fun addCapturesThePositionOnClickAndReopeningSeeksToTheExactMillisecond() = openBookmarks {
        position = 73_456L
        key("添加当前位置")
        await(hasText("书签 1") and isFocused())
        assertEquals(listOf(MovieBookmark(73_456L, "书签 1")), store.list(id))
        click("返回播放设置")
        position = 125_000L
        key("影片书签")
        key("添加当前位置", Key.DirectionDown)
        key("书签 1")
        key("跳转到此处")
        assertEquals(listOf(73_456L), seeks)
        compose.onNodeWithText("跳转到此处").assertDoesNotExist()
        compose.onNodeWithText("添加当前位置").assertDoesNotExist()
    }

    @Test fun renameAndConfirmedDeletionAffectOnlyTheChosenBookmark() {
        val first = MovieBookmark(3_000L, "开场")
        val second = MovieBookmark(80_234L, "海边")
        assertEquals(BookmarkResult.SAVED, store.save(id, first))
        assertEquals(BookmarkResult.SAVED, store.save(id, second))
        openBookmarks {
            click("海边")
            click("重命名")
            await(hasText("书签名称") and isFocused()).performTextReplacement("日落")
            compose.onNode(hasSetTextAction()).performImeAction()
            key("日落")
            val renamed = listOf(first, second.copy(name = "日落"))
            assertEquals(renamed, store.list(id))
            click("删除书签")
            key("取消")
            assertEquals(renamed, store.list(id))
            click("删除书签")
            click("确认删除")
            await(hasText("开场") and hasClickAction())
            compose.onNodeWithText("日落").assertDoesNotExist()
            assertEquals(listOf(first), store.list(id))
            assertTrue(seeks.isEmpty())
        }
    }

    @Test fun duplicatePositionSelectsAnExistingBookmarkOutsideTheFirstScreen() {
        for (i in 1..10) {
            assertEquals(BookmarkResult.SAVED, store.save(id, MovieBookmark(i * 1_000L, "片段 $i")))
        }
        position = 10_000L
        openBookmarks {
            key("添加当前位置")
            await(hasText("此位置已有书签", substring = true))
            key("片段 10")
            key("跳转到此处")
            assertEquals(listOf(10_000L), seeks)
            assertEquals(10, store.list(id).size)
        }
    }

    @Test fun unavailablePositionDuplicateAndRejectedSeekKeepThePanelUsable() = openBookmarks {
        key("添加当前位置")
        await(hasText("暂时无法添加书签", substring = true))
        assertTrue(store.list(id).isEmpty())
        position = 0L
        click("添加当前位置")
        await(hasText("书签 1") and isFocused())
        click("添加当前位置")
        await(hasText("此位置已有书签", substring = true))
        assertEquals(listOf(MovieBookmark(0L, "书签 1")), store.list(id))
        click("书签 1")
        canSeek = false
        key("跳转到此处")
        await(hasText("暂时无法跳转", substring = true))
        canSeek = true
        click("跳转到此处")
        assertEquals(listOf(0L, 0L), seeks)
        compose.onNodeWithText("跳转到此处").assertDoesNotExist()
    }
}
