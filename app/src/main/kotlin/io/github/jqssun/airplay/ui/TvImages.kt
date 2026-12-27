// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.ReaderException
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.detector.Detector
import io.github.jqssun.airplay.R
import io.github.jqssun.airplay.renderer.TvMemory
import io.github.jqssun.airplay.renderer.decodeTvImage
import java.lang.ref.WeakReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val QR_SCALE = 4
private const val QR_BORDER = 4

// Some tickets form extra finder-like patterns. Check the sampled grid before committing
// to a mask. All generation runs once per link on a worker, never during recomposition.
private fun BitMatrix.scannable(): Boolean {
    val inner = width - 2 * QR_BORDER
    // Small displays, the source raster and larger TV panels sample different finder rows.
    for (scale in intArrayOf(3, 4, 7)) {
        val pixels = BitMatrix(width * scale)
        for (y in 0 until height) for (x in 0 until width) {
            if (get(x, y)) pixels.setRegion(x * scale, y * scale, scale, scale)
        }
        val sampled = try { Detector(pixels).detect().bits } catch (_: ReaderException) { return false }
        if (sampled.width != inner || sampled.height != inner) return false
        for (y in 0 until inner) for (x in 0 until inner) {
            if (sampled[x, y] != get(x + QR_BORDER, y + QR_BORDER)) return false
        }
    }
    return true
}

private fun pairingPattern(link: String): BitMatrix {
    val hints = mutableMapOf<EncodeHintType, Any>(
        EncodeHintType.MARGIN to QR_BORDER, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.Q)
    val writer = QRCodeWriter()
    fun encode() = writer.encode(link, BarcodeFormat.QR_CODE, 1, 1, hints)
    val preferred = encode()
    if (preferred.scannable()) return preferred
    for (mask in 0..1) {
        hints[EncodeHintType.QR_MASK_PATTERN] = mask
        val alternative = encode()
        if (alternative.scannable()) return alternative
    }
    // A detector heuristic can fail on a valid symbol. Keep ZXing's default in that case.
    return preferred
}

// Four pixels per module, including ZXing's quiet zone. Keep the edges sharp at any TV density
// and reuse a four-line scratch buffer instead of allocating a second full raster.
internal fun qr(link: String): Bitmap {
    val modules = pairingPattern(link)
    val scale = QR_SCALE
    val edge = modules.width * scale
    val row = IntArray(edge * scale)
    val bitmap = Bitmap.createBitmap(edge, edge, Bitmap.Config.RGB_565)
    for (y in 0 until modules.height) {
        for (x in 0 until modules.width) {
            val color = if (modules[x, y]) 0xff08162d.toInt() else -1
            row.fill(color, x * scale, (x + 1) * scale)
        }
        for (line in 1 until scale) row.copyInto(row, line * edge, 0, edge)
        bitmap.setPixels(row, 0, edge, 0, y * scale, edge, scale)
    }
    return bitmap
}

// Fractional module widths can turn the finder patterns into unequal stripes. Use full
// screen pixels per module and put any remainder in the outside white border.
internal fun qrDisplayEdge(bitmapEdge: Int, side: Int): Int {
    val modules = bitmapEdge / QR_SCALE
    return if (side < modules) side else side / modules * modules
}

@Composable
internal fun QrImage(bitmap: Bitmap, label: String, modifier: Modifier) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Canvas(modifier.semantics { contentDescription = label }) {
        val edge = qrDisplayEdge(image.width, size.minDimension.toInt())
        drawRect(Color.White)
        if (edge > 0) drawImage(image,
            dstOffset = IntOffset((size.width.toInt() - edge) / 2, (size.height.toInt() - edge) / 2),
            dstSize = IntSize(edge, edge), filterQuality = FilterQuality.None)
    }
}

// The backdrop is shared across the home and secondary pages. Never keep it alive for the
// duration of a film. A reclaimed image can be recreated on a worker the next time it is shown.
private object BayImage {
    @Volatile private var cached = WeakReference<Bitmap>(null)
    fun current() = cached.get()

    @Synchronized fun load(context: Context): Bitmap? {
        current()?.let { return it }
        val sample = if (TvMemory.read(context).compact) 2 else 1
        return decodeTvImage(sample, false) {
            BitmapFactory.decodeResource(context.resources, R.drawable.bay, it)?.apply { prepareToDraw() }
        }?.also { cached = WeakReference(it) }
    }
}

@Composable
internal fun rememberBay(): Bitmap? {
    val app = LocalContext.current.applicationContext
    return produceState(BayImage.current(), app) {
        if (value == null) value = withContext(Dispatchers.Default) { BayImage.load(app) }
    }.value
}
