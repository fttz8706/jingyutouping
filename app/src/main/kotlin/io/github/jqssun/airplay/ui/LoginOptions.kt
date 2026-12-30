// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import io.github.jqssun.airplay.library.Folder
import io.github.jqssun.airplay.library.LibraryStore
import io.github.jqssun.airplay.library.SmbLibrary
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private enum class SaveStep { ASK, WRITING, SAVED, FAILED }

@Composable
internal fun RememberLoginOption(folder: Folder, store: LibraryStore, session: SmbLibrary) {
    var step by remember(folder, session) { mutableStateOf<SaveStep?>(null) }
    var exists by remember(folder, session) { mutableStateOf(store.loginId(folder) != null) }
    val scope = rememberCoroutineScope()
    var write by remember(folder, session) { mutableStateOf<Job?>(null) }
    fun close() {
        // Cancel immediately. Waiting for the next frame could publish a just-finished write.
        write?.cancel()
        step = null
    }
    fun save() {
        if (step != SaveStep.ASK) return
        step = SaveStep.WRITING
        write = scope.launch {
            val stored = session.snapshotLogin(folder)?.use { store.rememberLogin(folder, it) } == true
            if (stored) exists = true
            step = if (stored) SaveStep.SAVED else SaveStep.FAILED
        }
    }
    CastButton(if (exists) "更新已保存的登录" else "记住登录", Icons.Rounded.Lock, Modifier.fillMaxWidth()) {
        step = SaveStep.ASK
    }
    val active = step ?: return
    LeaveWhenHidden(::close)
    key(active) {
        DevicePanel("在本电视记住登录", ::close) { first ->
            when (active) {
                SaveStep.ASK -> {
                    ShelfHeading(folder.host, folder.label)
                    Note("将加密保存本次使用的账户和密码。能使用这台电视的人也可以使用此登录。移除收藏或更改地址时会忘记登录。")
                    if (exists) Note("这会替换本收藏已保存的登录。")
                    CastButton("取消", Icons.Rounded.Close, first) { step = null }
                    CastButton("确认保存登录", Icons.Rounded.Lock, Modifier.fillMaxWidth(), onClick = ::save)
                }
                SaveStep.WRITING -> {
                    Note("正在本机保存…")
                    CastButton("取消", Icons.Rounded.Close, first, onClick = ::close)
                }
                SaveStep.SAVED, SaveStep.FAILED -> {
                    Note(if (active == SaveStep.SAVED) "已保存登录。下次使用前请核对原 Mac。"
                        else "未能保存登录。请确认目录仍在收藏中，且设备标识和电视密钥可用。本次连接不受影响。")
                    CastButton("返回目录", Icons.Rounded.ChevronRight, first) { step = null }
                }
            }
        }
    }
}

private enum class UseStep { VERIFY, READING, FAILED, FORGET }

/** Never populate the text fields with a saved secret. Opening the panel does not unlock it. */
@Composable
internal fun SavedLoginOption(
    folder: Folder, store: LibraryStore, allowed: () -> Boolean, connect: (Folder, SmbLibrary) -> Unit,
    manual: () -> Unit
) {
    var handle by remember(folder, store) { mutableStateOf(store.loginId(folder)) }
    val id = handle ?: return
    var step by remember(folder, store) { mutableStateOf<UseStep?>(null) }
    CastButton("使用已保存的登录", Icons.Rounded.Lock, Modifier.fillMaxWidth()) { step = UseStep.VERIFY }
    val active = step ?: return
    LeaveWhenHidden { step = null }
    if (active == UseStep.READING) WhileToolOpen {
        val stillAllowed = { allowed() && store.loginId(folder) == id }
        val saved = if (stillAllowed()) store.readLogin(folder, id) else null
        saved.use {
            if (step != UseStep.READING) return@WhileToolOpen
            if (it == null || !stillAllowed()) {
                step = UseStep.FAILED
            } else {
                val login = SmbLibrary.fromSaved(folder, it, stillAllowed)
                step = null
                connect(folder, login)
            }
        }
    }
    key(active) {
        DevicePanel(if (active == UseStep.FORGET) "忘记登录" else "核对原 Mac", { step = null }) { first ->
            ShelfHeading(folder.host, folder.label)
            when (active) {
                UseStep.FORGET -> {
                    Note("将删除此收藏在电视上保存的账户和密码。目录、别名和观看进度都会保留。")
                    CastButton("取消", Icons.Rounded.Close, first) { step = null }
                    CastButton("确认忘记登录", Icons.Rounded.Remove, Modifier.fillMaxWidth()) {
                        store.forgetLogin(folder, id)
                        step = null
                        handle = null
                        manual()
                    }
                }
                UseStep.READING -> {
                    Note("正在读取本机登录…")
                    CastButton("取消", Icons.Rounded.Close, first) { step = null }
                }
                UseStep.VERIFY, UseStep.FAILED -> {
                    Note(if (active == UseStep.FAILED) "无法读取已保存的登录。请检查网络权限或手动登录后重新保存。"
                        else "请在原 Mac 上核对当前 IP，确认仍在可信家庭网络。电视无法独立验证电脑身份。不能确认时请手动登录。")
                    CastButton("手动登录", Icons.Rounded.Close, first) { step = null; manual() }
                    if (active == UseStep.VERIFY) CastButton("已核对原 Mac，登录", Icons.Rounded.Lan,
                        Modifier.fillMaxWidth()) { step = UseStep.READING }
                    CastButton("忘记登录", Icons.Rounded.Remove, Modifier.fillMaxWidth()) { step = UseStep.FORGET }
                }
            }
        }
    }
}
