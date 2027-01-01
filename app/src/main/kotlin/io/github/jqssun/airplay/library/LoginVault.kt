// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Owns its password array. Never include the fields in toString or a diagnostic message. */
internal class SavedLogin(val account: String, val password: CharArray, val serverGuid: UUID) : Closeable {
    override fun close() = password.fill('\u0000')
}

private const val ALIAS = "jingyu.library.login.v1"
private const val PROVIDER = "AndroidKeyStore"

@Synchronized
private fun deviceKey(create: Boolean): SecretKey? {
    val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
    if (store.containsAlias(ALIAS)) return store.getKey(ALIAS, null) as? SecretKey
    if (!create) return null
    val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setKeySize(256)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setRandomizedEncryptionRequired(true)
        .build()
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
        init(spec)
        generateKey()
    }
}

/** One opaque file per saved login. The caller publishes a fresh handle only after save succeeds. */
internal class LoginVault(
    private val context: Context,
    val profile: WatchProfile = WatchProfile.DEFAULT,
    private val key: (create: Boolean) -> SecretKey? = ::deviceKey
) {
    // The default profile keeps the existing file names and authenticated data byte for byte.
    private val scope = profile.storageName("login")
    private fun file(id: UUID) = File(requireNotNull(context.noBackupFilesDir), "$scope-$id")

    private fun binding(id: UUID, folder: Folder) =
        "$scope/$VERSION/$id/${folder.host}/${folder.label}".toByteArray(Charsets.UTF_8)

    private fun valid(login: SavedLogin) = login.serverGuid != ZERO &&
        login.account.length in 1..MAX_CHARS && login.account.isNotBlank() && login.account.none { it.isISOControl() } &&
        login.password.size in 1..MAX_CHARS && '\u0000' !in login.password

    fun save(id: UUID, folder: Folder, login: SavedLogin): Boolean {
        if (!valid(login)) return false
        return try {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.ENCRYPT_MODE, key(true) ?: return false)
            val iv = cipher.iv
            if (iv.size != IV_BYTES) return false
            cipher.updateAAD(binding(id, folder))
            // Store UTF-16 code units directly to avoid an immutable copy of the password.
            val plain = ByteBuffer.allocate(HEADER_BYTES + 2 * (login.account.length + login.password.size))
            val sealed = try {
                plain.putLong(login.serverGuid.mostSignificantBits).putLong(login.serverGuid.leastSignificantBits)
                plain.putShort(login.account.length.toShort())
                login.account.forEach { plain.putChar(it) }
                login.password.forEach { plain.putChar(it) }
                cipher.doFinal(plain.array())
            } finally { plain.array().fill(0) }
            val target = file(id)
            if (!target.createNewFile()) return false
            try {
                target.outputStream().use {
                    it.write(VERSION)
                    it.write(iv)
                    it.write(sealed)
                    it.fd.sync()
                }
                true
            } catch (e: Exception) {
                target.delete()
                throw e
            }
        } catch (_: Exception) { false }
    }

    fun read(id: UUID, folder: Folder): SavedLogin? {
        return try {
            val source = file(id)
            val size = source.length()
            if (size !in MIN_RECORD..MAX_RECORD) return null
            val iv = ByteArray(IV_BYTES)
            val sealed = ByteArray(size.toInt() - 1 - IV_BYTES)
            DataInputStream(source.inputStream()).use {
                if (it.read() != VERSION) return null
                it.readFully(iv)
                it.readFully(sealed)
                if (it.read() != -1) return null
            }
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key(false) ?: return null, GCMParameterSpec(128, iv))
            cipher.updateAAD(binding(id, folder))
            val plain = cipher.doFinal(sealed)
            try {
                val buffer = ByteBuffer.wrap(plain)
                val guid = UUID(buffer.long, buffer.long)
                val length = buffer.short.toInt()
                val remaining = buffer.remaining() / 2 - length
                if (buffer.remaining() % 2 != 0 || length !in 1..MAX_CHARS || remaining !in 1..MAX_CHARS) return null
                val chars = CharArray(length) { buffer.char }
                val account = try { String(chars) } finally { chars.fill('\u0000') }
                val login = SavedLogin(account, CharArray(remaining) { buffer.char }, guid)
                if (valid(login)) login else {
                    login.close()
                    null
                }
            } finally { plain.fill(0) }
        } catch (_: Exception) { null }
    }

    fun delete(id: UUID) {
        // Revocation removes the handle independently, including when the keystore is unavailable.
        try { file(id).delete() } catch (_: Exception) {}
    }

    /** Include orphaned ciphertext left by an interrupted save, without opening the keystore. */
    fun deleteProfileFiles(): Boolean {
        if (profile.id == null) return false
        val files = context.noBackupFilesDir?.listFiles { _, name -> name.startsWith("$scope-") }
            ?: return false
        return files.all { it.delete() || !it.exists() }
    }

    private companion object {
        const val CIPHER = "AES/GCM/NoPadding"
        const val VERSION = 1
        const val IV_BYTES = 12
        const val MAX_CHARS = 1024
        const val HEADER_BYTES = 16 + 2 // Server GUID and account length.
        const val OVERHEAD = 1L + IV_BYTES + 16 + HEADER_BYTES // Version, IV, tag and payload header.
        const val MIN_RECORD = OVERHEAD + 4
        const val MAX_RECORD = OVERHEAD + 4 * MAX_CHARS
        val ZERO = UUID(0, 0)
    }
}
