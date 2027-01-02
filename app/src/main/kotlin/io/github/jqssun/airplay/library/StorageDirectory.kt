// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import android.content.ContentResolver
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.IdentityHashMap

/** One exact movie in one authorized listing. Storage URIs never reach Media3 or the remote. */
internal class MovieFiles(
    val directoryKey: String, val movieKey: String, val local: Boolean,
    val reader: () -> MediaReader, val subtitles: (Entry) -> Subtitles?
)

internal fun SmbLibrary.movieFiles(folder: Folder, item: Entry) = MovieFiles(
    folderIdentity(folder, account), item.identity(folder, account), false,
    { reader(folder, item) }, { subtitles(folder, it) }
)

internal fun storagePicker() = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
    .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

internal const val STORAGE_LOST = "存储设备已断开、文件已变更或无权读取，请重新选择目录。"

private fun unavailable(): Nothing = throw LibraryFailure(STORAGE_LOST, action = LibraryAction.REFRESH)

private inline fun <T> storageRead(block: () -> T): T = try {
    block()
} catch (e: LibraryFailure) {
    throw e
} catch (_: Exception) {
    unavailable()
}

private val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
    Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)

private fun Cursor.entry(): Entry? {
    val name = getString(1) ?: return null
    if (!validName(name)) return null
    return Entry(name, getString(2) == Document.MIME_TYPE_DIR, getLong(3).coerceAtLeast(0), getLong(4))
}

private fun storageKey(vararg fields: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update("local-tree".toByteArray())
    for (field in fields) {
        val bytes = field.toByteArray()
        digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }
    return digest.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}

internal class StorageDirectory private constructor(
    private val resolver: ContentResolver, private val tree: Uri, private val parent: String,
    private val documents: IdentityHashMap<Entry, String>, val catalog: Catalog
) {
    private val key = storageKey(tree.toString(), parent)
    private fun uri(id: String) = DocumentsContract.buildDocumentUriUsingTree(tree, id)
    private fun id(entry: Entry) = documents[entry] ?: unavailable()

    fun child(entry: Entry): String {
        if (!entry.directory) unavailable()
        return id(entry)
    }

    /** Recheck the grant even while playback is paused or entirely buffered. */
    fun accessible(movie: Entry?): Boolean = try {
        val expected = if (movie == null) parent else id(movie)
        resolver.query(uri(expected), columns, null, null, null)?.use { rows ->
            rows.moveToFirst() && rows.getString(0) == expected &&
                if (movie == null) rows.getString(2) == Document.MIME_TYPE_DIR else rows.entry() == movie
        } == true
    } catch (_: Exception) { false }

    fun files(movie: Entry): MovieFiles {
        if (!movie.isVideo) unavailable()
        val identity = storageKey(key, id(movie), movie.name, movie.size.toString(), movie.modified.toString())
        return MovieFiles(key, identity, true, { open(movie) }) { entry ->
            if (catalog.sidecars(movie).none { it.entry === entry }) return@MovieFiles null
            val format = SubtitleFormat.forExtension(entry.extension) ?: return@MovieFiles null
            val bytes = ByteArray(entry.size.toInt())
            open(entry).use { reader ->
                val chunk = ByteArray(minOf(bytes.size, 65536))
                var pos = 0
                while (pos < bytes.size) {
                    if (Thread.currentThread().isInterrupted) unavailable()
                    val n = reader.read(pos.toLong(), chunk, minOf(chunk.size, bytes.size - pos))
                    chunk.copyInto(bytes, pos, 0, n)
                    pos += n
                }
            }
            Subtitles.parse(bytes, format)
        }
    }

    private fun open(entry: Entry): MediaReader = storageRead {
        if (!accessible(entry)) unavailable()
        val descriptor = resolver.openFileDescriptor(uri(id(entry)), "r") ?: unavailable()
        val input = ParcelFileDescriptor.AutoCloseInputStream(descriptor)
        try {
            if (input.channel.size() != entry.size || !accessible(entry)) unavailable()
            object : MediaReader {
                override fun read(at: Long, buffer: ByteArray, count: Int): Int = storageRead {
                    if (at < 0 || at >= entry.size) unavailable()
                    val n = input.channel.read(ByteBuffer.wrap(buffer, 0, count), at)
                    if (n <= 0) unavailable()
                    n
                }
                override fun close() = input.close()
            }
        } catch (e: Throwable) {
            input.close()
            throw e
        }
    }

    companion object {
        fun list(resolver: ContentResolver, tree: Uri, childId: String? = null): StorageDirectory = storageRead {
            if (tree.scheme != "content" || tree.authority.isNullOrBlank() ||
                !DocumentsContract.isTreeUri(tree)) unavailable()
            val parent = childId ?: DocumentsContract.getTreeDocumentId(tree)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
            val entries = mutableListOf<Entry>()
            val documents = IdentityHashMap<Entry, String>()
            val seen = mutableSetOf<String>()
            var limited = false
            resolver.query(children, columns, null, null, null)?.use { rows ->
                var count = 0
                while (rows.moveToNext()) {
                    if (++count > 2000) { limited = true; break }
                    val id = rows.getString(0) ?: continue
                    val entry = rows.entry() ?: continue
                    if (id == parent || !seen.add(id)) continue
                    entries += entry
                    documents[entry] = id
                }
            } ?: unavailable()
            StorageDirectory(resolver, tree, parent, documents, Catalog(entries, limited))
        }
    }
}
