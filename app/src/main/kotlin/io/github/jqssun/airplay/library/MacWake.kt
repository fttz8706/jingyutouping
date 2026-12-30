// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import kotlinx.coroutines.*
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket

internal enum class MacWakeResult { RESPONDED, TIMEOUT, NOT_SAVED, NO_PERMISSION }

/** A response only means TCP accepted a connection. The user still chooses whether to log in. */
internal object MacWake {
    const val ATTEMPTS = 4
    private const val CONNECT_MS = 1_500
    private const val RETRY_MS = 2_000L
    private const val BUDGET_MS = ATTEMPTS * CONNECT_MS + (ATTEMPTS - 1) * RETRY_MS

    suspend fun tryWake(
        folder: Folder, favorites: () -> List<Folder>, hasPermission: () -> Boolean, onAttempt: (Int) -> Unit
    ): MacWakeResult = waitForShare(folder, favorites, hasPermission, onAttempt,
        socket = { Socket(Proxy.NO_PROXY) }, pause = { delay(it) })

    internal suspend fun waitForShare(
        folder: Folder, favorites: () -> List<Folder>, hasPermission: () -> Boolean, onAttempt: (Int) -> Unit,
        socket: () -> Socket, pause: suspend (Long) -> Unit
    ): MacWakeResult = withTimeoutOrNull(BUDGET_MS) {
        // Folder already requires a private, canonical IPv4 address. Never involve DNS.
        val bytes = folder.host.split('.').map { it.toInt().toByte() }.toByteArray()
        val address = InetSocketAddress(InetAddress.getByAddress(bytes), 445)
        for (attempt in 1..ATTEMPTS) {
            currentCoroutineContext().ensureActive()
            if (folder !in favorites()) return@withTimeoutOrNull MacWakeResult.NOT_SAVED
            if (!hasPermission()) return@withTimeoutOrNull MacWakeResult.NO_PERMISSION
            onAttempt(attempt)
            try {
                connect(address, socket)
                return@withTimeoutOrNull MacWakeResult.RESPONDED
            } catch (_: SecurityException) {
                return@withTimeoutOrNull MacWakeResult.NO_PERMISSION
            } catch (_: IOException) {
                currentCoroutineContext().ensureActive()
                if (attempt < ATTEMPTS) pause(RETRY_MS)
            }
        }
        MacWakeResult.TIMEOUT
    } ?: MacWakeResult.TIMEOUT

    private suspend fun connect(address: InetSocketAddress, socket: () -> Socket) = withContext(Dispatchers.IO) {
        socket().use { client ->
            // Cancelling the coroutine must also interrupt a blocking Socket.connect.
            suspendCancellableCoroutine<Unit> { pending ->
                pending.invokeOnCancellation {
                    try { client.close() } catch (_: IOException) {}
                }
                if (pending.isActive) {
                    pending.resumeWith(runCatching { client.connect(address, CONNECT_MS) })
                }
            }
        }
    }
}
