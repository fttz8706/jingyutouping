// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.library.MovieFilter
import io.github.jqssun.airplay.library.MovieOrder
import io.github.jqssun.airplay.ui.theme.Apricot

internal val MovieOrder.label get() = when (this) {
    MovieOrder.NAME -> "名称升序"
    MovieOrder.NAME_DESC -> "名称降序"
    MovieOrder.NEWEST -> "最新修改"
    MovieOrder.OLDEST -> "最早修改"
    MovieOrder.LARGEST -> "从大到小"
    MovieOrder.SMALLEST -> "从小到大"
}

internal val MovieFilter.label get() = when (this) {
    MovieFilter.ALL -> "全部影片"
    MovieFilter.WATCHED -> "已看"
    MovieFilter.UNFINISHED -> "未完成"
}

// Keep opposite directions in the same column for vertical navigation.
private val orderRows = listOf(
    listOf(MovieOrder.NAME, MovieOrder.NEWEST, MovieOrder.LARGEST),
    listOf(MovieOrder.NAME_DESC, MovieOrder.OLDEST, MovieOrder.SMALLEST)
)

@Composable
private fun RowScope.OrderChoice(label: String, chosen: Boolean, first: FocusRequester? = null, choose: () -> Unit) {
    val button = Modifier.weight(1f).semantics { selected = chosen }
    CastButton(label, if (chosen) Icons.Rounded.Check else Icons.Rounded.Tune,
        if (first == null) button else button.focusRequester(first),
        trailing = if (chosen) "已选" else null, onClick = choose)
}

@Composable
internal fun MovieOrderPanel(
    order: MovieOrder, filter: MovieFilter, onApply: (MovieOrder, MovieFilter) -> Unit, onClose: () -> Unit
) {
    var sorting by remember(order, filter) { mutableStateOf(order) }
    var watching by remember(order, filter) { mutableStateOf(filter) }
    val first = remember { FocusRequester() }
    LaunchedEffect(order, filter) { first.requestFocusUntilLanded() }
    BackHandler(onBack = onClose)

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(34.dp)) {
        Column(Modifier.width(244.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ShelfHeading("排序与筛选", "只调整当前目录的显示")
            Note("按确认键选择，再选「应用」。按返回键放弃修改。")
            Note("「未完成」只显示有续播记录的影片。")
            Note("连播优先按手动队列，其余沿用原文件名或季集顺序，可能播放筛选范围外的影片。")
        }
        val spacing = Arrangement.spacedBy(10.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("排序方式", color = Apricot, fontSize = 20.sp)
            for (row in orderRows) Row(horizontalArrangement = spacing) {
                for (option in row) {
                    OrderChoice(option.label, option == sorting, first.takeIf { option == order }) { sorting = option }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text("观看状态", color = Apricot, fontSize = 20.sp)
            Row(horizontalArrangement = spacing) {
                for (option in MovieFilter.entries) {
                    OrderChoice(option.label, option == watching) { watching = option }
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = spacing) {
                CastButton("应用", Icons.Rounded.Check, Modifier.weight(1f)) { onApply(sorting, watching) }
                CastButton("清除筛选", Icons.Rounded.Refresh, Modifier.weight(1f)) { onApply(sorting, MovieFilter.ALL) }
                CastButton("取消", Icons.Rounded.Close, Modifier.weight(1f), onClick = onClose)
            }
            Note("清除筛选会立即显示全部影片，保留刚选的排序。")
        }
    }
}
