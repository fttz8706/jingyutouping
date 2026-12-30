// Jingyu Cast · modified from android-airplay-server v0.0.36 (GPL-3.0).
package io.github.jqssun.airplay.discovery

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import java.net.Inet4Address

class NsdServiceManager(
    private val ctx: Context,
    link: (online: Boolean, switched: Boolean) -> Unit = { _, _ -> },
    report: (Discovery) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val nsd = ctx.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val publications = Publications(::schedule, ::publish, report)
    private var multicastLock: WifiManager.MulticastLock? = null
    private var records = emptyList<MdnsService>()
    private var released = false
    private val recovery = LinkRecovery(::currentLink, ::schedule) { online, switched ->
        link(online, switched)
        publications.replace(if (online) records else emptyList())
    }

    private fun currentLink(): String? = runCatching {
        val n = cm?.activeNetwork ?: return@runCatching null
        val addr = cm.getLinkProperties(n)?.linkAddresses?.firstOrNull {
            it.address is Inet4Address && !it.address.isLoopbackAddress && !it.address.isAnyLocalAddress
        }
        addr?.let { "$n/$it" }
    }.getOrNull()

    private fun schedule(delayMs: Long, task: () -> Unit): () -> Unit {
        val runnable = Runnable { if (!released) task() }
        main.postDelayed(runnable, delayMs)
        return { main.removeCallbacks(runnable) }
    }

    // Re-register only the Bonjour records. Never tear down an active decoder.
    fun refreshSoon() = recovery.changed(force = true)
    fun checkNetwork() = recovery.changed()

    private val wake = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_ON) refreshSoon()
        }
    }

    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) {
            main.post { checkNetwork() }
        }

        override fun onLinkPropertiesChanged(n: Network, p: LinkProperties) {
            main.post { checkNetwork() }
        }

        override fun onLost(n: Network) {
            main.post { recovery.lost(n.toString()) }
        }
    }

    fun acquireMulticastLock() {
        val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        multicastLock = runCatching {
            wifi?.createMulticastLock("jingyu:discovery")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
    }

    fun register(services: List<MdnsService>) {
        records = services
        runCatching { cm?.registerDefaultNetworkCallback(network) }
        runCatching {
            ContextCompat.registerReceiver(ctx, wake, IntentFilter(Intent.ACTION_SCREEN_ON), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        recovery.start()
    }

    private fun publish(s: MdnsService, result: (String?) -> Unit): () -> Unit {
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                main.post { result(info.serviceName) }
            }
            override fun onRegistrationFailed(info: NsdServiceInfo?, code: Int) {
                Log.w("Jingyu", "Discovery ${s.type}: $code. Retrying.")
                main.post { result(null) }
            }
            override fun onServiceUnregistered(info: NsdServiceInfo?) {
                main.post { result(null) }
            }
            override fun onUnregistrationFailed(info: NsdServiceInfo?, code: Int) {}
        }
        try {
            val info = NsdServiceInfo().apply {
                serviceName = s.name
                serviceType = s.type
                port = s.port
                s.txt.forEach { (k, v) -> setAttribute(k, v) }
            }
            checkNotNull(nsd).registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: RuntimeException) {
            listener.onRegistrationFailed(null, -1)
        }
        return { runCatching { nsd?.unregisterService(listener) } }
    }

    fun release() {
        released = true
        recovery.release()
        runCatching { cm?.unregisterNetworkCallback(network) }
        runCatching { ctx.unregisterReceiver(wake) }
        main.removeCallbacksAndMessages(null)
        publications.replace(emptyList())
        runCatching { multicastLock?.release() }
        multicastLock = null
    }
}
