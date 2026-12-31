// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.LibraryContent
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class FavoriteHistoryTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val store = LibraryStore(RuntimeEnvironment.getApplication())
    private val home = Folder.parse("192.168.1.23", "共享/家庭")
    private val trips = Folder.parse(home.host, "共享/旅行")
    private val offline = Folder.parse(home.host, "共享/离线")
    private val otherMac = trips.copy(host = "192.168.1.24")
    private val film = Entry("晚会.mp4", false, 5000, 10)
    private val trip = film.copy(name = "海边.mp4")
    private val hidden = film.copy(name = "其他账户.mp4")
    private val other = film.copy(name = "另一个收藏.mp4")
    private val reads = CopyOnWriteArrayList<Folder>()
    // The exact same entry also exists here. Reconciliation alone cannot isolate the old queue.
    private val tripCatalog = Catalog(listOf(trip, film, hidden))

    private fun launchTv(
        recheck: suspend () -> Catalog = { tripCatalog },
        reloadHome: suspend () -> Catalog = { Catalog(listOf(film)) },
        action: (ActivityController<MainActivity>) -> Unit
    ) {
        val app = RuntimeEnvironment.getApplication()
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        store.favorites = listOf(home, offline, trips, otherMac)
        store.record(film.identity(home, "viewer"), 12_000, 120_000)
        store.record(trip.identity(trips, "viewer"), 24_000, 120_000)
        store.record(hidden.identity(trips, "guest"), 18_000, 120_000)
        store.record(other.identity(offline, "viewer"), 16_000, 120_000)
        store.record(other.identity(otherMac, "viewer"), 19_000, 120_000)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            compose.runOnIdle {
                controller.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            LibraryContent("192.168.1.2", { session, folder ->
                                assertEquals("viewer", session.account)
                                reads.add(folder)
                                when (folder) {
                                    home -> if (reads.size == 1) Catalog(listOf(film)) else reloadHome()
                                    trips -> if (reads.count { it == trips } == 1) tripCatalog else recheck()
                                    offline -> throw LibraryFailure("目录离线")
                                    else -> throw AssertionError("Unexpected access outside the current Mac")
                                }
                            }) {}
                        }
                    }
                }
            }
            compose.onNodeWithText("Mac 账户名").performTextReplacement("viewer")
            compose.onNodeWithText("密码").performTextReplacement("sample")
            click("连接并浏览")
            action(controller)
        } finally { controller.pause().stop().destroy() }
    }

    private fun waitFor(matcher: SemanticsMatcher) {
        compose.waitUntil(10_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun click(label: String) {
        compose.onNodeWithText(label).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun openHistory() {
        click("继续观看")
        waitFor(hasText(film.name) and isFocused())
        compose.onNodeWithText(trip.name).assertDoesNotExist()
        assertEquals(listOf(home), reads)
        click("查看收藏进度")
        waitFor(hasText(trip.name))
    }

    @Test fun explicitlyLoadFavoritesAndOpenTheRecheckedDirectoryWithAnEmptyQueue() = launchTv {
        compose.onNodeWithText(film.name).assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("播放队列  ·  1").assertIsDisplayed()
        openHistory()
        assertEquals(4, reads.size)
        assertEquals(setOf(home, offline, trips), reads.drop(1).toSet())
        compose.onNodeWithText(trips.label, substring = true).assertIsDisplayed()
        compose.onNodeWithText(hidden.name).assertDoesNotExist()
        compose.onNodeWithText(other.name).assertDoesNotExist()
        click(trip.name)
        waitFor(hasText("从头播放"))
        click("返回目录")
        compose.onNodeWithText(trips.label).assertIsDisplayed()
        compose.onNodeWithText(trip.name).assertIsFocused()
        compose.onNodeWithText("播放队列  ·  0").assertIsDisplayed()
        assertEquals(5, reads.size)
        assertEquals(trips, reads.last())
    }

    @Test fun replacedVideoCannotOpenFromStaleResults() = launchTv({
        Catalog(listOf(trip.copy(modified = trip.modified + 1)))
    }) {
        openHistory()
        click(trip.name)
        waitFor(hasText("无法继续观看", substring = true))
        compose.onNodeWithText("从头播放").assertDoesNotExist()
        assertEquals(24_000L, store.point(trip.identity(trips, "viewer")))
    }

    @Test fun revokedCurrentFolderCannotResurfaceBySwitchingScopeOrReturning() = launchTv(
        reloadHome = { throw LibraryFailure("已撤权") }
    ) {
        openHistory()
        compose.onNodeWithText(film.name).assertDoesNotExist()
        click("只看本目录")
        waitFor(hasText("原目录已无法读取", substring = true))
        compose.onNodeWithText(film.name).assertDoesNotExist()
        click("返回影片目录")
        compose.onNodeWithText("连接未完成").assertIsDisplayed()
        compose.onNodeWithText(film.name).assertDoesNotExist()
        assertEquals(4, reads.size)
    }

    @Test fun refreshDropsARevokedFolderAndReturningUsesTheLatestLocalListing() = launchTv(
        recheck = { throw LibraryFailure("读取失败") },
        reloadHome = { Catalog(listOf(film.copy(name = "新片.mp4"))) }
    ) { controller ->
        openHistory()
        click("刷新收藏进度")
        waitFor(hasText("可读取的收藏中暂无续播记录。"))
        compose.onNodeWithText(trip.name).assertDoesNotExist()
        compose.runOnIdle { controller.get().onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("新片.mp4").assertIsDisplayed()
        compose.onNodeWithText(film.name).assertDoesNotExist()
        assertEquals(7, reads.size)
    }

    @Test fun rightTwiceRemovesOnlyTheSelectedProgressAndClearingAllNeedsConfirmation() = launchTv {
        openHistory()
        val row = compose.onNodeWithText(trip.name)
        row.performSemanticsAction(SemanticsActions.RequestFocus)
        row.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        assertEquals(24_000L, store.point(trip.identity(trips, "viewer")))
        row.performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText(trip.name).assertDoesNotExist()
        assertEquals(0L, store.point(trip.identity(trips, "viewer")))
        click("清除观看进度")
        assertEquals(12_000L, store.point(film.identity(home, "viewer")))
        assertEquals(18_000L, store.point(hidden.identity(trips, "guest")))
        click("确认清除全部进度")
        compose.onNodeWithText(film.name).assertDoesNotExist()
        assertEquals(0L, store.point(film.identity(home, "viewer")))
        assertEquals(0L, store.point(hidden.identity(trips, "guest")))
    }

    @Test fun leavingDuringCurrentFolderRefreshUsesANewListingForTheGrid() {
        val pending = AtomicReference<Continuation<Catalog>?>(null)
        val replacement = film.copy(name = "重读.mp4")
        store.posterView = true
        launchTv(reloadHome = {
            if (pending.get() == null) suspendCoroutine { pending.set(it) }
            else Catalog(listOf(replacement))
        }) { controller ->
            // A poster with saved progress also carries the label “继续观看”.
            compose.onNode(hasText("继续观看") and !hasText(film.name))
                .assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
            waitFor(hasText(film.name) and isFocused())
            click("查看收藏进度")
            compose.waitUntil(10_000) { pending.get() != null }
            compose.runOnIdle { controller.get().onBackPressedDispatcher.onBackPressed() }
            waitFor(hasText(replacement.name) and isFocused())
            requireNotNull(pending.get()).resume(Catalog(listOf(film)))
            compose.waitForIdle()
            compose.onNodeWithText("影片列表").assertIsDisplayed()
            compose.onNodeWithText(replacement.name).assertIsFocused()
            compose.onNodeWithText(film.name).assertDoesNotExist()
            assertEquals(listOf(home, home, home), reads)
        }
    }

    private fun lateResult(hide: Boolean) {
        val response = AtomicReference<Continuation<Catalog>?>(null)
        launchTv({ suspendCoroutine { response.set(it) } }) { controller ->
            openHistory()
            click(trip.name)
            compose.waitUntil(10_000) { response.get() != null }
            if (hide) controller.pause().stop()
            else compose.runOnIdle { controller.get().onBackPressedDispatcher.onBackPressed() }
            requireNotNull(response.get()).resume(tripCatalog)
            if (hide) controller.restart().start().resume().visible()
            compose.waitForIdle()
            compose.onNodeWithText("从头播放").assertDoesNotExist()
            assertEquals(2, reads.count { it == trips })
        }
    }

    @Test fun backCancelsOpeningEvenIfRecheckReturnsLate() = lateResult(hide = false)
    @Test fun hidingCancelsOpeningWithoutRestartingOnResume() = lateResult(hide = true)
}
