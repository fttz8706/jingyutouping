// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.jqssun.airplay.library.SkipSettings

private fun seconds(value: String): Int? = when {
    value.isEmpty() -> 0
    value.length > 3 || value.any { it !in '0'..'9' } -> null
    else -> value.toIntOrNull()?.takeIf { it <= SkipSettings.MAX_SECONDS }
}

@Composable
internal fun SkipOptions(
    skip: SkipSettings, disabled: Boolean, save: (SkipSettings) -> Unit, disable: () -> Unit
) {
    var editing by remember { mutableStateOf(false) }
    val detail = when {
        !skip.enabled -> "本目录未开启"
        disabled -> "本集已取消，下集恢复目录设置"
        else -> "本目录    片头 ${skip.introSeconds} 秒    片尾 ${skip.creditsSeconds} 秒"
    }
    CastButton("跳过片头片尾", Icons.Rounded.FastForward, Modifier.fillMaxWidth(), detail = detail) { editing = true }
    if (!editing) return
    DevicePanel("本目录的片头和片尾", { editing = false }) { first ->
        var intro by remember { mutableStateOf(skip.introSeconds.takeIf { it > 0 }?.toString().orEmpty()) }
        var credits by remember { mutableStateOf(skip.creditsSeconds.takeIf { it > 0 }?.toString().orEmpty()) }
        val full = Modifier.fillMaxWidth()
        val canDisable = skip.enabled && !disabled
        val start = seconds(intro)
        val end = seconds(credits)
        val limit = "0–${SkipSettings.MAX_SECONDS}"
        Note(when {
            start == null -> "片头秒数无效，请输入 $limit 的整数。"
            end == null -> "片尾秒数无效，请输入 $limit 的整数。"
            else -> "请输入 $limit 的整数秒数，留空或填 0 即关闭。"
        })
        if (canDisable) CastButton("本集不跳过", Icons.Rounded.Pause, first) {
            disable()
            editing = false
        }
        SecondsField("片头（秒）", intro, if (canDisable) full else first, ImeAction.Next) { intro = it }
        SecondsField("片尾（秒）", credits, full, ImeAction.Done) { credits = it }
        CastButton("保存到本目录", Icons.Rounded.Check, full) {
            if (start != null && end != null) {
                save(SkipSettings(start, end))
                editing = false
            }
        }
        Row(full, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            CastButton("不保存，返回", Icons.Rounded.Close, Modifier.weight(1f)) { editing = false }
            if (skip.enabled) CastButton("重置本目录", Icons.Rounded.Refresh, Modifier.weight(1f)) {
                save(SkipSettings())
                editing = false
            }
        }
    }
}

@Composable
private fun SecondsField(label: String, value: String, modifier: Modifier, action: ImeAction, change: (String) -> Unit) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    OutlinedTextField(value, change, modifier.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.DirectionUp -> focus.moveFocus(FocusDirection.Up)
            Key.DirectionDown -> focus.moveFocus(FocusDirection.Down)
            else -> false
        }
    }, label = { Text(label) }, placeholder = { Text("0") }, singleLine = true,
        isError = seconds(value) == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = action),
        keyboardActions = KeyboardActions(
            onNext = { focus.moveFocus(FocusDirection.Down) },
            onDone = { keyboard?.hide(); focus.moveFocus(FocusDirection.Down) }
        ))
}
