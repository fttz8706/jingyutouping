// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.LibraryBrowser
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import kotlinx.coroutines.awaitCancellation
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
class MovieDetailsTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val movies = (1..20).map { Entry("旅行$it.mp4", false, 1024, 1) }
    private val queue = mutableStateOf(MovieQueue())
    private val probes = mutableListOf<Entry>()
    private var opened: Entry? = null

    private fun browse(
        catalog: Catalog = Catalog(movies), grid: Boolean = false, queueOnly: Boolean = false,
        probe: suspend (Entry) -> MovieDetails = { MovieDetails() }, check: (ComponentActivity) -> Unit
    ) {
        val folder = Folder.parse("192.168.1.23", "家庭视频")
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            val tv = host.get()
            val store = LibraryStore(tv).apply { posterView = grid }
            compose.runOnIdle {
                tv.setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            Box(Modifier.fillMaxSize().padding(horizontal = 54.dp, vertical = 36.dp)) {
                                LibraryBrowser(folder, catalog, store, "home", null, false, false,
                                    queue.value, queueOnly, { queue.value = it }, {}, { opened = it },
                                    {}, {}, {}, {}, {}, loadDetails = { probes.add(it); probe(it) })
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

    @Test fun sidebarWaitsForExplicitSelectionAndShortPressStillPlaysDirectly() = browse {
        key(movies[0].name, Key.DirectionLeft)
        key("搜索影片", Key.DirectionDown)
        key("海报墙", Key.DirectionDown)
        assertTrue(probes.isEmpty())
        key("影片详情", Key.DirectionCenter)
        assertEquals(listOf(movies[0]), probes)
        assertNull(opened)
        key("播放影片", Key.DirectionDown)
        key("返回", Key.DirectionCenter)
        key(movies[0].name, Key.DirectionDown)
        key(movies[1].name, Key.DirectionCenter)
        assertSame(movies[1], opened)
        assertEquals(listOf(movies[0]), probes)
    }

    @Test fun holdingOkOnAResultOpensDetailsWithoutPlayingOrLosingTheQuery() = browse { tv ->
        key(movies[0].name, Key.Search)
        val field = compose.onNodeWithText("片名、集号或拼音首字母")
        field.performTextReplacement("旅行")
        field.performImeAction()
        fun awaitFocus(movie: Entry) {
            compose.waitUntil(60_000) {
                compose.onAllNodes(hasText(movie.name) and isFocused()).fetchSemanticsNodes().isNotEmpty()
            }
        }
        awaitFocus(movies[0])
        key(movies[0].name, Key.DirectionDown)
        compose.onNode(hasText(movies[1].name) and isFocused()).performKeyInput {
            pressKey(Key.DirectionCenter, pressDurationMillis = 900)
        }
        compose.onNodeWithText("播放影片").assertIsFocused()
        assertNull(opened)
        assertEquals(listOf(movies[1]), probes)
        compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
        awaitFocus(movies[1])
        field.assertTextContains("旅行")
        compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
        compose.onNode(hasText(movies[0].name) and isFocused()).assertIsDisplayed()
    }

    @Test fun infoIgnoresFoldersAndSeriesAndBackRestoresTheExactEpisode() {
        val album = Entry("相册", true, 0, 1)
        val first = movies[0].copy(name = "星河.S01E01.mkv")
        val second = first.copy(name = "星河.S01E02.mkv")
        val sidecar = second.copy(name = "星河.S01E02.zh.srt")
        val catalog = Catalog(listOf(album, first, second, sidecar))
        browse(catalog, probe = { MovieDetails(videoCodec = "HEVC") }) { tv ->
            key(album.name, Key.Info)
            compose.onNodeWithText("影片详情").assertDoesNotExist()
            key(album.name, Key.DirectionDown)
            key("星河", Key.Info)
            compose.onNodeWithText("影片详情").assertDoesNotExist()
            key("星河", Key.DirectionCenter)
            key(first.name, Key.DirectionDown)
            assertTrue(probes.isEmpty())
            key(second.name, Key.Info)
            compose.onNodeWithText("HEVC", substring = true).assertIsDisplayed()
            compose.onNodeWithText(sidecar.name).assertIsDisplayed()
            assertEquals(listOf(second), probes)
            compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
            compose.onNode(hasText(second.name) and isFocused()).assertIsDisplayed()
            compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithText("星河").assertIsFocused()
            assertNull(opened)
        }
    }

    @Test fun scrollingTheGridDoesNotReadMoviesAndBackCancelsAnInFlightProbe() {
        var cancelled = false
        browse(grid = true, probe = {
            try { awaitCancellation() } finally { cancelled = true }
        }) { tv ->
            key(movies[0].name, Key.DirectionRight)
            for (i in listOf(1, 5, 9, 13)) key(movies[i].name, Key.DirectionDown)
            assertTrue(probes.isEmpty())
            val selected = movies[17]
            key(selected.name, Key.Info)
            compose.onNodeWithText("播放影片").assertIsFocused()
            assertEquals(listOf(selected), probes)
            assertFalse(cancelled)
            compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
            compose.onNode(hasText(selected.name) and isFocused()).assertIsDisplayed()
            assertTrue(cancelled)
            assertTrue(queue.value.entries.isEmpty())
            assertNull(opened)
        }
    }

    @Test fun queueKeepsItsOrderAndCanPlayTheSelectedFileAfterProbeFailure() {
        val original = MovieQueue(listOf(movies[8], movies[3], movies[0]))
        queue.value = original
        browse(queueOnly = true, probe = { throw LibraryFailure("private detail") }) { tv ->
            key(movies[8].name, Key.DirectionDown)
            key(movies[3].name, Key.Info)
            compose.onNodeWithText("未能读取媒体信息", substring = true).assertIsDisplayed()
            compose.onNodeWithText("private detail", substring = true).assertDoesNotExist()
            assertNull(opened)
            compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
            key(movies[3].name, Key.DirectionDown)
            key(movies[0].name, Key.Info)
            key("播放影片", Key.DirectionCenter)
            assertSame(movies[0], opened)
            assertEquals(listOf(movies[3], movies[0]), probes)
            assertEquals(original, queue.value)
        }
    }
}
