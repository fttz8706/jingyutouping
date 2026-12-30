// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import io.github.jqssun.airplay.library.MovieRemote
import io.github.jqssun.airplay.library.MovieStats
import io.github.jqssun.airplay.renderer.MAX_MEDIA_MS
import io.github.jqssun.airplay.ui.theme.Apricot
import kotlinx.coroutines.*
import java.util.Locale

// Check the live player again when the user confirms a time or picks a saved bookmark.
// Never clamp an invalid target to a different position or change playWhenReady.
private fun Player.acceptsMoviePosition(ms: Long) = playbackState == Player.STATE_READY &&
    isCurrentMediaItemSeekable && isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) &&
    ms in 0L..MAX_MEDIA_MS && ms < duration

internal fun Player.bookmarkPosition() = currentPosition.takeIf { acceptsMoviePosition(it) }

internal fun Player.seekToMoviePosition(positionMs: Long): Boolean {
    if (!acceptsMoviePosition(positionMs)) return false
    seekTo(positionMs)
    return true
}

internal class RemoteLink {
    var enabled by mutableStateOf(false)
    var server by mutableStateOf<MovieRemote?>(null)
    var code by mutableStateOf<Bitmap?>(null)
    var connected by mutableStateOf(false)
    var issue by mutableStateOf<String?>(null)

    fun disable() {
        server?.retire()
        connected = false
        enabled = false
        code = null
        server = null
    }
}

@Composable
internal fun rememberMovieRemote(ip: String): RemoteLink {
    val link = remember(ip) { RemoteLink() }
    val context = LocalContext.current.applicationContext
    DisposableEffect(link) { onDispose { link.disable() } }
    WhileToolOpen(link, link.enabled) {
        if (!link.enabled) return@WhileToolOpen
        if (ip.isEmpty()) {
            link.issue = "请检查电视网络"
            link.disable()
            return@WhileToolOpen
        }
        var active: MovieRemote? = null
        try {
            val html = withContext(Dispatchers.IO) {
                context.assets.open("remote.html").bufferedReader().use { it.readText() }
            }
            val server = MovieRemote(ip, html)
            active = server
            val bitmap = withContext(Dispatchers.IO) {
                server.start(4000, true)
                qr(server.address)
            }
            link.server = server
            link.code = bitmap
            while (!server.expired()) {
                val revision = server.revision
                link.connected = server.paired
                server.awaitChange(revision)
            }
            link.issue = if (link.connected) "遥控已断开" else "二维码已过期，重新开启可配对"
            link.disable()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            link.issue = "遥控未能启动，请检查网络"
            link.disable()
        } finally {
            active?.retire()
            withContext(NonCancellable + Dispatchers.IO) { active?.stop() }
        }
    }
    return link
}

internal data class MovieTrack(val group: Tracks.Group, val index: Int, val name: String) {
    val language get() = io.github.jqssun.airplay.library.languageTag(group.getTrackFormat(index).language)
    val selected get() = group.isTrackSelected(index)
}

internal fun tracksOf(tracks: Tracks, type: Int): List<MovieTrack> = buildList {
    for (group in tracks.groups) {
        if (group.type != type) continue
        for (i in 0 until group.length) {
            if (!group.isTrackSupported(i)) continue
            val f = group.getTrackFormat(i)
            val lang = f.language?.takeIf { it.isNotBlank() && it != "und" }
                ?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.SIMPLIFIED_CHINESE) }
            val details = listOfNotNull(lang, f.label?.take(20),
                if (f.channelCount > 0) "${f.channelCount} 声道" else null).distinct().joinToString(" · ")
            add(MovieTrack(group, i, "${size + 1}  ${details.ifBlank { "默认" }}"))
        }
    }
}

internal fun Player.selectMovieTrack(type: Int, track: MovieTrack?) {
    val builder = trackSelectionParameters.buildUpon().clearOverridesOfType(type)
        .setTrackTypeDisabled(type, track == null)
    if (track != null) builder.setOverrideForType(TrackSelectionOverride(track.group.mediaTrackGroup, track.index))
    trackSelectionParameters = builder.build()
}

internal enum class CaptionMode { AUTO, OFF, FILE, EMBEDDED }

