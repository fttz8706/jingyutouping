// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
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
class FavoriteHistoryLoopbackTest {
    @Test fun unreadableFavoriteDoesNotBlockResumeFromAnotherFolderOnTheSameMac() = runBlocking {
        val port = System.getenv("JINGYU_FIXTURE_PORT")?.toIntOrNull()
        assumeTrue("No loopback fixture", port != null)
        val root = Folder.parse("192.168.1.1", "Share")
        val folder = root.child("家庭录像")
        val missing = root.child("已移除的目录")
        val otherMac = folder.copy(host = "192.168.1.2")
        val store = LibraryStore(RuntimeEnvironment.getApplication())
        store.favorites = listOf(missing, otherMac, folder)
        val account = requireNotNull(System.getenv("JINGYU_FIXTURE_USER"))
        val library = SmbLibrary(account, requireNotNull(System.getenv("JINGYU_FIXTURE_PASSWORD"))) { client, host ->
            assertEquals(root.host, host)
            client.connect("127.0.0.1", port!!)
        }
        library.use {
            val movie = library.browse(folder).items.first()
            store.record(movie.identity(folder, account), 9_000, 20_000)
            store.record(movie.identity(otherMac, account), 7_000, 20_000)
            val requests = mutableListOf<Folder>()
            val browse: suspend (Folder) -> Catalog = { target ->
                requests.add(target)
                library.browse(target)
            }
            val history = store.favoriteHistory(root, account, browse)
            assertEquals(listOf(missing, folder), requests)
            assertEquals(1, history.unavailable)
            val selected = history.entries.single()
            assertEquals(folder, selected.folder)
            assertEquals(movie, selected.row.entry)
            assertEquals(9_000L, selected.row.position)

            val fresh = requireNotNull(store.recheckFavorite(root, account, selected, browse))
            assertEquals(listOf(missing, folder, folder), requests)
            assertNotNull(fresh.sidecar(movie))
            assertNotNull(fresh.next(movie))
        }
    }
}
