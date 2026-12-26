// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.service

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** No process scan, shell or special permission. Missing vendor metrics remain unknown. */
internal suspend fun readTvResources(context: Context): TvResources = withContext(Dispatchers.Default) {
    val runtime = Runtime.getRuntime()
    val used = runtime.totalMemory() - runtime.freeMemory()
    val memory = runCatching {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
    }.getOrNull()
    val thermal = if (Build.VERSION.SDK_INT >= 29) runCatching {
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus
    }.getOrNull() else null
    TvResources(used / 1048576, runtime.maxMemory() / 1048576,
        memory?.availMem?.takeIf { it >= 0 }?.div(1048576), memory?.lowMemory == true, thermal)
}
