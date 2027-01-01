// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import android.content.Context
import android.util.AtomicFile
import java.io.DataInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.CRC32
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class NewMovie(val entry: Entry, val discoveredAt: Long)

/** Only a fresh, authorized listing can supply titles. No stored record can be played on its own. */
internal class NewMovieStore(context: Context, private val profile: WatchProfile = WatchProfile.DEFAULT) {
    private val app = context.applicationContext
    private val profileDirectory get() = app.noBackupFilesDir?.let { File(it, profile.storageName("new_movies_v1")) }

    suspend fun deleteProfileFiles(): Boolean = lock.withLock {
        profile.id != null && profileDirectory?.deleteRecursively() == true
    }

    suspend fun scan(
        folder: Folder, account: String, catalog: Catalog, now: Long = System.currentTimeMillis()
    ): List<NewMovie> {
        if (catalog.limited || catalog.items.size > MAX_FILES) return emptyList()
        // Serialize across store instances before dispatching so slower scans cannot overtake later ones.
        return lock.withLock {
            withContext(Dispatchers.IO) {
                val directory = profileDirectory ?: throw IOException()
                val path = File(directory, folderIdentity(folder, account))
                val file = AtomicFile(path)
                val previous = read(file)
                val next = linkedMapOf<String, Long>()
                val rows = mutableListOf<NewMovie>()
                for (entry in catalog.items) {
                    ensureActive()
                    if (!entry.isVideo) continue
                    val id = entry.identity(folder, account)
                    if (id in next) continue
                    val first = previous?.get(id) ?: if (previous == null) BASELINE else now
                    next[id] = first
                    if (first >= 0 && now - first in 0L until WINDOW_MS) rows.add(NewMovie(entry, first))
                }
                // Keep a bounded tail of missing versions so a temporary removal cannot renew a date.
                val limit = next.size + MAX_FILES
                if (previous != null) for ((id, first) in previous) {
                    if (next.size >= limit) break
                    if (id !in next) next[id] = first
                }
                ensureActive()
                if (previous == null || previous != next || previous.keys.toList() != next.keys.toList()) {
                    write(file, next)
                } else {
                    path.setLastModified(System.currentTimeMillis())
                }
                trim(directory, path)
                // Stable sorting keeps the catalog's natural order for discoveries from one scan.
                rows.sortedByDescending { it.discoveredAt }.take(MAX_VISIBLE)
            }
        }
    }

    // Fixed-width ASCII identities and discovery timestamps followed by a checksum. A missing
    // or invalid file establishes a baseline, whereas a valid empty file is an empty baseline.
    private fun read(file: AtomicFile): Map<String, Long>? {
        val stream = try {
            file.openRead()
        } catch (e: FileNotFoundException) {
            if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) throw e
            return null
        }
        stream.use {
            val size = it.channel.size()
            if (size !in 4L..(4L + 2 * MAX_FILES * RECORD) || (size - 4) % RECORD != 0L) return null
            val bytes = ByteArray(size.toInt())
            DataInputStream(it).readFully(bytes)
            val data = ByteBuffer.wrap(bytes)
            if (data.getInt(bytes.size - 4) != checksum(bytes)) return null
            val result = linkedMapOf<String, Long>()
            val key = ByteArray(64)
            repeat(bytes.size / RECORD) {
                data.get(key)
                val id = String(key, Charsets.US_ASCII)
                val first = data.long
                if (first < BASELINE || !ID.matches(id) || result.put(id, first) != null) return null
            }
            return result
        }
    }

    private suspend fun write(file: AtomicFile, records: Map<String, Long>) {
        val data = ByteBuffer.allocate(records.size * RECORD + 4)
        for ((id, first) in records) {
            data.put(id.toByteArray(Charsets.US_ASCII))
            data.putLong(first)
        }
        data.putInt(checksum(data.array()))
        val output = file.startWrite()
        try {
            output.write(data.array())
            currentCoroutineContext().ensureActive()
            file.finishWrite(output)
        } catch (e: Throwable) {
            file.failWrite(output)
            throw e
        }
    }

    private fun checksum(bytes: ByteArray) = CRC32().apply { update(bytes, 0, bytes.size - 4) }.value.toInt()

    private fun trim(directory: File, current: File) {
        val others = directory.listFiles() ?: throw IOException()
        if (others.size <= MAX_SCOPES) return
        others.groupBy { it.name.substringBefore('.') }
            .filterKeys { it != current.name && ID.matches(it) }
            .values.sortedByDescending { files -> files.maxOf { it.lastModified() } }
            .drop(MAX_SCOPES - 1).flatten().forEach { it.delete() }
    }

    companion object {
        private val lock = Mutex()
        private val ID = Regex("[0-9a-f]{64}")
        private const val BASELINE = -1L
        private const val RECORD = 64 + 8
        private const val MAX_FILES = 2000
        private const val MAX_SCOPES = 32
        private const val MAX_VISIBLE = 100
        private const val WINDOW_MS = 30L * 24 * 60 * 60 * 1000
    }
}
