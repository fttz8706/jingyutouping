// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.jqssun.airplay.renderer.TvMemory
import io.github.jqssun.airplay.renderer.decodeTvImage
import io.github.jqssun.airplay.photo.PhotoAlbum
import io.github.jqssun.airplay.photo.Slide
import io.github.jqssun.airplay.photo.PhotoServer
import io.github.jqssun.airplay.ui.theme.Apricot
import kotlinx.coroutines.*
import java.util.Locale

private fun isPhoto(bytes: ByteArray): Boolean {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    return options.outMimeType == "image/jpeg" && options.outHeight in 1..1920 &&
        options.outWidth in 1..1920 && options.outWidth * options.outHeight <= 2_100_000
}

@Composable
fun PhotoScreen(ip: String, name: String, leave: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val gate = LocalQuickGate.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var server by remember(ip) { mutableStateOf<PhotoServer?>(null) }
    var code by remember(ip) { mutableStateOf<Bitmap?>(null) }
    var failure by remember(ip) { mutableStateOf(false) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                server?.retire()
                leave()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    WhileToolOpen(ip) {
        if (ip.isEmpty()) return@WhileToolOpen
        var instance: PhotoServer? = null
        try {
            val page = withContext(Dispatchers.IO) { ctx.assets.open("album.html").bufferedReader().use { it.readText() } }
            val budget = (Runtime.getRuntime().maxMemory() / 6).coerceAtMost(24L * 1024 * 1024).toInt()
            val channel = PhotoServer(ip, page, budget, ::isPhoto)
            instance = channel
            code = withContext(Dispatchers.IO) {
                channel.start(12000, true)
                qr(channel.address + "#" + channel.code)
            }
            gate?.handOff(io.github.jqssun.airplay.discovery.QuickTask.PHOTO, channel.address + "/#" + channel.code)
            server = channel
            awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failure = true
        } finally {
            instance?.let {
                it.retire()
                withContext(NonCancellable + Dispatchers.IO) { it.stop() }
            }
        }
    }
    val channel = server
    val slide = channel?.slide?.collectAsState()?.value
    val invitation = channel?.guestKey?.collectAsState()?.value
    if (slide == null || slide.count == 0) {
        ScreenOn(ScreenScene.PHOTOS, content = invitation != null)
    }
    LaunchedEffect(channel, invitation) {
        if (channel != null && invitation != null) {
            while (isActive) {
                channel.expireGuests()
                delay(1_000)
            }
        }
    }
    val guestCode by key(channel, invitation) {
        produceState<Bitmap?>(null) {
            if (channel != null && invitation != null) {
                value = withContext(Dispatchers.IO) { qr(channel.address + "#" + invitation) }
            }
        }
    }
    if (channel != null && invitation != null && slide?.count == 0) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocusUntilLanded() }
        Bay()
        Row(Modifier.fillMaxSize().padding(horizontal = 76.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 36.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("相册    /    访客投稿", color = Apricot, fontSize = 18.sp)
                Text("扫码提交照片", color = Color.White, fontSize = 34.sp)
                Note("请在同一家庭网络使用。照片先由主人在手机上审核，确认后才会展示。")
                Note("还有 ${slide.pending.size} 张待审核。邀请开启 10 分钟后自动结束。")
                CastButton("结束投稿并清空待审", Icons.Rounded.Close, Modifier.focusRequester(focus)) {
                    channel.closeGuests()
                }
            }
            guestCode?.let { QrImage(it, "访客投稿二维码", Modifier.size(234.dp)) }
        }
        return
    }
    if (channel == null || slide == null || slide.count == 0) {
        Bay()
        Row(Modifier.fillMaxSize().padding(horizontal = 76.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 35.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("照片轮播   /   $name", color = Apricot, fontSize = 18.sp)
                Text("投放到大屏", color = Color.White, fontSize = 39.sp, fontWeight = FontWeight.SemiBold)
                if (channel == null) {
                    Note(when {
                        ip.isEmpty() -> "请先将电视接入局域网。"
                        failure -> "暂时无法启动相册，请返回后重试。"
                        else -> "正在准备相册…"
                    })
                } else {
                    Note("连接同一局域网。用 iPhone 相机扫码，或在 Mac 浏览器打开下方地址并输入配对码。")
                    Text(channel.address, color = Color.White, fontSize = 22.sp)
                    Text("配对码   " + channel.code.chunked(3).joinToString(" "), color = Apricot, fontSize = 22.sp)
                    Note("配对后可在手机上整理照片或邀请访客投稿。按返回键退出并清空相册。")
                }
            }
            code?.let {
                QrImage(it, "照片投屏二维码",
                    Modifier.size(234.dp).clip(RoundedCornerShape(16.dp)))
            }
        }
        return
    }
    key(channel) {
        PhotoViewer(channel.album, slide, if (invitation != null) channel::closeGuests else null, guestCode)
    }
}

