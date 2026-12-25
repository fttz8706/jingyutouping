// Jingyu Cast · modified from android-airplay-server v0.0.36 (GPL-3.0).
package io.github.jqssun.airplay.discovery

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.net.Inet4Address

data class MdnsService(val name: String, val type: String, val port: Int, val txt: Map<String, String>)

// Keep registration, retries, and teardown on the same looper. Re-advertising
// must not restart the decoder or terminate an active stream.
class NsdServiceManager(private val ctx: Context, private val nameChanged: (String?) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val nsd = ctx.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private var multicastLock: WifiManager.MulticastLock? = null
    private val active = mutableMapOf<String, NsdManager.RegistrationListener>()
    private var records = emptyList<MdnsService>()
    private var released = false
    private var generation = 0
    private var link: String? = null
    private val refresh = Runnable {
        if (!released) {
            unregister()
            records.forEach { publish(it, 0) }
        }
    }
    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(n: Network, p: LinkProperties) {
            val addr = p.linkAddresses.firstOrNull { it.address is Inet4Address } ?: return
            main.post {
                if (released) return@post
                val next = "$n/$addr"
                if (link != null && link != next) {
                    main.removeCallbacks(refresh)
                    main.postDelayed(refresh, 1000)
                }
                link = next
            }
        }
        override fun onLost(n: Network) {
            main.post { if (link?.startsWith("$n/") == true) link = "" }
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
        refresh.run()
    }

    private fun publish(s: MdnsService, attempt: Int) {
        val epoch = generation
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                main.post {
                    if (active[s.type] === this && s.type == "_airplay._tcp") nameChanged(info.serviceName)
                }
            }
            override fun onRegistrationFailed(info: NsdServiceInfo?, code: Int) {
                main.post {
                    if (active[s.type] !== this) return@post
                    active.remove(s.type)
                    Log.w("Jingyu", "Discovery ${s.type}: $code. Retrying.")
                    main.postDelayed({
                        if (!released && generation == epoch) publish(s, attempt + 1)
                    }, 1000L shl attempt.coerceAtMost(5))
                }
            }
            override fun onServiceUnregistered(info: NsdServiceInfo?) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo?, code: Int) {}
        }
        active[s.type] = listener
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
    }

    private fun unregister() {
        generation++
        active.values.forEach { runCatching { nsd?.unregisterService(it) } }
        active.clear()
        nameChanged(null)
    }

    fun release() {
        released = true
        runCatching { cm?.unregisterNetworkCallback(network) }
        main.removeCallbacksAndMessages(null)
        unregister()
        runCatching { multicastLock?.release() }
        multicastLock = null
    }
}
