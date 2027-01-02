package io.github.jqssun.airplay

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.extractor.*
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import io.github.jqssun.airplay.library.*
import io.github.jqssun.airplay.ui.nextAudio
import io.github.jqssun.airplay.ui.tracksOf
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.EOFException
import kotlinx.coroutines.runBlocking

class LibraryTest {
    private val home = Folder.parse("192.168.2.88", "家庭视频")
    private val video = Entry("第10集.mp4", false, 200, 300)

    @Test fun onlyPrivateIPv4AndRelativeFolders() {
        for (host in listOf("127.0.0.1", "1.2.3.4", "192.168.2.999", "172.32.1.1", "10.2.3",
            "10.1.2.03", "user@10.0.0.1", "10.0.0.1:445")) {
            assertThrows(IllegalArgumentException::class.java) { Folder.parse(host, "Movies") }
        }
        for (path in listOf("", ".", "..", "a/../x", "a//b", "/a", "a\\b", "smb://host/share", "a:stream")) {
            assertThrows(IllegalArgumentException::class.java) { Folder.parse(home.host, path) }
        }
        val sub = Folder.parse("172.16.0.2", "旅行/2025/海边")
        assertEquals("旅行", sub.share)
        assertEquals("2025\\海边\\第10集.mp4", video.remotePath(sub))
        assertEquals(home, home.child("家庭录像").parent())
        assertNull(home.parent())
    }

    @Test fun naturalQueueDoesNotOpenOtherFilesOrWrap() {
        val two = video.copy(name = "第2集.MP4")
        val huge = video.copy(name = "第999999999999999999999999999集.mkv")
        val folder = video.copy(name = "花絮", directory = true)
        val list = listOf(huge, video, folder, two, video.copy(name = "资料.txt"), video.copy(size = 0))
        val catalog = Catalog(list)
        assertEquals(listOf(folder, two, video, huge), catalog.items)
        assertNull(catalog.next(folder))
        assertEquals(video, catalog.next(two))
        assertNull(catalog.next(huge))
        assertNull(Catalog(list, limited = true).next(video))
    }

