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
class ProgressBackupTvTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val uri = android.net.Uri.parse("content://test/progress.jyp")
    private val resolver = org.robolectric.Shadows.shadowOf(RuntimeEnvironment.getApplication().contentResolver)
    private val file = java.io.ByteArrayOutputStream()
    private val id = Entry("private.mp4", false, 1000, 42).identity(Folder.parse("192.168.1.2", "share"), "guest")
    private val store = LibraryStore(RuntimeEnvironment.getApplication())
    private var missing = false
    private var request = -1
    private val owner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                input: I, options: ActivityOptionsCompat?) {
                assertTrue(contract.createIntent(RuntimeEnvironment.getApplication(), input).action in
                    listOf(Intent.ACTION_CREATE_DOCUMENT, Intent.ACTION_OPEN_DOCUMENT))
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
            compose.onNodeWithText("进度备份与恢复").performScrollTo().performClick()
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

    private fun result(label: String, code: Int = Activity.RESULT_OK) {
        compose.runOnIdle {
            assertTrue(request >= 0)
            owner.activityResultRegistry.dispatchResult(request, code, Intent().setData(uri))
            request = -1
        }
        compose.waitUntil(60_000) { compose.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    @Test fun pickerFailureCancellationAndDamagedFileLeaveProgressAlone() = screen {
        store.complete(id)
        missing = true
        press("导出当前档案进度")
        compose.onNodeWithText("无法打开系统", substring = true).assertExists()
        missing = false
        compose.onNodeWithText("选择备份文件").performClick()
        result("已取消", Activity.RESULT_CANCELED)
        resolver.registerInputStream(uri, byteArrayOf(1, 2, 3).inputStream())
        compose.onNodeWithText("选择备份文件").performClick()
        result("无法读取备份")
        assertTrue(store.finished(id))
    }

    @Test fun exportPreviewBackReplaceAndRepeat() = screen { activity ->
        store.record(id, 12000, 90000)
        resolver.registerOutputStream(uri, file)
        press("导出当前档案进度")
        result("已导出 1 条")
        assertEquals(96, file.size())
        assertFalse(file.toString("ISO-8859-1").contains("private.mp4"))
        store.complete(id)
        fun open(label: String) {
            resolver.registerInputStream(uri, file.toByteArray().inputStream())
            compose.onNodeWithText("选择备份文件").performClick()
            result(label)
        }
        open("冲突 1 条")
        compose.onNodeWithText("确认恢复", substring = true).assertDoesNotExist()
        compose.runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
        assertTrue(store.finished(id))
        open("冲突 1 条")
        compose.onNodeWithText("冲突处理").performClick()
        compose.onNodeWithText("确认恢复 1 条").performClick()
        compose.waitForIdle()
        assertFalse(store.finished(id))
        assertEquals(12000L, store.point(id))
        open("重复 1 条")
        compose.onNodeWithText("确认恢复", substring = true).assertDoesNotExist()
        press("取消恢复")
    }

    @Test fun confirmsOnlyAgainstOriginalProfileAndSnapshot() {
        val other = LibraryStore(RuntimeEnvironment.getApplication(), WatchProfile(java.util.UUID.randomUUID(), "客人"))
        val incoming = mapOf(id to ProgressMark(10000, 0))
        val plan = ProgressPreview(store.profile, store.progressRecords(), incoming)
        assertEquals(1, plan.added)
        assertFalse(other.restoreProgress(plan, true))
        store.record(id, 8000, 60000)
        assertFalse(store.restoreProgress(plan, true))
        assertEquals(8000L, store.point(id))
        assertTrue(store.restoreProgress(ProgressPreview(store.profile, store.progressRecords(), incoming), true))
        assertTrue(store.finished(id))
        assertEquals(0L, store.point(id))
        assertTrue(other.progressRecords().isEmpty())
    }
}
