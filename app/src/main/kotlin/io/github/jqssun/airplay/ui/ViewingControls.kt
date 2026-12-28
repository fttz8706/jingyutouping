// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.theme.Apricot
import io.github.jqssun.airplay.ui.theme.Ink
import org.json.JSONObject

/** Lives inside the keyed episode. The persistent autoplay preference is never changed here. */
internal class ViewingControls(speed: Float, val autoplay: Boolean, private val updateSpeed: (Float) -> Unit) {
    var speed by mutableFloatStateOf(speed)
        private set
    var stopAfter by mutableStateOf(false)
    var range by mutableStateOf(RepeatRange())
    var offset by mutableIntStateOf(0)
    var countdown by mutableIntStateOf(0)
    var canAdjust by mutableStateOf(false)

    fun apply(action: String, position: Long) {
        when (action) {
            "stopAfter" -> stopAfter = true
            "keepPlaying" -> stopAfter = false
            "repeat" -> range = range.mark(position)
            "speed" -> {
                speed = nextSpeed(speed)
                updateSpeed(speed)
            }
            "earlier" -> if (canAdjust) offset = (offset - 100).coerceAtLeast(-60_000)
            "later" -> if (canAdjust) offset = (offset + 100).coerceAtMost(60_000)
            "resetOffset" -> offset = 0
        }
    }

    fun publish(state: JSONObject): JSONObject = state.put("speed", speedText(speed))
        .put("stopAfter", stopAfter).put("autoplay", autoplay).put("countdown", countdown)
        .put("repeat", range.label).put("offset", if (canAdjust) offsetLabel(offset) else "")
}

@Composable
internal fun ViewingOptions(
    options: ViewingControls, audio: String?, text: String?, command: (String) -> Unit,
    onLanguage: (audio: Boolean, language: String?) -> Unit
) {
    val full = Modifier.fillMaxWidth()
    CastButton("本集播完停    " + if (options.stopAfter) "开" else "关",
        Icons.Rounded.PowerSettingsNew, full, detail = if (options.autoplay) "仅限本集，不改变自动连播设置" else "当前自动连播已关闭") {
        command(if (options.stopAfter) "keepPlaying" else "stopAfter")
    }
    CastButton("播放速度    ${speedText(options.speed)}", Icons.Rounded.PlayArrow, full) { command("speed") }
    CastButton("A–B 循环", Icons.Rounded.Refresh, full, detail = options.range.label) { command("repeat") }
    if (options.canAdjust) CastButton("字幕校时    ${offsetLabel(options.offset)}", Icons.Rounded.Tune,
        full.dpadAdjust({ command("earlier") }, { command("later") }),
        detail = "左右键调整 0.1 秒，确认键重置") { command("resetOffset") }
    fun next(current: String?, allowOff: Boolean): String? {
        val choices = listOf(null, "zh", "en", "ja", "ko") + if (allowOff) listOf("off") else emptyList()
        return choices[(choices.indexOf(current) + 1) % choices.size]
    }
    CastButton("首选音轨    ${languageName(audio)}", Icons.Rounded.Tune, full,
        detail = "按语言记忆，未标注时可手动切换") {
        onLanguage(true, next(audio, false))
    }
    CastButton("首选字幕    ${languageName(text)}", Icons.Rounded.Movie, full) {
        onLanguage(false, next(text, true))
    }
}

@Composable
internal fun NextEpisode(name: String, seconds: Int, next: () -> Unit, stop: () -> Unit) {
    val first = remember { FocusRequester() }
    BackHandler(onBack = stop)
    LaunchedEffect(Unit) { first.requestFocusUntilLanded() }
    Box(Modifier.fillMaxSize().background(Ink), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 580.dp).padding(22.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text("本集已看完    /    $seconds 秒后继续", fontSize = 17.sp, color = Apricot)
            Text(name, fontSize = 28.sp, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                CastButton("停在这里", Icons.Rounded.Close, Modifier.focusRequester(first), onClick = stop)
                CastButton("立即播放", Icons.Rounded.PlayArrow, onClick = next)
            }
        }
    }
}
