package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Opt in with a local, disposable SMB2/3 fixture. Never contact a user's Mac during unit tests. */
class LibraryLoopbackTest {
    @Test fun lateDirectoryResultCannotReplaceNewerPosterAuthorization() {
        val port = System.getenv("JINGYU_FIXTURE_PORT")?.toIntOrNull()
        assumeTrue("No loopback fixture", port != null)
        val folder = Folder.parse("192.168.1.1", "Share/家庭录像")
        lateinit var library: SmbLibrary
        lateinit var newer: Catalog
        var connections = 0
        library = SmbLibrary(requireNotNull(System.getenv("JINGYU_FIXTURE_USER")),
            requireNotNull(System.getenv("JINGYU_FIXTURE_PASSWORD"))) { client, _ ->
            // Let a second refresh finish before the first even connects, without timers or threads.
            if (++connections == 1) newer = library.browse(folder)
            client.connect("127.0.0.1", port!!)
        }
        library.use {
            val older = it.browse(folder)
            val stale = requireNotNull(older.poster(older.items.first()))
            val fresh = requireNotNull(newer.poster(newer.items.first()))
            assertEquals(stale, fresh)
            assertNotSame(stale, fresh)
            assertNull(it.posterBytes(folder, stale))
            assertEquals(2, connections)
            assertArrayEquals(File("../docs/album-mobile.png").readBytes(), it.posterBytes(folder, fresh))
        }
    }

    @Test fun posterReadsAreBoundToTheCurrentListingAndItsLogin() {
        val port = System.getenv("JINGYU_FIXTURE_PORT")?.toIntOrNull()
        assumeTrue("No loopback fixture", port != null)
        val root = Folder.parse("192.168.1.1", "Share")
        val folder = root.child("家庭录像")
        val expected = File("../docs/album-mobile.png").readBytes()
        val manual = SmbLibrary(requireNotNull(System.getenv("JINGYU_FIXTURE_USER")),
            requireNotNull(System.getenv("JINGYU_FIXTURE_PASSWORD"))) {
            client, _ -> client.connect("127.0.0.1", port!!)
        }
        fun cover(catalog: Catalog) = requireNotNull(catalog.poster(catalog.items.first()))
        val catalog = manual.browse(folder)
        val image = cover(catalog)
        val login = manual.use {
            assertEquals("第2集-poster.png", image.name)
            assertNull(catalog.poster(catalog.items.last()))
            assertArrayEquals(expected, it.posterBytes(folder, image))
            assertNull(it.posterBytes(root, image))
            assertNull(it.posterBytes(folder, image.copy()))
            assertNull(it.posterBytes(folder, catalog.items.first()))
            val refreshed = it.browse(folder)
            assertNull(it.posterBytes(folder, image))
            assertArrayEquals(expected, it.posterBytes(folder, cover(refreshed)))
            requireNotNull(it.snapshotLogin(folder))
        }
        assertNull(manual.posterBytes(folder, image))
        var allowed = true
        val restored = login.use {
            SmbLibrary.fromSaved(folder, it, { allowed }) { client, _ -> client.connect("127.0.0.1", port!!) }
        }
        restored.use {
            val current = it.browse(folder)
            assertNull(it.posterBytes(folder, image))
            assertArrayEquals(expected, it.posterBytes(folder, cover(current)))
            allowed = false
            val error = assertThrows(LibraryFailure::class.java) { it.posterBytes(folder, cover(current)) }
            assertEquals(LibraryAction.LOGIN, error.action)
        }
    }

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
