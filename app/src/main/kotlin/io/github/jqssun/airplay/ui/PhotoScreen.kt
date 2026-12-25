// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import io.github.jqssun.airplay.photo.PhotoServer
import io.github.jqssun.airplay.ui.theme.Apricot
import kotlinx.coroutines.*

internal fun qr(link: String): Bitmap {
    val map = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 600, 600)
    val pixels = IntArray(600 * 600) {
        if (map[it % 600, it / 600]) 0xff08162d.toInt() else 0xffffffff.toInt()
    }
    return Bitmap.createBitmap(pixels, 600, 600, Bitmap.Config.ARGB_8888)
}

private fun isPhoto(bytes: ByteArray): Boolean {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    return options.outMimeType == "image/jpeg" && options.outHeight in 1..1920 &&
        options.outWidth in 1..1920 && options.outWidth * options.outHeight <= 2_100_000
}

@Composable
fun PhotoScreen(ip: String, name: String, leave: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = LocalView.current
    var server by remember(ip) { mutableStateOf<PhotoServer?>(null) }
    var code by remember(ip) { mutableStateOf<Bitmap?>(null) }
    var failure by remember(ip) { mutableStateOf(false) }
    DisposableEffect(lifecycle, view) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) leave()
        }
        lifecycle.addObserver(observer)
        view.keepScreenOn = true
        onDispose {
            lifecycle.removeObserver(observer)
            view.keepScreenOn = false
        }
    }
    LaunchedEffect(ip) {
        if (ip.isEmpty()) return@LaunchedEffect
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
                    Note("仅在可信网络使用。按返回键退出并清空相册。")
                }
            }
            code?.let {
                Image(it.asImageBitmap(), "照片投屏二维码",
                    Modifier.size(234.dp).clip(RoundedCornerShape(16.dp)))
            }
        }
        return
    }
    val focus = remember { FocusRequester() }
    var showControls by remember { mutableStateOf(true) }
    val bytes = slide.jpeg
    var image by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(bytes) {
        if (bytes != null) image = withContext(Dispatchers.Default) {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                if (Runtime.getRuntime().maxMemory() < 100L * 1024 * 1024) inPreferredConfig = Bitmap.Config.RGB_565
            })
        }
    }
    LaunchedEffect(Unit) { focus.requestFocusUntilLanded() }
    LaunchedEffect(slide.index, slide.auto, slide.count) {
        showControls = true
        delay(2100)
        showControls = false
    }
    LaunchedEffect(slide.auto, slide.index, slide.count > 1) {
        if (slide.auto && slide.count > 1) {
            delay(5000)
            channel.command("tick")
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).focusRequester(focus)
        .onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (e.key) {
                Key.DirectionLeft -> channel.command("prev")
                Key.DirectionRight -> channel.command("next")
                Key.Enter, Key.DirectionCenter, Key.Spacebar -> channel.command("toggle")
                else -> return@onPreviewKeyEvent false
            }
            true
        }.focusable(), contentAlignment = Alignment.Center) {
        if (image == null) Note("正在显示照片…")
        image?.let { Image(it.asImageBitmap(), "照片", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        if (showControls) Text(
            "${slide.index + 1} / ${slide.count}     左右翻页     确认键" + (if (slide.auto) "暂停" else "轮播") + "     返回退出",
            Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp)
                .background(Color(0xb3000000), RoundedCornerShape(24.dp)).padding(horizontal = 18.dp, vertical = 10.dp),
            color = Color.White, fontSize = 15.sp
        )
    }
}
