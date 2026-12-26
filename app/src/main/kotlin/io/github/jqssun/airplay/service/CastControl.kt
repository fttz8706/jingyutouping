// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class CastMode(val label: String) {
    MIRROR("屏幕镜像"), MUSIC("音乐播放"), VIDEO("视频直投")
}

// Reference identity distinguishes two streams of the same kind started in the same millisecond.
class CastSession(val mode: CastMode, val startedMs: Long, val hidden: Boolean = false,
                  val adjustment: MirrorAdjustment = MirrorAdjustment())

class MirrorAdjustment {
    private val delay = MutableStateFlow(0)
    val delayMs = delay.asStateFlow()

    fun nudge(later: Boolean) {
        delay.value = (delay.value + if (later) 20 else -20)
            .coerceIn(0, io.github.jqssun.airplay.renderer.MirrorClock.MAX_CORRECTION_MS)
    }

    fun reset() { delay.value = 0 }
}

/** Serializes native callbacks and remote actions. Never hold this lock while stopping the server. */
class CastControl(private val now: () -> Long, private val mask: (Boolean) -> Unit) {
    private val current = MutableStateFlow<CastSession?>(null)
    val session = current.asStateFlow()
    // Installed before reception starts. Privacy and orientation changes keep the same report.
    internal var onTransition: ((CastSession?) -> Unit)? = null

    @Synchronized
    fun start(mode: CastMode) {
        val previous = current.value
        // Resolution changes (including device rotation) belong to the same mirror.
        if (mode == CastMode.MIRROR && previous?.mode == mode) return
        if (previous?.hidden == true) mask(false)
        val next = CastSession(mode, now())
        onTransition?.invoke(next)
        current.value = next
    }

    @Synchronized
    fun toggle(expected: CastSession): Boolean {
        if (current.value !== expected || expected.mode != CastMode.MIRROR) return false
        mask(!expected.hidden)
        current.value = CastSession(expected.mode, expected.startedMs, !expected.hidden, expected.adjustment)
        return true
    }

    @Synchronized
    fun end(mode: CastMode? = null) {
        val previous = current.value ?: return
        if (mode != null && previous.mode != mode) return
        if (previous.hidden) mask(false)
        onTransition?.invoke(null)
        current.value = null
    }
}

// Keep the digits inside the service until the TV explicitly reveals them.
class PairingPrompt internal constructor(val digits: String? = null)

class PairingRequests {
    private var code: String? = null
    private val current = MutableStateFlow<PairingPrompt?>(null)
    val prompt = current.asStateFlow()

    @Synchronized
    fun request(pin: String, confirm: Boolean) {
        if (code == pin || pin.isBlank()) return
        code = pin
        current.value = PairingPrompt(if (confirm) null else pin)
    }

    @Synchronized
    fun reveal(expected: PairingPrompt): Boolean {
        if (expected !== current.value || expected.digits != null) return false
        current.value = PairingPrompt(code ?: return false)
        return true
    }

    @Synchronized
    fun clear(expected: PairingPrompt? = null): Boolean {
        if (expected != null && current.value !== expected) return false
        code = null
        current.value = null
        return true
    }
}
