// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition.FILE_OPEN
import com.hierynomus.mssmb2.SMB2CreateOptions.FILE_OPEN_REPARSE_POINT
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.protocol.transport.TransportException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.share.DiskShare
import java.io.Closeable
import java.io.EOFException
import java.lang.ref.WeakReference
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal fun connectionFailure(error: Throwable): LibraryFailure {
    val causes = generateSequence(error) { it.cause }.take(10).toList()
    causes.filterIsInstance<LibraryFailure>().firstOrNull()?.let { return it }
    if (causes.any { it is InterruptedException }) {
        Thread.currentThread().interrupt()
        return LibraryFailure("读取已取消")
    }
    // Explicit SMB status wins over socket exceptions deeper in the chain.
    val api = causes.filterIsInstance<SMBApiException>().firstOrNull()
    val status = api?.status
    val transient = if (api != null) when (status) {
        NtStatus.STATUS_TIMEOUT, NtStatus.STATUS_IO_TIMEOUT, NtStatus.STATUS_CONNECTION_DISCONNECTED,
        NtStatus.STATUS_CONNECTION_RESET, NtStatus.STATUS_NETWORK_NAME_DELETED, NtStatus.STATUS_FILE_CLOSED,
        NtStatus.STATUS_USER_SESSION_DELETED, NtStatus.STATUS_NETWORK_SESSION_EXPIRED -> true
        else -> false
    } else causes.any {
        it is SocketException || it is SocketTimeoutException || it is TimeoutException ||
            it is EOFException || (it is TransportException && it.cause == null)
    }
    if (transient) return LibraryFailure("连接中断，请确认 Mac 已唤醒并检查家庭网络", retryable = true)
    return when (status) {
        NtStatus.STATUS_LOGON_FAILURE, NtStatus.STATUS_ACCESS_DENIED, NtStatus.STATUS_PASSWORD_EXPIRED,
        NtStatus.STATUS_ACCOUNT_DISABLED ->
            LibraryFailure("请核对 Mac 账户、密码及共享文件夹的读取权限", action = LibraryAction.LOGIN)
        NtStatus.STATUS_BAD_NETWORK_NAME, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND,
        NtStatus.STATUS_OBJECT_NAME_NOT_FOUND ->
            LibraryFailure("找不到目录或影片，请核对共享名称并刷新", action = LibraryAction.REFRESH)
        else -> LibraryFailure("无法读取共享，请检查 Mac 是否唤醒、地址和 SMB 文件共享设置")
    }
}

