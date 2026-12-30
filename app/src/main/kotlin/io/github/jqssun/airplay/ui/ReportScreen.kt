// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.service.*
import io.github.jqssun.airplay.ui.theme.Apricot
import io.github.jqssun.airplay.ui.theme.Mist
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
private fun Metric(text: String) {
    Text(text, color = Color.White, fontSize = 15.sp, lineHeight = 21.sp)
}

@Composable
internal fun ReportDetails(report: CastReport) = with(report) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("${mode.label}    ·    ${formatVideoTime(durationMs)}    ·    ${end?.label ?: "进行中"}",
            color = Mist, fontSize = 15.sp)
        Text(issue ?: if (durationMs < 2000) "采样时间较短" else "未发现明显异常",
            color = if (issue == null) Color(0xffa1e3d4) else Apricot, fontSize = 21.sp,
            fontWeight = FontWeight.Medium)
        Text(advice, color = Mist, fontSize = 14.sp, lineHeight = 20.sp)
        Spacer(Modifier.height(3.dp))
        if (mode == CastMode.MIRROR) {
            Metric("输入 ${mirror.input} 帧    ·    解码输出 ${mirror.output} 帧")
            Metric(mirror.timing)
            Text("从电视开始接收镜像计时。隐藏画面期间不记录窗口提交。", color = Mist, fontSize = 13.sp)
            Metric("丢帧 ${mirror.drops}    ·    追帧 ${mirror.skipped}    ·    解码异常 ${mirror.errors}")
        }
        if (mode == CastMode.VIDEO) {
            Metric("缓冲及等待 ${formatVideoTime(bufferMs)}    ·    重试 $retries 次")
            Metric("因缓冲停滞重试 $stalls 次    ·    重试后恢复 $resumed 次")
        } else if (audioSampled) Metric("音频缓冲不足 $underruns 次    ·    音频解码异常 $audioErrors 次")
        else Metric("音频统计暂不可用")
        Metric(quality.linkSummary)
        quality.waitSummary?.let { Metric(it) }
        if (peakHeap != null) {
            Metric("应用堆峰值 $peakHeap MiB    ·    电视最低可用 ${minAvailable?.let { "$it MiB" } ?: "未知"}")
        } else Metric("暂无资源采样")
        if (memoryWarning || heatWarning) Text(listOfNotNull(
            "系统低内存".takeIf { memoryWarning }, "较高热压力".takeIf { heatWarning }
        ).joinToString("    ·    "), color = Apricot, fontSize = 14.sp)
    }
}

@Composable
internal fun ReportDetailsPane(report: CastReport, modifier: Modifier) {
    val scroll = key(report.id) { rememberScrollState() }
    var reading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val shape = RoundedCornerShape(18.dp)
    Box(modifier.background(Color(0x211c5287), shape)
        .border(1.dp, if (reading) Apricot else Color.Transparent, shape)
        .onFocusChanged { reading = it.isFocused }
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val step = when (event.key) {
                Key.DirectionDown -> 1
                Key.DirectionUp -> -1
                else -> return@onPreviewKeyEvent false
            }
            val target = (scroll.value + step * scroll.viewportSize / 2).coerceIn(0, scroll.maxValue)
            if (target == scroll.value) return@onPreviewKeyEvent false
            scope.launch { scroll.animateScrollTo(target) }
            true
        }
        .focusable(enabled = scroll.maxValue > 0)
        .padding(16.dp).verticalScroll(scroll)) { ReportDetails(report) }
}

