// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.library.*
import kotlinx.coroutines.*

@Composable
internal fun ProgressBackupScreen(store: LibraryStore, leave: () -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<ProgressPreview?>(null) }
    var replace by remember { mutableStateOf(false) }

    fun transfer(uri: Uri?, exporting: Boolean) {
        if (uri == null || uri.scheme != "content") {
            message = "已取消或未取得文件权限。"
            return
        }
        busy = true
        scope.launch {
            try {
                if (exporting) {
                    val snapshot = store.progressRecords()
                    runInterruptible(Dispatchers.IO) {
                        checkNotNull(resolver.openOutputStream(uri, "wt")).buffered().use {
                            ProgressBackup.write(it, snapshot)
                        }
                    }
                    message = "已导出 ${snapshot.size} 条记录。"
                } else {
                    val incoming = runInterruptible(Dispatchers.IO) {
                        checkNotNull(resolver.openInputStream(uri)).buffered().use { ProgressBackup.read(it) }
                    }
                    replace = false
                    preview = ProgressPreview(store.profile, store.progressRecords(), incoming)
                    message = ""
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = if (exporting) "导出失败，请检查写入权限和剩余空间。"
                    else "无法读取备份，请检查权限、文件完整性和版本。"
            } finally {
                busy = false
            }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        transfer(it, true)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { transfer(it, false) }
    fun pick(exporting: Boolean) {
        try {
            if (exporting) save.launch("Jingyu-progress.jyp") else open.launch(arrayOf("*/*"))
        } catch (_: RuntimeException) {
            message = "无法打开系统文件选择器，请检查文件管理器和权限。"
        }
    }
    fun back() {
        if (preview == null) leave() else {
            preview = null
            message = "已取消恢复。"
        }
    }
    BackHandler { back() }
    Bay()
    Box(Modifier.fillMaxSize().background(Color(0xde07152a)).padding(32.dp)) {
        Column(Modifier.align(Alignment.Center).widthIn(max = 740.dp).fillMaxWidth()
            .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("进度备份与恢复  ·  ${store.profile.name}", color = Color.White, fontSize = 26.sp)
            Note("仅含文件标识、记录时间、续播位置或看完标记。恢复后需重新登录或授权目录，文件标识一致才生效。")
            val plan = preview
            if (busy) {
                Note("正在处理备份文件…")
                return@Column
            }
            val first = remember { FocusRequester() }
            LaunchedEffect(plan, message) { first.requestFocusUntilLanded() }
            if (plan == null) {
                Note(message.ifEmpty { "备份未加密，请妥善保管，只导入可信文件。" })
                CastButton("导出当前档案进度", Icons.Rounded.Movie, Modifier.fillMaxWidth().focusRequester(first)) { pick(true) }
                CastButton("选择备份文件", Icons.Rounded.Refresh, Modifier.fillMaxWidth()) { pick(false) }
                CastButton("返回", Icons.Rounded.Close, Modifier.fillMaxWidth(), onClick = leave)
            } else {
                Note("新增 ${plan.added} 条    重复 ${plan.unchanged} 条    冲突 ${plan.conflicts} 条")
                CastButton("取消恢复", Icons.Rounded.Close, Modifier.fillMaxWidth().focusRequester(first)) { back() }
                if (plan.conflicts > 0) {
                    CastButton("冲突处理", Icons.Rounded.Refresh, Modifier.fillMaxWidth(),
                        trailing = if (replace) "用备份覆盖" else "保留本地") { replace = !replace }
                }
                val count = plan.added + if (replace) plan.conflicts else 0
                when {
                    count == 0 -> Note("没有需要写入的记录。")
                    !ProgressBackup.fits(plan.merge(replace)) -> Note("合并后超出续播或看完各 100 条的上限，无法恢复。")
                    else -> CastButton("确认恢复 $count 条", Icons.Rounded.Check, Modifier.fillMaxWidth()) {
                        message = if (store.restoreProgress(plan, replace)) "已恢复 $count 条记录。"
                            else "本地记录已变化，请重新选择备份。"
                        preview = null
                    }
                }
            }
        }
    }
}
