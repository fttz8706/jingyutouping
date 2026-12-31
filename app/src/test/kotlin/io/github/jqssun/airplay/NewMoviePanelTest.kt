// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import android.text.format.DateFormat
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
import io.github.jqssun.airplay.ui.NewMoviePanel
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.modificationMillis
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
class NewMoviePanelTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val movies = (1..15).map {
        NewMovie(Entry("旅行$it.mp4", false, 100, 132_444_736_000_000_000L), 1_800_000_000_000L - it)
    }
    private val rows = mutableStateOf<List<NewMovie>?>(movies)
    private val limited = mutableStateOf(false)
    private val queue = mutableStateOf(MovieQueue())
    private var opened: Entry? = null
    private var refreshed = false
    private var closed = false

    private fun panel(selection: String? = null, changed: Boolean = false, check: () -> Unit) {
        val folder = Folder.parse("192.168.1.23", "共享/家庭")
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            compose.runOnIdle {
                host.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            Box(Modifier.fillMaxSize().padding(horizontal = 54.dp, vertical = 36.dp)) {
                                NewMoviePanel(folder, rows.value, limited.value, changed, queue.value, selection,
                                    { queue.value = it }, { refreshed = true }, { closed = true }, { opened = it })
                            }
                        }
                    }
                }
            }
            compose.waitForIdle()
            check()
        } finally { host.pause().stop().destroy() }
    }

    private fun key(label: String, button: Key) {
        compose.onNode(hasText(label) and isFocused()).assertIsDisplayed().performKeyInput { pressKey(button) }
        compose.waitForIdle()
    }

    @Test fun labelsUseDifferentTimeBasesAndIgnoreMissingSmbDates() {
        val first = movies.first()
        val undated = movies[1].copy(entry = movies[1].entry.copy(modified = 0L))
        rows.value = listOf(first, undated)
        assertEquals(1_600_000_000_000L, requireNotNull(modificationMillis(first.entry.modified)))
        for (missing in listOf(-1L, 0L, Long.MAX_VALUE)) assertNull(modificationMillis(missing))
        panel {
            val found = DateFormat.format("yyyy-MM-dd HH:mm", first.discoveredAt)
            val modified = DateFormat.format("yyyy-MM-dd HH:mm", 1_600_000_000_000L)
            compose.onNode(hasText(first.entry.name) and hasText("首次发现  $found", substring = true) and
                hasText("文件修改  $modified", substring = true)).assertIsFocused()
            compose.onNode(hasText(undated.entry.name) and hasText("文件修改  未知", substring = true))
                .assertIsDisplayed()
        }
    }

    @Test fun restoresOffscreenSelectionAndRightTogglesOnlyThatEntry() {
        val selected = movies[12].entry
        panel(selected.name, changed = true) {
            compose.onNodeWithText("影片已变更", substring = true).assertIsDisplayed()
            key(selected.name, Key.DirectionRight)
            assertSame(selected, queue.value.entries.single())
            compose.onNode(hasText(selected.name) and hasText("队列 1")).assertIsFocused()
            key(selected.name, Key.DirectionRight)
            assertTrue(queue.value.entries.isEmpty())
            assertNull(opened)
            key(selected.name, Key.DirectionCenter)
            assertSame(selected, opened)
        }
    }

    @Test fun partialOrUnavailableRecordsHideTitlesAndLeaveRefreshAndExitReachable() = panel {
        compose.onNodeWithText(movies.first().entry.name).assertIsFocused()
        compose.runOnIdle { limited.value = true }
        compose.onNodeWithText("目录不完整", substring = true).assertIsDisplayed()
        compose.onNodeWithText(movies.first().entry.name).assertDoesNotExist()
        key("刷新新增", Key.DirectionCenter)
        assertTrue(refreshed)
        compose.runOnIdle { limited.value = false; rows.value = null }
        compose.onNodeWithText("本地记录不可用", substring = true).assertIsDisplayed()
        compose.runOnIdle { rows.value = emptyList() }
        compose.onNodeWithText("暂无新增影片", substring = true).assertIsDisplayed()
        key("刷新新增", Key.DirectionDown)
        key("返回目录", Key.DirectionCenter)
        assertTrue(closed)
        assertNull(opened)
    }
}
