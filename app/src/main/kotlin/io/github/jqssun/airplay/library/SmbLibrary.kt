// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition.FILE_OPEN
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
import java.net.SocketException
import java.net.SocketTimeoutException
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
        NtStatus.STATUS_LOGON_FAILURE, NtStatus.STATUS_ACCESS_DENIED, NtStatus.STATUS_PASSWORD_EXPIRED ->
            LibraryFailure("请核对 Mac 账户、密码及共享文件夹的读取权限", action = LibraryAction.LOGIN)
        NtStatus.STATUS_BAD_NETWORK_NAME, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND,
        NtStatus.STATUS_OBJECT_NAME_NOT_FOUND ->
            LibraryFailure("找不到目录或影片，请核对共享名称并刷新", action = LibraryAction.REFRESH)
        else -> LibraryFailure("无法读取共享，请检查 Mac 是否唤醒、地址和 SMB 文件共享设置")
    }
}

/** The UI owns the login until it leaves the library. No credentials in URIs, logs or storage. */
internal class SmbLibrary(
    val account: String,
    password: String,
    private val connect: (SMBClient, String) -> Connection = { client, host -> client.connect(host) }
) : Closeable {
    private val secret = password.toCharArray()
    private var closed = false

    @Synchronized
    override fun close() {
        closed = true
        secret.fill('\u0000')
    }

    @Synchronized
    private fun login(): AuthenticationContext {
        if (closed) throw LibraryFailure("请重新连接共享", action = LibraryAction.LOGIN)
        return AuthenticationContext(account, secret, "")
    }

    private fun <T> open(folder: Folder, block: (SMBClient, DiskShare) -> T): T {
        synchronized(this) { if (closed) throw LibraryFailure("请重新连接共享", action = LibraryAction.LOGIN) }
        val client = SMBClient(SmbConfig.builder().withSigningRequired(true)
            .withDfsEnabled(false).withDirectoryLeasingEnabled(false)
            // Bound individual operations. A paused player can leave a healthy socket idle for minutes.
            .withTimeout(8, TimeUnit.SECONDS).build())
        try {
            val connection = connect(client, folder.host)
            val auth = login()
            val session = try { connection.authenticate(auth) } finally { auth.password.fill('\u0000') }
            val share = session.connectShare(folder.share) as DiskShare
            return block(client, share)
        } catch (e: Throwable) {
            runCatching { client.close() }
            if (e is Exception || e is LinkageError) throw connectionFailure(e)
            throw e
        }
    }

    fun browse(folder: Folder): Catalog = open(folder) { client, share ->
        client.use {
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
        }
    }

    fun reader(folder: Folder, entry: Entry): MediaReader {
        require(entry.isVideo)
        return openReader(folder, entry)
    }

    fun subtitles(folder: Folder, entry: Entry): Subtitles? {
        if (entry.directory || entry.extension != "srt" || entry.size !in 1L..Subtitles.MAX_BYTES.toLong()) return null
        val bytes = ByteArray(entry.size.toInt())
        openReader(folder, entry).use { source ->
            val chunk = ByteArray(64 * 1024)
            var at = 0
            while (at < bytes.size) {
                val count = source.read(at.toLong(), chunk, minOf(bytes.size - at, chunk.size))
                chunk.copyInto(bytes, at, 0, count)
                at += count
            }
        }
        return Subtitles.parse(bytes)
    }

    private fun openReader(folder: Folder, entry: Entry): MediaReader = open(folder) { client, share ->
        val file = share.openFile(entry.remotePath(folder),
            setOf(AccessMask.FILE_READ_DATA, AccessMask.FILE_READ_ATTRIBUTES),
            null, SMB2ShareAccess.ALL, FILE_OPEN, null)
        val info = file.fileInformation
        if (info.standardInformation.endOfFile != entry.size ||
            info.basicInformation.lastWriteTime.windowsTimeStamp != entry.modified ||
            info.basicInformation.fileAttributes and HIDDEN != 0L) {
            throw LibraryFailure("文件已变更，请刷新目录后重新选择", action = LibraryAction.REFRESH)
        }
        object : MediaReader {
            override fun read(at: Long, buffer: ByteArray, count: Int): Int {
                val n = try { file.read(buffer, at, 0, count) }
                catch (e: Exception) { throw connectionFailure(e) }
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

    private companion object {
        val HIDDEN = FileAttributes.FILE_ATTRIBUTE_HIDDEN.value or FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT.value
    }
}

internal interface MediaReader : Closeable {
    fun read(at: Long, buffer: ByteArray, count: Int): Int
}
