// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class CastMode(val label: String) {
    MIRROR("屏幕镜像"), MUSIC("音乐播放"), VIDEO("视频直投")
}

// Reference identity distinguishes two streams of the same kind started in the same millisecond.
class CastSession(val mode: CastMode, val startedMs: Long, val hidden: Boolean = false)

/** Serializes native callbacks and remote actions. Never hold this lock while stopping the server. */
class CastControl(private val now: () -> Long, private val mask: (Boolean) -> Unit) {
    private val current = MutableStateFlow<CastSession?>(null)
    val session = current.asStateFlow()

    @Synchronized
    fun start(mode: CastMode) {
        val previous = current.value
        // Resolution changes (including device rotation) belong to the same mirror.
        if (mode == CastMode.MIRROR && previous?.mode == mode) return
        if (previous?.hidden == true) mask(false)
        current.value = CastSession(mode, now())
    }

    @Synchronized
    fun toggle(expected: CastSession): Boolean {
        if (current.value !== expected || expected.mode != CastMode.MIRROR) return false
        mask(!expected.hidden)
        current.value = CastSession(expected.mode, expected.startedMs, !expected.hidden)
        return true
    }

    @Synchronized
    fun end(mode: CastMode? = null) {
        val previous = current.value ?: return
        if (mode != null && previous.mode != mode) return
        if (previous.hidden) mask(false)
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
