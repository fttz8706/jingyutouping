// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.LibraryContent
import io.github.jqssun.airplay.ui.RememberLoginOption
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class SavedLoginTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = RuntimeEnvironment.getApplication()
    private val folder = Folder.parse("192.168.1.23", "家庭视频")
    private val video = Entry("旅行.mp4", false, 5000, 1)
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val reads = AtomicInteger()
    private val attempts = AtomicInteger()
    @Volatile private var locked = false
    private val store = LibraryStore(app, LoginVault(app) { create ->
        if (!create) reads.incrementAndGet()
        if (locked) null else key
    })

    private fun launchTv(rejected: Boolean = false, action: () -> Unit) {
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        store.favorites = listOf(folder)
        runBlocking {
            SavedLogin("viewer", "sample".toCharArray(), UUID.randomUUID()).use {
                assertTrue(store.rememberLogin(folder, it))
            }
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            compose.runOnIdle {
                controller.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            LibraryContent("192.168.1.2", { session, target ->
                                attempts.incrementAndGet()
                                assertEquals(folder, target)
                                assertTrue(session.usesSavedLogin)
                                assertEquals("viewer", session.account)
                                if (rejected) throw LibraryFailure("测试失败", action = LibraryAction.LOGIN)
                                Catalog(listOf(video))
                            }, loginStore = store) {}
                        }
                    }
                }
            }
            compose.waitForIdle()
            assertEquals(0, attempts.get())
            action()
        } finally { controller.pause().stop().destroy() }
    }

    private fun click(label: String) {
        compose.onNodeWithText(label).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun waitFor(label: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun assertEmptyForm() {
        for (label in listOf("Mac 账户名", "密码")) {
            val field = compose.onNodeWithText(label).assertIsDisplayed().fetchSemanticsNode()
            assertTrue(field.config[SemanticsProperties.EditableText].text.isEmpty())
        }
    }

    @Test fun noReadOrConnectionUntilTheUserConfirmsTheOriginalMac() = launchTv {
        assertEmptyForm()
        click("使用已保存的登录")
        compose.onNodeWithText("手动登录").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        assertEmptyForm()
        assertEquals(0, reads.get())
        click("使用已保存的登录")
        assertEquals(0, attempts.get())
        click("已核对原 Mac，登录")
        waitFor(video.name)
        assertEquals(1, attempts.get())
    }

    @Test fun rejectedSavedLoginNeedsManualEntryAndCannotAutomaticallyRetry() = launchTv(rejected = true) {
        click("使用已保存的登录")
        click("已核对原 Mac，登录")
        waitFor("连接未完成")
        compose.onNodeWithText("重试").assertDoesNotExist()
        click("手动登录")
        assertEmptyForm()
        assertEquals(1, attempts.get())
    }

    @Test fun forgettingRequiresConfirmationAndDoesNotRemoveTheFavorite() = launchTv {
        click("使用已保存的登录")
        click("忘记登录")
        assertNotNull(store.loginId(folder))
        click("确认忘记登录")
        assertNull(store.loginId(folder))
        assertEquals(listOf(folder), store.favorites)
        compose.onNodeWithText("使用已保存的登录").assertDoesNotExist()
        assertEquals(0, reads.get())
        assertEquals(0, attempts.get())
    }

    @Test fun unavailableKeyNeverTriggersSmbLogin() = launchTv {
        locked = true
        click("使用已保存的登录")
        click("已核对原 Mac，登录")
        waitFor("无法读取已保存的登录")
        click("手动登录")
        assertEmptyForm()
        assertEquals(0, attempts.get())
    }

    @Test fun cancellingDuringEncryptionKeepsThePreviouslyConfirmedLogin() = runBlocking {
        store.favorites = listOf(folder)
        SavedLogin("viewer", "sample".toCharArray(), UUID.randomUUID()).use {
            assertTrue(store.rememberLogin(folder, it))
        }
        val previous = requireNotNull(store.loginId(folder))
        val saving = launch {
            val pending = coroutineContext.job
            val interrupted = LibraryStore(app, LoginVault(app) {
                pending.cancel()
                key
            })
            SavedLogin("replacement", "another".toCharArray(), UUID.randomUUID()).use {
                interrupted.rememberLogin(folder, it)
            }
        }
        saving.join()
        assertTrue(saving.isCancelled)
        assertEquals(previous, store.loginId(folder))
        requireNotNull(store.readLogin(folder, previous)).use { assertEquals("viewer", it.account) }
    }

    @Test fun rememberingAfterAManualListingRequiresConfirmationAndReplacementCanBeCancelled() {
        val port = System.getenv("JINGYU_FIXTURE_PORT")?.toIntOrNull()
        assumeTrue("No loopback fixture", port != null)
        val target = Folder.parse(folder.host, "Share/家庭录像")
        store.favorites = listOf(target)
        val login = SmbLibrary(requireNotNull(System.getenv("JINGYU_FIXTURE_USER")),
            requireNotNull(System.getenv("JINGYU_FIXTURE_PASSWORD"))) { client, host ->
            assertEquals(target.host, host)
            client.connect("127.0.0.1", port!!)
        }
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            runBlocking(Dispatchers.IO) { login.browse(target) }
            controller.windowFocusChanged(true)
            compose.runOnIdle {
                controller.get().setContent {
                    AirPlayTheme { TelevisionFrame { RememberLoginOption(target, store, login) } }
                }
            }
            click("记住登录")
            compose.onNodeWithText("取消").assertIsFocused()
            assertNull(store.loginId(target))
            click("确认保存登录")
            waitFor("已保存登录。")
            val id = requireNotNull(store.loginId(target))
            click("返回目录")
            click("更新已保存的登录")
            click("取消")
            assertEquals(id, store.loginId(target))
        } finally {
            login.close()
            controller.pause().stop().destroy()
        }
    }
}
