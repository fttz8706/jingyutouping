package io.github.jqssun.airplay.audio

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.SystemClock
import android.util.Log
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Sends DACP (Digital Audio Control Protocol) commands back to the AirPlay sender.
 * Resolves the sender's control port via mDNS, then sends HTTP GET requests.
 */
class DacpController(ctx: Context) {

    private val nsdManager by lazy { ctx.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager }
    // Holding a key on an unreachable sender must not build a backlog of late volume/seek actions.
    private val exec = ThreadPoolExecutor(1, 1, 15L, TimeUnit.SECONDS, ArrayBlockingQueue(12)) { task ->
        Thread(task, "SenderControls")
    }.apply { allowCoreThreadTimeOut(true) }

    private class Endpoint(val id: String, val remote: String, val host: String, val port: Int)
    @Volatile private var endpoint: Endpoint? = null
    private class Lookup(val id: String, val remote: String, val started: Long)
    private var resolving: Lookup? = null
    private var released = false

    val ready: Boolean get() = endpoint != null

    @Synchronized
    fun update(dacpId: String, activeRemote: String) {
        if (released) return
        val old = endpoint
        if (old != null && old.id == dacpId && old.remote == activeRemote) return
        val pending = resolving
        val now = SystemClock.elapsedRealtime()
        // A sender may repeat its ID while Android is still resolving it. Many older NSD
        // implementations reject a second resolve. Allow a retry if a callback never arrived.
        if (pending != null && pending.id == dacpId && pending.remote == activeRemote &&
            now - pending.started < 5_000L) return
        reset()
        if (activeRemote.isNotEmpty() && dacpId.isNotEmpty()) {
            val lookup = Lookup(dacpId, activeRemote, now)
            resolving = lookup
            _resolve(lookup)
        }
    }

    fun play() = _send("/ctrl-int/1/play")
    fun pause() = _send("/ctrl-int/1/pause")
    fun nextItem() = _send("/ctrl-int/1/nextitem")
    fun prevItem() = _send("/ctrl-int/1/previtem")
    fun volumeUp() = _send("/ctrl-int/1/volumeup")
    fun volumeDown() = _send("/ctrl-int/1/volumedown")
    fun beginFastForward() = _send("/ctrl-int/1/beginff")
    fun beginRewind() = _send("/ctrl-int/1/beginrew")
    fun playResume() = _send("/ctrl-int/1/playresume")

    @Synchronized
    fun reset() {
        resolving = null
        endpoint = null
        // Do not leave a new sender's commands queued behind old key repeats.
        while (true) {
            val next = exec.queue.poll() as? Command ?: break
            next.result.cancel(false)
        }
    }

    @Synchronized
    fun release() {
        released = true
        reset()
        exec.shutdown()
    }

    @Synchronized
    private fun complete(request: Lookup, address: String? = null, port: Int = 0) {
        if (request !== resolving) return
        resolving = null
        if (address != null && port in 1..65535) {
            endpoint = Endpoint(request.id, request.remote, address, port)
        }
    }

    @Suppress("DEPRECATION") // The NSD callback API on Android 7 through 13.
    private fun _resolve(request: Lookup) {
        val serviceName = "iTunes_Ctrl_${request.id}"
        val info = NsdServiceInfo().apply {
            serviceType = "_dacp._tcp"
            this.serviceName = serviceName
        }
        try {
            val manager = nsdManager ?: return complete(request)
            manager.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(si: NsdServiceInfo, code: Int) {
                    complete(request)
                    Log.w(TAG, "DACP resolve failed: $code")
                }
                override fun onServiceResolved(si: NsdServiceInfo) {
                    complete(request, si.host?.hostAddress, si.port)
                }
            })
        } catch (e: Exception) {
            complete(request)
            Log.w(TAG, "DACP resolve error", e)
        }
    }

    @Synchronized
    private fun _send(path: String): ListenableFuture<Unit> {
        val result = SettableFuture.create<Unit>()
        val target = endpoint
        if (target == null) {
            result.setException(IOException("dacp endpoint not resolved"))
            return result
        }
        try {
            exec.execute(Command(target, path, result))
        } catch (e: Exception) {
            result.setException(e)
        }
        return result
    }

    private inner class Command(
        val target: Endpoint, val path: String, val result: SettableFuture<Unit>
    ) : Runnable {
        private val expires = SystemClock.elapsedRealtime() + 2_000L

        override fun run() {
            if (result.isCancelled || target !== endpoint || SystemClock.elapsedRealtime() >= expires) {
                result.cancel(false)
                return
            }
            try {
                val conn = URL("http", target.host, target.port, path).openConnection() as HttpURLConnection
                val code = try {
                    conn.instanceFollowRedirects = false
                    conn.setRequestProperty("Active-Remote", target.remote)
                    conn.connectTimeout = 2000
                    conn.readTimeout = 2000
                    conn.responseCode
                } finally {
                    conn.disconnect()
                }
                if (target !== endpoint) {
                    // An old play/pause response cannot update a new sender's transport.
                    result.cancel(false)
                } else if (code in 200..299) {
                    result.set(Unit)
                } else {
                    Log.w(TAG, "DACP $path -> HTTP $code")
                    result.setException(IOException("HTTP $code"))
                }
            } catch (e: Exception) {
                Log.w(TAG, "DACP send failed: $path", e)
                result.setException(e)
            }
        }
    }

    companion object {
        private const val TAG = "DacpController"
    }
}
