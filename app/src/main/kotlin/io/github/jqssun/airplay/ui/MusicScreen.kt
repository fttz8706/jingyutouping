// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn as AndroidxOptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.material3.buttons.NextButton
import androidx.media3.ui.compose.material3.buttons.PlayPauseButton
import androidx.media3.ui.compose.material3.buttons.PreviousButton
import androidx.media3.ui.compose.material3.indicator.DurationText
import androidx.media3.ui.compose.material3.indicator.PositionText
import androidx.media3.ui.compose.material3.indicator.ProgressSlider
import io.github.jqssun.airplay.audio.MusicSleep
import io.github.jqssun.airplay.audio.TrackInfo
import io.github.jqssun.airplay.ui.theme.Apricot
import io.github.jqssun.airplay.ui.theme.Ink
import io.github.jqssun.airplay.ui.theme.Mist
import kotlinx.coroutines.delay
import java.util.Locale

private enum class MusicPage { PLAYING, SETTINGS, DIMMED }

@Composable
internal fun MusicScreen(
    track: TrackInfo, player: Player?, timer: MusicSleep?,
    setTimer: (MusicSleep, Int) -> Unit, dialogOpen: Boolean = false
) {
    var page by remember { mutableStateOf(MusicPage.PLAYING) }
    ScreenOn(ScreenScene.MUSIC, nightCover = page == MusicPage.DIMMED)
    var autoDim by remember { mutableStateOf(true) }
    var activity by remember { mutableIntStateOf(0) }
    var wakeKey by remember { mutableStateOf<Key?>(null) }
    val play = remember { FocusRequester() }
    val settings = remember { FocusRequester() }
    val dim = remember { FocusRequester() }
    var target by remember { mutableStateOf(if (player == null) settings else play) }

    fun showPlayer() {
        activity++
        page = MusicPage.PLAYING
    }

    BackHandler(!dialogOpen && page != MusicPage.PLAYING) { showPlayer() }
    LaunchedEffect(page, autoDim, activity, dialogOpen) {
        if (!dialogOpen && autoDim && page != MusicPage.DIMMED) {
            delay(60_000L)
            page = MusicPage.DIMMED
        }
    }
    LaunchedEffect(page, player, dialogOpen) {
        if (page == MusicPage.PLAYING && !dialogOpen) {
            if (!target.requestFocusUntilLanded()) settings.requestFocusUntilLanded()
        }
    }
    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            val key = event.key
            if (event.type == KeyEventType.KeyUp) {
                if (wakeKey != key) return@onPreviewKeyEvent false
                wakeKey = null
                return@onPreviewKeyEvent true
            }
            activity++
            if (key == wakeKey && event.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
            wakeKey = null
            if (page == MusicPage.DIMMED && (key == Key.DirectionCenter || key == Key.Enter ||
                    key == Key.NumPadEnter || key == Key.DirectionUp || key == Key.DirectionDown ||
                    key == Key.DirectionLeft || key == Key.DirectionRight)) {
                // Consume down, repeats and up so waking cannot also pause or skip the track.
                wakeKey = key
                showPlayer()
                true
            } else false
        }.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                activity++
            }
        }
    ) {
        if (page == MusicPage.DIMMED) {
            NightCover(track, timer) { showPlayer() }
        } else {
            Bay()
            Box(Modifier.fillMaxSize().background(Color(0xb2081429)))
            if (page == MusicPage.SETTINGS) {
                MusicSettings(timer, autoDim, { autoDim = !autoDim }, { minutes ->
                    if (timer != null) setTimer(timer, minutes)
                    showPlayer()
                }, { showPlayer() })
            } else {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 76.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(52.dp)
                ) {
                    AlbumArt(track, Modifier.size(286.dp).clip(RoundedCornerShape(22.dp)))
                    Column(Modifier.weight(1f)) {
                        TrackTitle(track)
                        if (player != null) MusicTransport(player, play, settings)
                        Spacer(Modifier.height(20.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val label = if (timer?.armed == true) countdown(timer) else "睡眠设置"
                            CastButton(label, Icons.Rounded.Schedule, Modifier.focusRequester(settings)) {
                                target = settings
                                page = MusicPage.SETTINGS
                            }
                            CastButton("立即暗屏", Icons.Rounded.Bedtime, Modifier.focusRequester(dim)) {
                                target = dim
                                page = MusicPage.DIMMED
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(if (autoDim) "1 分钟无操作后自动暗屏" else "自动暗屏已关闭",
                            fontSize = 14.sp, color = Mist)
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumArt(track: TrackInfo, modifier: Modifier) {
    val cover = track.coverArt
    if (cover != null) {
        Image(cover.asImageBitmap(), "专辑封面", modifier, contentScale = ContentScale.Crop)
    } else {
        Box(modifier.background(Brush.linearGradient(listOf(Color(0xff496183), Ink))),
            contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2
                drawCircle(Color(0xff101a2b), r * .85f)
                for (i in 4..9) drawCircle(Color(0x246c88ae), r * i * .09f, style = Stroke(r * .01f))
                drawCircle(Apricot, r * .31f)
            }
            Icon(Icons.Default.MusicNote, null, Modifier.fillMaxSize(.15f), tint = Ink)
        }
    }
}

@Composable
private fun TrackTitle(track: TrackInfo) {
    Text("正在播放", color = Apricot, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(10.dp))
    Text(track.title.ifBlank { "隔空播放" }, fontSize = 32.sp, lineHeight = 39.sp,
        fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
    val info = listOf(track.artist, track.album).filter(String::isNotBlank).joinToString("  ·  ")
    if (info.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        Text(info, fontSize = 18.sp, color = Mist, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
@AndroidxOptIn(UnstableApi::class)
private fun MusicTransport(player: Player, focus: FocusRequester, settings: FocusRequester) {
    Spacer(Modifier.height(12.dp))
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PositionText(player, Modifier.padding(end = 8.dp))
            Box(Modifier.weight(1f)) { ProgressSlider(player) }
            DurationText(player, Modifier.padding(start = 8.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            PreviousButton(player, modifier = Modifier.dpadFocus())
            PlayPauseButton(player, modifier = Modifier.size(64.dp).dpadFocus(CircleShape)
                .focusRequester(focus).focusProperties { down = settings }, iconSize = 40.dp)
            NextButton(player, modifier = Modifier.dpadFocus())
        }
    }
}

@Composable
private fun countdown(timer: MusicSleep): String = key(timer) {
    var seconds by remember {
        mutableLongStateOf((timer.remainingMs(SystemClock.elapsedRealtime()) + 999) / 1000)
    }
    WhileVisible(timer) {
        while (true) {
            val ms = timer.remainingMs(SystemClock.elapsedRealtime())
            seconds = (ms + 999) / 1000
            if (ms == 0L) break
            delay((ms - 1) % 1000 + 1)
        }
    }
    "剩余 %02d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60)
}

@Composable
private fun MusicSettings(
    timer: MusicSleep?, autoDim: Boolean, toggleDim: () -> Unit,
    choose: (Int) -> Unit, close: () -> Unit
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocusUntilLanded() }
    Box(Modifier.fillMaxSize().background(Color(0x78041025)), contentAlignment = Alignment.Center) {
        Column(Modifier.width(624.dp).clip(RoundedCornerShape(24.dp)).background(Ink)
            .padding(horizontal = 36.dp, vertical = 30.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.Bedtime, null, tint = Apricot)
                Text("睡眠设置", fontSize = 25.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
                    modifier = Modifier.weight(1f))
                if (timer?.armed == true) Text(countdown(timer), fontSize = 17.sp, color = Apricot)
            }
            if (timer != null) {
                Note("从现在起计时，到点结束电视接收。电视不会关机，手机或电脑可能转为本机播放。")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MusicSleep.presets.forEachIndexed { index, minutes ->
                        CastButton("$minutes 分钟", Icons.Rounded.Schedule,
                            if (index == 0) Modifier.focusRequester(first) else Modifier) { choose(minutes) }
                    }
                    if (timer.armed) CastButton("取消定时", Icons.Rounded.Close) { choose(0) }
                }
            } else Note("接收到新的音乐流后可设置定时。")
            CastButton("自动暗屏", Icons.Rounded.Bedtime,
                if (timer == null) Modifier.focusRequester(first) else Modifier,
                detail = "1 分钟无操作后调暗画面，按方向键恢复",
                trailing = if (autoDim) "已开启" else "已关闭", onClick = toggleDim)
            CastButton("返回播放", Icons.Default.MusicNote, onClick = close)
        }
    }
}

@Composable
private fun NightCover(track: TrackInfo, timer: MusicSleep?, wake: () -> Unit) {
    val focus = remember { FocusRequester() }
    var offset by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { focus.requestFocusUntilLanded() }
    WhileVisible(Unit) {
        while (true) {
            delay(60_000L)
            offset = (offset + 1) % 4
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(focus).clickable(onClick = wake),
        contentAlignment = Alignment.Center) {
        Row(Modifier.width(410.dp).offset {
            IntOffset((if (offset < 2) -32 else 32).dp.roundToPx(),
                (if (offset % 2 == 0) -22 else 22).dp.roundToPx())
        },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            Box {
                AlbumArt(track, Modifier.size(86.dp).clip(RoundedCornerShape(10.dp)))
                Box(Modifier.size(86.dp).background(Color.Black.copy(alpha = .68f)))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(track.title.ifBlank { "隔空播放" }, fontSize = 21.sp, color = Color(0xff858b97),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (track.artist.isNotBlank()) Text(track.artist, fontSize = 15.sp, color = Color(0xff666d7a),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val remaining = if (timer?.armed == true) countdown(timer) + "   ·   " else ""
                Text(remaining + "按方向键恢复", fontSize = 14.sp, color = Color(0xff656474))
            }
        }
    }
}
