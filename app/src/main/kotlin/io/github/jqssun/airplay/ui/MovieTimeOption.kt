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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.library.MovieTime
import io.github.jqssun.airplay.library.RepeatRange
import io.github.jqssun.airplay.library.movieTimeLabel
import io.github.jqssun.airplay.ui.theme.Apricot

@Composable
internal fun MovieTimeOption(current: Long, duration: Long, range: RepeatRange, seek: (Long) -> Boolean) {
    var open by remember { mutableStateOf(false) }
    CastButton("精确时间跳转", Icons.Rounded.FastForward, Modifier.fillMaxWidth(),
        detail = "输入时、分、秒，预览后确认") { open = true }
    if (!open) return

    DevicePanel("跳转到指定时间", { open = false }) { first ->
        var input by remember { mutableStateOf(MovieTime()) }
        var rejected by remember(input, duration) { mutableStateOf(false) }
        val target = input.targetMs(duration)
        val hour = remember { FocusRequester() }
        val minute = remember { FocusRequester() }
        val second = remember { FocusRequester() }
        val confirm = remember { FocusRequester() }

        val length = if (duration > 0) movieTimeLabel(duration) else "未知"
        Note("当前  ${movieTimeLabel(current)}    /    总时长  $length")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TimeField("时", input.hours, first.weight(1.25f).focusRequester(hour), null, minute) {
                input = input.copy(hours = it)
            }
            TimeField("分", input.minutes, Modifier.weight(1f).focusRequester(minute), hour, second) {
                input = input.copy(minutes = it)
            }
            TimeField("秒", input.seconds, Modifier.weight(1f).focusRequester(second), minute, confirm, last = true) {
                input = input.copy(seconds = it)
            }
        }
        Note("下键切换输入框，留空按 0 计算。分和秒为 0–59。")
        Text(when {
            duration <= 0 -> "暂时无法获取影片时长，请稍后再试"
            input == MovieTime() -> "请输入目标时间，回到片头可输入 0"
            target == null && input.targetMs(Long.MAX_VALUE) == null -> "时间格式无效，请检查数字和范围"
            target == null -> "目标时间必须早于影片结束时间"
            else -> "目标  ${movieTimeLabel(target)}" +
                if (range.seek(target) != range) "    ·    将解除 A–B 循环" else ""
        }, color = Apricot, fontSize = 17.sp)
        if (rejected) Note("暂时无法跳转，请确认影片支持跳转并等待缓冲结束。")
        CastButton("确认跳转", Icons.Rounded.Check, Modifier.fillMaxWidth()
            .focusProperties { up = second }.focusRequester(confirm)) {
            if (target != null) {
                if (seek(target)) open = false else rejected = true
            }
        }
        CastButton("取消", Icons.Rounded.Close, Modifier.fillMaxWidth()) { open = false }
    }
}

@Composable
private fun TimeField(
    label: String, value: String, modifier: Modifier, previous: FocusRequester?, next: FocusRequester,
    last: Boolean = false, change: (String) -> Unit
) {
    val keyboard = LocalSoftwareKeyboardController.current
    fun advance() {
        if (last) keyboard?.hide()
        next.requestFocus(FocusDirection.Enter)
    }
    OutlinedTextField(value, change, modifier.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.DirectionUp -> previous?.requestFocus(FocusDirection.Enter) ?: false
            Key.DirectionDown -> { advance(); true }
            else -> false
        }
    }, label = { Text(label) }, placeholder = { Text("00") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number,
            imeAction = if (last) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onNext = { advance() }, onDone = { advance() }))
}
