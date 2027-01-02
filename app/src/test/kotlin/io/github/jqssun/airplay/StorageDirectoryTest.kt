// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import io.github.jqssun.airplay.library.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Volumes A and B intentionally have identical names, contents and timestamps. */
class StorageFixture : ContentProvider() {
    companion object {
        const val AUTHORITY = "fixture.storage"
        fun install(): StorageFixture = Robolectric.setupContentProvider(StorageFixture::class.java, AUTHORITY)
        fun tree(volume: String = "A"): Uri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "$volume:root")
    }

    val video = File("../docs/JingyuCast-Sync.mp4")
    private val files = mapOf("film" to video, "zh" to File("../docs/JingyuCast-Sync.zh-Hans.ass"),
        "en" to File("../docs/JingyuCast-Sync.en.vtt"))
    @Volatile var connected = true
    var version = 1L
    var extra = 0
    var opened = 0

    internal fun list(volume: String = "A", child: String? = null) =
        StorageDirectory.list(RuntimeEnvironment.getApplication().contentResolver, tree(volume), child)

    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
        if (!connected) throw SecurityException()
        val volume = DocumentsContract.getTreeDocumentId(uri).substringBefore(':')
        val doc = DocumentsContract.getDocumentId(uri)
        require(doc.startsWith("$volume:"))
        val result = MatrixCursor(requireNotNull(projection))
        val key = doc.substringAfter(':')
        fun row(id: String, name: String) {
            val file = files[id]
            result.addRow(arrayOf<Any>("$volume:$id", name, if (file == null) Document.MIME_TYPE_DIR else "video/mp4",
                file?.length() ?: 0L, version))
        }
        if (uri.lastPathSegment == "children") {
            if (key == "root") row("sub", "子目录")
            row("film", "旅行.mp4")
            row("zh", "旅行.zh-Hans.ass")
            row("en", "旅行.en.vtt")
            row("hidden", ".隐藏")
            repeat(extra) { row("d$it", "目录$it") }
        } else when (key) {
            "root" -> row(key, "家庭影片")
            "sub" -> row(key, "子目录")
            "film" -> row(key, "旅行.mp4")
            "zh" -> row(key, "旅行.zh-Hans.ass")
            "en" -> row(key, "旅行.en.vtt")
        }
        return result
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (!connected) throw SecurityException()
        assertEquals("r", mode)
        opened++
        return ParcelFileDescriptor.open(files.getValue(DocumentsContract.getDocumentId(uri).substringAfter(':')),
            ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?): Uri = error("write")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = error("write")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = error("write")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StorageDirectoryTest {
    private val fixture = StorageFixture.install()
    private fun StorageDirectory.movie() = catalog.items.single { it.isVideo }

    @Test fun pickerNeedsOnlyLocalReadAccessAndRawPathsAreRejected() {
        val intent = storagePicker()
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, intent.action)
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
        for (uri in listOf("file:///storage/film", "content://fixture.storage/document/not-a-tree")) {
            assertThrows(LibraryFailure::class.java) {
                StorageDirectory.list(RuntimeEnvironment.getApplication().contentResolver, Uri.parse(uri))
            }
        }
    }

    @Test fun onlyChildrenFromTheSelectedListingCanBeOpened() {
        val first = fixture.list()
        assertEquals(listOf("子目录", "旅行.mp4"), first.catalog.items.map { it.name })
        val child = fixture.list(child = first.child(first.catalog.items.first()))
        assertEquals(listOf("旅行.mp4"), child.catalog.items.map { it.name })
        assertThrows(LibraryFailure::class.java) { child.files(first.movie()) }
        assertThrows(LibraryFailure::class.java) { first.files(first.movie().copy()) }
        assertThrows(LibraryFailure::class.java) { first.files(first.catalog.items.first()) }
        assertEquals(0, fixture.opened)
    }

    @Test fun subtitleTracksAreBoundToTheirMovieAndListing() {
        val dir = fixture.list()
        val files = dir.files(dir.movie())
        val sides = dir.catalog.sidecars(dir.movie())
        assertEquals(2, sides.size)
        val zh = sides.single { it.format == SubtitleFormat.ASS }.entry
        val en = sides.single { it.format == SubtitleFormat.WEBVTT }.entry
        assertEquals("ASS · 短句", files.subtitles(zh)?.at(6000))
        assertEquals("WebVTT · Long cue", files.subtitles(en)?.at(8000))
        assertNull(files.subtitles(en.copy()))
        assertNull(files.subtitles(dir.movie()))
        assertEquals(2, fixture.opened)
    }

    @Test fun seekingDoesNotMixVolumesOrShareProgressWithSmb() {
        fun open(volume: String) = fixture.list(volume).run { files(movie()) }
        val a = open("A")
        assertEquals(a.movieKey, open("A").movieKey)
        val b = open("B")
        assertNotEquals(a.movieKey, b.movieKey)
        assertNotEquals(a.directoryKey, b.directoryKey)
        assertNotEquals(a.movieKey, fixture.list().movie().identity(Folder.parse("192.168.1.2", "家庭影片"), "viewer"))
        val expected = fixture.video.readBytes()
        a.reader().use { reader ->
            for (pos in listOf(0, expected.size / 2, expected.size - 73, 55)) {
                val bytes = ByteArray(4096)
                val n = reader.read(pos.toLong(), bytes, bytes.size)
                assertArrayEquals(expected.copyOfRange(pos, minOf(expected.size, pos + bytes.size)), bytes.copyOf(n))
            }
        }
    }

    @Test fun unplugAndReplacementStopOldReadsAndRequireFreshSelection() {
        val dir = fixture.list()
        val media = dir.files(dir.movie())
        fixture.connected = false
        assertFalse(dir.accessible(null))
        assertFalse(dir.accessible(dir.movie()))
        val lost = assertThrows(LibraryFailure::class.java) { media.reader() }
        assertFalse(lost.retryable)
        assertEquals(LibraryAction.REFRESH, lost.action)
        assertThrows(LibraryFailure::class.java) { fixture.list() }
        fixture.connected = true
        fixture.version++
        assertFalse(dir.accessible(dir.movie()))
        assertThrows(LibraryFailure::class.java) { media.reader() }
        val fresh = fixture.list()
        assertNotEquals(media.movieKey, fresh.files(fresh.movie()).movieKey)
        fresh.files(fresh.movie()).reader().close()
    }

    @Test fun largeDirectoryIsBoundedAndDisablesAutomaticNext() {
        fixture.extra = 2020
        val dir = fixture.list()
        assertTrue(dir.catalog.limited)
        assertTrue(dir.catalog.items.size <= 2000)
        assertNull(dir.catalog.next(dir.movie()))
    }
}
