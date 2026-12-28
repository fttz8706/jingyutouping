// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import io.github.jqssun.airplay.hasLocalNetwork
import io.github.jqssun.airplay.library.Folder
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import java.net.Inet4Address
import java.util.ArrayDeque

internal data class LocalShare(val name: String, val host: String)

internal fun discoveredShare(name: String, address: String, port: Int): LocalShare? {
    if (port != 445 || !Folder.isPrivateIp(address)) return null
    val label = name.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
        .trim().take(64).ifBlank { "共享电脑" }
    return LocalShare(label, address)
}

/** Resolve one advertised SMB service at a time, including on Android 7. No host probing or logins. */
@Suppress("DEPRECATION")
internal fun discoverShares(context: Context) = callbackFlow<List<LocalShare>> {
    if (!context.hasLocalNetwork()) {
        close(SecurityException())
        return@callbackFlow
    }
    val nsd = context.getSystemService(NsdManager::class.java)
    if (nsd == null) {
        close(IllegalStateException())
        return@callbackFlow
    }
    val guard = Any()
    val pending = ArrayDeque<NsdServiceInfo>()
    val found = mutableMapOf<String, LocalShare>()
    val live = mutableMapOf<String, NsdServiceInfo>()
    var busy = false
    var stopped = false
    fun update() { trySend(found.values.distinctBy { it.host }.sortedBy { it.name }) }
    fun resolveNext(): Unit = synchronized(guard) {
        if (stopped || busy) return@synchronized
        val item = pending.poll() ?: return@synchronized
        busy = true
        val callback = object : NsdManager.ResolveListener {
            fun finish(location: LocalShare?) {
                synchronized(guard) {
                    if (!stopped && location != null && live[item.serviceName] === item) {
                        found[item.serviceName] = location
                        update()
                    }
                    busy = false
                    resolveNext()
                }
            }
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = finish(null)
            override fun onServiceResolved(info: NsdServiceInfo) {
                val addresses = if (android.os.Build.VERSION.SDK_INT >= 34) info.hostAddresses
                    else listOfNotNull(info.host)
                finish(addresses.filterIsInstance<Inet4Address>().firstNotNullOfOrNull {
                    discoveredShare(item.serviceName, it.hostAddress.orEmpty(), info.port)
                })
            }
        }
        try { nsd.resolveService(item, callback) } catch (_: RuntimeException) { callback.finish(null) }
    }
    val discovery = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type: String) {}
        override fun onDiscoveryStopped(type: String) {}
        override fun onStartDiscoveryFailed(type: String, errorCode: Int) { close(IllegalStateException()) }
        override fun onStopDiscoveryFailed(type: String, errorCode: Int) {}
        override fun onServiceFound(info: NsdServiceInfo) {
            synchronized(guard) {
                if (stopped || live.size >= 32 || info.serviceName in live) return
                live[info.serviceName] = info
                pending.add(info)
                resolveNext()
            }
        }
        override fun onServiceLost(info: NsdServiceInfo) {
            synchronized(guard) {
                pending.remove(live.remove(info.serviceName) ?: return)
                found.remove(info.serviceName)
                update()
            }
        }
    }
    nsd.discoverServices("_smb._tcp.", NsdManager.PROTOCOL_DNS_SD, discovery)
    awaitClose {
        synchronized(guard) { stopped = true; pending.clear() }
        runCatching { nsd.stopServiceDiscovery(discovery) }
    }
}
