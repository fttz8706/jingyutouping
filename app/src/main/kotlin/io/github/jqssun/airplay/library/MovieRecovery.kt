// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * One budget for the movie, shared by all Media3 byte ranges and seeks. Waiting takes
 * place only on the loader thread. Releasing a movie wakes it even before player.release().
 */
internal class MovieRecovery(
    private val waitFor: (CountDownLatch, Long) -> Unit = { stop, ms -> stop.await(ms, TimeUnit.MILLISECONDS) }
) {
    private val stopped = CountDownLatch(1)
    private var used = 0
    private var stableSince: Long? = null
    @Volatile var pending = 0
        private set
    @Volatile var restored = 0
        private set

    fun checkActive() {
        if (stopped.count == 0L || Thread.currentThread().isInterrupted) throw InterruptedIOException()
    }

    @Synchronized
    fun playing(now: Long, playing: Boolean) {
        if (!playing || pending != 0 || used == 0) {
            stableSince = null
            return
        }
        val start = stableSince ?: now.also { stableSince = it }
        if (now - start >= 30_000) used = 0
    }

    fun retry(error: LibraryFailure) {
        checkActive()
        if (!error.retryable) throw error
        val delay = synchronized(this) {
            if (used >= 2) throw LibraryFailure("已达到自动重连上限，请检查 Mac 和网络后重试")
            stableSince = null
            pending = ++used
            if (used == 1) 1500L else 4000L
        }
        try {
            waitFor(stopped, delay)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException()
        }
        checkActive()
    }

    // Opening a socket alone does not mean that media bytes have resumed.
    @Synchronized
    fun received() {
        if (pending != 0) {
            restored++
            pending = 0
        }
    }

    fun endRequest() { pending = 0 }

    fun cancel() {
        stopped.countDown()
        endRequest()
    }
}
