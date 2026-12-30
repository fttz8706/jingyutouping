// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.jqssun.airplay.service.*
import io.github.jqssun.airplay.ui.theme.Apricot
import io.github.jqssun.airplay.ui.theme.Mist

private val SeaGreen = Color(0xff80e1ca)
private val SkyBlue = Color(0xff8acaff)

@Composable
internal fun PerformanceTrendDialog(report: CastReport?, close: () -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        TelevisionFrame {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocusUntilLanded() }
            Column(Modifier.fillMaxSize().padding(horizontal = 46.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("投屏性能趋势", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    if (report != null) {
                        val start = (report.durationMs - TREND_WINDOW_MS).coerceAtLeast(0)
                        Text("${report.mode.label}    ·    ${report.end?.label ?: "进行中"}    ·    " +
                            "${formatVideoTime(start)} — ${formatVideoTime(report.durationMs)}",
                            color = Mist, fontSize = 16.sp)
                    }
                }
                if (report == null || (report.trend.points.isEmpty() && report.trend.resources.isEmpty())) {
                    Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        Text("暂无趋势数据", color = Color.White, fontSize = 22.sp)
                        if (report?.memoryWarning == true) {
                            Text("电视内存不足时会清除曲线，保留报告汇总。", color = Mist, fontSize = 15.sp)
                        }
                    }
                } else {
                    TrendCharts(report, Modifier.weight(1f))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val note = when (report?.mode) {
                        CastMode.MIRROR -> "静止画面可为 0 帧。丢帧按采样间隔统计，不含主动追帧。"
                        CastMode.VIDEO -> "每个采样间隔内的等待时长，暂停时间不计入。"
                        else -> "音频取自电视播放队列，空白处没有可用读数。"
                    }
                    Text(note, Modifier.weight(1f), color = Mist, fontSize = 14.sp)
                    CastButton("返回报告", Icons.Rounded.ChevronRight, Modifier.focusRequester(focus), onClick = close)
                }
            }
        }
    }
}

private data class Reading(val ms: Long, val value: Long?, val breakBefore: Boolean = false)

@Composable
private fun TrendCharts(report: CastReport, modifier: Modifier) {
    val end = report.durationMs
    val points = report.trend.points
    val resources = report.trend.resources
    fun values(get: (TrendPoint) -> Number?) = points.map { Reading(it.elapsedMs, get(it)?.toLong(), it.breakBefore) }
    val gap = Arrangement.spacedBy(12.dp)
    Column(modifier.fillMaxWidth(), verticalArrangement = gap) {
        if (report.mode == CastMode.MIRROR) {
            Row(Modifier.weight(1f), horizontalArrangement = gap) {
                TrendChart("输入帧率", "帧/秒", SeaGreen, end, values { it.inputFps }, Modifier.weight(1f))
                TrendChart("输入丢帧", "帧", Apricot, end, values { it.drops }, Modifier.weight(1f))
            }
        }
        Row(Modifier.weight(1f), horizontalArrangement = gap) {
            if (report.mode == CastMode.VIDEO) {
                TrendChart("缓冲等待", "ms", Apricot, end, values { it.waitMs }, Modifier.weight(1f),
                    paused = points.lastOrNull()?.paused == true)
            } else {
                if (report.mode == CastMode.MIRROR) {
                    TrendChart("画面缓冲", "ms", SkyBlue, end, values { it.pictureBufferMs }, Modifier.weight(1f))
                }
                TrendChart("音频缓冲", "ms", SeaGreen, end, values { it.audioBufferMs }, Modifier.weight(1f))
            }
        }
        Row(Modifier.weight(1f), horizontalArrangement = gap) {
            TrendChart("应用堆", "MiB", Apricot, end, resources.map { Reading(it.elapsedMs, it.heapMiB) },
                Modifier.weight(1f), maxGap = RESOURCE_INTERVAL_MS + TREND_GAP_MS)
            TrendChart("可用内存", "MiB", SkyBlue, end, resources.map { Reading(it.elapsedMs, it.availableMiB) },
                Modifier.weight(1f), maxGap = RESOURCE_INTERVAL_MS + TREND_GAP_MS)
        }
    }
}

@Composable
private fun TrendChart(title: String, unit: String, color: Color, end: Long, readings: List<Reading>,
                       modifier: Modifier, maxGap: Long = TREND_GAP_MS, paused: Boolean = false) {
    val start = (end - TREND_WINDOW_MS).coerceAtLeast(0)
    val peak = readings.mapNotNull { it.value }.maxOrNull()
    val last = readings.lastOrNull()?.takeIf { end - it.ms <= maxGap }
    Column(modifier.fillMaxHeight().background(Color(0xff142c49), RoundedCornerShape(16.dp))
        .padding(horizontal = 18.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(14.dp))
            Text(if (paused && last != null) "已暂停" else last?.value?.let { "$it $unit" } ?: "—",
                color = color, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(peak?.let { "峰值 $it $unit" } ?: "未采样", color = Mist, fontSize = 13.sp)
        }
        Canvas(Modifier.fillMaxWidth().weight(1f).padding(4.dp)) {
            val scale = (peak ?: 0L).coerceAtLeast(1).toFloat()
            val widthMs = (end - start).coerceAtLeast(1)
            for (i in 0..2) {
                val y = size.height * i / 2
                drawLine(Mist.copy(alpha = .16f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            }
            var previous: Offset? = null
            var previousMs = 0L
            for (reading in readings) {
                val value = reading.value
                if (value == null) {
                    previous = null
                    continue
                }
                val point = Offset(size.width * (reading.ms - start) / widthMs, size.height * (1 - value / scale))
                val from = previous
                if (from != null && !reading.breakBefore && reading.ms - previousMs <= maxGap) {
                    drawLine(color, from, point, 2.dp.toPx())
                }
                drawCircle(color, if (reading === last) 4.dp.toPx() else 2.dp.toPx(), point)
                previous = point
                previousMs = reading.ms
            }
        }
    }
}
