// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
class SeriesTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val two = Entry("星河.S01E02.mkv", false, 1024, 1)
    private val ten = two.copy(name = "星河.S01E10.mkv")
    private val seasonTwo = two.copy(name = "星河.S02E01.mkv")
    private val episodes = listOf(seasonTwo, ten, two)
    private val queue = mutableStateOf(MovieQueue())
    private var opened: Entry? = null

    private fun browse(
        catalog: Catalog = Catalog(episodes), selection: String? = null,
        grid: Boolean = false, queueOnly: Boolean = false, check: (MainActivity) -> Unit
    ) {
        val app = RuntimeEnvironment.getApplication()
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val store = LibraryStore(app).apply { posterView = grid }
        val folder = Folder.parse("192.168.1.23", "家庭视频")
        val host = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            val tv = host.get()
            compose.runOnIdle {
                tv.setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            Box(Modifier.fillMaxSize().padding(horizontal = 54.dp, vertical = 36.dp)) {
                                LibraryBrowser(folder, catalog, store, "home", selection, false, false,
                                    queue.value, queueOnly, { queue.value = it }, {}, { opened = it },
                                    {}, {}, {}, {}, {})
                            }
                        }
                    }
                }
            }
            compose.waitForIdle()
            check(tv)
        } finally { host.pause().stop().destroy() }
    }

    private fun key(label: String, button: Key) {
        compose.onNode(hasText(label) and isFocused()).assertIsDisplayed().performKeyInput { pressKey(button) }
        compose.waitForIdle()
    }

    private fun click(label: String) {
        compose.onNodeWithText(label).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test fun listOpensTheSeriesBeforeEnqueuingOrPlayingAnActualEpisode() = browse {
        compose.onNodeWithText(two.name).assertDoesNotExist()
        key("星河", Key.DirectionRight)
        assertTrue(queue.value.entries.isEmpty())
        key("星河", Key.DirectionCenter)
        assertNull(opened)
        key(two.name, Key.DirectionDown)
        key(ten.name, Key.DirectionRight)
        assertSame(ten, queue.value.entries.single())
        key(ten.name, Key.DirectionDown)
        key(seasonTwo.name, Key.DirectionCenter)
        assertSame(seasonTwo, opened)
    }

    @Test fun gridMenuOnlyQueuesFilesAndBackReturnsToTheSeries() = browse(grid = true) { tv ->
        key("星河", Key.Menu)
        assertTrue(queue.value.entries.isEmpty())
        key("星河", Key.DirectionCenter)
        assertNull(opened)
        key(two.name, Key.DirectionRight)
        key(ten.name, Key.Menu)
        assertSame(ten, queue.value.entries.single())
        compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("星河").assertIsFocused()
        compose.onNodeWithText(ten.name).assertDoesNotExist()
    }

    @Test fun switchingBetweenGroupedAndFlatViewsKeepsFoldersAndUnidentifiedFiles() {
        val album = Entry("相册", true, 0, 1)
        val clip = two.copy(name = "旅行2025.mp4")
        browse(Catalog(episodes + album + clip)) {
            compose.onNodeWithText(album.name).assertIsDisplayed()
            compose.onNodeWithText(clip.name).assertIsDisplayed()
            compose.onNodeWithText("星河").assertIsDisplayed()
            click("全部文件")
            compose.onNodeWithText("星河").assertDoesNotExist()
            episodes.forEach { compose.onNodeWithText(it.name).assertIsDisplayed() }
            click("按剧分组")
            compose.onNodeWithText(two.name).assertDoesNotExist()
            compose.onNodeWithText("星河").assertIsDisplayed()
            click(clip.name)
            assertSame(clip, opened)
        }
    }

    @Test fun selectedEpisodeReopensItsSeriesAndDirectorySearchRestoresThatEpisode() {
        val film = two.copy(name = "A-野餐.mp4")
        browse(Catalog(episodes + film), selection = ten.name) { tv ->
            compose.onNodeWithText(film.name).assertDoesNotExist()
            key(ten.name, Key.Search)
            val field = compose.onNodeWithText("片名、集号或拼音首字母")
            field.assertIsFocused().performTextReplacement("野餐")
            field.performImeAction()
            compose.waitUntil(60_000) {
                compose.onAllNodes(hasText(film.name) and isFocused()).fetchSemanticsNodes().isNotEmpty()
            }
            key(film.name, Key.DirectionRight)
            assertSame(film, queue.value.entries.single())
            compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithText(ten.name).assertIsFocused()
            compose.onNodeWithText(film.name).assertDoesNotExist()
            compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithText("星河").assertIsFocused()
        }
    }

    @Test fun explicitQueueStaysFlatAndInUserOrderEvenWithGridEnabled() {
        queue.value = MovieQueue(listOf(ten, two))
        browse(grid = true, queueOnly = true) {
            compose.onNodeWithText("星河").assertDoesNotExist()
            key(ten.name, Key.DirectionDown)
            key(two.name, Key.DirectionRight)
            assertSame(ten, queue.value.entries.single())
        }
    }

    @Test fun incompleteDirectoryKeepsIndividualEpisodes() = browse(Catalog(episodes, limited = true)) {
        compose.onNodeWithText("星河").assertDoesNotExist()
        episodes.forEach { compose.onNodeWithText(it.name).assertIsDisplayed() }
        key(two.name, Key.DirectionCenter)
        assertSame(two, opened)
    }
}
