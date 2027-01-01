// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.library.WatchProfile
import io.github.jqssun.airplay.library.WatchProfiles
import io.github.jqssun.airplay.ui.theme.Apricot

private enum class ProfilePage { LIST, ACTIONS, CREATE, RENAME, DELETE }

@Composable
internal fun WatchProfilePanel(
    profiles: List<WatchProfile>, active: WatchProfile, busy: Boolean, error: String?,
    onCreate: (String) -> Unit, onSwitch: (WatchProfile) -> Unit,
    onRename: (WatchProfile, String) -> Unit, onDelete: (WatchProfile) -> Unit, onClose: () -> Unit
) {
    // A successful rename or deletion supplies a new list. Never keep an action on a stale profile.
    var page by remember(profiles, active.id) { mutableStateOf(ProfilePage.LIST) }
    var highlight by remember(active.id) { mutableStateOf(active.id) }
    val selected = profiles.firstOrNull { it.id == highlight } ?: active
    val current = selected.id == active.id
    val canDelete = !current && selected.id != null
    val first = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var message by remember(error, busy) { mutableStateOf(error) }
    fun show(next: ProfilePage) {
        if (busy) return
        message = null
        page = next
    }
    fun back() {
        if (busy) return
        keyboard?.hide()
        when (page) {
            ProfilePage.LIST -> onClose()
            ProfilePage.CREATE, ProfilePage.ACTIONS -> show(ProfilePage.LIST)
            ProfilePage.RENAME, ProfilePage.DELETE -> show(ProfilePage.ACTIONS)
        }
    }
    BackHandler { back() }
    LaunchedEffect(profiles, page) { first.requestFocusUntilLanded() }
    Row(Modifier.fillMaxSize().onPreviewKeyEvent { busy }, horizontalArrangement = Arrangement.spacedBy(34.dp)) {
        Column(Modifier.width(280.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ShelfHeading("观看档案", "${profiles.size} / ${WatchProfiles.MAX_PROFILES} 个档案")
            Note("档案只保存在这台电视上，没有密码保护。家人都能切换档案。")
            Note("每个档案单独保存进度、片单、书签和偏好。切换后需重新连接 Mac。")
            if (page == ProfilePage.LIST) {
                if (profiles.size < WatchProfiles.MAX_PROFILES) {
                    CastButton("新建档案", Icons.Rounded.Add, Modifier.fillMaxWidth()) { show(ProfilePage.CREATE) }
                } else Note("档案已满，请先删除不再使用的档案。")
                CastButton("返回登录页", Icons.Rounded.ChevronRight, Modifier.fillMaxWidth()
                    .thenIf(profiles.isEmpty()) { focusRequester(first) }, onClick = ::back)
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (busy) Note("正在更新档案…")
            else message?.let { Text(it, color = Apricot, fontSize = 15.sp) }
            val button = Modifier.fillMaxWidth()
            when (page) {
                ProfilePage.LIST -> for (profile in profiles) {
                    CastButton(profile.name, Icons.Rounded.Person,
                        button.thenIf(profile.id == selected.id) { focusRequester(first) },
                        trailing = if (profile.id == active.id) "当前使用" else null) {
                        if (!busy) {
                            highlight = profile.id
                            show(ProfilePage.ACTIONS)
                        }
                    }
                }
                ProfilePage.ACTIONS -> {
                    ShelfHeading("管理档案", selected.name)
                    if (!current) CastButton("切换档案", Icons.Rounded.Person, button.focusRequester(first)) {
                        if (!busy) onSwitch(selected)
                    }
                    CastButton("重命名", Icons.Rounded.Tune, button.thenIf(current) { focusRequester(first) }) {
                        show(ProfilePage.RENAME)
                    }
                    when {
                        canDelete -> CastButton("删除档案", Icons.Rounded.Remove, button) { show(ProfilePage.DELETE) }
                        selected.id == null -> Note("初始档案保留升级前的观看记录，可以改名，不能删除。")
                        else -> Note("如需删除当前档案，请先切换到其他档案。")
                    }
                    CastButton("返回档案列表", Icons.Rounded.ChevronRight, button, onClick = ::back)
                }
                ProfilePage.CREATE, ProfilePage.RENAME -> {
                    val creating = page == ProfilePage.CREATE
                    var name by remember { mutableStateOf(if (creating) "" else selected.name) }
                    fun submit() {
                        if (busy) return
                        keyboard?.hide()
                        val clean = name.trim()
                        when {
                            clean.isEmpty() -> message = "请输入档案名称"
                            creating -> onCreate(clean)
                            clean == selected.name -> show(ProfilePage.LIST)
                            else -> onRename(selected, clean)
                        }
                    }
                    ShelfHeading(if (creating) "新建档案" else "重命名档案", "最多 ${WatchProfiles.MAX_NAME} 个字符")
                    OutlinedTextField(name, { value ->
                        if (!busy && value.length <= WatchProfiles.MAX_NAME && value.none { it.isISOControl() }) {
                            name = value
                            message = null
                        }
                    }, button.focusRequester(first), singleLine = true, readOnly = busy,
                        label = { Text("档案名称") },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }))
                    CastButton(if (creating) "创建并使用" else "保存名称", Icons.Rounded.Check, button, onClick = ::submit)
                    CastButton("取消", Icons.Rounded.Close, button, onClick = ::back)
                }
                ProfilePage.DELETE -> {
                    ShelfHeading("删除档案", selected.name)
                    Note("此档案的进度、已看记录、片单、书签、偏好、收藏和已保存的登录都会永久删除。Mac 上的文件会保留。")
                    CastButton("取消", Icons.Rounded.Close, button.focusRequester(first), onClick = ::back)
                    CastButton("确认删除", Icons.Rounded.Remove, button) {
                        if (!busy && canDelete) onDelete(selected)
                    }
                }
            }
        }
    }
}
