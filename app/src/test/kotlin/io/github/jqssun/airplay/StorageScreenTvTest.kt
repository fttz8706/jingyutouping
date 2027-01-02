// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.core.app.ActivityOptionsCompat
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.*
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
class StorageScreenTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val fixture = StorageFixture.install()
    private val store = LibraryStore(RuntimeEnvironment.getApplication())
    private var missing = false
    private var request = -1
    private val owner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                input: I, options: ActivityOptionsCompat?) {
                assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, (input as Intent).action)
                if (missing) throw ActivityNotFoundException()
                request = requestCode
            }
        }
    }

    private fun screen(test: (ComponentActivity) -> Unit) {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            host.windowFocusChanged(true)
            compose.runOnIdle {
                host.get().setContent {
                    CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                        AirPlayTheme {
                            TelevisionFrame {
                                LibraryContent("", { _, _ -> error("unexpected SMB access") }, store) {}
                            }
                        }
                    }
                }
            }
            compose.onNodeWithText("U 盘与移动硬盘").performScrollTo().performClick()
            compose.waitForIdle()
            test(host.get())
        } finally {
            host.pause().stop().destroy()
        }
    }

    private fun press(label: String) {
        compose.onNodeWithText(label).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
    }

    private fun result(code: Int = Activity.RESULT_OK, flags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION) {
        compose.runOnIdle {
            assertTrue(request >= 0)
            owner.activityResultRegistry.dispatchResult(request, code, Intent().setData(StorageFixture.tree()).setFlags(flags))
        }
        compose.waitForIdle()
    }

    private fun await(label: String) {
        compose.waitUntil(60_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    @Test fun missingPickerAndDeniedOrCancelledSelectionKeepAnExit() = screen { activity ->
        missing = true
        press("选择影片目录")
        compose.onNodeWithText("电视未提供目录选择器", substring = true).assertIsDisplayed()
        missing = false
        press("重新选择目录")
        result(Activity.RESULT_CANCELED)
        press("重新选择目录")
        result(flags = 0)
        compose.onNodeWithText("未授予读取权限", substring = true).assertIsDisplayed()
        assertEquals(0, fixture.opened)
        compose.runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("连接并浏览").assertExists()
    }

    @Test fun subdirectoryBackAndRemountNeedANewSelection() = screen { activity ->
        press("选择影片目录")
        result()
        await("子目录")
        press("子目录")
        await("上一级")
        compose.onNodeWithText("旅行.mp4").assertIsFocused()
        compose.runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
        await("子目录")
        compose.onNodeWithText("子目录").assertIsFocused()
        fixture.connected = false
        await(STORAGE_LOST)
        fixture.connected = true
        compose.onNodeWithText("旅行.mp4").assertDoesNotExist()
        press("重新选择目录")
        result()
        await("旅行.mp4")
        compose.onNodeWithText("播放影片 · 2 份外挂字幕").assertIsDisplayed()
    }

    @Test fun lossWhileChoosingResumeDiscardsTheMovieAndDirectory() = screen {
        val listing = fixture.list()
        val movie = listing.catalog.items.single { it.isVideo }
        store.record(listing.files(movie).movieKey, 8000, 20_000)
        press("选择影片目录")
        result()
        await("旅行.mp4")
        compose.onNodeWithText("旅行.mp4").performClick()
        await("从头播放")
        fixture.connected = false
        await(STORAGE_LOST)
        compose.onNodeWithText("从头播放").assertDoesNotExist()
        compose.onNodeWithText("重新选择目录").assertIsFocused()
    }
}
