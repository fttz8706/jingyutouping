// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream

// Zero denotes a completed movie. The key is the existing SMB or document identity.
internal data class ProgressMark(val savedAt: Long, val position: Long)
internal typealias ProgressRecords = Map<String, ProgressMark>

internal object ProgressBackup {
    const val LIMIT = 100
    private const val MAGIC = 0x4a595042 // JYPB
    private const val VERSION = 1
    private val identity = Regex("[0-9a-f]{64}")

    fun fits(records: ProgressRecords): Boolean {
        val completed = records.values.count { it.position == 0L }
        return completed <= LIMIT && records.size - completed <= LIMIT
    }

    private fun validate(records: ProgressRecords) {
        require(fits(records))
        records.forEach { (id, mark) ->
            require(identity.matches(id) && mark.savedAt in 1..253402300799999L)
            require(mark.position == 0L || mark.position in 5000L..Int.MAX_VALUE.toLong() * 1000)
        }
    }

    // Fixed-size records bound reads before allocation. CRC detects damage, not provenance.
    fun write(output: OutputStream, records: ProgressRecords) {
        validate(records)
        val crc = CRC32()
        val data = DataOutputStream(CheckedOutputStream(output, crc))
        data.writeInt(MAGIC)
        data.writeInt(VERSION)
        data.writeInt(records.size)
        for ((id, mark) in records.toSortedMap()) {
            data.writeBytes(id)
            data.writeLong(mark.savedAt)
            data.writeLong(mark.position)
        }
        data.writeInt(crc.value.toInt())
        data.flush()
    }

    fun read(input: InputStream): ProgressRecords {
        val crc = CRC32()
        val data = DataInputStream(CheckedInputStream(input, crc))
        require(data.readInt() == MAGIC && data.readInt() == VERSION)
        val records = mutableMapOf<String, ProgressMark>()
        val count = data.readInt()
        require(count in 0..2 * LIMIT)
        val key = ByteArray(64)
        repeat(count) {
            data.readFully(key)
            val id = String(key, Charsets.US_ASCII)
            require(records.put(id, ProgressMark(data.readLong(), data.readLong())) == null)
        }
        require(crc.value.toInt() == data.readInt() && data.read() == -1)
        validate(records)
        return records
    }
}

internal class ProgressPreview(val profile: WatchProfile, val local: ProgressRecords, incoming: ProgressRecords) {
    private val additions = incoming.filterKeys { it !in local }
    private val changes = incoming.filter { (id, mark) -> id in local && local[id]?.position != mark.position }
    val added = additions.size
    val conflicts = changes.size
    val unchanged = incoming.size - added - conflicts

    fun merge(replace: Boolean): ProgressRecords =
        if (replace) local + additions + changes else local + additions
}
