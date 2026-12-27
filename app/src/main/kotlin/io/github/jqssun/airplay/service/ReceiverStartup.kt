// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.service

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Only one worker may initialize a receiver identity at a time, even across Service recreation.
 * A blocking vendor call may finish after cancellation. Keep ownership here until its result
 * has returned to the caller's thread and the latest settings have been checked.
 */
internal class ReceiverStartup(private val worker: CoroutineDispatcher = Dispatchers.IO) {
    private val gate = Mutex()

    suspend fun <T : Any> acquire(
        prepare: suspend () -> T,
        stillWanted: () -> Boolean,
        discard: (T) -> Unit
    ): T? = gate.withLock {
        var pending: T? = null
        try {
            // Assign inside withContext. Dispatch back to Main is itself cancellable.
            withContext(worker) { pending = prepare() }
            currentCoroutineContext().ensureActive()
            if (stillWanted()) pending.also { pending = null } else null
        } finally {
            pending?.let { stale -> withContext(worker + NonCancellable) { discard(stale) } }
        }
    }
}