/** The UI owns this session. Only an explicit save may take a copy from a successful manual login. */
internal class SmbLibrary private constructor(
    val account: String,
    private val secret: CharArray,
    private val binding: Binding?,
    private val connect: (SMBClient, String) -> Connection
) : Closeable {
    constructor(
        account: String, password: String,
        connect: (SMBClient, String) -> Connection = { client, host -> client.connect(host) }
    ) : this(account, password.toCharArray(), null, connect)

    private class Binding(val host: String, val guid: UUID, val stillAllowed: () -> Boolean)
    private class Listing(val guid: UUID? = null, catalog: Catalog? = null) {
        // Refreshing favorites must not pin their catalogs in memory.
        val catalog = WeakReference(catalog)
    }
    val usesSavedLogin get() = binding != null
    private val listed = linkedMapOf<Folder, Listing>()
    private var closed = false

    @Synchronized
    override fun close() {
        closed = true
        secret.fill('\u0000')
        listed.clear()
    }

    @Synchronized
    fun snapshotLogin(folder: Folder): SavedLogin? {
        if (closed || usesSavedLogin) return null
        val guid = listed[folder]?.guid ?: return null
        return SavedLogin(account, secret.copyOf(), guid)
    }

    private fun rejectLogin(): Nothing {
        close()
        throw LibraryFailure("无法核对已保存的登录，请确认 Mac 后手动登录", action = LibraryAction.LOGIN)
    }

    @Synchronized
    private fun checkAccess(folder: Folder) {
        if (closed) throw LibraryFailure("请重新连接共享", action = LibraryAction.LOGIN)
        val saved = binding ?: return
        if (folder.host != saved.host || saved.guid == ZERO || secret.isEmpty() || '\u0000' in secret) rejectLogin()
        val allowed = try { saved.stillAllowed() } catch (_: Exception) { false }
        if (!allowed || closed) rejectLogin()
    }

    /** Recheck a local revocation after asynchronous work on a successful listing. */
    fun isLoginActive(folder: Folder): Boolean = try {
        checkAccess(folder)
        true
    } catch (_: LibraryFailure) {
        false
    }

    @Synchronized
    private fun login(folder: Folder, guid: UUID?): AuthenticationContext {
        checkAccess(folder)
        // The negotiated GUID can detect a change, but cannot authenticate a computer by itself.
        if (binding != null && binding.guid != guid) rejectLogin()
        return AuthenticationContext(account, secret, "")
    }

    private fun <T> open(folder: Folder, listing: Listing? = null, block: (SMBClient, DiskShare, UUID?) -> T): T {
        checkAccess(folder)
        val client = SMBClient(SmbConfig.builder().withSigningRequired(true)
            .withDfsEnabled(false).withDirectoryLeasingEnabled(false)
            // Bound individual operations. A paused player can leave a healthy socket idle for minutes.
            .withTimeout(8, TimeUnit.SECONDS).build())
        try {
            val connection = connect(client, folder.host)
            val guid = connection.connectionContext?.serverGuid?.takeUnless { it == ZERO }
            if (listing != null && (listing.guid != guid || !isCurrent(folder, listing))) {
                throw LibraryFailure("目录已变更，请刷新后重试", action = LibraryAction.REFRESH)
            }
            val auth = login(folder, guid)
            val session = try {
                connection.authenticate(auth)
            } catch (e: SMBApiException) {
                if (usesSavedLogin && connectionFailure(e).action == LibraryAction.LOGIN) close()
                throw e
            } finally { auth.password.fill('\u0000') }
            val share = session.connectShare(folder.share) as DiskShare
            return block(client, share, guid)
        } catch (e: Throwable) {
            runCatching { client.close() }
            if (e is Exception || e is LinkageError) throw connectionFailure(e)
            throw e
        }
    }

    fun browse(folder: Folder): Catalog {
        // Invalidate the old listing before I/O. A cancelled favorites scan can finish
        // after a newer directory request and must never replace its authorization.
        val pending = Listing()
        synchronized(this) {
            if (closed) throw LibraryFailure("请重新连接共享", action = LibraryAction.LOGIN)
            listed.remove(folder)
            listed[folder] = pending
            if (listed.size > LibraryStore.MAX_FOLDERS + 1) listed.remove(listed.keys.first())
        }
        return open(folder) { client, share, guid ->
            val catalog = client.use { listDirectory(share, folder) }
            synchronized(this) {
                if (listed[folder] === pending) listed[folder] = Listing(guid, catalog)
            }
            catalog
        }
    }

    private fun listDirectory(share: DiskShare, folder: Folder): Catalog =
        share.openDirectory(folder.path, setOf(AccessMask.FILE_LIST_DIRECTORY, AccessMask.FILE_READ_ATTRIBUTES),
            null, SMB2ShareAccess.ALL, FILE_OPEN, null).use { directory ->
            val entries = mutableListOf<Entry>()
            var count = 0
            for (item in directory) {
                if (++count > 2000) break
                val name = item.fileName
                val flags = item.fileAttributes
                if (!validName(name) || flags and HIDDEN != 0L) continue
                val dir = flags and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L
                if (dir && (folder.components.size >= 32 || folder.label.length + name.length >= 1024)) continue
                entries += Entry(name, dir, item.endOfFile.coerceAtLeast(0), item.lastWriteTime.windowsTimeStamp)
            }
            Catalog(entries, limited = count > 2000)
        }

    fun reader(folder: Folder, entry: Entry): MediaReader {
        require(entry.isVideo)
        return openReader(folder, entry)
    }

    fun subtitles(folder: Folder, entry: Entry): Subtitles? {
        if (entry.directory || entry.size !in 1L..Subtitles.MAX_BYTES.toLong()) return null
        val format = SubtitleFormat.forExtension(entry.extension) ?: return null
        val listing = synchronized(this) { listed[folder] } ?: return null
        if (listing.catalog.get()?.containsCaption(entry) != true) return null
        val captions = Subtitles.parse(readSidecar(folder, entry, listing), format)
        checkAccess(folder)
        return captions.takeIf { isCurrent(folder, listing) }
    }

    @Synchronized
    private fun isCurrent(folder: Folder, listing: Listing) = listed[folder] === listing

    fun movieDetails(folder: Folder, entry: Entry): MovieDetails {
        checkAccess(folder)
        val listing = synchronized(this) { listed[folder] }
        if (listing == null || !entry.isVideo || listing.catalog.get()?.items?.any { it === entry } != true) {
            throw LibraryFailure("请刷新目录后重新选择影片", action = LibraryAction.REFRESH)
        }
        val details = probeMovie(entry) { openReader(folder, entry, listing) }
        checkAccess(folder)
        if (!isCurrent(folder, listing)) throw LibraryFailure("目录已变更，请刷新后重试", action = LibraryAction.REFRESH)
        return details
    }

    fun posterBytes(folder: Folder, entry: Entry): ByteArray? {
        val listing = synchronized(this) { listed[folder] } ?: return null
        if (listing.catalog.get()?.containsPoster(entry) != true) return null
        val bytes = readSidecar(folder, entry, listing)
        checkAccess(folder)
        return bytes.takeIf { isCurrent(folder, listing) }
    }

    private fun readSidecar(folder: Folder, entry: Entry, listing: Listing): ByteArray {
        val bytes = ByteArray(entry.size.toInt())
        openReader(folder, entry, listing).use { source ->
            val chunk = ByteArray(64 * 1024)
            var at = 0
            while (at < bytes.size) {
                if (Thread.currentThread().isInterrupted || !isCurrent(folder, listing)) {
                    throw LibraryFailure("字幕或封面读取已取消")
                }
                val count = source.read(at.toLong(), chunk, minOf(bytes.size - at, chunk.size))
                chunk.copyInto(bytes, at, 0, count)
                at += count
            }
        }
        return bytes
    }

    private fun openReader(
        folder: Folder, entry: Entry, listing: Listing? = null
    ): MediaReader = open(folder, listing) { client, share, _ ->
        val file = share.openFile(entry.remotePath(folder),
            setOf(AccessMask.FILE_READ_DATA, AccessMask.FILE_READ_ATTRIBUTES),
            null, SMB2ShareAccess.ALL, FILE_OPEN, if (listing == null) null else setOf(FILE_OPEN_REPARSE_POINT))
        fun verify() {
            val info = file.fileInformation
            if (info.standardInformation.endOfFile != entry.size ||
                info.basicInformation.lastWriteTime.windowsTimeStamp != entry.modified ||
                info.basicInformation.fileAttributes and HIDDEN != 0L) {
                throw LibraryFailure("文件已变更，请刷新目录后重新选择", action = LibraryAction.REFRESH)
            }
        }
        verify()
        object : MediaReader {
            override fun read(at: Long, buffer: ByteArray, count: Int): Int {
                if (listing != null && !isCurrent(folder, listing)) {
                    throw LibraryFailure("目录已变更，请刷新后重试", action = LibraryAction.REFRESH)
                }
                val n = try {
                    val read = file.read(buffer, at, 0, count)
                    if (listing != null && at + read == entry.size) verify()
                    read
                } catch (e: Exception) { throw connectionFailure(e) }
                if (n <= 0) throw LibraryFailure("影片读取中断，请检查网络或刷新目录", retryable = true)
                return n
            }

            override fun close() {
                // The client exclusively owns this connection. A forced close also releases the
                // remote handles if the Mac has gone offline during playback.
                client.close()
            }
        }
    }

    companion object {
        private val HIDDEN = FileAttributes.FILE_ATTRIBUTE_HIDDEN.value or FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT.value
        private val ZERO = UUID(0, 0)

        /** Only after the user has explicitly checked the original Mac for this favorite. */
        fun fromSaved(
            folder: Folder, login: SavedLogin, stillAllowed: () -> Boolean,
            connect: (SMBClient, String) -> Connection = { client, host -> client.connect(host) }
        ) = SmbLibrary(login.account, login.password.copyOf(), Binding(folder.host, login.serverGuid, stillAllowed), connect)
    }
}

internal interface MediaReader : Closeable {
    fun read(at: Long, buffer: ByteArray, count: Int): Int
}
