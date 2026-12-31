// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.LibraryContent
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class NewMovieFlowTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val store = LibraryStore(RuntimeEnvironment.getApplication())
    private val home = Folder.parse("192.168.1.23", "共享/家庭电影")
    private val old = Entry("旧片.mp4", false, 5000, 200)
    private val added = old.copy(name = "新到影片.mp4", modified = 100)
    private val fresh = Catalog(listOf(old, added))
    private val reads = AtomicInteger()
    private val address = mutableStateOf("192.168.1.2")

    private fun await(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        compose.waitUntil(60_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(matcher).assertIsDisplayed()
    }

    private fun click(label: String) {
        await(hasText(label) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun press(label: String, key: Key) {
        await(hasText(label) and isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun browse(
        listing: suspend (Int) -> Catalog,
        action: (ActivityController<MainActivity>) -> Unit
    ) {
        val app = RuntimeEnvironment.getApplication()
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        store.favorites = listOf(home, home.child("其他收藏"))
        val host = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            compose.runOnIdle {
                host.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            LibraryContent(address.value, { session, folder ->
                                assertEquals(home, folder)
                                assertEquals("viewer", session.account)
                                val visit = reads.incrementAndGet()
                                if (visit == 1) Catalog(listOf(old)) else listing(visit)
                            }) {}
                        }
                    }
                }
            }
            compose.onNodeWithText("新增影片").assertDoesNotExist()
            compose.onNodeWithText("Mac 账户名").performTextReplacement("viewer")
            compose.onNodeWithText("密码").performTextReplacement("sample")
            click("连接并浏览")
            await(hasText(old.name) and isFocused())
            assertEquals(1, reads.get())
            action(host)
        } finally { host.pause().stop().destroy() }
    }

    @Test fun onlyNewFilesAppearAndBackUsesTheRecheckedDirectoryAndQueue() = browse({
        if (it == 2) fresh else Catalog(listOf(added))
    }) { host ->
        press(old.name, Key.DirectionRight)
        await(hasText("播放队列  ·  1"))
        click("新增影片")
        await(hasText(added.name) and isFocused())
        compose.onNodeWithText(old.name).assertDoesNotExist()
        assertEquals(2, reads.get())
        click("刷新新增")
        await(hasText(added.name) and isFocused())
        assertEquals(3, reads.get())
        compose.runOnIdle { host.get().onBackPressedDispatcher.onBackPressed() }
        await(hasText("播放队列  ·  0"))
        compose.onNodeWithText(added.name).assertIsDisplayed()
        compose.onNodeWithText(old.name).assertDoesNotExist()
    }

    @Test fun partialRefreshNeverConsumesTheNextCompleteDiscovery() = browse({
        when (it) {
            2 -> Catalog(listOf(old))
            3 -> Catalog(listOf(added), limited = true)
            else -> fresh
        }
    }) {
        click("新增影片")
        await(hasText("暂无新增影片", substring = true))
        click("刷新新增")
        await(hasText("目录不完整", substring = true))
        compose.onNodeWithText(added.name).assertDoesNotExist()
        click("刷新新增")
        await(hasText(added.name) and isFocused())
        click("返回目录")
        await(hasText(old.name))
        assertEquals(4, reads.get())
    }

    @Test fun selectingAnUnchangedFileRechecksBeforeOfferingItsSavedPosition() {
        store.record(added.identity(home, "viewer"), 12_000, 120_000)
        browse({ fresh }) {
            click("新增影片")
            press(added.name, Key.DirectionCenter)
            await(hasText("从头播放"))
            assertEquals(3, reads.get())
        }
    }

    @Test fun sameNameReplacementCannotOpenFromTheOldSelection() {
        val changed = added.copy(modified = added.modified + 1)
        store.record(added.identity(home, "viewer"), 12_000, 120_000)
        store.record(changed.identity(home, "viewer"), 18_000, 120_000)
        browse({ if (it == 2) fresh else Catalog(listOf(old, changed)) }) {
            click("新增影片")
            press(added.name, Key.DirectionCenter)
            await(hasText("影片已变更", substring = true))
            compose.onNodeWithText("从头播放").assertDoesNotExist()
            assertEquals(3, reads.get())
        }
    }

    @Test fun losingAccessWhileRefreshingHidesBothOldAndNewFiles() = browse({
        if (it == 2) fresh else throw LibraryFailure("目录不可读")
    }) {
        click("新增影片")
        await(hasText(added.name))
        click("刷新新增")
        await(hasText("连接未完成"))
        compose.onNodeWithText(added.name).assertDoesNotExist()
        compose.onNodeWithText(old.name).assertDoesNotExist()
        compose.onNodeWithText("刷新新增").assertDoesNotExist()
    }

    @Test fun changingNetworksRetiresVisibleTitlesWithoutTryingTheNewNetwork() = browse({ fresh }) {
        click("新增影片")
        await(hasText(added.name) and isFocused())
        compose.runOnIdle { address.value = "10.0.0.2" }
        await(hasText("Mac 账户名"))
        compose.onNodeWithText(added.name).assertDoesNotExist()
        compose.onNodeWithText("新增影片").assertDoesNotExist()
        assertEquals(2, reads.get())
    }

    @Test fun cancellingAnOpenReturnsToAFreshDirectoryAndIgnoresALateConfirmation() {
        val pending = AtomicReference<Continuation<Catalog>?>(null)
        store.record(added.identity(home, "viewer"), 12_000, 120_000)
        browse({ visit ->
            when (visit) {
                2 -> fresh
                3 -> suspendCoroutine { pending.set(it) }
                else -> Catalog(listOf(old))
            }
        }) {
            click("新增影片")
            press(added.name, Key.DirectionCenter)
            compose.waitUntil(60_000) { pending.get() != null }
            click("取消")
            await(hasText(old.name) and isFocused())
            requireNotNull(pending.get()).resume(fresh)
            compose.waitForIdle()
            compose.onNodeWithText("从头播放").assertDoesNotExist()
            compose.onNodeWithText(added.name).assertDoesNotExist()
            compose.onNodeWithText(old.name).assertIsFocused()
            assertEquals(4, reads.get())
        }
    }

    @Test fun leavingTheAppWhileOpeningCannotReviveTheShelfOrPlayer() {
        val pending = AtomicReference<Continuation<Catalog>?>(null)
        store.record(added.identity(home, "viewer"), 12_000, 120_000)
        browse({ if (it == 2) fresh else suspendCoroutine { result -> pending.set(result) } }) { host ->
            click("新增影片")
            press(added.name, Key.DirectionCenter)
            compose.waitUntil(60_000) { pending.get() != null }
            host.pause().stop()
            requireNotNull(pending.get()).resume(fresh)
            host.restart().start().resume().visible()
            await(hasText("Mac 账户名"))
            compose.onNodeWithText(added.name).assertDoesNotExist()
            compose.onNodeWithText("从头播放").assertDoesNotExist()
            assertEquals(3, reads.get())
        }
    }
}
