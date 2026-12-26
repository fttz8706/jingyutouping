// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.discovery

data class MdnsService(val name: String, val type: String, val port: Int, val txt: Map<String, String>)

const val MIRROR = "_airplay._tcp"
const val MUSIC = "_raop._tcp"

data class Publication(val name: String? = null, val retrySeconds: Int = 0) {
    val label: String get() = when {
        name != null -> "已发布"
        retrySeconds > 0 -> "重试中 · 间隔 ${retrySeconds} 秒"
        else -> "发布中"
    }
}

data class Discovery(val mirror: Publication? = null, val music: Publication? = null) {
    val ready get() = mirror?.name != null && (music == null || music.name != null)
    val summary: String get() = when {
        mirror?.name == null && music?.name != null -> "音乐已发布，镜像正在恢复"
        mirror?.name == null && (mirror?.retrySeconds ?: 0) > 0 -> "设备广播重试中"
        mirror?.name == null -> "正在发布设备名称"
        music != null && music.name == null -> "镜像已发布，音乐正在恢复"
        else -> "已就绪，等待投屏"
    }
}

// All events arrive on the main looper. Each attempt owns its registration and timer.
// A late success or error from a previous network must never update a new attempt.
class Publications(
    private val schedule: (delayMs: Long, task: () -> Unit) -> (() -> Unit),
    private val register: (MdnsService, result: (String?) -> Unit) -> (() -> Unit),
    private val report: (Discovery) -> Unit
) {
    private class Attempt(var status: Publication = Publication()) {
        var cancelTimer: () -> Unit = {}
        var unregister: () -> Unit = {}
        var awaiting = true
        fun close() {
            awaiting = false
            cancelTimer()
            unregister()
            cancelTimer = {}
            unregister = {}
        }
    }

    private val entries = mutableMapOf<String, Attempt>()

    private fun reportCurrent() = report(Discovery(entries[MIRROR]?.status, entries[MUSIC]?.status))

    fun replace(records: List<MdnsService>) {
        val old = entries.values.toList()
        entries.clear()
        old.forEach { it.close() }
        records.forEach { start(it, 0) }
        reportCurrent()
    }

    private fun start(service: MdnsService, failures: Int) {
        val attempt = Attempt()
        entries[service.type] = attempt
        fun complete(name: String?) {
            if (entries[service.type] !== attempt) return
            // The platform can withdraw a successful registration independently of the other one.
            val withdrawn = !attempt.awaiting && attempt.status.name != null && name == null
            if (!attempt.awaiting && !withdrawn) return
            attempt.awaiting = false
            if (!name.isNullOrBlank()) {
                attempt.cancelTimer()
                attempt.status = Publication(name)
            } else {
                attempt.close()
                val backoff = if (withdrawn) 0 else failures
                val seconds = 1 shl backoff.coerceAtMost(5)
                attempt.status = Publication(retrySeconds = seconds)
                attempt.cancelTimer = schedule(seconds * 1000L) {
                    if (entries[service.type] === attempt) {
                        start(service, backoff + 1)
                        reportCurrent()
                    }
                }
            }
            reportCurrent()
        }
        // Some vendor NSD implementations never call back on network loss.
        attempt.cancelTimer = schedule(12_000) { if (attempt.awaiting) complete(null) }
        // The platform adapter posts results, including synchronous exceptions, to the looper.
        attempt.unregister = register(service, ::complete)
    }
}
