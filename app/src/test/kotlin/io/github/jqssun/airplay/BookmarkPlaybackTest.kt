// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import androidx.media3.common.C
import androidx.media3.common.Player
import io.github.jqssun.airplay.renderer.MAX_MEDIA_MS
import io.github.jqssun.airplay.ui.bookmarkPosition
import io.github.jqssun.airplay.ui.seekToBookmark
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BookmarkPlaybackTest {
    private val seeks = mutableListOf<Long>()

    // A paused player. Any attempt to resume or otherwise alter playback fails the test.
    private fun player(
        position: Long = 12_345L, duration: Long = 60_000L, state: Int = Player.STATE_READY,
        seekable: Boolean = true, allowed: Boolean = true
    ): Player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, args ->
        when (method.name) {
            "getPlaybackState" -> state
            "getPlayWhenReady", "isPlaying" -> false
            "getCurrentPosition" -> position
            "getDuration" -> duration
            "isCurrentMediaItemSeekable" -> seekable
            "isCommandAvailable" -> allowed && args!!.single() == Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM
            "seekTo" -> {
                seeks += args!!.single() as Long
                null
            }
            else -> error("Unexpected player call: ${method.name}")
        }
    } as Player

    @Test fun pausedPlaybackCapturesAndSeeksExactMilliseconds() {
        val p = player()
        assertEquals(12_345L, p.bookmarkPosition())
        assertTrue(seeks.isEmpty())
        assertTrue(p.seekToBookmark(42_678L))
        assertTrue(p.seekToBookmark(0L))
        assertEquals(listOf(42_678L, 0L), seeks)
    }

    @Test fun unavailablePlaybackRejectsBothCaptureAndSeek() {
        for (p in listOf(player(state = Player.STATE_IDLE), player(state = Player.STATE_BUFFERING),
            player(state = Player.STATE_ENDED), player(seekable = false), player(allowed = false),
            player(duration = C.TIME_UNSET), player(duration = 0))) {
            assertNull(p.bookmarkPosition())
            assertFalse(p.seekToBookmark(500L))
        }
        assertTrue(seeks.isEmpty())
    }

    @Test fun invalidPositionsAreNeverClampedToAnotherTime() {
        for (point in listOf(-1L, 60_000L, 60_001L, MAX_MEDIA_MS + 1)) {
            val duration = if (point > MAX_MEDIA_MS) Long.MAX_VALUE else 60_000L
            assertNull(player(point, duration).bookmarkPosition())
            assertFalse(player(duration = duration).seekToBookmark(point))
        }
        assertTrue(seeks.isEmpty())
    }
}
