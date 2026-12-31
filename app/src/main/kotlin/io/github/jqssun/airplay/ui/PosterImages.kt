// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.app.ActivityManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import io.github.jqssun.airplay.hasLocalNetwork
import io.github.jqssun.airplay.library.Entry
import io.github.jqssun.airplay.library.Folder
import io.github.jqssun.airplay.library.POSTER_MAX_BYTES
import io.github.jqssun.airplay.library.SmbLibrary
import io.github.jqssun.airplay.renderer.TvMemory
import io.github.jqssun.airplay.renderer.decodeTvImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

// Limit outstanding SMB operations across directory changes, even if an old read is still blocking.
private val posterReads = Semaphore(2)

internal fun decodePoster(bytes: ByteArray, compact: Boolean): Bitmap? {
    if (bytes.isEmpty() || bytes.size > POSTER_MAX_BYTES) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outMimeType !in setOf("image/jpeg", "image/png", "image/webp") ||
        bounds.outWidth !in 1..8192 || bounds.outHeight !in 1..8192 ||
        bounds.outWidth.toLong() * bounds.outHeight > 20_000_000L) return null
    val edge = if (compact) 256 else 384
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) > edge * sample) sample *= 2
    return decodeTvImage(sample, compact) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
}

/** One cache per open grid. Only decoded thumbnails are retained, never files or credentials. */
internal class PosterImages(
    private val compact: Boolean,
    private val lowMemory: () -> Boolean,
    private val read: (Entry) -> ByteArray?
) {
    private val images = object : LruCache<Entry, Bitmap>((if (compact) 1 else 4) * 1024 * 1024) {
        override fun sizeOf(key: Entry, value: Bitmap) = value.allocationByteCount
    }

    suspend fun load(file: Entry): Bitmap? = posterReads.withPermit {
        withContext(Dispatchers.IO) {
            try {
                if (lowMemory()) {
                    images.evictAll()
                    return@withContext null
                }
                images.get(file)?.let { return@withContext it }
                val bytes = runInterruptible { read(file) } ?: return@withContext null
                currentCoroutineContext().ensureActive()
                val bitmap = decodePoster(bytes, compact) ?: return@withContext null
                currentCoroutineContext().ensureActive()
                images.put(file, bitmap)
                bitmap
            } catch (e: CancellationException) {
                throw e
            } catch (_: OutOfMemoryError) {
                images.evictAll()
                null
            } catch (_: Exception) {
                // A disconnected share or a damaged image must not make the directory unusable.
                null
            }
        }
    }
}

@Composable
internal fun rememberPosterImages(session: SmbLibrary?, folder: Folder): PosterImages? {
    if (session == null) return null
    val context = LocalContext.current.applicationContext
    return remember(session, folder) {
        val manager = context.getSystemService(ActivityManager::class.java)
        PosterImages(TvMemory.read(context).compact, lowMemory = {
            ActivityManager.MemoryInfo().also { manager?.getMemoryInfo(it) }.lowMemory
        }) { file ->
            if (context.hasLocalNetwork()) session.posterBytes(folder, file) else null
        }
    }
}

@Composable
internal fun posterBitmap(images: PosterImages?, file: Entry?): Bitmap? {
    if (images == null || file == null) return null
    // Replace the state itself on reuse. A late result cannot paint the next card, even for one frame.
    var bitmap by remember(images, file) { mutableStateOf<Bitmap?>(null) }
    WhileToolOpen(images, file) { bitmap = images.load(file) }
    return bitmap
}
