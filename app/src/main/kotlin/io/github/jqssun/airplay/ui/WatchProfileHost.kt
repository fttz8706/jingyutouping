// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.jqssun.airplay.library.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The profile picker and a live share session are mutually exclusive. */
@Composable
internal fun WatchProfileHost(leave: () -> Unit, content: @Composable (WatchProfile, () -> Unit) -> Unit) {
    val app = LocalContext.current.applicationContext
    val registry = remember(app) { WatchProfiles(app) }
    fun read() = try { registry.snapshot() } catch (_: ProfileFailure) { null }
    var state by remember(registry) { mutableStateOf(read()) }
    var managing by remember { mutableStateOf(false) }
    val current = state
    if (current != null && !managing) {
        key(current.active.id) { content(current.active) { managing = true } }
        return
    }
    LeaveWhenHidden(leave)
    Bay()
    Box(Modifier.fillMaxSize().background(Color(0xde07152a)).padding(horizontal = 54.dp, vertical = 36.dp)) {
        if (current == null) {
            BackHandler(onBack = leave)
            val retry = remember { FocusRequester() }
            LaunchedEffect(Unit) { retry.requestFocusUntilLanded() }
            Column(Modifier.align(Alignment.Center), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Note("无法读取观看档案，请重试或按返回键退出。")
                CastButton("重试", Icons.Rounded.Refresh, Modifier.focusRequester(retry)) { state = read() }
            }
            return@Box
        }
        val scope = rememberCoroutineScope()
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        fun update(change: suspend () -> WatchProfileState) {
            if (busy) return
            busy = true
            error = null
            scope.launch {
                try {
                    val next = change()
                    state = next
                    if (next.active.id != current.active.id) managing = false
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ProfileFailure) {
                    error = e.hint
                } catch (_: Exception) {
                    error = "未能更新档案，请检查电视存储空间"
                } finally {
                    busy = false
                }
            }
        }
        WatchProfilePanel(current.profiles, current.active, busy, error,
            onCreate = { update { registry.create(it) } },
            onSwitch = { update { registry.switch(it) } },
            onRename = { profile, name -> update { registry.rename(profile, name) } },
            onDelete = { update { registry.delete(it) } },
            onClose = { if (!busy) managing = false })
    }
}