// Bound native decodes even if the user rapidly skips across many 2-megapixel pictures.
private val photoDecoder = Dispatchers.Default.limitedParallelism(1)
private data class DecodedPhoto(val id: Long, val revision: Long, val rotation: Int, val bitmap: Bitmap?)

@Composable
internal fun PhotoViewer(
    album: PhotoAlbum, slide: Slide, endGuests: (() -> Unit)? = null, guestCode: Bitmap? = null
) {
    var zoom by remember(slide.photoId, slide.auto, slide.rotation) { mutableStateOf(false) }
    var dx by remember(zoom) { mutableFloatStateOf(0f) }
    var dy by remember(zoom) { mutableFloatStateOf(0f) }
    BackHandler(enabled = zoom) { zoom = false }
    val focus = remember { FocusRequester() }
    var menu by remember { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(true) }
    val bytes = slide.jpeg ?: return
    // Only a new image or rotation renews the timer, not an upload to the guest inbox.
    ScreenOn(ScreenScene.PHOTOS, content = slide.photoId to slide.rotation)
    val app = LocalContext.current.applicationContext
    val compact = remember(app) { TvMemory.read(app).compact }
    var decoded by remember { mutableStateOf<DecodedPhoto?>(null) }
    val latest by rememberUpdatedState(slide)
    LaunchedEffect(slide.photoId) {
        val bitmap = withContext(photoDecoder) {
            decodeTvImage(1, compact) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
        }
        if (latest.photoId == slide.photoId) {
            decoded = DecodedPhoto(slide.photoId, latest.revision, latest.rotation, bitmap)
        }
    }
    val frame = decoded
    val ready = frame?.id == slide.photoId
    // Keep the previous frame during normal paging, but never after a deletion.
    val image = frame?.takeIf { ready || it.revision == slide.revision }?.bitmap
    val angle = if (ready) slide.rotation else frame?.rotation ?: 0
    if (frame != null && ready && (frame.revision != slide.revision || frame.rotation != slide.rotation)) {
        SideEffect { decoded = frame.copy(revision = slide.revision, rotation = slide.rotation) }
    }
    BackHandler(enabled = menu) { menu = false }
    LaunchedEffect(menu) { if (!menu) focus.requestFocusUntilLanded() }
    // Automatic changes should not bring the toolbar back over every photograph.
    LaunchedEffect(menu, slide.auto, if (slide.auto) 0L else slide.schedule, slide.count) {
        showControls = true
        delay(2500)
        showControls = false
    }
    LaunchedEffect(slide.schedule, ready) {
        if (slide.auto && ready) {
            delay(slide.seconds * 1000L)
            album.tick(slide.schedule)
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(focus)
        .onPreviewKeyEvent { e ->
            if (menu || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            if (zoom) {
                when (e.key) {
                    Key.DirectionLeft -> dx = (dx + .1f).coerceAtMost(.5f)
                    Key.DirectionRight -> dx = (dx - .1f).coerceAtLeast(-.5f)
                    Key.DirectionUp -> dy = (dy + .1f).coerceAtMost(.5f)
                    Key.DirectionDown -> dy = (dy - .1f).coerceAtLeast(-.5f)
                    Key.DirectionCenter, Key.Enter, Key.Spacebar -> if (e.nativeKeyEvent.repeatCount == 0) zoom = false
                    else -> return@onPreviewKeyEvent false
                }
                return@onPreviewKeyEvent true
            }
            if (e.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent false
            when (e.key) {
                Key.DirectionLeft -> album.change("prev")
                Key.DirectionRight -> album.change("next")
                Key.DirectionDown -> if (ready) album.change("rotate", slide.photoId)
                Key.DirectionUp -> {
                    album.change("pause")
                    menu = true
                }
                Key.Enter, Key.DirectionCenter, Key.Spacebar -> album.change("toggle")
                else -> return@onPreviewKeyEvent false
            }
            true
        }.focusable(), contentAlignment = Alignment.Center) {
        if (ready && image == null) Note("无法显示此照片，按右键跳过或按上键移除。")
        image?.let { bitmap ->
            BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer {
                if (zoom) {
                    scaleX = 2f
                    scaleY = 2f
                    translationX = size.width * dx
                    translationY = size.height * dy
                } else {
                    scaleX = 1f
                    scaleY = 1f
                    translationX = 0f
                    translationY = 0f
                }
            }, contentAlignment = Alignment.Center) {
                // Fit to swapped bounds before a quarter turn to keep every edge on screen.
                val bounds = if (angle % 180 == 0) Modifier.fillMaxSize()
                    else Modifier.requiredSize(maxHeight, maxWidth)
                Image(bitmap.asImageBitmap(), "照片 ${slide.index + 1}",
                    bounds.rotate(angle.toFloat()), contentScale = ContentScale.Fit)
            }
        }
        if (menu) {
            if (endGuests != null && guestCode != null) {
                Column(Modifier.align(Alignment.CenterStart).padding(start = 106.dp)
                    .background(Color(0xf807152a), RoundedCornerShape(18.dp)).padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    Text("扫码投稿  ·  主人审核后展示", color = Color.White, fontSize = 17.sp)
                    QrImage(guestCode, "访客投稿二维码", Modifier.size(220.dp))
                    Text("已有 ${slide.pending.size} 张待审核", color = Apricot, fontSize = 15.sp)
                }
            }
            AlbumSettings(album, slide, endGuests, { menu = false; zoom = true }) { menu = false }
        } else if (zoom) {
            Text("照片细节    ·    方向键移动    ·    确认还原", Modifier.align(Alignment.BottomCenter)
                .padding(20.dp).background(Color(0xbf08162d)).padding(9.dp), color = Color.White, fontSize = 14.sp)
        } else if (showControls) {
            val play = when {
                slide.count == 1 -> "可继续添加照片"
                slide.auto -> "每 ${slide.seconds} 秒 · 确认暂停"
                else -> "确认轮播"
            }
            Text("${slide.index + 1} / ${slide.count}     左右翻页     $play     上键设置     下键旋转     返回退出",
                Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp)
                    .background(Color(0xbf08162d), RoundedCornerShape(24.dp)).padding(horizontal = 18.dp, vertical = 10.dp),
                color = Color.White, fontSize = 15.sp)
        }
    }
}

@Composable
private fun BoxScope.AlbumSettings(album: PhotoAlbum, slide: Slide, endGuests: (() -> Unit)?, zoom: () -> Unit, close: () -> Unit) {
    val first = remember { FocusRequester() }
    var confirm by remember(slide.photoId) { mutableStateOf(false) }
    LaunchedEffect(Unit) { first.requestFocusUntilLanded() }
    LaunchedEffect(confirm) {
        if (confirm) { delay(4500); confirm = false }
    }
    val available = String.format(Locale.ROOT, "%.1f", (slide.maxBytes - slide.usedBytes) / 1048576.0)
    Column(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(364.dp)
        .background(Color(0xf807152a)).verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
        Text("轮播设置", fontSize = 26.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
        Text("${slide.count} / ${PhotoAlbum.LIMIT} 张    ·    可用 $available MiB", fontSize = 15.sp, color = Apricot)
        val full = Modifier.fillMaxWidth()
        CastButton("切换间隔    ${slide.seconds} 秒", Icons.Rounded.Tune, full.focusRequester(first)) {
            confirm = false
            album.change(when (slide.seconds) { 3 -> "interval5"; 5 -> "interval10"; else -> "interval3" })
        }
        CastButton("播放顺序    " + if (slide.shuffled) "随机" else "按添加顺序", Icons.Rounded.Movie, full) {
            confirm = false
            album.change(if (slide.shuffled) "ordered" else "random")
        }
        CastButton("播到最后    " + if (slide.loop) "循环播放" else "停在末张", Icons.Rounded.Refresh, full) {
            confirm = false
            album.change(if (slide.loop) "once" else "loop")
        }
        CastButton("向右旋转 90°", Icons.Rounded.CropLandscape, full) {
            confirm = false
            album.change("rotate", slide.photoId)
        }
        CastButton(if (confirm) "再按确认移除这张" else "移除当前照片", Icons.Rounded.Remove, full) {
            if (!confirm) {
                album.change("pause")
                confirm = true
            } else if (album.change("remove", slide.photoId)) close()
        }
        CastButton("返回照片", Icons.Rounded.ChevronRight, full, onClick = close)
        CastButton("查看照片细节", Icons.Rounded.Add, full, onClick = zoom)
        if (endGuests != null) CastButton("结束投稿并清空待审", Icons.Rounded.Close, full,
            detail = "${slide.pending.size} 张待审核", onClick = endGuests)
        Note("按确认键切换设置。只影响电视相册，手机和电脑里的原图保持不变。")
    }
}
