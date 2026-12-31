// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.modificationMillis
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NewMovieLoopbackTest {
    @Test fun discoveriesUseOnlyCurrentSmbFilesAndDoNotReadMoviesOrCovers() = runBlocking {
        val port = System.getenv("JINGYU_FIXTURE_PORT")?.toIntOrNull()
        assumeTrue("No loopback fixture", port != null)
        val folder = Folder.parse("192.168.1.1", "Share/家庭录像")
        val account = requireNotNull(System.getenv("JINGYU_FIXTURE_USER"))
        val store = NewMovieStore(RuntimeEnvironment.getApplication())
        var connections = 0
        val session = SmbLibrary(account, requireNotNull(System.getenv("JINGYU_FIXTURE_PASSWORD"))) { client, _ ->
            connections++
            client.connect("127.0.0.1", port!!)
        }
        val saved = session.use {
            val listing = it.browse(folder)
            val first = listing.items.first()
            // Model a previous scan before the second episode arrived on the share.
            assertTrue(store.scan(folder, account, Catalog(listOf(first)), 10).isEmpty())
            val row = store.scan(folder, account, listing, 20).single()
            assertEquals("第10集.mp4", row.entry.name)
            assertEquals(20L, row.discoveredAt)
            assertNotNull(modificationMillis(row.entry.modified))
            assertSame(listing.items.last(), row.entry)
            assertEquals(1, connections)
            requireNotNull(it.snapshotLogin(folder))
        }
        assertFalse(session.isLoginActive(folder))
        var allowed = true
        val restored = saved.use { login ->
            SmbLibrary.fromSaved(folder, login, { allowed }) { client, _ ->
                connections++
                client.connect("127.0.0.1", port!!)
            }
        }
        restored.use {
            val next = it.browse(folder)
            val row = store.scan(folder, account, next, 30).single()
            assertSame(next.items.last(), row.entry)
            assertEquals(20L, row.discoveredAt)
            assertTrue(it.isLoginActive(folder))
            allowed = false
            assertFalse(it.isLoginActive(folder))
            allowed = true
            assertFalse(it.isLoginActive(folder))
            assertEquals(2, connections)
        }
    }
}
