// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.Folder
import io.github.jqssun.airplay.library.MacWake
import io.github.jqssun.airplay.library.MacWakeResult.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MacWakeTest {
    private val folder = Folder.parse("192.168.1.23", "家庭视频")
    private var saved = listOf(folder)
    private var allowed = true
    private val attempts = mutableListOf<Int>()
    private val pauses = mutableListOf<Long>()
    private val sockets = mutableListOf<Socket>()

    // No real traffic. Any protocol exchange, other target or unbounded connect fails the test.
    private suspend fun wake(
        pause: suspend () -> Unit = {}, onClose: () -> Unit = {}, connect: () -> Unit
    ) = MacWake.waitForShare(folder, { saved }, { allowed }, { attempts.add(it) }, socket = {
        object : Socket(Proxy.NO_PROXY) {
            override fun connect(endpoint: SocketAddress, timeout: Int) {
                val target = endpoint as InetSocketAddress
                assertEquals(folder.host, target.address.hostAddress)
                assertEquals(445, target.port)
                assertEquals(1_500, timeout)
                connect()
            }
            override fun getInputStream(): Nothing = error("Unexpected read")
            override fun getOutputStream(): Nothing = error("Unexpected write")
            override fun close() {
                super.close()
                onClose()
            }
        }.also { sockets.add(it) }
    }, pause = {
        assertTrue(sockets.last().isClosed)
        pauses.add(it)
        pause()
    })

    @Test fun respondsOnTheSecondAttemptWithoutSendingCredentials() = runBlocking {
        val result = wake { if (sockets.size == 1) throw SocketTimeoutException() }
        assertEquals(RESPONDED, result)
        assertEquals(listOf(1, 2), attempts)
        assertEquals(listOf(2_000L), pauses)
        assertTrue(sockets.all { it.isClosed })
    }

    @Test fun loopbackServerReceivesNoApplicationBytes() = runBlocking {
        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        ServerSocket(0, 1, loopback).use { server ->
            server.soTimeout = 2_000
            val result = MacWake.waitForShare(folder, { saved }, { true }, { attempts.add(it) }, socket = {
                object : Socket(Proxy.NO_PROXY) {
                    override fun connect(endpoint: SocketAddress, timeout: Int) {
                        super.connect(server.localSocketAddress, timeout)
                    }
                }
            }, pause = { fail("Unexpected retry") })
            assertEquals(RESPONDED, result)
            assertEquals(listOf(1), attempts)
            server.accept().use { peer ->
                peer.soTimeout = 2_000
                assertEquals(-1, peer.getInputStream().read())
            }
        }
    }

    @Test fun repeatedTimeoutsStopAfterFourAttemptsWithoutAFinalDelay() = runBlocking {
        assertEquals(TIMEOUT, wake { throw SocketTimeoutException() })
        assertEquals(listOf(1, 2, 3, 4), attempts)
        assertEquals(listOf(2_000L, 2_000L, 2_000L), pauses)
        assertEquals(4, sockets.size)
        assertTrue(sockets.all { it.isClosed })
    }

    @Test fun onlyTheExactFavoriteWithPermissionCanStart() = runBlocking {
        saved = listOf(folder.child("其他"))
        assertEquals(NOT_SAVED, wake { fail() })
        saved = listOf(folder)
        allowed = false
        assertEquals(NO_PERMISSION, wake { fail() })
        assertTrue(attempts.isEmpty())
        assertTrue(sockets.isEmpty())
    }

    @Test fun removedFavoriteOrRevokedPermissionStopsFurtherConnections() = runBlocking {
        assertEquals(NOT_SAVED, wake(pause = { saved = emptyList() }) { throw SocketTimeoutException() })
        saved = listOf(folder)
        assertEquals(NO_PERMISSION, wake(pause = { allowed = false }) { throw SocketTimeoutException() })
        allowed = true
        assertEquals(NO_PERMISSION, wake { throw SecurityException() })
        assertEquals(listOf(1, 1, 1), attempts)
        assertEquals(3, sockets.size)
        assertTrue(sockets.all { it.isClosed })
    }

    @Test fun cancelWhileWaitingNeverOpensAnotherSocket() = runBlocking {
        val waiting = CompletableDeferred<Unit>()
        val pending = launch {
            wake(pause = { waiting.complete(Unit); awaitCancellation() }) { throw SocketTimeoutException() }
            fail("Cancellation must propagate")
        }
        waiting.await()
        pending.cancelAndJoin()
        assertTrue(sockets.single().isClosed)
        assertEquals(listOf(1), attempts)
    }

    @Test fun cancelClosesTheInFlightSocketAndSuppressesALateSuccess() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val closed = CountDownLatch(1)
        val pending = launch {
            wake(onClose = { closed.countDown() }) {
                started.complete(Unit)
                assertTrue(closed.await(30, TimeUnit.SECONDS))
            }
            fail("A cancelled attempt must not report success")
        }
        started.await()
        pending.cancelAndJoin()
        assertTrue(sockets.single().isClosed)
        assertEquals(listOf(1), attempts)
        assertTrue(pauses.isEmpty())
    }
}