    @Test fun resumeSeparatesFileVersionsAndLocations() {
        val id = video.identity(home, "tv")
        assertNotEquals(id, video.copy(modified = 400).identity(home, "tv"))
        assertNotEquals(id, video.copy(size = 202).identity(home, "tv"))
        assertNotEquals(id, video.identity(home.child("旧资料"), "tv"))
        assertNotEquals(id, video.identity(home, "guest"))
        assertNotEquals(id, video.identity(home.copy(host = "10.0.0.8"), "tv"))
        assertEquals(0L, resumePoint(4000, 60000))
        assertEquals(0L, resumePoint(6000, -1))
        assertEquals(0L, resumePoint(58000, 60000))
        assertEquals(9000L, resumePoint(9000, 20000))
        assertEquals("1:01:01", clockTime(3661000))
    }
}

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryMediaTest {
    @Test fun trackMenuSkipsUnsupportedAndCyclesBackToFirst() {
        fun format(lang: String) = Format.Builder().setSampleMimeType("audio/mp4a-latm")
            .setLanguage(lang).setChannelCount(2).build()
        fun group(lang: String, selected: Boolean, support: Int = C.FORMAT_HANDLED) =
            Tracks.Group(TrackGroup(lang, format(lang)), false, intArrayOf(support), booleanArrayOf(selected))
        val tracks = Tracks(listOf(group("zh", true), group("fr", false, C.FORMAT_UNSUPPORTED_TYPE),
            group("en", false)))
        val audio = tracksOf(tracks, C.TRACK_TYPE_AUDIO)
        assertEquals(2, audio.size)
        assertTrue(audio.first().name.contains("中文"))
        assertTrue(nextAudio(audio)?.name?.contains("英语") == true)
        assertEquals(audio.last(), nextAudio(audio.reversed()))
        assertNull(nextAudio(emptyList()))
        assertTrue(tracksOf(tracks, C.TRACK_TYPE_TEXT).isEmpty())
    }

    @Test fun media3FindsTwoAudioTracksAndTextAndSeeksOverSmb() {
        val port = System.getenv("JINGYU_FIXTURE_PORT")?.toIntOrNull()
        assumeTrue("No loopback fixture", port != null)
        val folder = Folder.parse("192.168.1.1", "Share/家庭录像")
        val library = SmbLibrary(requireNotNull(System.getenv("JINGYU_FIXTURE_USER")),
            requireNotNull(System.getenv("JINGYU_FIXTURE_PASSWORD"))) {
            client, _ -> client.connect("127.0.0.1", port!!)
        }
        library.use {
            val entry = library.browse(folder).items.last()
            val stream = MovieSource(entry.size) { library.reader(folder, entry) }
            val spec = DataSpec(Uri.parse("jingyu://library/video.mp4"))
            checkSample(stream, spec, audio = 2, subtitles = 1)
        }
    }

    @Test fun media3FindsTracksAndSeeksOverTheSelectedStorageTree() {
        val listing = StorageFixture.install().list()
        val movie = listing.catalog.items.single { it.isVideo }
        val stream = MovieSource(movie.size, openReader = listing.files(movie).reader)
        checkSample(stream, DataSpec(Uri.parse("jingyu://library/video.mp4")), audio = 1, subtitles = 0)
    }

    @Test fun offlineCheckUsesReadableSeekableSamplesAndTheExpectedTracks() {
        val sources = DefaultDataSource.Factory(RuntimeEnvironment.getApplication())
        fun sample(name: String) = DataSpec.Builder().setUri("asset:///demo/JingyuCast-$name").build()
        val text = DataSourceInputStream(sources.createDataSource(), sample("Sync.srt")).use { it.readBytes() }
        assertTrue(Subtitles.parse(text)?.at(1_000)?.contains("外挂字幕测试") == true)
        checkSample(sources.createDataSource(), sample("Sync.mp4"), audio = 1, subtitles = 0)
        checkSample(sources.createDataSource(), sample("Tracks.mp4"), audio = 2, subtitles = 1)
    }

    private fun checkSample(stream: DataSource, spec: DataSpec, audio: Int, subtitles: Int) {
        val extractor = Mp4Extractor(DefaultSubtitleParserFactory())
        val tracks = mutableMapOf<Int, Int>()
        var timeline: SeekMap? = null
        val holder = PositionHolder()
        try {
            extractor.init(object : ExtractorOutput {
                override fun track(id: Int, type: Int): TrackOutput {
                    tracks[id] = type
                    return DiscardingTrackOutput()
                }
                override fun endTracks() = Unit
                override fun seekMap(seekMap: SeekMap) { timeline = seekMap }
            })
            val size = stream.open(spec)
            fun reopen(at: Long): DefaultExtractorInput {
                stream.close()
                stream.open(spec.subrange(at))
                return DefaultExtractorInput(stream, at, size)
            }
            var input = DefaultExtractorInput(stream, 0, size)
            assertTrue(extractor.sniff(input))
            input.resetPeekPosition()
            var jumped = false
            var finished = false
            for (tick in 0..5000) {
                when (extractor.read(input, holder)) {
                    Extractor.RESULT_SEEK -> input = reopen(holder.position)
                    Extractor.RESULT_END_OF_INPUT -> { finished = true; break }
                }
                val map = timeline
                if (!jumped && map != null && tick >= 30) {
                    assertTrue(map.isSeekable)
                    assertTrue(map.durationUs in 19_900_000..20_100_000)
                    val point = map.getSeekPoints(12_000_000).first
                    assertTrue(point.position > 0)
                    extractor.seek(point.position, point.timeUs)
                    input = reopen(point.position)
                    jumped = true
                }
            }
            assertTrue(jumped && finished)
            assertEquals(audio, tracks.values.count { it == C.TRACK_TYPE_AUDIO })
            assertEquals(1, tracks.values.count { it == C.TRACK_TYPE_VIDEO })
            assertEquals(subtitles, tracks.values.count { it == C.TRACK_TYPE_TEXT })
        } finally {
            extractor.release()
            stream.close()
        }
    }

    @Test fun savedHistorySurvivesReopenAndStaysBounded() {
        val app = RuntimeEnvironment.getApplication()
        val store = LibraryStore(app)
        val favorite = Folder.parse("10.0.0.1", "Share/旅行")
        app.getSharedPreferences("library", 0).edit()
            .putString("host", favorite.host).putString("path", favorite.label).apply()
        assertFalse(store.autoplay)
        store.autoplay = true
        repeat(112) { store.record("film$it", 10000, 300000) }
        val next = LibraryStore(app)
        assertEquals(listOf(favorite), next.favorites)
        assertTrue(next.autoplay)
        assertEquals(100, app.getSharedPreferences("resume", 0).all.size)
        assertEquals(10000L, next.point("film111"))
        next.record("film111", 0, -1)
        assertEquals(10000L, next.point("film111"))
        next.clearHistory()
        next.favorites = emptyList()
        assertTrue(store.favorites.isEmpty())
        assertEquals(0L, store.point("film111"))
        assertEquals(setOf("autoplay"), app.getSharedPreferences("library", 0).all.keys)
    }

    @Test fun favoriteUpgradeKeepsOrderAndBoundsWithoutSavingCredentials() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("library", 0)
        prefs.edit().putString("host", "192.168.0.1").putString("path", "Share/旅行").apply()
        val store = LibraryStore(app)
        val locations = (1..8).map { Folder.parse("192.168.0.$it", "Share/旅行") }
        assertEquals(locations.first(), store.favorites.single())
        store.favorites = store.favorites + locations
        assertEquals(setOf("folders"), prefs.all.keys)
        assertEquals(locations, LibraryStore(app).favorites)
        assertThrows(IllegalArgumentException::class.java) {
            store.favorites = locations + locations.first().child("春天")
        }
        store.favorites = locations.reversed()
        val valid = prefs.getString("folders", null)
        prefs.edit().putString("folders", "broken\n10.1.1.1/..\n$valid\n$valid").apply()
        assertEquals(locations.reversed(), LibraryStore(app).favorites)
        store.favorites = emptyList()
        assertTrue(prefs.all.isEmpty())
    }

    @Test fun recentMatchesOnlyCurrentLoginAndUnchangedFilesInTheListedFolder() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val store = LibraryStore(app)
        val folder = Folder.parse("10.0.0.1", "Share/旅行")
        val first = Entry("春天.mp4", false, 10, 42)
        val second = first.copy(name = "冬天.mp4")
        val firstId = first.identity(folder, "guest")
        val secondId = second.identity(folder, "guest")
        val prefs = app.getSharedPreferences("resume", 0)
        prefs.edit().putString(firstId, "500:15000").putString(secondId, "100:12000").apply()
        val catalog = Catalog(listOf(first, second))
        val matches = store.recent(folder, "guest", catalog)
        assertEquals(listOf(first, second), matches.map { it.entry })
        assertEquals(15000L, matches.first().position)
        assertTrue(store.recent(folder, "guest2", catalog).isEmpty())
        assertTrue(store.recent(folder.child("海边"), "guest", catalog).isEmpty())
        assertTrue(store.recent(folder.copy(host = "10.0.0.2"), "guest", catalog).isEmpty())
        assertTrue(store.recent(folder, "guest", Catalog(listOf(first.copy(modified = 43)))).isEmpty())
        store.forget(firstId)
        assertEquals(second, store.recent(folder, "guest", catalog).single().entry)
        assertEquals(setOf(secondId), prefs.all.keys)
        store.record(secondId, 99700, 100000)
        assertTrue(store.recent(folder, "guest", catalog).isEmpty())
    }

    @Test fun media3ReadsOnlyRequestedRangesAndReleasesOnEverySeek() {
        val original = ByteArray(300010) { it.toByte() }
        var releases = 0
        var reads = 0
        val stream = MovieSource(original.size.toLong()) {
            object : MediaReader {
                override fun read(at: Long, buffer: ByteArray, count: Int): Int {
                    reads++
                    original.copyInto(buffer, 0, at.toInt(), at.toInt() + count)
                    return count
                }
                override fun close() { releases++ }
            }
        }
        val uri = Uri.parse("jingyu://library/video.mp4")
        val buf = ByteArray(110)
        val part = DataSpec.Builder().setUri(uri).setPosition(200).setLength(600).build()
        assertEquals(600L, stream.open(part))
        assertEquals(uri, stream.uri)
        repeat(6) {
            assertEquals(100, stream.read(buf, 5, 100))
            assertArrayEquals(original.copyOfRange(200 + it * 100, 300 + it * 100), buf.copyOfRange(5,105))
        }
        assertEquals(1, reads)
        assertEquals(C.RESULT_END_OF_INPUT, stream.read(buf, 0, 10))
        stream.close()
        assertNull(stream.uri)
        assertEquals(9L, stream.open(DataSpec.Builder().setUri(uri).setPosition(300001).build()))
        assertEquals(9, stream.read(buf, 0, 100))
        stream.close()
        stream.close()
        assertEquals(2, releases)
        assertThrows(DataSourceException::class.java) {
            stream.open(DataSpec.Builder().setUri(uri).setPosition(300011).build())
        }
    }

    @Test fun macDisconnectIsNotMistakenForEndOfEpisode() {
        val stream = MovieSource(1024) {
            object : MediaReader {
                override fun read(at: Long, buffer: ByteArray, count: Int) = -1
                override fun close() = Unit
            }
        }
        stream.open(DataSpec(Uri.parse("jingyu://library/video.mp4")))
        try {
            assertThrows(EOFException::class.java) { stream.read(ByteArray(16), 0, 16) }
        } finally {
            stream.close()
        }
    }
}
