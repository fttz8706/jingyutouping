// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SavedLoginStoreTest {
    private val app = RuntimeEnvironment.getApplication()
    private fun newKey() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val key = newKey()
    private val vault = LoginVault(app) { key }
    private val store = LibraryStore(app, vault)
    private val first = Folder.parse("192.168.1.10", "共享/旅行")
    private val second = first.child("冬天")
    private val moved = first.copy(host = "192.168.1.11")
    private val guid = UUID.randomUUID()
    private val account = "sample-viewer"
    private val password = "test-only-password"

    private suspend fun save(folder: Folder, user: String = account): UUID {
        SavedLogin(user, password.toCharArray(), guid).use {
            assertTrue(store.rememberLogin(folder, it))
        }
        return requireNotNull(store.loginId(folder))
    }

    private suspend fun verify(folder: Folder, id: UUID, user: String = account) {
        val reopened = LibraryStore(app, LoginVault(app) { key })
        assertEquals(id, reopened.loginId(folder))
        requireNotNull(reopened.readLogin(folder, id)).use {
            assertEquals(user, it.account)
            assertEquals(guid, it.serverGuid)
            assertTrue(it.password.contentEquals(password.toCharArray()))
        }
    }

    @Test fun onlyExactFavoritesKeepTheirLoginAcrossReorderRenameAndReopen() = runBlocking {
        store.favorites = listOf(first)
        SavedLogin(account, password.toCharArray(), guid).use {
            assertFalse(store.rememberLogin(second, it))
        }
        assertNull(store.loginId(second))
        val id = save(first)
        store.favorites = listOf(second, moved, first)
        store.rename(first, "客厅")
        store.rename(moved, "客厅")
        assertNull(store.readLogin(moved, id))
        assertNull(store.readLogin(second, id))
        verify(first, id)
        val prefs = app.getSharedPreferences("library", 0).all.toString()
        assertFalse(prefs.contains(account))
        assertFalse(prefs.contains(password))
        assertFalse(prefs.contains(guid.toString()))
    }

    @Test fun replacementRevokesOldHandleAndIgnoresStaleForgetRequests() = runBlocking {
        store.favorites = listOf(first, second)
        val old = save(first)
        val sibling = save(second)
        val next = save(first, "other-viewer")
        assertNotEquals(old, next)
        assertNull(store.readLogin(first, old))
        assertNull(vault.read(old, first))
        store.forgetLogin(first, old)
        store.forgetLogin(second, next)
        verify(first, next, "other-viewer")
        verify(second, sibling)
    }

    @Test fun removalAndAddressChangeNeverTransferOrRestoreSavedLogins() = runBlocking {
        store.favorites = listOf(first, second)
        val old = save(first)
        val sibling = save(second)
        assertTrue(store.updateFavoriteAddress(first, moved))
        assertNull(store.loginId(moved))
        assertNull(store.readLogin(moved, old))
        assertNull(vault.read(old, first))
        verify(second, sibling)
        store.favorites = listOf(first, moved)
        store.favorites = listOf(first, second, moved)
        assertNull(store.loginId(first))
        assertNull(store.loginId(second))
        assertNull(store.readLogin(second, sibling))
        assertNull(vault.read(sibling, second))
    }

    @Test fun forgettingLeavesFavoriteAndAliasIntactAndRequiresANewSave() = runBlocking {
        store.favorites = listOf(first)
        store.rename(first, "家庭")
        val previous = save(first)
        store.forgetLogin(first, previous)
        assertEquals(listOf(first), store.favorites)
        assertEquals("家庭", store.alias(first))
        assertNull(store.loginId(first))
        assertNull(vault.read(previous, first))
        val next = save(first)
        assertNotEquals(previous, next)
        assertNull(store.readLogin(first, previous))
        verify(first, next)
    }

    @Test fun removingAndReaddingTheFolderDuringEncryptionInvalidatesThePendingSave() = runBlocking {
        store.favorites = listOf(first)
        val pending = LibraryStore(app, LoginVault(app) { create ->
            if (create) {
                store.favorites = emptyList()
                store.favorites = listOf(first)
            }
            key
        })
        SavedLogin(account, password.toCharArray(), guid).use {
            assertFalse(pending.rememberLogin(first, it))
        }
        assertNull(store.loginId(first))
    }

    @Test fun wrongOrUnavailableKeyCannotReadOrReplaceAnExistingLogin() = runBlocking {
        store.favorites = listOf(first)
        val id = save(first)
        val wrong = newKey()
        assertNull(LibraryStore(app, LoginVault(app) { wrong }).readLogin(first, id))
        val locked = LibraryStore(app, LoginVault(app) { null })
        assertNull(locked.readLogin(first, id))
        SavedLogin("other-viewer", password.toCharArray(), guid).use {
            assertFalse(locked.rememberLogin(first, it))
        }
        verify(first, id)
    }
}
