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

class NsdServiceManager(private val ctx: Context, report: (Discovery) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val nsd = ctx.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val publications = Publications(::schedule, ::publish, report)
    private var multicastLock: WifiManager.MulticastLock? = null
    private var records = emptyList<MdnsService>()
    private var released = false
    private var link: String? = null
    private val refresh = Runnable { if (!released) publications.replace(records) }

    private fun schedule(delayMs: Long, task: () -> Unit): () -> Unit {
        val runnable = Runnable { if (!released) task() }
        main.postDelayed(runnable, delayMs)
        return { main.removeCallbacks(runnable) }
    }

    // Re-register only the Bonjour records. Never tear down an active decoder.
    fun refreshSoon() {
        if (released) return
        main.removeCallbacks(refresh)
        main.postDelayed(refresh, 900)
    }

    private val wake = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_ON) refreshSoon()
        }
    }

    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(n: Network, p: LinkProperties) {
            val addr = p.linkAddresses.firstOrNull { it.address is Inet4Address } ?: return
            main.post {
                if (released) return@post
                val next = "$n/$addr"
                if (link != next) refreshSoon()
                link = next
            }
        }
        override fun onLost(n: Network) {
            main.post {
                if (released || link?.startsWith("$n/") != true) return@post
                main.removeCallbacks(refresh)
                link = null
                publications.replace(emptyList())
            }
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
        link = runCatching {
            val n = cm?.activeNetwork ?: return@runCatching null
            val addr = cm.getLinkProperties(n)?.linkAddresses?.firstOrNull { it.address is Inet4Address }
            addr?.let { "$n/$it" }
        }.getOrNull()
        runCatching { cm?.registerDefaultNetworkCallback(network) }
        runCatching {
            ContextCompat.registerReceiver(ctx, wake, IntentFilter(Intent.ACTION_SCREEN_ON), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        refresh.run()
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
            override fun onServiceUnregistered(info: NsdServiceInfo?) {}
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
        runCatching { cm?.unregisterNetworkCallback(network) }
        runCatching { ctx.unregisterReceiver(wake) }
        main.removeCallbacksAndMessages(null)
        publications.replace(emptyList())
        runCatching { multicastLock?.release() }
        multicastLock = null
    }
}
