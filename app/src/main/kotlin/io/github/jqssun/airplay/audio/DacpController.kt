package io.github.jqssun.airplay.audio

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Sends DACP (Digital Audio Control Protocol) commands back to the AirPlay sender.
 * Resolves the sender's control port via mDNS, then sends HTTP GET requests.
 */
class DacpController(ctx: Context) {

    private val nsdManager = ctx.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val exec = Executors.newSingleThreadExecutor()

    private class Endpoint(val id: String, val remote: String, val host: String, val port: Int)
    @Volatile private var endpoint: Endpoint? = null
    private var generation = 0L
    private var released = false

    val ready: Boolean get() = endpoint != null

    @Synchronized
    fun update(dacpId: String, activeRemote: String) {
        if (released) return
        val old = endpoint
        if (old != null && old.id == dacpId && old.remote == activeRemote) return
        reset()
        if (activeRemote.isNotEmpty()) _resolve(dacpId, activeRemote, generation)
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
        generation++
        endpoint = null
    }

    @Synchronized
    fun release() {
        released = true
        reset()
        exec.shutdown()
    }

    private fun _resolve(dacpId: String, remote: String, epoch: Long) {
        if (dacpId.isEmpty()) return
        val serviceName = "iTunes_Ctrl_$dacpId"
        val info = NsdServiceInfo().apply {
            serviceType = "_dacp._tcp"
            this.serviceName = serviceName
        }
        try {
            nsdManager?.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(si: NsdServiceInfo, code: Int) {
                    Log.w(TAG, "DACP resolve failed: $code")
                }
                override fun onServiceResolved(si: NsdServiceInfo) {
                    val address = si.host?.hostAddress ?: return
                    if (si.port !in 1..65535) return
                    synchronized(this@DacpController) {
                        if (generation == epoch) endpoint = Endpoint(dacpId, remote, address, si.port)
                    }
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "DACP resolve error", e)
        }
    }

    private fun _send(path: String): ListenableFuture<Unit> {
        val result = SettableFuture.create<Unit>()
        val target = endpoint
        if (target == null) {
            result.setException(IOException("dacp endpoint not resolved"))
            return result
        }
        try {
            exec.execute {
                try {
                    if (target !== endpoint) {
                        result.cancel(false)
                        return@execute
                    }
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
                    if (code in 200..299) {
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
        } catch (e: Exception) {
            result.setException(e)
        }
        return result
    }

    companion object {
        private const val TAG = "DacpController"
    }
}
