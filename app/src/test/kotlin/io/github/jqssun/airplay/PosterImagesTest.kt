// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.Entry
import io.github.jqssun.airplay.library.LibraryFailure
import io.github.jqssun.airplay.library.POSTER_MAX_BYTES
import io.github.jqssun.airplay.ui.PosterImages
import io.github.jqssun.airplay.ui.decodePoster
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PosterImagesTest {
    private val example = File("../docs/album-mobile.png")
    private val image = Entry("旅行.png", false, example.length(), 1)

    @Test fun thumbnailsAreSampledBeforeDisplayAndCorruptFilesHaveNoBitmap() {
        val png = example.readBytes()
        for (compact in listOf(false, true)) {
            val thumb = checkNotNull(decodePoster(png, compact))
            assertTrue(thumb.width in 1..thumb.height)
            assertTrue(thumb.height <= if (compact) 256 else 384)
            assertTrue(thumb.allocationByteCount <= 384 * 384 * 4)
        }
        assertNull(decodePoster(png.copyOf(16), false))
        assertNull(decodePoster(png.copyOf(POSTER_MAX_BYTES + 1), false))
        assertNull(decodePoster("not an image".toByteArray(), true))
    }

    @Test fun cacheIsScopedToTheDirectoryAndUsesFileMetadata() = runBlocking {
        val png = example.readBytes()
        var reads = 0
        fun directory() = PosterImages(false, { false }) { reads++; png }
        val first = directory()
        val bitmap = checkNotNull(first.load(image))
        assertSame(bitmap, first.load(image.copy()))
        assertEquals(1, reads)
        assertNotSame(bitmap, first.load(image.copy(modified = 2)))
        assertNotSame(bitmap, directory().load(image))
        assertEquals(3, reads)
    }

    @Test fun memoryPressureDropsTheCacheAndAvoidsNetworkReads() = runBlocking {
        val png = example.readBytes()
        var low = false
        var reads = 0
        val images = PosterImages(true, { low }) { reads++; png }
        val original = checkNotNull(images.load(image))
        low = true
        assertNull(images.load(image))
        assertNull(images.load(image.copy(name = "新片.png")))
        assertEquals(1, reads)
        low = false
        assertNotSame(original, images.load(image))
        assertEquals(2, reads)
    }

    @Test fun offlineAndOutOfMemoryFailuresDoNotPoisonTheNextCard() = runBlocking {
        val images = PosterImages(false, { false }) {
            when (it.modified) {
                1L -> throw LibraryFailure("offline")
                2L -> throw OutOfMemoryError()
                else -> example.readBytes()
            }
        }
        assertNull(images.load(image))
        assertNull(images.load(image.copy(modified = 2)))
        assertNotNull(images.load(image.copy(modified = 3)))
    }

    @Test fun rapidScrollCancelsQueuedAndInFlightReadsAcrossDirectories() = runBlocking {
        val started = CountDownLatch(2)
        val release = CountDownLatch(1)
        val reads = AtomicInteger()
        val jobs = List(12) { i ->
            val directory = PosterImages(false, { false }) {
                reads.incrementAndGet()
                started.countDown()
                release.await(60, TimeUnit.SECONDS)
                null
            }
            launch(start = CoroutineStart.UNDISPATCHED) { directory.load(image.copy(modified = i.toLong())) }
        }
        try {
            assertTrue(started.await(30, TimeUnit.SECONDS))
            assertEquals(2, reads.get())
            jobs.asReversed().forEach { it.cancel() }
        } finally { release.countDown() }
        jobs.joinAll()
        assertTrue(jobs.all { it.isCancelled })
        assertEquals(2, reads.get())
        assertNotNull(PosterImages(false, { false }) { example.readBytes() }.load(image))
    }
}
