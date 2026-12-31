// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.os.Handler
import android.os.Looper
import android.view.Window
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.addCallback
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import io.github.jqssun.airplay.BoolPref
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.service.CastSession
import io.github.jqssun.airplay.viewmodel.MainViewModel
import kotlinx.coroutines.delay

internal enum class ScreenScene(val preference: BoolPref) {
    CAST(Prefs.KEEP_SCREEN_ON), MUSIC(Prefs.KEEP_MUSIC_ON),
    VIDEO(Prefs.KEEP_VIDEO_ON), PHOTOS(Prefs.KEEP_PHOTOS_ON)
}

internal val LocalScreenProtection = staticCompositionLocalOf<ScreenProtection?> { null }

/** A single visible scene owns the window flag. Never change system settings, the
 * receiver's CPU wake lock, playback, or the sender's privacy mask. */
internal class ScreenProtection(
    val vm: MainViewModel,
    private val window: Window,
    private val back: OnBackPressedDispatcher
) {
    private val handler = Handler(Looper.getMainLooper())
    private var owner: Any? = null
    private var content: Any? = null
    private var keep = false
    private var minutes = 0
    private var addedFlag = false
    private var musicDimmed = false
    private var wakeBack: OnBackPressedCallback? = null
    var covered by mutableStateOf(false)
        private set

    var foreground = false
        set(value) {
            if (field == value) return
            field = value
            reset()
        }

    private val protect = Runnable {
        hold(false)
        // The music screen already has its own moving night cover and wake controls.
        if (!musicDimmed) {
            covered = true
            wakeBack = back.addCallback { interact() }
        }
    }

    private fun hold(on: Boolean) {
        if (on && window.attributes.flags and FLAG_KEEP_SCREEN_ON == 0) {
            window.addFlags(FLAG_KEEP_SCREEN_ON)
            addedFlag = true
        } else if (!on && addedFlag) {
            window.clearFlags(FLAG_KEEP_SCREEN_ON)
            addedFlag = false
        }
    }

    private fun reset() {
        handler.removeCallbacks(protect)
        wakeBack?.remove()
        wakeBack = null
        covered = false
        val visible = foreground && owner != null
        hold(visible && keep)
        if (visible && minutes > 0) handler.postDelayed(protect, minutes * 60_000L)
    }

    fun update(token: Any, enabled: Boolean, timeout: Int, item: Any?, nightCover: Boolean) {
        // System Back can dismiss the music cover without dispatching a key to the activity.
        val leavingNightCover = musicDimmed && !nightCover
        musicDimmed = nightCover
        if (!leavingNightCover && owner === token && keep == enabled && minutes == timeout && content == item) return
        owner = token
        keep = enabled
        minutes = timeout
        content = item
        reset()
    }

    fun leave(token: Any) {
        if (owner !== token) return
        owner = null
        content = null
        reset()
    }

    fun interact(): Boolean {
        val waking = covered
        if (owner != null && minutes > 0) reset()
        return waking
    }
}

@Composable
internal fun ScreenOn(
    scene: ScreenScene, moving: Boolean = false, content: Any? = null, nightCover: Boolean = false
) {
    val screen = LocalScreenProtection.current ?: return
    val keep = screen.vm.pref(scene.preference).collectAsState().value
    val minutes = screen.vm.pref(Prefs.STATIC_SCREEN_MINUTES).collectAsState().value
    val owner = remember(scene) { Any() }
    DisposableEffect(screen, owner) { onDispose { screen.leave(owner) } }
    SideEffect { screen.update(owner, keep, if (moving) 0 else minutes, content, nightCover) }
}

@Composable
internal fun VideoScreenOn(player: Player?) {
    if (LocalScreenProtection.current == null) return
    var playing by remember(player) { mutableStateOf(player?.isPlaying == true) }
    var seek by remember(player) { mutableIntStateOf(0) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.contains(Player.EVENT_POSITION_DISCONTINUITY)) seek++
            }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    ScreenOn(ScreenScene.VIDEO, moving = playing, content = player to seek)
}

@Composable
internal fun MirrorScreenOn(session: CastSession) {
    val screen = LocalScreenProtection.current ?: return
    val minutes = screen.vm.pref(Prefs.STATIC_SCREEN_MINUTES).collectAsState().value
    val receiver by screen.vm.receiverBinding.collectAsState()
    var frames by remember(session) { mutableLongStateOf(0) }
    // Sample a counter, never read screen pixels. Hidden streams must not wake the display.
    if (!session.hidden && minutes > 0 && receiver != null) {
        WhileVisible(session to receiver) {
            while (true) {
                frames = receiver?.videoRenderer?.outputFrames ?: 0L
                delay(1_000)
            }
        }
    }
    ScreenOn(ScreenScene.CAST, content = session to frames)
}

@Composable
internal fun ScreenCover(screen: ScreenProtection) {
    if (!screen.covered) return
    var lower by remember { mutableStateOf(false) }
    WhileVisible(Unit) {
        while (true) {
            delay(60_000)
            lower = !lower
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Text("画面保护中    ·    按任意键恢复", Modifier.offset(y = if (lower) 48.dp else (-48).dp),
            color = Color(0xff707783), fontSize = 16.sp)
    }
}
