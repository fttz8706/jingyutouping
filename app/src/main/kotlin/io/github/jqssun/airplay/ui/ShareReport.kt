// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.jqssun.airplay.discovery.OneTimeReport
import io.github.jqssun.airplay.service.LocalChecks
import io.github.jqssun.airplay.ui.theme.Ink
import kotlinx.coroutines.*

internal val LocalCheckHistory = staticCompositionLocalOf<LocalChecks?> { null }

/** Stop accepting web requests on ON_STOP even if the TV already suspended recomposition. */
@Composable
internal fun WhileToolOpen(vararg keys: Any?, task: suspend CoroutineScope.() -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    DisposableEffect(lifecycle, *keys) {
        // Cleanup must run on the main looper even when the display no longer produces frames.
        // A cancelled job cannot be started by a subsequent ON_START.
        val job = scope.launch(Dispatchers.Main.immediate, start = CoroutineStart.LAZY, block = task)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> job.start()
                Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> job.cancel()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            job.cancel()
        }
    }
}

@Composable
internal fun LeaveWhenHidden(leave: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latest by rememberUpdatedState(leave)
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) latest() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

@Composable
internal fun ShareReport(ip: String, summary: String, close: () -> Unit) {
    val first = remember { FocusRequester() }
    BackHandler(onBack = close)
    LeaveWhenHidden(close)
    val context = LocalContext.current.applicationContext
    var code by remember(ip) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(ip) { mutableStateOf(false) }
    LaunchedEffect(Unit) { first.requestFocusUntilLanded() }
    WhileToolOpen(ip) {
        if (ip.isBlank()) { failed = true; return@WhileToolOpen }
        var server: OneTimeReport? = null
        try {
            val page = withContext(Dispatchers.IO) { context.assets.open("report.html").bufferedReader().use { it.readText() } }
            val endpoint = OneTimeReport(ip, page, summary)
            server = endpoint
            code = withContext(Dispatchers.IO) { endpoint.start(5_000, true); qr(endpoint.address) }
            delay(120_000)
            close()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally {
            server?.retire()
            withContext(NonCancellable + Dispatchers.IO) { server?.stop() }
        }
    }
    Row(Modifier.fillMaxSize().background(Ink).padding(70.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("带走这份报告", color = Color.White, fontSize = 29.sp)
            Note(if (failed) "请检查电视网络，返回后重新生成。" else "扫码在手机上查看摘要。只可读取一次，二维码两分钟有效。")
            Note("不含片名、位置、账号或配对码。请只在可信的家庭网络使用。")
            CastButton("返回报告", Icons.Rounded.ChevronRight, Modifier.focusRequester(first), onClick = close)
        }
        code?.let { QrImage(it, "单次报告二维码", Modifier.size(234.dp)) }
    }
}
