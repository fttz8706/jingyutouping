// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.Folder
import io.github.jqssun.airplay.library.LoginVault
import io.github.jqssun.airplay.library.SavedLogin
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.security.KeyStoreException
import java.util.UUID
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LoginVaultTest {
    private val app = RuntimeEnvironment.getApplication()
    private val folder = Folder.parse("192.168.0.8", "共享/影片")
    private val guid = UUID.randomUUID()
    private val id = UUID.randomUUID()
    private val account = "家庭-viewer"
    private val sample = " 模拟口令🔑-1234 "
    private fun newKey() = KeyGenerator.getInstance("AES").run { init(256); generateKey() }
    private val key = newKey()
    private val vault = LoginVault(app) { key }
    private fun file(handle: UUID = id) = File(app.noBackupFilesDir, "login-$handle")
    private fun save(handle: UUID = id) {
        SavedLogin(account, sample.toCharArray(), guid).use { assertTrue(vault.save(handle, folder, it)) }
    }

    @Test fun survivesReopeningWithoutPlaintextAndClosingWipesBothPasswordArrays() {
        val input = sample.toCharArray()
        SavedLogin(account, input, guid).use {
            assertFalse(it.toString().contains(account))
            assertFalse(it.toString().contains(sample))
            assertTrue(vault.save(id, folder, it))
        }
        assertTrue(input.all { it == '\u0000' })
        val data = file().readBytes()
        for (charset in listOf(Charsets.UTF_8, Charsets.UTF_16BE, Charsets.UTF_16LE)) {
            val contents = String(data, charset)
            for (field in listOf(account, sample, folder.host, folder.label)) assertFalse(contents.contains(field))
        }
        val restored = requireNotNull(LoginVault(app) { key }.read(id, folder))
        restored.use {
            assertEquals(guid, it.serverGuid)
            assertEquals(account, it.account)
            assertArrayEquals(sample.toCharArray(), it.password)
        }
        assertTrue(restored.password.all { it == '\u0000' })
    }

    @Test fun handleHostPathAndKeyAreBoundToTheRecord() {
        save()
        val otherId = UUID.randomUUID()
        save(otherId)
        val original = file().readBytes()
        assertFalse(original.copyOfRange(1, 13).contentEquals(file(otherId).readBytes().copyOfRange(1, 13)))
        file(otherId).writeBytes(original)
        assertNull(vault.read(otherId, folder))
        assertNull(vault.read(id, folder.copy(host = "192.168.0.9")))
        assertNull(vault.read(id, folder.child("其他")))
        assertNull(LoginVault(app) { newKey() }.read(id, folder))
        assertArrayEquals(original, file().readBytes())
    }

    @Test fun corruptTruncatedUnknownAndOversizedRecordsStayClosed() {
        save()
        val data = file().readBytes()
        for (index in listOf(0, 1, 13, data.lastIndex)) {
            val changed = data.clone()
            changed[index] = (changed[index].toInt() xor 1).toByte()
            file().writeBytes(changed)
            assertNull(vault.read(id, folder))
        }
        file().writeBytes(data.copyOf(data.size - 1))
        assertNull(vault.read(id, folder))
        file().writeBytes(ByteArray(16_384))
        assertNull(LoginVault(app) { throw AssertionError("Unexpected key access") }.read(id, folder))
    }

    @Test fun missingOrUnavailableKeyNeverFallsBackAndDeletionWorksWithoutIt() {
        save()
        val missing = LoginVault(app) { create -> assertFalse(create); null }
        assertNull(missing.read(id, folder))
        val broken = LoginVault(app) { throw KeyStoreException() }
        assertNull(broken.read(id, folder))
        val other = UUID.randomUUID()
        SavedLogin(account, sample.toCharArray(), guid).use { assertFalse(broken.save(other, folder, it)) }
        assertFalse(file(other).exists())
        val noKeyAccess = LoginVault(app) { throw AssertionError("Unexpected key access") }
        noKeyAccess.delete(id)
        noKeyAccess.delete(id)
        assertFalse(file().exists())
        assertNull(vault.read(id, folder))
    }

    @Test fun invalidIdentityOrFieldsAreRejectedBeforeWriting() {
        val unavailable = LoginVault(app) { throw AssertionError("Unexpected key access") }
        for (login in listOf(
            SavedLogin(account, sample.toCharArray(), UUID(0, 0)),
            SavedLogin("   ", sample.toCharArray(), guid),
            SavedLogin("x\ny", sample.toCharArray(), guid),
            SavedLogin("a".repeat(1025), sample.toCharArray(), guid),
            SavedLogin(account, charArrayOf(), guid),
            SavedLogin(account, CharArray(1025) { 'a' }, guid)
        )) {
            login.use { assertFalse(unavailable.save(id, folder, it)) }
        }
        assertFalse(file().exists())
    }
}
