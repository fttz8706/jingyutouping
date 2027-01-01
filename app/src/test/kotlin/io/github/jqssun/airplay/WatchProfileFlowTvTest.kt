// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.compose.setContent
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.LibraryContent
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.KeyGenerator
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.runBlocking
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
class WatchProfileFlowTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = RuntimeEnvironment.getApplication()
    private val home = Folder.parse("192.168.1.23", "家庭视频")
    private val film = Entry("旅行.mp4", false, 5000, 1)
    private val id = film.identity(home, "viewer")
    private val sessions = mutableListOf<SmbLibrary>()
    private val opening = mutableIntStateOf(0)
    private val hostField = "Mac 地址，例如 192.168.1.20"
    private val shareField = "共享名称，例如 家庭视频"

    private fun library(
        listing: suspend () -> Catalog = { Catalog(listOf(film)) },
        check: (MainActivity) -> Unit
    ) {
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val host = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            compose.runOnIdle {
                host.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            key(opening.intValue) {
                                LibraryContent("192.168.1.2", { session, folder ->
                                    assertEquals(home, folder)
                                    assertEquals("viewer", session.account)
                                    assertFalse(session.usesSavedLogin)
                                    sessions.add(session)
                                    listing()
                                }) {}
                            }
                        }
                    }
                }
            }
            loginPage("默认档案")
            check(host.get())
        } finally { host.pause().stop().destroy() }
    }

    private fun await(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        compose.waitUntil(60_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(matcher)
    }

    private fun click(label: String, scroll: Boolean = false) {
        val button = await(hasText(label) and hasClickAction())
        if (scroll) button.performScrollTo()
        button.assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun value(label: String) = compose.onNodeWithText(label)
        .fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun loginPage(name: String) {
        await(hasText("观看档案") and hasText(name) and hasClickAction())
        assertTrue(value("Mac 账户名").isEmpty())
        assertTrue(value("密码").isEmpty())
    }

    private fun login() {
        if (value(hostField).isEmpty()) compose.onNodeWithText(hostField).performTextReplacement(home.host)
        if (value(shareField).isEmpty()) compose.onNodeWithText(shareField).performTextReplacement(home.label)
        compose.onNodeWithText("Mac 账户名").performTextReplacement("viewer")
        compose.onNodeWithText("密码").performTextReplacement("sample")
        click("连接并浏览")
    }

    private fun create() {
        click("新建档案")
        await(hasText("档案名称") and hasSetTextAction()).performTextReplacement("家人")
        click("创建并使用")
        loginPage("家人")
    }

    private fun switchToDefault() {
        click("默认档案")
        click("切换档案")
        loginPage("默认档案")
    }

    @Test fun switchingClearsManualInputAndReopeningKeepsOnlyTheChosenProfile() {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val legacy = LibraryStore(app, LoginVault(app) { secret })
        legacy.favorites = listOf(home)
        runBlocking {
            SavedLogin("viewer", "sample".toCharArray(), UUID.randomUUID()).use {
                assertTrue(legacy.rememberLogin(home, it))
            }
        }
        library {
            await(hasText("使用已保存的登录"))
            compose.onNodeWithText("Mac 账户名").performTextReplacement("draft")
            compose.onNodeWithText("密码").performTextReplacement("pending")
            click("观看档案", scroll = true)
            create()
            assertTrue(value(hostField).isEmpty())
            assertTrue(value(shareField).isEmpty())
            compose.runOnIdle { opening.intValue++ }
            loginPage("家人")
            compose.onNodeWithText("收藏目录  ·  1").assertDoesNotExist()
            compose.onNodeWithText("使用已保存的登录").assertDoesNotExist()
            click("观看档案", scroll = true)
            switchToDefault()
            assertEquals(home.host, value(hostField))
            assertEquals(home.label, value(shareField))
            await(hasText("使用已保存的登录"))
            assertTrue(sessions.isEmpty())
        }
    }

    @Test fun sameAccountRequiresFreshLoginAndKeepsProgressQueuePlaylistsAndAutoplaySeparate() {
        val legacy = LibraryStore(app)
        legacy.favorites = listOf(home)
        legacy.autoplay = true
        legacy.record(id, 12_000, 120_000)
        assertEquals(PlaylistResult.SAVED,
            PlaylistStore(app).save(home, "viewer", SavedPlaylist("周末", listOf(id))))
        library {
            login()
            await(hasText(film.name) and hasText("00:12", substring = true) and isFocused())
                .performKeyInput { pressKey(Key.DirectionRight) }
            await(hasText("播放队列  ·  1"))
            val first = sessions.single()
            assertTrue(first.isLoginActive(home))
            click("断开并切换档案", scroll = true)
            await(hasText("默认档案") and isFocused())
            assertFalse(first.isLoginActive(home))
            compose.onNodeWithText(film.name).assertDoesNotExist()
            create()
            assertEquals(1, sessions.size)
            login()
            await(hasText(film.name) and isFocused())
            assertNotSame(first, sessions.last())
            compose.onNodeWithText("00:12", substring = true).assertDoesNotExist()
            compose.onNodeWithText("播放队列  ·  0").assertExists()
            compose.onNodeWithText("自动连播  ·  关").assertExists()
            click("我的片单", scroll = true)
            await(hasText("还没有片单", substring = true))
            compose.onNodeWithText("周末").assertDoesNotExist()
            click("返回")
            click("断开并切换档案", scroll = true)
            switchToDefault()
            assertFalse(sessions.last().isLoginActive(home))
            login()
            await(hasText(film.name) and hasText("00:12", substring = true))
            compose.onNodeWithText("自动连播  ·  开").assertExists()
            compose.onNodeWithText("播放队列  ·  0").assertExists()
            click("我的片单", scroll = true)
            await(hasText("周末") and isFocused())
        }
    }

    @Test fun cancellingProfileSelectionDoesNotRestoreTheOldConnection() = library { tv ->
        login()
        await(hasText(film.name) and isFocused())
        click("断开并切换档案", scroll = true)
        await(hasText("默认档案") and isFocused())
        compose.runOnIdle { tv.onBackPressedDispatcher.onBackPressed() }
        loginPage("默认档案")
        assertFalse(sessions.single().isLoginActive(home))
        compose.onNodeWithText(film.name).assertDoesNotExist()
    }

    @Test fun cancelledDirectoryReadCannotPopulateANewProfileEvenForTheSameShare() {
        val pending = AtomicReference<Continuation<Catalog>?>(null)
        library({
            if (sessions.size == 1) suspendCoroutine { pending.set(it) } else Catalog(listOf(film))
        }) {
            login()
            compose.waitUntil(60_000) { pending.get() != null }
            click("取消")
            click("观看档案", scroll = true)
            create()
            login()
            await(hasText(film.name) and isFocused())
            requireNotNull(pending.get()).resume(Catalog(listOf(film.copy(name = "旧目录.mp4"))))
            compose.waitForIdle()
            assertFalse(sessions.first().isLoginActive(home))
            assertTrue(sessions.last().isLoginActive(home))
            compose.onNodeWithText("旧目录.mp4").assertDoesNotExist()
            compose.onNodeWithText(film.name).assertIsFocused()
        }
    }

    @Test fun deletingAndRecreatingTheSameNameDoesNotReuseItsStorage() = library {
        click("观看档案", scroll = true)
        create()
        val old = WatchProfiles(app).snapshot().active
        LibraryStore(app, old).record(id, 18_000, 120_000)
        click("观看档案", scroll = true)
        switchToDefault()
        click("观看档案", scroll = true)
        click("家人")
        click("删除档案")
        click("确认删除")
        await(hasText("新建档案") and hasClickAction())
        compose.onNodeWithText("家人").assertDoesNotExist()
        assertEquals(0L, LibraryStore(app, old).point(id))
        create()
        val next = WatchProfiles(app).snapshot().active
        assertNotEquals(old.id, next.id)
        assertEquals(0L, LibraryStore(app, next).point(id))
    }
}
