// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay;

import android.os.Looper;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.FlagSet;
import androidx.media3.exoplayer.ExoPlayer;
import io.github.jqssun.airplay.audio.DacpPlayer;
import io.github.jqssun.airplay.audio.TrackInfo;
import io.github.jqssun.airplay.renderer.AirPlayVideoPlayer;
import io.github.jqssun.airplay.renderer.PlaybackSnapshot;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicReference;
import kotlin.Unit;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PlaybackProfileTest {
    private boolean playing;
    private long position;

    private long duration = 120_000L;
    private int playbackState = Player.STATE_READY;
    private long lastSeek = -1L;

    private ExoPlayer engine() {
        return (ExoPlayer) Proxy.newProxyInstance(ExoPlayer.class.getClassLoader(),
                new Class<?>[]{ExoPlayer.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getCurrentPosition" -> position;
                    case "getBufferedPosition", "getDuration" -> duration;
                    case "getPlaybackState" -> playbackState;
                    case "getPlayWhenReady" -> playing;
                    case "isPlaying" -> playing && playbackState == Player.STATE_READY;
                    case "seekTo" -> { lastSeek = (long) args[0]; yield null; }
                    case "isCurrentMediaItemLive", "getSkipSilenceEnabled" -> false;
                    case "getPlaybackParameters" -> PlaybackParameters.DEFAULT;
                    case "release", "removeListener" -> null;
                    default -> throw new AssertionError("Unexpected player call " + method.getName());
                });
    }

    @Test public void endedVideoReportsTheLastInstantAndStopsPolling() {
        var main = shadowOf(Looper.getMainLooper());
        var video = new AirPlayVideoPlayer(RuntimeEnvironment.getApplication());
        var updates = new ArrayList<PlaybackSnapshot>();
        video.setOnPlaybackInfo(snapshot -> { updates.add(snapshot); return Unit.INSTANCE; });
        var player = engine();
        ReflectionHelpers.setField(video, "player", player);
        Player.Listener listener = ReflectionHelpers.getField(video, "_listener");
        try {
            playing = true;
            position = 25_000L;
            duration = 20_000L;
            playbackState = Player.STATE_ENDED;
            listener.onEvents(player, event(Player.EVENT_PLAYBACK_STATE_CHANGED));
            assertEquals(20f, updates.get(0).getPosition(), 0f);
            assertEquals(20f, updates.get(0).getDuration(), 0f);
            assertFalse(updates.get(0).getPlayWhenReady());
            assertEquals(0f, updates.get(0).getRate(), 0f);
            main.idleFor(Duration.ofSeconds(5));
            assertEquals(1, updates.size());
            video.seekBy(-10_000L);
            main.idle();
            assertEquals(10_000L, lastSeek);
            video.scrub(25f);
            main.idle();
            assertEquals(20_000L, lastSeek);
            video.scrub(4.5f);
            main.idle();
            assertEquals(4_500L, lastSeek);
        } finally {
            video.stop();
            main.idle();
        }
    }

    /** The actual reporting loop and listener, with only the media engine replaced. */
    @Test public void pausedVideoSleepsUntilASeekOrResume() {
        var main = shadowOf(Looper.getMainLooper());
        var video = new AirPlayVideoPlayer(RuntimeEnvironment.getApplication());
        var updates = new ArrayList<PlaybackSnapshot>();
        video.setOnPlaybackInfo(snapshot -> { updates.add(snapshot); return Unit.INSTANCE; });
        var player = engine();
        ReflectionHelpers.setField(video, "player", player);
        Player.Listener listener = ReflectionHelpers.getField(video, "_listener");
        Runnable report = ReflectionHelpers.getField(video, "_reportTick");
        try {
            report.run();
            assertEquals(1, updates.size());
            updates.clear();
            main.idleFor(Duration.ofMinutes(1));
            System.out.printf("PAUSED minute: videoReports=%d%n", updates.size());
            assertTrue(updates.isEmpty());

            position = 27_000;
            listener.onEvents(player, event(Player.EVENT_POSITION_DISCONTINUITY));
            assertEquals(27f, updates.get(0).getPosition(), 0f);
            main.idleFor(Duration.ofSeconds(1));
            assertEquals(1, updates.size());
            playing = true;
            listener.onEvents(player, event(Player.EVENT_PLAY_WHEN_READY_CHANGED));
            assertTrue(updates.get(1).getPlayWhenReady());
            updates.clear();
            main.idleFor(Duration.ofSeconds(1));
            assertEquals("report cadence after resume", 4, updates.size());

            playing = false;
            listener.onEvents(player, event(Player.EVENT_PLAY_WHEN_READY_CHANGED));
            updates.clear();
            main.idleFor(Duration.ofMinutes(1));
            assertTrue(updates.isEmpty());
        } finally {
            video.stop();
            main.idle();
        }
    }

    private Player.Events event(int flag) {
        return new Player.Events(new FlagSet.Builder().add(flag).build());
    }

    @Test public void audioProgressReusesArtworkAndNewTracksReplaceIt() {
        var first = new TrackInfo("First", "", "", "", 90_000, null);
        var art = new byte[128 * 1024];
        var state = new AtomicReference<>(new DacpPlayer.Snapshot(first, art, 90_000, true, true));
        var player = new DacpPlayer(Looper.getMainLooper(), () -> null, state::get,
                () -> position, value -> Unit.INSTANCE);
        try {
            player.refresh();
            assertEquals("First", player.getMediaMetadata().title);
            byte[] previous = player.getMediaMetadata().artworkData;
            assertArrayEquals(art, previous);
            int replacements = 0;
            for (int i = 0; i < 100; i++) {
                position += 250;
                state.set(new DacpPlayer.Snapshot(first, art, 90_000, i % 2 == 1, true));
                player.refresh();
                byte[] current = player.getMediaMetadata().artworkData;
                if (current != previous) replacements++;
                previous = current;
                assertEquals(i % 2 == 1, player.getPlayWhenReady());
            }
            System.out.printf("MUSIC updates=100 artworkReplacements=%d%n", replacements);
            assertEquals(0, replacements);
            var second = new TrackInfo("Second", "", "", "", 80_000, null);
            state.set(new DacpPlayer.Snapshot(second, null, 80_000, true, true));
            player.refresh();
            assertEquals("Second", player.getMediaMetadata().title);
            assertNull(player.getMediaMetadata().artworkData);
            state.set(new DacpPlayer.Snapshot(second, null, 0, false, false));
            player.refresh();
            assertEquals(0, player.getMediaItemCount());
        } finally {
            player.release();
        }
    }
}
