// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MovieDetailsLoopbackTest {
    @Test fun onlyTheSelectedVersionFromAnActiveListingMayOpenOneReader() {
        val port = System.getenv("JINGYU_FIXTURE_PORT")?.toIntOrNull()
        assumeTrue("No loopback fixture", port != null)
        val root = Folder.parse("192.168.1.1", "Share")
        val folder = root.child("家庭录像")
        var connections = 0
        val session = SmbLibrary(requireNotNull(System.getenv("JINGYU_FIXTURE_USER")),
            requireNotNull(System.getenv("JINGYU_FIXTURE_PASSWORD"))) { client, _ ->
            connections++
            client.connect("127.0.0.1", port!!)
        }
        val saved = session.use {
            val listing = it.browse(folder)
            val item = listing.items.last()
            assertEquals("第10集.mp4", item.name)
            val sidecars = listing.sidecars(item)
            assertEquals(2, sidecars.size)
            assertThrows(LibraryFailure::class.java) { it.movieDetails(root, item) }
            assertThrows(LibraryFailure::class.java) { it.movieDetails(folder, item.copy()) }
            assertThrows(LibraryFailure::class.java) { it.movieDetails(folder, sidecars.first().entry) }
            assertEquals(1, connections)
            val info = it.movieDetails(folder, item)
            assertEquals(2, connections)
            assertEquals(1280, info.width)
            assertEquals(720, info.height)
            assertEquals("H.264", info.videoCodec)
            assertTrue(requireNotNull(info.durationMs) in 19_900L..20_100L)
            assertEquals(2, info.audio.size)
            assertEquals(1, info.subtitles.size)
            val newer = it.browse(folder)
            assertEquals(item, newer.items.last())
            assertThrows(LibraryFailure::class.java) { it.movieDetails(folder, item) }
            assertEquals(3, connections)
            requireNotNull(it.snapshotLogin(folder))
        }
        var allowed = true
        val restored = saved.use { login ->
            SmbLibrary.fromSaved(folder, login, { allowed }) { client, _ ->
                connections++
                client.connect("127.0.0.1", port!!)
            }
        }
        restored.use {
            val current = it.browse(folder)
            allowed = false
            val error = assertThrows(LibraryFailure::class.java) { it.movieDetails(folder, current.items.last()) }
            assertEquals(LibraryAction.LOGIN, error.action)
            assertEquals(4, connections)
        }
    }
}
