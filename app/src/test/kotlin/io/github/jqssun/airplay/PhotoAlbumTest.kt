package io.github.jqssun.airplay

import io.github.jqssun.airplay.photo.PhotoAlbum
import io.github.jqssun.airplay.photo.PhotoAlbum.Upload
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class PhotoAlbumTest {
    private val album = PhotoAlbum(1024, Random(48))
    private val current get() = album.slide.value

    private fun add(n: Int) {
        repeat(n) { assertEquals(Upload.ADDED, album.append(byteArrayOf(it.toByte()), current.generation)) }
    }

    @Test fun intervalsPauseAndRemovalInvalidateScheduledChanges() {
        add(1)
        assertFalse(album.change("play"))
        add(2)
        assertEquals(5, current.seconds)
        album.change("play")
        for (seconds in listOf(3, 10, 5)) {
            val old = current.schedule
            album.change("interval$seconds")
            assertEquals(seconds, current.seconds)
            album.tick(old)
            assertEquals(0, current.index)
        }
        assertFalse(album.change("interval1"))
        val due = current.schedule
        // Uploading while playing must not keep delaying the timer.
        add(1)
        album.tick(due)
        album.tick(due)
        assertEquals(1, current.index)
        val old = current.schedule
        album.change("pause")
        album.tick(old)
        assertFalse(current.auto)
        assertEquals(1, current.index)
        album.change("play")
        val pending = current.schedule
        album.change("remove", current.photoId)
        album.tick(pending)
        assertEquals(1, current.index)
        assertFalse(current.auto)
    }

    @Test fun singlePassStopsAtLastAndRestartsFromFirst() {
        add(3)
        album.change("once")
        album.change("play")
        album.tick(current.schedule)
        assertTrue(current.auto)
        album.tick(current.schedule)
        assertFalse(current.auto)
        assertEquals(2, current.index)
        album.tick(current.schedule)
        assertEquals(2, current.index)
        album.change("toggle")
        assertEquals(0, current.index)
        assertTrue(current.auto)
        album.change("loop")
        repeat(3) { album.tick(current.schedule) }
        assertTrue(current.auto)
        assertEquals(0, current.index)
    }

    @Test fun randomOrderCoversEveryPhotoBeforeRepeatingAndAvoidsBoundaryDuplicates() {
        add(8)
        album.change("next")
        val start = current.photoId
        album.change("random")
        assertEquals(start, current.photoId)
        album.change("play")
        var previous = -1L
        repeat(250) {
            val seen = mutableSetOf<Long>()
            repeat(8) {
                assertNotEquals(previous, current.photoId)
                assertTrue(seen.add(current.photoId))
                previous = current.photoId
                album.tick(current.schedule)
            }
            assertEquals((1L..8L).toSet(), seen)
        }
        val visible = current.photoId
        album.change("ordered")
        assertEquals(visible, current.photoId)
        assertEquals(visible.toInt() - 1, current.index)
    }

    @Test fun addingToShuffledRoundKeepsAlreadyPlayedPrefix() {
        add(5)
        album.change("random")
        album.change("play")
        val seen = mutableSetOf(current.photoId)
        album.tick(current.schedule)
        val before = current.photoId
        add(3)
        assertEquals(before, current.photoId)
        repeat(7) {
            assertTrue(seen.add(current.photoId))
            album.tick(current.schedule)
        }
        assertEquals(8, seen.size)
    }

    @Test fun rotationBelongsToImageAndNeverCopiesEncodedData() {
        add(3)
        val first = current
        album.change("play")
        album.change("rotate", first.photoId)
        assertFalse(current.auto)
        assertEquals(90, current.rotation)
        album.change("next")
        assertEquals(0, current.rotation)
        assertFalse(album.change("rotate", first.photoId))
        assertFalse(album.change("remove", first.photoId))
        album.change("prev")
        assertEquals(90, current.rotation)
        repeat(3) { album.change("rotate", first.photoId) }
        assertEquals(0, current.rotation)
        assertSame(first.jpeg, current.jpeg)
        assertEquals(first.usedBytes, current.usedBytes)
    }

    @Test fun removingLastOrClearingInvalidatesPriorBatchesAndFreesEveryByte() {
        assertEquals(Upload.ADDED, album.append(ByteArray(1023), 0))
        assertEquals(Upload.FULL, album.append(ByteArray(2), 0))
        val old = current
        add(1)
        assertFalse(album.change("clear", revision = old.revision))
        assertEquals(1024, current.usedBytes)
        album.change("remove", old.photoId)
        assertEquals(1, current.usedBytes)
        album.change("remove", current.photoId)
        assertEquals(0, current.usedBytes)
        assertNull(current.jpeg)
        assertEquals(Upload.STALE, album.append(ByteArray(5), 0))
        add(1)
        val fresh = current
        assertNotEquals(old.photoId, fresh.photoId)
        album.change("clear", revision = fresh.revision)
        assertEquals(Upload.STALE, album.append(ByteArray(5), fresh.generation))
        assertFalse(album.change("remove", fresh.photoId))
        assertEquals(0, current.count)
    }

    @Test fun fortyPhotoCapSurvivesRepeatedDeleteAndReplace() {
        add(40)
        repeat(400) {
            assertEquals(Upload.FULL, album.append(byteArrayOf(42), current.generation))
            album.change("prev")
            album.change("remove", current.photoId)
            assertEquals(38, current.index)
            add(1)
            assertEquals(40, current.usedBytes)
            album.change("next")
        }
    }
}
