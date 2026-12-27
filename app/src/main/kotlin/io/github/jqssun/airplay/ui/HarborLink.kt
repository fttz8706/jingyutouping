// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.jqssun.airplay.viewmodel.LocalNetworkAccess
import java.net.Inet4Address
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal data class Link(val ip: String = "", val wired: Boolean = false, val checked: Boolean = true)

private fun ConnectivityManager.readLink(): Link = try {
    val network = activeNetwork
    val ip = network?.let { getLinkProperties(it) }?.linkAddresses
        ?.firstOrNull { it.address is Inet4Address && !it.address.isLoopbackAddress && !it.address.isAnyLocalAddress }
        ?.address?.hostAddress.orEmpty()
    Link(ip, network != null && getNetworkCapabilities(network)
        ?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true)
} catch (_: RuntimeException) {
    Link()
}

// A handover can deliver onLost(old) after onAvailable(new). Query the current default
// from a worker after the callback, never publish the network carried by a stale event.
internal fun linkUpdates(manager: ConnectivityManager) = callbackFlow {
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { trySend(Unit) }
        override fun onLost(network: Network) { trySend(Unit) }
        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) { trySend(Unit) }
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { trySend(Unit) }
    }
    val registered = try {
        manager.registerDefaultNetworkCallback(callback)
        true
    } catch (_: RuntimeException) { false }
    trySend(Unit)
    // Some older TV firmware drops callbacks after sleep or refuses registration entirely.
    val fallback = launch {
        while (true) {
            delay(if (registered) 60_000L else 15_000L)
            trySend(Unit)
        }
    }
    awaitClose {
        fallback.cancel()
        if (registered) try { manager.unregisterNetworkCallback(callback) } catch (_: RuntimeException) {}
    }
}.conflate().map {
    val current = manager.readLink()
    if (current.ip.isNotEmpty()) current else {
        // A route switch can briefly return no default network. Do not tear down a photo
        // album or a paired remote because of one empty read during a same-address handover.
        delay(650)
        manager.readLink()
    }
}.distinctUntilChanged().flowOn(Dispatchers.IO)

@Composable
internal fun rememberLink(access: LocalNetworkAccess): Link {
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current.applicationContext
    return produceState(Link(checked = false), owner, context, access) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (manager == null || access != LocalNetworkAccess.GRANTED) value = Link()
            else linkUpdates(manager).collect { value = it }
        }
    }.value
}

@Composable
internal fun minuteClock(): Date {
    val owner = LocalLifecycleOwner.current
    return produceState(Date(), owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val now = System.currentTimeMillis()
                value = Date(now)
                delay(60_000L - now % 60_000L)
            }
        }
    }.value
}
