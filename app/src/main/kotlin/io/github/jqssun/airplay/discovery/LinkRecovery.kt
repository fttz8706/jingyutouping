// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.discovery

/**
 * Main-thread coordinator for late DHCP after wake. Re-evaluate the current network
 * instead of trusting queued callback parameters from the previous network.
 */
class LinkRecovery(
    private val address: () -> String?,
    private val schedule: (Long, () -> Unit) -> (() -> Unit),
    private val publish: (Boolean) -> Unit
) {
    private var link: String? = null
    private var released = false
    private var generation = 0L
    private var retry = 0
    private var forced = false
    private var cancel: (() -> Unit)? = null

    fun start() = checkLink()

    fun changed(force: Boolean = false) {
        if (released) return
        forced = forced || force
        // An event shortens a pending retry. A burst of events must not starve the check.
        if (cancel != null && retry == 0) return
        retry = 0
        later(900L)
    }

    fun lost(network: String) {
        if (released || link?.startsWith("$network/") != true) return
        link = null
        publish(false)
        changed()
    }

    private fun later(ms: Long) {
        cancel?.invoke()
        val owner = ++generation
        cancel = schedule(ms) {
            if (!released && generation == owner) {
                cancel = null
                checkLink()
            }
        }
    }

    private fun checkLink() {
        if (released) return
        val next = address()
        val refresh = forced || link != next
        forced = false
        link = next
        if (refresh) publish(next != null)
        if (next == null) {
            val seconds = (1 shl retry).coerceAtMost(30)
            retry = (retry + 1).coerceAtMost(5)
            later(seconds * 1000L)
        } else retry = 0
    }

    fun release() {
        released = true
        cancel?.invoke()
        cancel = null
        link = null
    }
}
