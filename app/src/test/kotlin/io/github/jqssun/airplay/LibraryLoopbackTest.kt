package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Opt in with a local, disposable SMB2/3 fixture. Never contact a user's Mac during unit tests. */
class LibraryLoopbackTest {
    @Test fun readOnlyListingAndRandomReadsMatchOriginal() {
        val port = System.getenv("JINGYU_FIXTURE_PORT")?.toIntOrNull()
        assumeTrue("No loopback fixture", port != null)
        val original = File("../docs/JingyuCast-Sync.mp4").readBytes()
        val root = Folder.parse("192.168.1.1", "Share")
        val library = SmbLibrary(requireNotNull(System.getenv("JINGYU_FIXTURE_USER")),
            requireNotNull(System.getenv("JINGYU_FIXTURE_PASSWORD"))) {
            client, _ -> client.connect("127.0.0.1", port!!)
        }
        library.use {
            val dir = it.browse(root).items.single()
            assertTrue(dir.directory)
            val folder = root.child(dir.name)
            val videos = it.browse(folder)
            assertEquals(listOf("第2集.mp4", "第10集.mp4"), videos.items.map { item -> item.name })
            val movie = videos.items.first()
            val captions = library.subtitles(folder, requireNotNull(videos.sidecar(movie)))
            assertTrue(captions?.at(500)?.contains("外挂字幕测试") == true)
            assertTrue(captions?.at(13000)?.contains("向左跳转") == true)
            val second = videos.items.last()
            assertNull(videos.sidecar(second))
            // The original loopback share has no additional SRTs. Newer fixtures include both languages.
            val extra = videos.sidecars(second)
            if (extra.isNotEmpty() || System.getenv("JINGYU_FIXTURE_LANGUAGES") == "1") {
                assertEquals(listOf("en", "zh-Hans"), extra.map { it.language })
                val selected = extra[extra.preferredFile("zh")]
                assertEquals("第10集.zh-Hans.srt", selected.entry.name)
                assertTrue(it.subtitles(folder, selected.entry)?.at(500)?.contains("外挂字幕测试") == true)
            }
            assertEquals(original.size.toLong(), movie.size)
            library.reader(folder, movie).use { source ->
                val buf = ByteArray(128 * 1024)
                for (at in listOf(0, original.size - 500, 200_000, 42, 0)) {
                    val n = source.read(at.toLong(), buf, minOf(buf.size, original.size - at))
                    assertTrue(n > 0)
                    assertArrayEquals(original.copyOfRange(at, at + n), buf.copyOf(n))
                }
                // Leave this handle idle for longer than the old 20 s socket timeout.
                Thread.sleep(22_000)
                var offset = 0
                while (offset < original.size) {
                    val n = source.read(offset.toLong(), buf, minOf(buf.size, original.size - offset))
                    assertArrayEquals(original.copyOfRange(offset, offset + n), buf.copyOf(n))
                    offset += n
                }
            }
            val stale = movie.copy(modified = movie.modified + 1)
            val error = assertThrows(LibraryFailure::class.java) { library.reader(folder, stale).close() }
            assertTrue(error.hint.contains("变更"))
            assertEquals(LibraryAction.REFRESH, error.action)
        }
    }
}
