// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import org.junit.Assert.*
import org.junit.Test

class ProgressBackupTest {
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private val point = ProgressMark(12345, 6000)
    private val done = ProgressMark(23456, 0)
    private val records = mapOf(a to point, b to done)

    private fun encode(rows: ProgressRecords = records) =
        ByteArrayOutputStream().also { ProgressBackup.write(it, rows) }.toByteArray()

    private fun reject(bytes: ByteArray) {
        assertThrows(Exception::class.java) { ProgressBackup.read(bytes.inputStream()) }
    }

    @Test fun fixedFormatRoundTripsEmptyAndFullArchives() {
        val full = (1..200).associate { it.toString(16).padStart(64, '0') to if (it <= 100) point else done }
        for (rows in listOf(emptyMap(), records, full)) {
            val bytes = encode(rows)
            assertEquals(16 + 80 * rows.size, bytes.size)
            assertEquals(rows, ProgressBackup.read(bytes.inputStream()))
        }
    }

    @Test fun rejectsCorruptionTruncationAndTrailingBytes() {
        val bytes = encode()
        reject(bytes.copyOf(10))
        reject(bytes.copyOf(bytes.size - 1))
        reject(bytes + 0)
        bytes[12] = 98
        reject(bytes)
    }

    @Test fun validChecksumCannotHideInvalidFieldsOrDuplicateKeys() {
        fun mutate(edit: ByteBuffer.() -> Unit) {
            val data = ByteBuffer.wrap(encode()).apply(edit)
            val crc = CRC32().apply { update(data.array(), 0, data.capacity() - 4) }
            data.putInt(data.capacity() - 4, crc.value.toInt())
            reject(data.array())
        }
        mutate { putInt(0, 0) }
        mutate { putInt(4, 2) }
        mutate { putInt(8, 201) }
        mutate { put(12, 47) }
        mutate { putLong(76, -1) }
        mutate { putLong(84, Long.MAX_VALUE) }
        mutate { repeat(64) { put(92 + it, 97) } }
    }

    @Test fun keepsLocalTimestampsOnRepeatAndRequiresOptInForConflicts() {
        val local = mapOf(a to done, b to done.copy(savedAt = 8))
        val preview = ProgressPreview(WatchProfile.DEFAULT, local, records)
        assertEquals(1, preview.conflicts)
        assertEquals(1, preview.unchanged)
        assertEquals(local, preview.merge(false))
        assertEquals(local + (a to point), preview.merge(true))
    }

    @Test fun capacityIsCheckedSeparatelyAfterConflictResolution() {
        val local = (1..100).associate { it.toString(16).padStart(64, '0') to point } + (b to done)
        val preview = ProgressPreview(WatchProfile.DEFAULT, local, mapOf(b to point))
        assertTrue(ProgressBackup.fits(preview.merge(false)))
        assertFalse(ProgressBackup.fits(preview.merge(true)))
        assertThrows(IllegalArgumentException::class.java) { encode(preview.merge(true)) }
    }
}
