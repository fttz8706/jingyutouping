// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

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
import io.github.jqssun.airplay.ui.LibraryBrowser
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
class MoviePlaylistTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val folder = Folder.parse("192.168.1.23", "家庭视频")
    private val account = "home"
    private val first = Entry("旅行01.mp4", false, 1024, 1)
    private val second = first.copy(name = "旅行02.mp4")
    private val third = first.copy(name = "旅行03.mp4")
    private val queue = mutableStateOf(MovieQueue())
    private val queueOnly = mutableStateOf(false)
    private var opened: Entry? = null
    private val playlists get() = PlaylistStore(RuntimeEnvironment.getApplication())

    private fun browse(catalog: Catalog, selection: String? = null, action: (MainActivity) -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val store = LibraryStore(app)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            val tv = controller.get()
            compose.runOnIdle {
                tv.setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            Box(Modifier.fillMaxSize().padding(horizontal = 54.dp, vertical = 36.dp)) {
                                key(queueOnly.value) {
                                    LibraryBrowser(folder, catalog, store, account, selection, false, false,
                                        queue.value, queueOnly.value, {
                                            queue.value = it
                                            if (it.entries.isEmpty()) queueOnly.value = false
                                        }, { queueOnly.value = !queueOnly.value }, { opened = it },
                                        {}, {}, {}, {}, {})
                                }
                            }
                        }
                    }
                }
            }
            compose.waitForIdle()
            action(tv)
            assertNull(opened)
        } finally { controller.pause().stop().destroy() }
    }

    private fun await(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        compose.waitUntil(60_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(matcher).assertIsDisplayed()
    }

    private fun click(label: String) {
        await(hasText(label) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun select(label: String) {
        await(hasText(label) and isFocused()).performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
    }

    private fun submitName(name: String) {
        await(hasText("片单名称") and isFocused()).performTextReplacement(name)
        compose.onNode(hasSetTextAction()).performImeAction()
        await(hasText(name) and hasClickAction() and !hasSetTextAction())
    }

    private fun save(vararg entries: Entry): SavedPlaylist {
        val list = SavedPlaylist.fromQueue("周末", MovieQueue(entries.toList()), folder, account)
        assertEquals(PlaylistResult.SAVED, playlists.save(folder, account, list))
        return list
    }

    @Test fun saveRenameAndDeleteDoNotChangeTheLiveQueue() {
        val original = MovieQueue(listOf(second, first))
        queue.value = original
        queueOnly.value = true
        browse(Catalog(listOf(first, second))) { tv ->
            click("我的片单")
            click("保存当前队列")
            submitName("周末")
            click("周末")
            click("重命名")
            submitName("旅行精选")
            assertEquals(SavedPlaylist.fromQueue("旅行精选", original, folder, account),
                playlists.list(folder, account).single())
            click("旅行精选")
            click("删除片单")
            click("取消")
            assertEquals(1, playlists.list(folder, account).size)
            click("删除片单")
            click("确认删除")
            await(hasText("保存当前队列"))
            assertTrue(playlists.list(folder, account).isEmpty())
            compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
            await(hasText("返回影片目录"))
            assertEquals(original, queue.value)
        }
    }

    @Test fun loadSkipsTheChangedFileAndKeepsTheOriginalSlotForNextLogin() {
        val saved = save(third, second, first)
        browse(Catalog(listOf(first, second.copy(modified = 2), third))) {
            click("我的片单")
            select("周末")
            await(hasText("第 2 项暂不可用"))
            compose.onNodeWithText(second.name).assertDoesNotExist()
            select("载入队列")
            await(hasText(third.name) and isFocused())
            assertTrue(queueOnly.value)
            assertEquals(listOf(third, first), queue.value.entries)
            assertEquals(saved, playlists.list(folder, account).single())
        }
    }

    @Test fun returningFromPlaylistsAfterRemovingTheLastRowRestoresQueueFocus() {
        queue.value = MovieQueue(listOf(first, second))
        queueOnly.value = true
        browse(Catalog(listOf(first, second)), second.name) { tv ->
            await(hasText(second.name) and isFocused()).performKeyInput { pressKey(Key.DirectionRight) }
            compose.waitForIdle()
            assertEquals(listOf(first), queue.value.entries)
            click("我的片单")
            await(hasText("保存当前队列"))
            compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
            await(hasText(first.name) and isFocused())
        }
    }

    @Test fun anIncompleteListingCannotReplaceTheQueueWithAnEmptyPlaylist() {
        val saved = save(first)
        queue.value = MovieQueue(listOf(second))
        browse(Catalog(listOf(second), limited = true)) { tv ->
            click("我的片单")
            select("周末")
            await(hasText("重命名") and isFocused())
            compose.onNodeWithText("目录过大", substring = true).assertIsDisplayed()
            compose.onNodeWithText("载入队列").assertDoesNotExist()
            compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
            await(hasText("周末") and isFocused())
            assertEquals(saved, playlists.list(folder, account).single())
            assertEquals(listOf(second), queue.value.entries)
        }
    }

    @Test fun editingPersistsButReplacingAnExistingQueueNeedsConfirmation() {
        save(first, second, third)
        val original = MovieQueue(listOf(first))
        queue.value = original
        val catalog = Catalog(listOf(first, third))
        browse(catalog) {
            click("我的片单")
            click("周末")
            click(third.name)
            click("上移一位")
            await(hasText(third.name) and isFocused())
            click("第 3 项暂不可用")
            click("移除此项")
            await(hasText("载入队列"))
            val saved = playlists.list(folder, account).single()
            assertEquals(listOf(first, third), saved.resolve(catalog, folder, account))
            click("载入队列")
            click("取消")
            assertFalse(queueOnly.value)
            assertEquals(original, queue.value)
            click("载入队列")
            click("确认替换")
            await(hasText("返回影片目录"))
            assertEquals(listOf(first, third), queue.value.entries)
        }
    }
}