/** Retry only within this file and only when the player actually reported a supported alternative. */
internal fun alternativeAudio(tracks: Tracks): MovieTrack? {
    if (!tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)) return null
    val others = tracksOf(tracks, C.TRACK_TYPE_AUDIO).filterNot { it.selected }
    return others.firstOrNull { it.group.getTrackFormat(it.index).sampleMimeType == "audio/mp4a-latm" }
        ?: others.firstOrNull()
}

internal fun nextAudio(tracks: List<MovieTrack>): MovieTrack? =
    if (tracks.isEmpty()) null else tracks[(tracks.indexOfFirst { it.selected } + 1) % tracks.size]

@Composable
internal fun MovieMenu(
    remote: RemoteLink, audio: String, subtitle: String, size: Int, backdrop: Boolean,
    stats: MovieStats,
    onAudio: () -> Unit, onSubtitle: () -> Unit, onSize: () -> Unit,
    onBackdrop: () -> Unit, close: () -> Unit, extras: (@Composable () -> Unit)? = null
) {
    val first = remember { FocusRequester() }
    fun dismiss() {
        if (!remote.connected) remote.disable()
        close()
    }
    BackHandler { dismiss() }
    LaunchedEffect(Unit) { first.requestFocusUntilLanded() }
    Box(Modifier.fillMaxSize().background(Color(0x65020b19))) {
        if (remote.enabled && !remote.connected) {
            Column(Modifier.width(400.dp).align(Alignment.CenterStart).padding(start = 70.dp)
                .background(Color(0xfa0c1c34)).padding(26.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("手机扫码遥控", fontSize = 22.sp, color = Color.White)
                remote.code?.let { QrImage(it, "遥控配对二维码", Modifier.size(214.dp)) }
                Note("仅在可信网络中使用。手机可查看当前播放队列的片名并选集。二维码两分钟内有效，按返回键取消。")
            }
        } else {
            Column(Modifier.align(Alignment.CenterStart).padding(start = 64.dp).width(350.dp)
                .background(Color(0xf20c1c34)).padding(26.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("本次播放", fontSize = 22.sp, color = Color.White)
                Text(if (stats.retry > 0) "正在重新连接 Mac    ${stats.retry} / 2"
                    else "已缓冲  ${stats.bufferSeconds} 秒", color = Apricot, fontSize = 18.sp)
                @Composable fun stat(label: String, value: String) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Note(label)
                        Text(value, fontSize = 16.sp, color = Color.White)
                    }
                }
                stat("播放中缓冲", "${stats.stalls} 次")
                stat("自动恢复读取", "${stats.restored} 次")
                stat("视频丢帧", "${stats.drops} 帧")
                stat("音频缓冲不足", "${stats.underruns} 次")
                Note("仅统计当前影片。起播和跳转时的等待不计入播放中缓冲。")
            }
        }
        Column(Modifier.align(Alignment.CenterEnd).width(421.dp).fillMaxHeight()
            .background(Color(0xfc0c1c34)).verticalScroll(rememberScrollState()).padding(25.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("播放设置", fontSize = 25.sp, color = Color.White)
            Text("按确认键切换，返回键继续观看", color = Apricot, fontSize = 14.sp)
            val full = Modifier.fillMaxWidth()
            CastButton(if (remote.enabled) "关闭手机遥控" else "开启手机遥控", Icons.Rounded.Devices,
                full.focusRequester(first), detail = when {
                    remote.connected -> "已连接 · 返回目录即断开"
                    remote.enabled -> "等待扫码 · 仅在可信网络中使用"
                    else -> remote.issue ?: "用 iPhone 扫码控制播放、从队列选集"
                }) {
                remote.issue = null
                if (remote.enabled) remote.disable() else remote.enabled = true
            }
            CastButton("音轨", Icons.Rounded.Tune, full, detail = audio, onClick = onAudio)
            CastButton("字幕", Icons.Rounded.Movie, full, detail = subtitle, onClick = onSubtitle)
            extras?.invoke()
            CastButton("字幕大小    ${listOf("小", "标准", "大")[size]}", Icons.Rounded.Add, full, onClick = onSize)
            CastButton("字幕背景    ${if (backdrop) "深色" else "透明"}", Icons.Rounded.CropLandscape,
                full, onClick = onBackdrop)
            CastButton("返回影片", Icons.Rounded.PlayArrow, full) { dismiss() }
        }
    }
}