@Composable
private fun ResourceBar() {
    val app = LocalContext.current.applicationContext
    var reading by remember { mutableStateOf<TvResources?>(null) }
    WhileVisible(app) {
        while (true) {
            reading = readTvResources(app)
            delay(5000)
        }
    }
    Row(Modifier.fillMaxWidth().background(Color(0x300f3156), RoundedCornerShape(12.dp))
        .padding(vertical = 10.dp, horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("电视当前状态", color = Apricot, fontSize = 15.sp)
        Spacer(Modifier.width(24.dp))
        val status = reading
        if (status == null) Metric("正在读取…") else with(status) {
            Metric("应用堆 $heapMiB / $heapLimitMiB MiB    ·    可用内存 ${availableMiB?.let { "$it MiB" } ?: "未知"}" +
                "    ·    热压力 $thermalLabel" + if (lowMemory) "    ·    内存不足" else "")
        }
    }
}

@Composable
internal fun ReportScreen(
    reports: List<CastReport>, clear: () -> Unit, ip: String? = null,
    trial: Boolean = false, onTrial: ((Boolean) -> Boolean)? = null, back: () -> Unit
) {
    var export by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Long?>(null) }
    var trendId by remember { mutableStateOf<Long?>(null) }
    if (trendId != null) {
        PerformanceTrendDialog(reports.firstOrNull { it.id == trendId }) { trendId = null }
        return
    }
    if (export != null) {
        ShareReport(ip.orEmpty(), requireNotNull(export)) { export = null }
        return
    }
    val first = remember { FocusRequester() }
    val trendButton = remember { FocusRequester() }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) {
        if (notice != null) { delay(5_000); notice = null }
    }
    var confirming by remember { mutableStateOf(false) }
    val report = reports.firstOrNull { it.id == selected } ?: reports.firstOrNull()
    LaunchedEffect(reports.firstOrNull()?.id, confirming) {
        if (!confirming) first.requestFocusUntilLanded()
    }
    Bay()
    Column(Modifier.fillMaxSize().background(Color(0xdc07172e)).padding(horizontal = 54.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("投屏报告", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            Text("仅保留最近 5 次 AirPlay 投屏    ·    服务销毁后清空", color = Mist, fontSize = 14.sp)
        }
        ResourceBar()
        if (report == null) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text("还没有投屏报告", color = Color.White, fontSize = 22.sp)
                Spacer(Modifier.height(8.dp))
                Note("使用屏幕镜像、音乐播放或视频直投后，可在这里查看接收质量和恢复建议。")
                Spacer(Modifier.height(20.dp))
                CastButton("返回连接诊断", Icons.Rounded.ChevronRight, Modifier.focusRequester(first), onClick = back)
            }
        } else Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            Column(Modifier.width(286.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                reports.forEach { item ->
                    val stamp = DateFormat.format("MM-dd HH:mm", item.startedAt)
                    CastButton("$stamp     ${item.mode.label}",
                        if (report.id == item.id) Icons.Rounded.CheckCircle else Icons.Rounded.ChevronRight,
                        Modifier.fillMaxWidth().then(if (item.id == report.id) Modifier.focusRequester(first) else Modifier)
                            .focusProperties { right = trendButton }
                            .onFocusChanged { if (it.isFocused) selected = item.id }) {
                        selected = item.id
                        if (ip != null) export = item.summary()
                    }
                }
                CastButton("清空报告", Icons.Rounded.Close) { confirming = true }
            }
            ReportDetailsPane(report, Modifier.weight(1f).fillMaxHeight())
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(notice ?: "报告不含片名、设备名称、网络地址或验证码。", Modifier.weight(1f),
                color = if (notice == null) Mist else Apricot, fontSize = 13.sp)
            if (report != null) CastButton("性能趋势", Icons.Rounded.Speed,
                Modifier.focusRequester(trendButton).focusProperties { left = first }) { trendId = report.id }
            if (report?.mode == CastMode.MIRROR && onTrial != null) {
                CastButton(if (trial) "取消兼容试用" else "下次试兼容模式", Icons.Rounded.Speed) {
                    notice = when {
                        !onTrial(!trial) -> "请先启动接收并结束当前连接。"
                        trial -> "已取消兼容试用。"
                        else -> "下次镜像试用 720p、30 帧、H.264。请重新连接。"
                    }
                }
            }
            if (report != null && ip != null) CastButton("扫码查看所选报告", Icons.Rounded.Devices) {
                export = report.summary()
            }
        }
    }
    if (confirming) DevicePanel("清空投屏报告？", { confirming = false }) { focus ->
        Note("将移除本次接收服务保存的全部报告。收藏与观看进度不受影响。")
        CastButton("保留报告", Icons.Rounded.ChevronRight, focus) { confirming = false }
        CastButton("确认清空", Icons.Rounded.Close) {
            confirming = false
            clear()
        }
    }
}
