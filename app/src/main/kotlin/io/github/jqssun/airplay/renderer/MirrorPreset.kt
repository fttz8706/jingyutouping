// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.renderer

import android.content.SharedPreferences
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.get

internal enum class Quality(val label: String, val size: String, val fps: Int, val cushion: Int, val codec: String, val tip: String) {
    STEADY("省带宽", "1280x720", 30, 4, Prefs.OFF, "兼容模式 · H.264，关闭厂商低延迟选项"),
    DAILY("均衡", "1920x1080", 30, 3, Prefs.AUTO, "日常镜像、照片和视频，推荐使用"),
    FAST("高帧率", "1920x1080", 60, 2, Prefs.AUTO, "快速运动画面，建议使用有线网络")
}

// Persist only the choice. Manual settings, including calibration and fixed audio
// buffering, remain intact even across multiple switches and process restarts.
internal enum class MirrorPreset(
    val id: String, val label: String, val quality: Quality, val protect: Boolean, val automatic: Boolean
) {
    MOVIE("movie", "电影", Quality.DAILY, true, true),
    OFFICE("office", "办公", Quality.DAILY, true, false),
    GAME("game", "游戏", Quality.FAST, false, false);

    companion object {
        fun from(id: String) = entries.firstOrNull { it.id == id }
    }
}

internal val SharedPreferences.mirrorPreset get() = MirrorPreset.from(this[Prefs.MIRROR_PRESET])

internal data class MirrorSettings(
    val size: String, val fps: Int, val codec: String, val protect: Boolean, val automatic: Boolean
)

// The one-use compatibility trial overrides only video negotiation. As before,
// reported audio delay and the current session's manual offset are independent.
internal fun SharedPreferences.mirrorSettings(compatibility: Boolean = false): MirrorSettings {
    val preset = mirrorPreset
    val quality = if (compatibility) Quality.STEADY else preset?.quality
    return MirrorSettings(
        quality?.size ?: this[Prefs.RESOLUTION],
        quality?.fps ?: this[Prefs.MAX_FPS],
        quality?.codec ?: this[Prefs.H265],
        preset?.protect ?: this[Prefs.MIRROR_PROTECT],
        !compatibility && (preset?.automatic ?: this[Prefs.AUTO_QUALITY])
    )
}
