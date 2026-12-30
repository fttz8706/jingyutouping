// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import io.github.jqssun.airplay.library.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.IOException
import java.util.UUID

class SavedLoginSmbTest {
    private val root = Folder.parse("192.168.1.21", "Share")
    private val folder = root.child("家庭录像")
    private val other = folder.copy(host = "192.168.1.22")
    private val guid = UUID(1, 2)

    private fun loginRequired(block: () -> Unit): LibraryFailure {
        val failure = assertThrows(LibraryFailure::class.java) { block() }
        assertEquals(LibraryAction.LOGIN, failure.action)
        assertFalse(failure.retryable)
        return failure
    }

    @Test fun failedManualReadAndClosedSessionCannotSupplyLogin() {
        val library = SmbLibrary("local-viewer", "test-secret") { _, _ -> throw IOException() }
        assertFalse(library.usesSavedLogin)
        assertNull(library.snapshotLogin(folder))
        assertThrows(LibraryFailure::class.java) { library.browse(folder) }
        assertNull(library.snapshotLogin(folder))
        library.close()
        loginRequired { library.browse(folder) }
    }

    @Test fun invalidOrRevokedLoginNeverConnectsAndFailsClosedWithoutPrintingCredentials() {
        fun verify(target: Folder, id: UUID, allowed: () -> Boolean) {
            val account = "local-viewer"
            val password = "test-secret"
            val library = SavedLogin(account, password.toCharArray(), id).use { login ->
                assertFalse(login.toString().contains(account))
                assertFalse(login.toString().contains(password))
                SmbLibrary.fromSaved(folder, login, allowed) { _, _ -> error("Unexpected connection") }
            }
            library.use {
                assertTrue(it.usesSavedLogin)
                val failure = loginRequired { it.browse(target) }
                for (message in listOf(it.toString(), failure.toString())) {
                    assertFalse(message.contains(account))
                    assertFalse(message.contains(password))
                }
                loginRequired { it.browse(folder) }
                assertNull(it.snapshotLogin(folder))
            }
        }
        verify(other, guid) { true }
        verify(folder, UUID(0, 0)) { true }
        verify(folder, guid) { false }
        verify(folder, guid) { throw SecurityException() }
    }

    private fun fixturePort(): Int {
        val port = System.getenv("JINGYU_FIXTURE_PORT")?.toIntOrNull()
        assumeTrue("No loopback fixture", port != null)
        return requireNotNull(port)
    }

    @Test fun exactManualListingCanBeRememberedAndReusedAfterClosingBothOwners() {
        val port = fixturePort()
        val account = requireNotNull(System.getenv("JINGYU_FIXTURE_USER"))
        val password = requireNotNull(System.getenv("JINGYU_FIXTURE_PASSWORD"))
        val manual = SmbLibrary(account, password) { client, _ -> client.connect("127.0.0.1", port) }
        val saved = manual.use {
            it.browse(folder)
            assertNull(it.snapshotLogin(root))
            assertNull(it.snapshotLogin(other))
            requireNotNull(it.snapshotLogin(folder)).close()
            requireNotNull(it.snapshotLogin(folder))
        }
        assertNull(manual.snapshotLogin(folder))
        var allowed = true
        var connections = 0
        val restored = saved.use {
            assertTrue(it.password.contentEquals(password.toCharArray()))
            assertNotEquals(UUID(0, 0), it.serverGuid)
            SmbLibrary.fromSaved(folder, it, { allowed }) { client, host ->
                assertEquals(root.host, host)
                connections++
                client.connect("127.0.0.1", port)
            }
        }
        assertTrue(saved.password.all { it == '\u0000' })
        restored.use {
            assertTrue(it.browse(folder).items.first().isVideo)
            assertNull(it.snapshotLogin(folder))
            assertTrue(it.browse(root).items.single().directory)
            allowed = false
            loginRequired { it.browse(folder) }
            allowed = true
            loginRequired { it.browse(folder) }
            assertEquals(2, connections)
        }
    }

    @Test fun changedServerOrRevocationDuringNegotiationStopsBeforeAuthentication() {
        val port = fixturePort()
        var expected = guid
        fun verify(revoke: Boolean) {
            var allowed = true
            var connections = 0
            val library = SavedLogin("local-viewer", "test-secret".toCharArray(), expected).use {
                SmbLibrary.fromSaved(folder, it, { allowed }) { client, _ ->
                    connections++
                    val peer = client.connect("127.0.0.1", port)
                    val negotiated = peer.connectionContext.serverGuid
                    if (revoke) {
                        assertEquals(expected, negotiated)
                        allowed = false
                    } else {
                        assertNotEquals(expected, negotiated)
                        expected = negotiated
                    }
                    object : Connection(peer) {
                        override fun getConnectionContext() = peer.connectionContext
                        override fun authenticate(context: AuthenticationContext): Session =
                            throw AssertionError("Authentication must not be reached")
                    }
                }
            }
            library.use {
                loginRequired { it.browse(folder) }
                allowed = true
                loginRequired { it.browse(folder) }
                assertEquals(1, connections)
            }
        }
        verify(revoke = false)
        verify(revoke = true)
    }
}
