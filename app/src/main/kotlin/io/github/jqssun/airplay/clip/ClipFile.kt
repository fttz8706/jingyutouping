// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.clip

import java.io.File
import java.io.RandomAccessFile

/** Only our private cache directory is swept. A recreated Activity may overlap the old owner. */
object ClipCache {
    private val active = mutableSetOf<File>()
    private fun directory(cache: File) = File(cache, "local-clips")

    @Synchronized
    fun sweep(cache: File) {
        directory(cache).listFiles()?.forEach {
            if (it !in active && it.name.startsWith("clip-") && it.extension == "mp4") it.delete()
        }
    }

    @Synchronized
    fun create(cache: File): File {
        val dir = directory(cache)
        dir.mkdirs()
        return File.createTempFile("clip-", ".mp4", dir).also { active.add(it) }
    }

    @Synchronized
    fun discard(file: File?) {
        if (file == null) return
        active.remove(file)
        file.delete()
    }
}

/** Bounded ISO BMFF preflight. Skip media bytes and unknown boxes, never allocate based on file data.
 * Playback still requires a compatible decoder. A duration of zero means unsupported input. */
internal class ClipFile(private val input: RandomAccessFile) {
    private var remainingBoxes = 4096
    private var movieMs = 0L
    private var video = false
    private var mediaData = false
    private var fileType = false
    private var longestTrack = 0L

    private fun uint() = input.readInt().toLong() and 0xffffffffL

    private fun tag(): String {
        val bytes = ByteArray(4)
        input.readFully(bytes)
        return String(bytes, Charsets.ISO_8859_1)
    }

    private fun duration(end: Long): Long {
        val version = input.readUnsignedByte()
        require(version == 0 || version == 1)
        val wide = version == 1
        val offset = input.filePointer + if (wide) 19 else 11
        require(offset + (if (wide) 12 else 8) <= end)
        input.seek(offset)
        val scale = uint()
        val ticks = if (wide) input.readLong() else uint()
        require(scale > 0 && ticks >= 0 && ticks <= Long.MAX_VALUE / 1000)
        return ticks * 1000 / scale
    }

    private fun boxes(end: Long, parent: String) {
        while (input.filePointer < end) {
            val start = input.filePointer
            require(--remainingBoxes >= 0 && end - start >= 8)
            val size = uint()
            val type = tag()
            val length = when (size) {
                0L -> end - start
                1L -> input.readLong()
                else -> size
            }
            require(length in (input.filePointer - start)..(end - start))
            val next = start + length
            val bytes = next - input.filePointer
            // Recurse only into the three known containers, never into arbitrary nested input.
            when ("$parent/$type") {
                "/ftyp" -> fileType = bytes >= 8
                "/mdat" -> mediaData = mediaData || bytes > 0
                "/moov", "moov/trak", "trak/mdia" -> boxes(next, type)
                "moov/mvhd" -> {
                    require(movieMs == 0L)
                    movieMs = duration(next)
                    require(movieMs > 0)
                }
                "mdia/mdhd" -> longestTrack = maxOf(longestTrack, duration(next))
                "mdia/hdlr" -> if (bytes >= 12) {
                    input.seek(input.filePointer + 8)
                    if (tag() == "vide") video = true
                }
            }
            input.seek(next)
        }
    }

    private fun read(): Long {
        boxes(input.length(), "")
        if (!fileType || !mediaData || !video || movieMs == 0L || longestTrack == 0L) return 0L
        return maxOf(movieMs, longestTrack)
    }

    companion object {
        fun durationMs(file: File): Long = try {
            RandomAccessFile(file, "r").use { ClipFile(it).read() }
        } catch (_: IllegalArgumentException) { 0L }
          catch (_: java.io.EOFException) { 0L }
    }
}
