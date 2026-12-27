// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import io.github.jqssun.airplay.renderer.decodeTvImage
import io.github.jqssun.airplay.ui.qr
import io.github.jqssun.airplay.ui.qrDisplayEdge
import java.util.Random
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class TvImageTest {
    private fun additionalLinks(): List<String> {
        if (System.getenv("JINGYU_QR_STRESS") != "1") return emptyList()
        val random = Random(8178)
        return List(260) { i ->
            val address = "http://192.168.${random.nextInt(256)}.${1 + random.nextInt(253)}:${49152 + random.nextInt(15830)}"
            when {
                i >= 180 -> "$address#${100000 + random.nextInt(900000)}"
                i % 4 == 0 -> address
                i % 4 == 1 -> "$address/#${123456 + random.nextInt(815678)}"
                else -> "$address/#${UUID(random.nextLong(), random.nextLong())}"
            }
        }
    }

    @Test fun smallerPairingCodesStillScanAtTvDisplaySizes() {
        val fixed = listOf("http://192.168.1.5:8080",
            "http://192.168.101.202:59123/#123456",
            "http://192.168.101.202:59123/#42cd0502-7747-4573-8320-4d0b4a98ba0e",
            // Regression cases where the default mask misleads the finder at TV sizes.
            "http://192.168.119.169:50454/#699704",
            "http://192.168.120.144:61242/#b418483d-802f-43d2-a8e3-80ca6d2f63af",
            "http://192.168.79.11:51317#882452",
            "http://192.168.224.5:59366")
        val links = fixed + additionalLinks()
        val sizes = listOf(143, 154, 162, 214, 232, 244, 428, 490, 732, 928)
        for ((index, link) in links.withIndex()) {
            val bitmap = qr(link)
            assertEquals(Bitmap.Config.RGB_565, bitmap.config)
            assertTrue(bitmap.byteCount < 96 * 1024)
            assertEquals(bitmap.width, bitmap.height)
            val edge = bitmap.width
            val raw = IntArray(edge * edge)
            bitmap.getPixels(raw, 0, edge, 0, 0, edge, edge)
            // 640-pixel-wide through 4K layouts. Include the extra white border around the modules.
            for (size in sizes) {
                val drawn = qrDisplayEdge(edge, size)
                val margin = (size - drawn) / 2
                assertTrue(drawn in 1..size)
                assertEquals(0, drawn % (edge / 4))
                val pixels = IntArray(size * size) { -1 }
                for (y in 0 until drawn) {
                    val source = y * edge / drawn * edge
                    val offset = (y + margin) * size + margin
                    if (y > 0 && source == (y - 1) * edge / drawn * edge) {
                        pixels.copyInto(pixels, offset, offset - size, offset - size + drawn)
                    } else {
                        for (x in 0 until drawn) pixels[offset + x] = raw[source + x * edge / drawn]
                    }
                }
                val image = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(size, size, pixels)))
                try {
                    assertEquals(link, QRCodeReader().decode(image).text)
                } catch (failure: com.google.zxing.ReaderException) {
                    throw AssertionError("TV QR sample $index at $size px", failure)
                }
            }
            if (index < fixed.size) println("TV QR length=${link.length} pixels=${edge}x$edge bitmapBytes=${bitmap.byteCount}")
            bitmap.recycle()
        }
        println("TV QR decoded ${links.size} links at ${sizes.size} sizes")
    }

    @Test fun imagePressureRetriesOnlyOnceAndCorruptDataIsRecoverable() {
        var attempts = 0
        val result = decodeTvImage(2, false) { options ->
            if (attempts++ == 0) throw OutOfMemoryError("simulate")
            assertEquals(4, options.inSampleSize)
            assertEquals(Bitmap.Config.RGB_565, options.inPreferredConfig)
            Bitmap.createBitmap(10, 10, Bitmap.Config.RGB_565)
        }
        assertEquals(2, attempts)
        assertNotNull(result)
        attempts = 0
        assertNull(decodeTvImage(1, true) {
            assertEquals(Bitmap.Config.RGB_565, it.inPreferredConfig)
            attempts++
            throw OutOfMemoryError("simulate")
        })
        assertEquals(2, attempts)
        assertNull(decodeTvImage(1, false) { throw IllegalArgumentException("unsupported") })
        val data = byteArrayOf(0x12, 0x34)
        assertNull(decodeTvImage(1, true) { BitmapFactory.decodeByteArray(data, 0, data.size, it) })
    }
}
