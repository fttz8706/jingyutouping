package io.github.jqssun.airplay

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMB2MessageCommandCode.SMB2_READ
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.connection.Connection
import io.github.jqssun.airplay.library.*
import java.io.File
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class MovieRecoveryTest {
    private val timeout = connectionFailure(SocketTimeoutException())

    @Test fun reportedStatusOverridesTransportAndUnknownErrorsStayTerminal() {
        assertTrue(timeout.retryable)
        assertTrue(connectionFailure(RuntimeException(SocketException("disconnected"))).retryable)
        assertFalse(connectionFailure(IllegalStateException("unknown")).retryable)
        fun failure(status: NtStatus) = connectionFailure(
            SMBApiException(status.value, SMB2_READ, SocketTimeoutException()))
        assertTrue(failure(NtStatus.STATUS_CONNECTION_RESET).retryable)
        assertEquals(LibraryAction.RETRY, timeout.action)
        assertEquals(LibraryAction.LOGIN, failure(NtStatus.STATUS_LOGON_FAILURE).action)
        assertEquals(LibraryAction.LOGIN, failure(NtStatus.STATUS_PASSWORD_EXPIRED).action)
        assertEquals(LibraryAction.REFRESH, failure(NtStatus.STATUS_OBJECT_NAME_NOT_FOUND).action)
        for (status in listOf(NtStatus.STATUS_ACCESS_DENIED, NtStatus.STATUS_LOGON_FAILURE,
            NtStatus.STATUS_BAD_NETWORK_NAME, NtStatus.STATUS_OBJECT_NAME_NOT_FOUND,
            NtStatus.STATUS_PASSWORD_EXPIRED)) {
            assertFalse(failure(status).retryable)
        }
        assertFalse(connectionFailure(LibraryFailure("文件已变更")).retryable)
    }

    @Test fun budgetIsSharedAcrossSeeksAndOnlyContinuousPlaybackRestoresIt() {
        val waits = mutableListOf<Long>()
        val budget = MovieRecovery { _, ms -> waits.add(ms) }
        budget.retry(timeout)
        assertEquals(1, budget.pending)
        budget.playing(0, true)
        budget.playing(90000, true)
        budget.received()
        budget.playing(90001, true)
        budget.playing(120000, true)
        budget.playing(120001, false)
        budget.playing(900000, true)
        budget.endRequest()
        budget.retry(timeout)
        budget.received()
        assertEquals(2, budget.restored)
        assertThrows(LibraryFailure::class.java) { budget.retry(timeout) }
        budget.playing(900001, true)
        budget.playing(930001, true)
        budget.retry(timeout)
        assertEquals(listOf(1500L,4000L,1500L), waits)
        assertEquals(1, budget.pending)
    }

    @Test fun cancellationWakesSleepingReaderAndStopsNewAttempts() {
        val started = CountDownLatch(1)
        val interrupted = CountDownLatch(1)
        val budget = MovieRecovery { stop, ms ->
            started.countDown()
            stop.await(ms, TimeUnit.MILLISECONDS)
        }
        val worker = thread {
            try { budget.retry(timeout) }
            catch (_: InterruptedIOException) { interrupted.countDown() }
        }
        try {
            assertTrue(started.await(2, TimeUnit.SECONDS))
            budget.cancel()
            assertTrue(interrupted.await(1, TimeUnit.SECONDS))
            assertEquals(0, budget.pending)
            assertThrows(InterruptedIOException::class.java) { budget.retry(timeout) }
        } finally {
            budget.cancel()
            worker.join(2500)
        }
    }

    @Test fun startupPauseSeekAndShortWaitsAreExcludedFromStalls() {
        val health = MovieHealth()
        fun sample(now: Long, playing: Boolean = false, waiting: Boolean = false) =
            health.sample(now, playing, waiting)
        sample(0, waiting = true)
        sample(22000, waiting = true)
        sample(23000, playing = true)
        sample(23500, waiting = true)
        sample(24100, playing = true)
        health.adjusted()
        sample(24500, waiting = true)
        sample(29000, waiting = true)
        sample(29500, playing = true)
        sample(30000)
        sample(50000)
        val recovery = MovieRecovery()
        assertEquals(0, health.snapshot(0, recovery).stalls)
        sample(51000, waiting = true)
        sample(52000, waiting = true)
        sample(67000, waiting = true)
        assertEquals(1, health.snapshot(0, recovery).stalls)
        sample(68000, playing = true)
        sample(70000, waiting = true)
        sample(72000, waiting = true)
        assertEquals(2, health.snapshot(0, recovery).stalls)
    }

    @Test fun sustainedSamplingAcrossSixVirtualHoursDoesNotAccumulateFalseStalls() {
        val recovery = MovieRecovery { _,_ -> }
        val health = MovieHealth()
        repeat(216000) { tick ->
            val ms = tick * 100L
            if (tick % 36000 == 0) {
                recovery.retry(timeout)
                recovery.received()
            }
            recovery.playing(ms, true)
            health.sample(ms, playing = true, waiting = false)
        }
        assertEquals(MovieStats(12, 0, 0, 0, 0, 6), health.snapshot(12999, recovery))
    }
}

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MovieSourceRecoveryTest {
    private val request = DataSpec(Uri.parse("jingyu://library/video.mp4"))
    private val offline = connectionFailure(SocketException("disconnected"))

    @Test fun droppedReadThenFailedReopenRetriesExactlyTheUnconsumedBytes() {
        val original = ByteArray(418921) { ((it*31) xor (it ushr 10)).toByte() }
        val waits = mutableListOf<Long>()
        val recovery = MovieRecovery { _, ms -> waits.add(ms) }
        var opens = 0
        var closes = 0
        val offsets = mutableListOf<Long>()
        val source = MovieSource(original.size.toLong(), recovery) {
            val handle = ++opens
            if (handle == 2) throw offline
            object : MediaReader {
                override fun read(at: Long, buffer: ByteArray, count: Int): Int {
                    offsets.add(at)
                    if (handle == 1 && offsets.size == 2) {
                        buffer.fill(0)
                        throw offline
                    }
                    val n = minOf(count, 63217)
                    original.copyInto(buffer, 0, at.toInt(), at.toInt() + n)
                    return n
                }
                override fun close() { closes++ }
            }
        }
        val actual = ByteArray(310001)
        source.open(request.subrange(733, actual.size.toLong()))
        var at = 0
        while (at < actual.size) {
            val n = source.read(actual, at, minOf(actual.size-at, 7919))
            assertTrue(n > 0)
            at += n
        }
        assertEquals(C.RESULT_END_OF_INPUT, source.read(actual, 0, 1))
        source.close()
        source.close()
        assertArrayEquals(original.copyOfRange(733, 733+actual.size), actual)
        assertEquals(offsets[1], offsets[2])
        assertEquals(listOf(1500L, 4000L), waits)
        assertEquals(1, recovery.restored)
        assertEquals(2, closes)
        assertEquals(3, opens)
    }

    @Test fun permanentFailureOnReopenStopsWithoutConsumingReplacement() {
        val recovery = MovieRecovery { _,_ -> }
        var opens = 0
        var closed = 0
        val source = MovieSource(1000, recovery) {
            if (++opens == 2) throw LibraryFailure("文件已变更")
            object : MediaReader {
                override fun read(at: Long, buffer: ByteArray, count: Int): Int = throw offline
                override fun close() { closed++ }
            }
        }
        source.open(request)
        val error = assertThrows(LibraryFailure::class.java) { source.read(ByteArray(64), 0, 64) }
        assertEquals("文件已变更", error.hint)
        source.close()
        assertEquals(2, opens)
        assertEquals(1, closed)
        assertEquals(0, recovery.restored)
        assertEquals(0, recovery.pending)
    }

    @Test fun boundedOpenFailureAndCleanupAcrossRepeatedRangeChanges() {
        val recovery = MovieRecovery { _,_ -> }
        var opens = 0
        var closes = 0
        val source = MovieSource(50000, recovery) {
            if (++opens > 2000) throw offline
            object : MediaReader {
                override fun read(at: Long, buffer: ByteArray, count: Int): Int {
                    buffer[0] = at.toByte()
                    return 1
                }
                override fun close() { closes++ }
            }
        }
        val data = ByteArray(1)
        repeat(2000) { i ->
            val at = (i*4817L) % 50000
            source.open(request.subrange(at, 1))
            assertEquals(1, source.read(data, 0, 1))
            assertEquals(at.toByte(), data[0])
            source.close()
        }
        val error = assertThrows(LibraryFailure::class.java) { source.open(request) }
        source.close()
        assertFalse(error.retryable)
        assertEquals(2003, opens)
        assertEquals(2000, closes)
        assertNull(source.uri)
    }

    @Test fun reconnectAfterClosingRealSmbConnectionReadsWholeFileWithoutGaps() {
        val port = System.getenv("JINGYU_FIXTURE_PORT")?.toIntOrNull()
        assumeTrue("No loopback fixture", port != null)
        val original = File("../docs/JingyuCast-Sync.mp4").readBytes()
        val folder = Folder.parse("192.168.1.1", "Share/家庭录像")
        val connections = AtomicInteger()
        lateinit var current: Connection
        val library = SmbLibrary(requireNotNull(System.getenv("JINGYU_FIXTURE_USER")),
            requireNotNull(System.getenv("JINGYU_FIXTURE_PASSWORD"))) { client,_ ->
            connections.incrementAndGet()
            client.connect("127.0.0.1", port!!).also { current = it }
        }
        library.use {
            val entry = library.browse(folder).items.first()
            val recovery = MovieRecovery()
            val source = MovieSource(entry.size, recovery) { library.reader(folder, entry) }
            try {
                source.open(request)
                val actual = ByteArray(original.size)
                var offset = source.read(actual, 0, 16384)
                assertTrue(offset > 0)
                current.close(true)
                while (offset < actual.size) {
                    val n = source.read(actual, offset, minOf(actual.size-offset, 16384))
                    assertTrue(n > 0)
                    offset += n
                }
                assertArrayEquals(original, actual)
                assertEquals(3, connections.get()) // listing, first reader, replacement reader
                assertEquals(1, recovery.restored)
            } finally { source.close() }
        }
    }
}
