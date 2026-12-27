// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.renderer

import android.graphics.Bitmap
import android.graphics.BitmapFactory

internal inline fun decodeTvImage(sample: Int, compact: Boolean, decode: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
    val options = BitmapFactory.Options().apply {
        inScaled = false
        inSampleSize = sample
        if (compact) inPreferredConfig = Bitmap.Config.RGB_565
    }
    repeat(2) {
        try {
            return decode(options)
        } catch (_: OutOfMemoryError) {
            options.inSampleSize *= 2
            options.inPreferredConfig = Bitmap.Config.RGB_565
        } catch (_: RuntimeException) {
            return null
        }
    }
    return null
}
