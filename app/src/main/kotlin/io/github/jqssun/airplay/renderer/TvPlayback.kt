// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.renderer

import android.app.ActivityManager
import android.content.Context
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer

internal const val MAX_MEDIA_MS = Long.MAX_VALUE / 1000L

// A decoder can report a position beyond the last sample, including after STATE_ENDED.
// Apply the offset after bounding the position so that rewind at EOF starts at the end.
// Live and not-yet-prepared items can have an unknown duration; keep their elapsed time.
internal fun boundedPositionMs(
    positionMs: Long, durationMs: Long, ended: Boolean = false, offsetMs: Long = 0L
): Long {
    val limit = if (durationMs > 0L) minOf(durationMs, MAX_MEDIA_MS) else MAX_MEDIA_MS
    val current = if (ended && durationMs > 0L) limit else positionMs.coerceIn(0L, limit)
    return current + offsetMs.coerceIn(-current, limit - current)
}

internal fun Player.tvPositionMs(durationMs: Long = duration, offsetMs: Long = 0L): Long =
    boundedPositionMs(currentPosition, durationMs, playbackState == Player.STATE_ENDED, offsetMs)

/** Compressed media buffers share memory with the TV UI and codecs. This is an allocator
 * target, not a hard cap on the player's total footprint or on a single large video frame. */
internal data class TvMemory(val heapBytes: Long, val lowRam: Boolean) {
    val compact = lowRam || heapBytes <= 128L * MIB

    fun targetBytes(local: Boolean): Int {
        val maxMiB = if (compact || local) 12 else 32
        return (heapBytes / 8).coerceIn(6L * MIB, maxMiB.toLong() * MIB).toInt()
    }

    companion object {
        private const val MIB = 1024 * 1024
        fun read(context: Context): TvMemory {
            val heap = Runtime.getRuntime().maxMemory()
            val low = try {
                context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true
            } catch (_: RuntimeException) { true }
            return TvMemory(heap, low)
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun tvPlayer(context: Context, local: Boolean = false): ExoPlayer {
    val memory = TvMemory.read(context)
    val control = DefaultLoadControl.Builder().apply {
        if (local) setBufferDurationsMs(3_000, 12_000, 750, 1_500)
        else setBufferDurationsMs(10_000, 30_000, 1_500, 3_000)
        setTargetBufferBytes(memory.targetBytes(local))
        setPrioritizeTimeOverSizeThresholds(false)
    }.build()
    // A vendor codec may be listed but fail to initialize. Let Media3 try the next decoder.
    val renderers = DefaultRenderersFactory(context).setEnableDecoderFallback(true)
    return ExoPlayer.Builder(context, renderers).setLoadControl(control).build()
}
