// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.service.*
import io.github.jqssun.airplay.ui.theme.Apricot
import io.github.jqssun.airplay.ui.theme.Mist
import kotlinx.coroutines.delay

@Composable
private fun Metric(text: String) {
    Text(text, color = Color.White, fontSize = 15.sp, lineHeight = 21.sp)
}

@Composable
internal fun ReportDetails(report: CastReport) = with(report) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text("${mode.label}    ·    ${formatVideoTime(durationMs)}    ·    ${end?.label ?: "进行中"}",
            color = Mist, fontSize = 15.sp)
        Text(issue ?: if (durationMs < 2000) "采样时间较短" else "未发现明显异常",
            color = if (issue == null) Color(0xffa1e3d4) else Apricot, fontSize = 21.sp,
            fontWeight = FontWeight.Medium)
        Text(advice, color = Mist, fontSize = 14.sp, lineHeight = 20.sp)
        Spacer(Modifier.height(3.dp))
        if (mode == CastMode.MIRROR) {
            Metric("输入 ${mirror.input} 帧    ·    解码输出 ${mirror.output} 帧")
            Metric("丢帧 ${mirror.drops}    ·    追帧 ${mirror.skipped}    ·    解码异常 ${mirror.errors}")
        }
        if (mode == CastMode.VIDEO) {
            Metric("缓冲及等待 ${formatVideoTime(bufferMs)}    ·    重试 $retries 次")
            Metric("因缓冲停滞重试 $stalls 次    ·    重试后恢复 $resumed 次")
        } else if (audioSampled) Metric("音频缓冲不足 $underruns 次    ·    音频解码异常 $audioErrors 次")
        else Metric("音频统计暂不可用")
        Metric("电视网络中断 $losses 次    ·    恢复 $restored 次")
        if (peakHeap != null) {
            Metric("应用堆峰值 $peakHeap MiB    ·    电视最低可用 ${minAvailable?.let { "$it MiB" } ?: "未知"}")
        } else Metric("暂无资源采样")
        if (memoryWarning || heatWarning) Text(listOfNotNull(
            "系统低内存".takeIf { memoryWarning }, "较高热压力".takeIf { heatWarning }
        ).joinToString("    ·    "), color = Apricot, fontSize = 14.sp)
    }
}

@Composable
private fun ResourceBar() {
    val app = LocalContext.current.applicationContext
    var reading by remember { mutableStateOf<TvResources?>(null) }
    LaunchedEffect(app) {
        while (true) {
            reading = readTvResources(app)
            delay(5000)
        }
    }
    Row(Modifier.fillMaxWidth().background(Color(0x300f3156), RoundedCornerShape(12.dp))
        .padding(vertical = 13.dp, horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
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
internal fun ReportScreen(reports: List<CastReport>, clear: () -> Unit, back: () -> Unit) {
    val first = remember { FocusRequester() }
    var selected by remember { mutableStateOf<Long?>(null) }
    var confirming by remember { mutableStateOf(false) }
    val report = reports.firstOrNull { it.id == selected } ?: reports.firstOrNull()
    LaunchedEffect(reports.firstOrNull()?.id, confirming) {
        if (!confirming) first.requestFocusUntilLanded()
    }
    Bay()
    Column(Modifier.fillMaxSize().background(Color(0xdc07172e)).padding(horizontal = 54.dp, vertical = 30.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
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
            Column(Modifier.width(286.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                reports.forEachIndexed { index, item ->
                    val stamp = DateFormat.format("MM-dd HH:mm", item.startedAt)
                    CastButton("$stamp     ${item.mode.label}",
                        if (report.id == item.id) Icons.Rounded.CheckCircle else Icons.Rounded.ChevronRight,
                        Modifier.fillMaxWidth().then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                            .onFocusChanged { if (it.isFocused) selected = item.id }) { selected = item.id }
                }
                Spacer(Modifier.weight(1f))
                CastButton("清空报告", Icons.Rounded.Close) { confirming = true }
            }
            Box(Modifier.weight(1f).fillMaxHeight().background(Color(0x211c5287), RoundedCornerShape(18.dp))
                .padding(22.dp)) { ReportDetails(report) }
        }
        Text("资源数值为采样结果。报告不含片名、设备名称、网络地址或验证码。按返回键退出。",
            color = Mist, fontSize = 13.sp)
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
