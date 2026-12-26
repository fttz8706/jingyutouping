// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.renderer

/** Only adjust the size and refresh rate offered at the next handshake. */
enum class MirrorLimit(val width: Int, val height: Int, val fps: Int) {
    HD(1280, 720, 30), FULL(1920, 1080, 30), FAST(1920, 1080, 60);

    val label get() = "${height}p · $fps 帧"

    companion object {
        fun ceiling(size: String, fps: Int) = entries.firstOrNull {
            size == "${it.width}x${it.height}" && fps == it.fps
        }
    }
}

/** Main thread only. Repeated samples replace the proposal, never stack multiple changes. */
internal class MirrorQuality(private val ceiling: MirrorLimit?) {
    var current = ceiling
        private set
    var proposed = ceiling
        private set
    private var generation = -1L

    fun suggest(connection: Long, step: Int) {
        val limit = current ?: return
        generation = connection
        proposed = MirrorLimit.entries[(limit.ordinal + step.coerceIn(-1, 1))
            .coerceIn(0, requireNotNull(ceiling).ordinal)]
    }

    fun idle(connection: Long): MirrorLimit? {
        if (generation != connection || proposed == current) return null
        current = proposed
        return current
    }
}

data class MirrorReport(
    val limit: MirrorLimit? = null,
    val next: MirrorLimit? = limit,
    val reason: String? = null,
    val resolution: String = "",
    val fps: Int = 0,
    val drops: Long = 0,
    val caughtUp: Long = 0,
    val cushionMs: Int = 0,
    val audioMs: Int? = null
)
