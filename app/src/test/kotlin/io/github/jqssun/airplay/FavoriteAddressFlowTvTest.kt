// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.LibraryContent
import io.github.jqssun.airplay.ui.TelevisionFrame
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad")
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class FavoriteAddressFlowTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val original = Folder.parse("192.168.1.23", "家庭视频/旅行")
    private val tvIp = mutableStateOf("192.168.1.2")
    private val target = original.copy(host = "192.168.1.42")
    private val store = LibraryStore(RuntimeEnvironment.getApplication())
    private val attempts = mutableListOf<Pair<String, Folder>>()
    private val video = Entry("夏日.mp4", false, 1000, 1)

    private fun launchTv(
        listing: suspend () -> Catalog,
        action: (ActivityController<MainActivity>) -> Unit
    ) {
        val app = RuntimeEnvironment.getApplication()
        Prefs.AUTO_START.write(app.getSharedPreferences(Prefs.NAME, 0), false)
        store.favorites = listOf(original)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.windowFocusChanged(true)
            compose.runOnIdle {
                controller.get().setContent {
                    AirPlayTheme {
                        TelevisionFrame {
                            LibraryContent(tvIp.value, { session, folder ->
                                attempts.add(session.account to folder)
                                listing()
                            }) {}
                        }
                    }
                }
            }
            compose.waitForIdle()
            action(controller)
        } finally { controller.pause().stop().destroy() }
    }

    private fun click(label: String) {
        compose.onNodeWithText(label).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun enter(label: String, text: String) {
        compose.onNodeWithText(label).performTextReplacement(text)
    }

    private fun confirmTarget(fromFailure: Boolean = false) {
        if (!fromFailure) {
            click("收藏目录  ·  1")
            click(original.label)
        }
        click("更新 Mac 地址")
        enter("新 Mac 地址", target.host)
        click("核对地址")
        click("确认并填写登录信息")
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(2)
        assertEquals(listOf(original), store.favorites)
    }

    private fun submit() {
        enter("Mac 账户名", "new-viewer")
        enter("密码", "sample")
        click("连接并更新收藏")
    }

    @Test fun freshLoginMustListTheExactNewLocationBeforeSavingIt() {
        val response = CompletableDeferred<Catalog>()
        launchTv({ response.await() }) {
            enter("Mac 账户名", "old-viewer")
            enter("密码", "old-sample")
            confirmTarget()
            compose.onNodeWithText("old-viewer").assertDoesNotExist()
            enter("Mac 账户名", "new-viewer")
            click("连接并更新收藏")
            assertTrue(attempts.isEmpty())
            enter("密码", "sample")
            click("连接并更新收藏")
            assertEquals(listOf("new-viewer" to target), attempts)
            assertEquals(listOf(original), store.favorites)
            response.complete(Catalog(listOf(video)))
            compose.waitForIdle()
            compose.onNodeWithText(video.name).assertIsDisplayed()
            assertEquals(listOf(target), store.favorites)
            assertEquals(1, attempts.size)
        }
    }

    @Test fun recoveryAfterFailureNeverReusesTheOldLoginOrSavesAnUnreadableTarget() {
        launchTv({ throw LibraryFailure("读取失败") }) {
            enter("Mac 账户名", "old-viewer")
            enter("密码", "old-sample")
            click("连接并浏览")
            confirmTarget(fromFailure = true)
            assertEquals(listOf("old-viewer" to original), attempts)
            submit()
            compose.onNodeWithText("读取失败", substring = true).assertIsDisplayed()
            assertEquals(listOf("old-viewer" to original, "new-viewer" to target), attempts)
            click("取消更新")
            assertEquals(listOf(original), store.favorites)
        }
    }

    @Test fun changingTvAddressInvalidatesConfirmationAndClearsTheLogin() {
        launchTv({ error("No login expected") }) {
            confirmTarget()
            enter("Mac 账户名", "new-viewer")
            enter("密码", "sample")
            compose.runOnIdle { tvIp.value = "10.0.0.2" }
            compose.onNodeWithText("连接并更新收藏").assertDoesNotExist()
            compose.onNodeWithText("new-viewer").assertDoesNotExist()
            compose.onNodeWithText(original.host).assertIsDisplayed()
            assertTrue(attempts.isEmpty())
            assertEquals(listOf(original), store.favorites)
        }
    }

    @Test fun removingTheFavoriteWhileListingDoesNotRestoreItOrAllowAnotherUpdate() {
        val response = CompletableDeferred<Catalog>()
        launchTv({ response.await() }) {
            confirmTarget()
            submit()
            store.favorites = emptyList()
            response.complete(Catalog(listOf(video)))
            compose.onNodeWithText("收藏已变更", substring = true).assertIsDisplayed()
            compose.onNodeWithText(video.name).assertDoesNotExist()
            click("重新选择地址")
            compose.onNodeWithText("连接并浏览").assertIsDisplayed()
            compose.onNodeWithText("新 Mac 地址").assertDoesNotExist()
            assertTrue(store.favorites.isEmpty())
        }
    }

    // Simulate a blocking directory read that returns even after its caller has cancelled.
    private fun lateListing(hide: Boolean) {
        lateinit var response: Continuation<Catalog>
        launchTv({ suspendCoroutine { response = it } }) { controller ->
            confirmTarget()
            submit()
            compose.onNodeWithText("取消更新").assertIsDisplayed()
            if (hide) controller.pause().stop() else click("取消更新")
            response.resume(Catalog(listOf(video)))
            if (hide) controller.restart().start().resume().visible()
            compose.waitForIdle()
            assertEquals(listOf(original), store.favorites)
            assertEquals(listOf("new-viewer" to target), attempts)
            compose.onNodeWithText(video.name).assertDoesNotExist()
        }
    }

    @Test fun cancellingIgnoresLateListing() = lateListing(hide = false)
    @Test fun hidingIgnoresLateListingAndDoesNotRestartOnResume() = lateListing(hide = true)
}
