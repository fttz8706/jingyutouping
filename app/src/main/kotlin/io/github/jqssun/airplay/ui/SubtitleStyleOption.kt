// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.jqssun.airplay.library.SubtitleColor
import io.github.jqssun.airplay.library.SubtitlePosition
import io.github.jqssun.airplay.library.SubtitleStyle
import io.github.jqssun.airplay.ui.theme.Apricot

@Composable
internal fun SubtitleStyleOption(style: SubtitleStyle, onSave: (SubtitleStyle) -> Unit) {
    var open by remember { mutableStateOf(false) }
    CastButton("字幕样式", Icons.Rounded.Tune, Modifier.fillMaxWidth(),
        detail = "预览字号、颜色、描边、背景和位置") { open = true }
    if (!open) return

    Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        TelevisionFrame {
            var draft by remember { mutableStateOf(style) }
            Row(Modifier.align(Alignment.Center).widthIn(max = 960.dp).fillMaxSize()
                .padding(horizontal = 44.dp, vertical = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(36.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1.5f), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    Text("双语字幕预览", color = Color.White, fontSize = 26.sp)
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp))) {
                        Bay()
                        SubtitleStylePreview(draft)
                    }
                    Note("外挂字幕按预览显示。内嵌文字字幕优先使用片源指定的位置，图像字幕保留原样。")
                    Text("选择「确认保存」后应用到当前观看档案，返回键放弃修改。", color = Apricot, fontSize = 15.sp)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("上下键选项，左右键或确认键切换", color = Apricot, fontSize = 15.sp)
                    StyleChoices(draft) { draft = it }
                    Spacer(Modifier.height(2.dp))
                    CastButton("恢复默认", Icons.Rounded.Refresh, Modifier.fillMaxWidth()) { draft = SubtitleStyle() }
                    CastButton("确认保存", Icons.Rounded.Check, Modifier.fillMaxWidth()) {
                        onSave(draft)
                        open = false
                    }
                    CastButton("取消", Icons.Rounded.Close, Modifier.fillMaxWidth()) { open = false }
                }
            }
        }
    }
}

@Composable
private fun StyleChoices(style: SubtitleStyle, change: (SubtitleStyle) -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocusUntilLanded() }
    StyleChoice("字号", Icons.Rounded.Add, style.size, listOf(0, 1, 2),
        listOf("小", "标准", "大")[style.size], Modifier.focusRequester(first)) {
        change(style.copy(size = it))
    }
    StyleChoice("文字颜色", Icons.Rounded.BrightnessHigh, style.color, SubtitleColor.entries, when (style.color) {
        SubtitleColor.DEFAULT -> "默认 · 主白副杏"
        SubtitleColor.WHITE -> "白色"
        SubtitleColor.YELLOW -> "黄色"
        SubtitleColor.CYAN -> "青色"
    }) { change(style.copy(color = it)) }
    StyleChoice("黑色描边", Icons.Rounded.FitScreen, style.outline, listOf(false, true),
        if (style.outline) "开启" else "关闭") { change(style.copy(outline = it)) }
    val opacity = if (style.background) style.opacity else 0
    StyleChoice("背景不透明度", Icons.Rounded.CropLandscape, opacity, listOf(0) + SubtitleStyle.opacities,
        if (opacity == 0) "透明" else "$opacity%") {
        change(if (it == 0) style.copy(background = false) else style.copy(background = true, opacity = it))
    }
    StyleChoice("垂直位置", Icons.Rounded.AspectRatio, style.position, SubtitlePosition.entries, when (style.position) {
        SubtitlePosition.LOW -> "低"
        SubtitlePosition.MIDDLE -> "中"
        SubtitlePosition.HIGH -> "高"
    }) { change(style.copy(position = it)) }
}

@Composable
private fun <T> StyleChoice(
    title: String, icon: ImageVector, current: T, options: List<T>, label: String,
    modifier: Modifier = Modifier, select: (T) -> Unit
) {
    fun step(delta: Int) = select(options[(options.indexOf(current) + delta + options.size) % options.size])
    CastButton(title, icon, modifier.fillMaxWidth().dpadAdjust({ step(-1) }, { step(1) }),
        trailing = label) { step(1) }
}
