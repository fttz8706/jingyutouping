// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.os.SystemClock
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.addCallback
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.viewmodel.MainViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

internal val LocalHomeReturn = staticCompositionLocalOf<HomeReturn?> { null }

/** One countdown per actual cast end. Leaving the idle screen spends the request,
 * so returning from a tool, a dialog or the background cannot start it again. */
internal class HomeReturn(
    private val vm: MainViewModel,
    back: OnBackPressedDispatcher,
    private val foreground: () -> Boolean,
    private val goHome: () -> Unit
) {
    private val atHome = MutableStateFlow(false)
    // System Back can arrive before Compose displays the next frame.
    private val cancelBack = back.addCallback(enabled = false) { cancel() }
    var remainingSeconds by mutableIntStateOf(0)
        private set

    fun onHomeVisible(visible: Boolean) {
        atHome.value = visible
        if (!visible) cancel()
    }

    fun cancel() {
        val receiver = vm.receiverBinding.value ?: return
        receiver.endedCast.value?.let(receiver::dismissEndedCast)
    }

    suspend fun observe() {
        val preference = vm.pref(Prefs.RETURN_HOME_SECONDS)
        vm.receiverBinding.collectLatest binding@{ receiver ->
            if (receiver == null) return@binding
            receiver.endedCast.collectLatest request@{ ended ->
                if (ended == null) return@request
                val seconds = preference.value
                fun ready() = atHome.value && foreground() && vm.receiverBinding.value === receiver &&
                    preference.value == seconds && receiver.idleAfterCast(ended)
                try {
                    if (seconds <= 0 || !foreground()) return@request
                    // Either the socket or the media session may finish first.
                    combine(atHome, receiver.connectionCount, receiver.casting) { home, connections, cast ->
                        home && connections == 0 && cast == null
                    }.first { it }
                    val deadline = SystemClock.elapsedRealtime() + seconds * 1000L
                    cancelBack.isEnabled = true
                    while (ready()) {
                        val left = deadline - SystemClock.elapsedRealtime()
                        if (left <= 0) {
                            if (receiver.dismissEndedCast(ended)) goHome()
                            break
                        }
                        remainingSeconds = ((left + 999) / 1000).toInt()
                        delay((left - 1) % 1000 + 1)
                    }
                } finally {
                    cancelBack.isEnabled = false
                    remainingSeconds = 0
                    receiver.dismissEndedCast(ended)
                }
            }
        }
    }
}
