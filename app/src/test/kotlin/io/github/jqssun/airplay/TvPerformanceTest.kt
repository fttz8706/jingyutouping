// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.renderer.MAX_MEDIA_MS
import io.github.jqssun.airplay.renderer.TvMemory
import io.github.jqssun.airplay.renderer.boundedPositionMs
import io.github.jqssun.airplay.service.ReceiverStartup
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class TvPerformanceTest {
    @Test fun videoEndsAtTheKnownDurationAndRewindsFromThere() {
        // The API 24 software decoder reported 25 seconds for the 20-second test clip.
        assertEquals(20_000L, boundedPositionMs(25_000, 20_000))
        assertEquals(20_000L, boundedPositionMs(19_976, 20_000, ended = true))
        assertEquals(10_000L, boundedPositionMs(25_000, 20_000, ended = true, offsetMs = -10_000))
        assertEquals(5_000L, boundedPositionMs(25_000, 20_000, offsetMs = -15_000))
        assertEquals(0L, boundedPositionMs(2_000, 5_000, offsetMs = -10_000))
        assertEquals(19_900L, boundedPositionMs(19_900, 20_000))
        assertEquals(20_000L, boundedPositionMs(19_900, 20_000, offsetMs = 10_000))
    }

    @Test fun anUnknownDurationRetainsElapsedTimeAndRejectsOverflow() {
        for (duration in listOf(0L, -1L, Long.MIN_VALUE + 1)) {
            assertEquals(25_000L, boundedPositionMs(25_000, duration))
            assertEquals(25_000L, boundedPositionMs(25_000, duration, ended = true))
            assertEquals(35_000L, boundedPositionMs(25_000, duration, offsetMs = 10_000))
            assertEquals(0L, boundedPositionMs(Long.MIN_VALUE, duration))
            assertEquals(0L, boundedPositionMs(Long.MAX_VALUE, duration, offsetMs = Long.MIN_VALUE))
            assertEquals(MAX_MEDIA_MS, boundedPositionMs(1_000, duration, offsetMs = Long.MAX_VALUE))
        }
    }

    @Test fun compressedBufferTargetsRespectSmallHeapsAndLocalFiles() {
        val mib = 1024 * 1024
        fun target(heap: Long, low: Boolean = false, local: Boolean = false) =
            TvMemory(heap * mib, low).targetBytes(local)
        assertEquals(6 * mib, target(48))
        assertEquals(8 * mib, target(64, local = true))
        assertEquals(12 * mib, target(128))
        assertEquals(12 * mib, target(512, low = true))
        assertEquals(24 * mib, target(192))
        assertEquals(32 * mib, target(512))
        assertEquals(12 * mib, target(512, local = true))
        for (heap in 48L..1024L) {
            val tv = TvMemory(heap * mib, false)
            assertTrue(tv.targetBytes(true) <= tv.targetBytes(false))
            assertTrue(tv.targetBytes(false) <= heap * mib / 8)
        }
    }

    @Test fun cancelledColdStartReleasesLateHandleBeforeStartingReplacement() = runBlocking {
        val startup = ReceiverStartup()
        val launched = CompletableDeferred<Unit>()
        val unblock = CountDownLatch(1)
        val calls = Collections.synchronizedList(mutableListOf<String>())
        val main = Thread.currentThread()
        val old = launch {
            startup.acquire(
                prepare = {
                    assertNotSame(main, Thread.currentThread())
                    calls.add("old start")
                    launched.complete(Unit)
                    // A native call is blocking and cannot check cancellation while running.
                    check(unblock.await(30, TimeUnit.SECONDS))
                    41
                },
                stillWanted = { fail("cancelled acquisition must not be committed"); true },
                discard = {
                    assertNotSame(main, Thread.currentThread())
                    calls.add("release $it")
                }
            )
        }
        withTimeout(30_000) { launched.await() }
        old.cancel()
        val replacement = async(start = CoroutineStart.UNDISPATCHED) {
            startup.acquire(
                prepare = { calls.add("new start"); 42 },
                stillWanted = { assertSame(main, Thread.currentThread()); true },
                discard = { fail("replacement lost") }
            )
        }
        assertFalse(replacement.isCompleted)
        unblock.countDown()
        assertEquals(42, withTimeout(30_000) { replacement.await() })
        old.join()
        assertEquals(listOf("old start", "release 41", "new start"), calls)
    }

    @Test fun lateSettingsChangesAndFailedPreparationDoNotPoisonNextStart() = runBlocking {
        val startup = ReceiverStartup()
        val releases = AtomicInteger()
        repeat(100) { id ->
            val valid = id % 2 == 0
            val acquired = startup.acquire({ id }, { valid }) {
                assertEquals(id, it)
                releases.incrementAndGet()
            }
            assertEquals(if (valid) id else null, acquired)
        }
        assertEquals(50, releases.get())
        val error = runCatching {
            startup.acquire<Int>({ throw IllegalArgumentException() }, { true }) { fail() }
        }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        val stale = runCatching {
            startup.acquire({ 52 }, { error("cannot validate") }) { releases.incrementAndGet() }
        }.exceptionOrNull()
        assertTrue(stale is IllegalStateException)
        assertEquals(51, releases.get())
        assertEquals(54, startup.acquire({ 54 }, { true }) { fail() })
    }
}
