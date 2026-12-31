// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.LibraryBrowser
import io.github.jqssun.airplay.ui.PosterImages
import io.github.jqssun.airplay.ui.posterBitmap
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class PosterGridTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val folder = Folder.parse("192.168.1.23", "家庭视频")
    private val account = "home"
    private val movies = (1..24).map { Entry("旅行$it.mp4", false, 1024, 1) }
    private val store by lazy { LibraryStore(RuntimeEnvironment.getApplication()) }
    private val queue = mutableStateOf(MovieQueue())
    private var opened: Entry? = null

    private fun browse(
        catalog: Catalog = Catalog(movies), selection: String? = null, queueOnly: Boolean = false,
        location: Folder = folder, session: SmbLibrary? = null, action: (MainActivity) -> Unit
    ) {
        val app = RuntimeEnvironment.getApplication()
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val host = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            val tv = host.get()
            compose.runOnIdle {
                tv.setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            Box(Modifier.fillMaxSize().padding(horizontal = 54.dp, vertical = 36.dp)) {
                                LibraryBrowser(location, catalog, store, session?.account ?: account, selection, false, false,
                                    queue.value, queueOnly, { queue.value = it }, {}, { opened = it },
                                    {}, {}, {}, {}, {}, loginSession = session)
                            }
                        }
                    }
                }
            }
            compose.waitForIdle()
            action(tv)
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

    @Test fun remoteOpensTheGridAndHorizontalNavigationDoesNotEnqueue() = browse {
        assertFalse(store.posterView)
        key(movies[0].name, Key.DirectionLeft)
        key("搜索影片", Key.DirectionDown)
        key("海报墙", Key.DirectionCenter)
        assertTrue(store.posterView)
        key(movies[0].name, Key.DirectionRight)
        key(movies[1].name, Key.DirectionLeft)
        key(movies[0].name, Key.DirectionLeft)
        compose.onNodeWithText(movies[0].name).assertIsNotFocused()
        assertTrue(queue.value.entries.isEmpty())
        assertNull(opened)
        click("播放队列  ·  0")
        compose.onNodeWithText("先选中影片，按菜单键加入队列").assertIsDisplayed()
        click("影片列表")
        assertFalse(store.posterView)
        key(movies[0].name, Key.DirectionRight)
        assertSame(movies[0], queue.value.entries.single())
    }

    @Test fun foldersAndMissingPostersRemainUsableWithProgressAndQueueLabels() {
        val directory = Entry("相册", true, 0, 1)
        val first = movies[0]
        val second = movies[1]
        store.posterView = true
        store.record(first.identity(folder, account), 65_000, 180_000)
        store.complete(second.identity(folder, account))
        browse(Catalog(listOf(second, first, directory))) {
            compose.onNode(hasText(directory.name) and hasText("文件夹")).assertIsFocused()
            key(directory.name, Key.DirectionCenter)
            assertSame(directory, opened)
            key(directory.name, Key.DirectionRight)
            compose.onNode(hasText(first.name) and hasContentDescription("暂无海报") and hasText("01:05"))
                .assertIsFocused()
            compose.onNode(hasText(second.name) and hasText("已看完")).assertIsDisplayed()
            key(first.name, Key.Menu)
            assertSame(first, queue.value.entries.single())
            compose.onNode(hasText(first.name) and hasText("队列 1")).assertIsFocused()
            key(first.name, Key.Menu)
            assertTrue(queue.value.entries.isEmpty())
            key(first.name, Key.DirectionCenter)
            assertSame(first, opened)
        }
    }

    @Test fun searchAndViewChangesRestoreTheScrolledMovieInsteadOfTheFirstCard() =
        browse(selection = movies[1].name) { tv ->
            click("海报墙")
            for (i in listOf(1, 5, 9, 13)) key(movies[i].name, Key.DirectionDown)
            val current = movies[17]
            key(current.name, Key.Search)
            compose.onNodeWithText("片名、集号或拼音首字母").assertIsFocused()
            compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithText(current.name).assertIsFocused().assertIsDisplayed()
            click("影片列表")
            compose.onNodeWithText(current.name).assertIsFocused().assertIsDisplayed()
            click("海报墙")
            key(current.name, Key.DirectionCenter)
            assertSame(current, opened)
        }

    // The legacy graphics shadow omits outMimeType when probing a byte array.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun reusedCardNeverShowsThePreviousMovieOrAccountEvenForOneFrame() {
        val png = File("../docs/album-mobile.png").readBytes()
        val first = Entry("旅行.png", false, png.size.toLong(), 1)
        val file = mutableStateOf(first)
        val original = PosterImages(false, { false }) { if (it == first) png else null }
        val source = mutableStateOf(original)
        val rendered = mutableListOf<Boolean>()
        // Pump the main looper for the IO result and read the frame log on the UI thread.
        fun awaitImage() = compose.waitUntil(60_000) {
            compose.runOnIdle { rendered.lastOrNull() == true }
        }
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            compose.runOnIdle {
                host.get().setContent {
                    val loaded = posterBitmap(source.value, file.value) != null
                    SideEffect { rendered.add(loaded) }
                }
            }
            awaitImage()
            compose.runOnIdle {
                rendered.clear()
                file.value = first.copy(name = "其他影片.png")
            }
            compose.runOnIdle {
                assertEquals(setOf(false), rendered.toSet())
                file.value = first
            }
            awaitImage()
            compose.runOnIdle {
                rendered.clear()
                source.value = PosterImages(false, { false }) { null }
            }
            compose.runOnIdle { assertEquals(setOf(false), rendered.toSet()) }
        } finally { host.pause().stop().destroy() }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun onlyOpeningTheGridReadsTheMatchingCoverFromTheActiveShare() {
        val port = System.getenv("JINGYU_FIXTURE_PORT")?.toIntOrNull()
        assumeTrue("No loopback fixture", port != null)
        val reads = AtomicInteger()
        val location = Folder.parse("192.168.1.1", "Share/家庭录像")
        SmbLibrary(requireNotNull(System.getenv("JINGYU_FIXTURE_USER")),
            requireNotNull(System.getenv("JINGYU_FIXTURE_PASSWORD"))) { client, _ ->
            reads.incrementAndGet()
            client.connect("127.0.0.1", port!!)
        }.use { session ->
            val catalog = session.browse(location)
            browse(catalog, location = location, session = session) {
                assertEquals(1, reads.get())
                click("海报墙")
                val first = hasText("第2集.mp4")
                val second = hasText("第10集.mp4")
                val missing = hasContentDescription("暂无海报")
                compose.waitUntil(60_000) {
                    compose.onAllNodes(first and !missing).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNode(first).assertIsFocused()
                compose.onNode(second and missing).assertIsDisplayed()
                assertEquals(2, reads.get())
                key("第2集.mp4", Key.DirectionRight)
                key("第10集.mp4", Key.DirectionCenter)
                assertSame(catalog.items.last(), opened)
            }
        }
    }

    @Test fun savedPosterViewDoesNotChangeQueueOrderOrControls() {
        store.posterView = true
        queue.value = MovieQueue(listOf(movies[3], movies[1]))
        browse(queueOnly = true) {
            compose.onNodeWithText("海报墙").assertDoesNotExist()
            compose.onNodeWithText("影片列表").assertDoesNotExist()
            key(movies[3].name, Key.DirectionRight)
            assertSame(movies[1], queue.value.entries.single())
            assertTrue(store.posterView)
        }
    }
}
