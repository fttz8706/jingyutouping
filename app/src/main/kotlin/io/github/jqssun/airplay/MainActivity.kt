package io.github.jqssun.airplay

import android.Manifest
import android.app.PictureInPictureParams
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Rational
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.jqssun.airplay.clip.ClipCache
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.service.CastMode
import io.github.jqssun.airplay.ui.HomeReturn
import io.github.jqssun.airplay.ui.LocalHomeReturn
import io.github.jqssun.airplay.ui.MainScreen
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import io.github.jqssun.airplay.viewmodel.LocalNetworkAccess
import io.github.jqssun.airplay.viewmodel.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    // Use this application's settings store, including after the host has been recreated.
    // Construct directly without looking up an AndroidViewModel constructor by reflection.
    private val viewModel: MainViewModel by viewModels {
        viewModelFactory { initializer { MainViewModel(application) } }
    }
    private var service: AirPlayService? = null
    val isInPip = mutableStateOf(false)
    private val homeReturn by lazy {
        HomeReturn(viewModel, onBackPressedDispatcher, foreground = {
            lifecycle.currentState == Lifecycle.State.RESUMED && hasWindowFocus() &&
                !isInPip.value && !isFinishing && !isDestroyed
        }, goHome = ::returnToLauncher)
    }
    private var cancelKey: Int? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = (binder as? AirPlayService.LocalBinder)?.service ?: return
            service = svc
            viewModel.bindService(svc)
            svc.hostVisible = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (svc.hostVisible) {
                _refreshForeground()
                _autoStart()
            }
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            viewModel.unbindService()
        }
    }

    private val permissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { if (it.isNotEmpty()) _syncLocalNetwork(requested = true) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hideSystemBars()
        // Below Android 12 the system launch window uses our layered drawable. Once this
        // window takes over, keep only the solid backdrop underneath the player.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) window.setBackgroundDrawableResource(R.color.window_ink)
        lifecycleScope.launch(Dispatchers.IO) { ClipCache.sweep(cacheDir) }

        val missing = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !_granted(Manifest.permission.POST_NOTIFICATIONS)) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (!hasLocalNetwork()) add(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
        if (missing.isNotEmpty()) permissions.launch(missing.toTypedArray())

        bindService(Intent(this, AirPlayService::class.java), connection, BIND_AUTO_CREATE)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.observeReceiver()
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(viewModel.pref(Prefs.KEEP_SCREEN_ON), viewModel.connectionCount) { keep, conns ->
                    keep && conns > 0
                }.collect { on ->
                    if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }

        // auto-enter pre-declared in pip params
        if (supportsPip && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    merge<Any?>(
                        viewModel.serverState, viewModel.connectionCount,
                        viewModel.videoPlaybackActive, viewModel.videoPlaybackAspect,
                        viewModel.videoAspect, viewModel.mirroringActive, viewModel.casting, viewModel.pin
                    ).conflate().collect {
                        // Some TV builds advertise PiP but reject it for the current window.
                        try { setPictureInPictureParams(_pipParams()) } catch (_: RuntimeException) {}
                    }
                }
            }
        }

        lifecycleScope.launch { homeReturn.observe() }
        setContent {
            CompositionLocalProvider(LocalHomeReturn provides homeReturn) {
                AirPlayTheme {
                    MainScreen(
                        viewModel = viewModel,
                        isInPip = isInPip.value,
                        onSurfaceAvailable = { viewModel.onSurfaceAvailable(it) },
                        onSurfaceDestroyed = { viewModel.onSurfaceDestroyed(it) },
                        onPip = { enterPip() },
                        onLocalNetwork = ::_requestLocalNetwork
                    )
                }
            }
        }
    }

    // Leave the task intact. onStop owns the receiver's background policy.
    private fun returnToLauncher() {
        try {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            moveTaskToBack(true)
        } catch (_: SecurityException) {
            // A restricted TV profile may prevent launching Home. Stay on the idle screen.
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val key = event.keyCode
        if (cancelKey == key) {
            if (event.action == KeyEvent.ACTION_UP) cancelKey = null
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            val counting = homeReturn.remainingSeconds > 0
            homeReturn.cancel()
            // Do not let the first OK or Back press also open a tool or leave the app.
            if (counting && (!event.isSystem || key == KeyEvent.KEYCODE_BACK)) {
                cancelKey = key
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) homeReturn.cancel()
        return super.dispatchTouchEvent(event)
    }

    override fun onPause() {
        homeReturn.cancel()
        super.onPause()
    }

    private fun _granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun _autoStart() {
        val svc = service ?: return
        if (viewModel.pref(Prefs.AUTO_START).value && svc.serverState.value == AirPlayService.ServerState.STOPPED && hasLocalNetwork()) {
            viewModel.startServer()
        }
    }

    private fun _refreshForeground() {
        // A running receiver has already started its foreground service. A resume only
        // needs to recheck the current route, not dispatch an empty service command.
        val receiver = service ?: return
        if (receiver.serverState.value == AirPlayService.ServerState.RUNNING) receiver.checkNetwork()
    }

    private fun _syncLocalNetwork(requested: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return
        val p = Manifest.permission.ACCESS_LOCAL_NETWORK
        val prev = viewModel.localNetwork.value
        val now = when {
            hasLocalNetwork() -> LocalNetworkAccess.GRANTED
            shouldShowRequestPermissionRationale(p) -> LocalNetworkAccess.ASK
            requested || prev == LocalNetworkAccess.SETTINGS -> LocalNetworkAccess.SETTINGS
            else -> LocalNetworkAccess.ASK
        }
        viewModel.setLocalNetwork(now)
        if (now == LocalNetworkAccess.GRANTED && prev != LocalNetworkAccess.GRANTED) _autoStart()
    }

    private fun _requestLocalNetwork() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return
        if (viewModel.localNetwork.value == LocalNetworkAccess.SETTINGS) {
            startActivity(appSettingsIntent())
        } else {
            permissions.launch(arrayOf(Manifest.permission.ACCESS_LOCAL_NETWORK))
        }
    }

    override fun onStart() {
        super.onStart()
        service?.hostVisible = true
        _syncLocalNetwork()
        _refreshForeground()
        _autoStart()
    }

    private val supportsPip by lazy { packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) }

    fun enterPip() {
        if (!supportsPip || !_shouldAutoPip()) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try { enterPictureInPictureMode(_pipParams()) } catch (_: RuntimeException) {}
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.O)
    private fun _pipParams(): PictureInPictureParams {
        val aspect = if (viewModel.videoPlaybackActive.value) viewModel.videoPlaybackAspect.value
            else viewModel.videoAspect.value
        val rational = Rational((aspect * 1000).toInt().coerceIn(420, 2390), 1000)
        val builder = PictureInPictureParams.Builder().setAspectRatio(rational)
        if (supportsPip && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(_shouldAutoPip())
        }
        return builder.build()
    }

    // Pairing, music and privacy covers have no picture to move into a system window.
    private fun _shouldAutoPip(): Boolean {
        if (viewModel.serverState.value != AirPlayService.ServerState.RUNNING ||
            viewModel.connectionCount.value <= 0 || viewModel.pin.value != null) return false
        if (viewModel.videoPlaybackActive.value) return true
        val session = viewModel.casting.value ?: return false
        return viewModel.mirroringActive.value && session.mode == CastMode.MIRROR && !session.hidden
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && _shouldAutoPip()) enterPip()
    }

    // Home and system dialogs may reveal the status bar without recreating the activity.
    // Hide it once when the TV window regains focus, including on older Android builds.
    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            cancelKey = null
            homeReturn.cancel()
        }
        if (hasFocus && !isInPip.value) hideSystemBars()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPip.value = isInPictureInPictureMode
        if (isInPictureInPictureMode) homeReturn.cancel()
        if (!isInPictureInPictureMode && hasWindowFocus()) hideSystemBars()
    }

    override fun onStop() {
        super.onStop()
        val receiver = service ?: return
        receiver.hostVisible = false
        // Never stop mid-session, or leave an invisible startup running after the user exits.
        val state = receiver.serverState.value
        if (!receiver.keepInBackground && !isChangingConfigurations &&
            (state == AirPlayService.ServerState.RUNNING || state == AirPlayService.ServerState.STARTING) &&
            receiver.connectionCount.value == 0) {
            receiver.stopServer()
        }
    }

    override fun onDestroy() {
        viewModel.unbindService()
        unbindService(connection)
        super.onDestroy()
    }
}
