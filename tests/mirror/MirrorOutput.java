import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.view.Surface;
import java.lang.reflect.InvocationTargetException;
import android.os.SystemClock;
import io.github.jqssun.airplay.renderer.DrainTail;
import io.github.jqssun.airplay.renderer.FirstFrames;
import io.github.jqssun.airplay.renderer.MirrorClock;
import io.github.jqssun.airplay.renderer.VideoRenderer;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import kotlin.Unit;

/** Exercise the APK's renderer classes on the JVM with a scripted codec and no GL surface. */
public class MirrorOutput {
    private static Field field(String name) throws Exception {
        Field field = VideoRenderer.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        VideoRenderer renderer = new VideoRenderer(new android.content.Context());
        renderer.startSession();
        FirstFrames frames = (FirstFrames) field("firstFrames").get(renderer);
        check(frames.getInput() == null && frames.getOutput() == null, "recorded input before a frame");
        Method receive = VideoRenderer.class.getDeclaredMethod("_updateStats", int.class);
        receive.setAccessible(true);
        receive.invoke(renderer, 4096);
        check(frames.getInput() != null && frames.getOutput() == null, "input and output conflated");
        MediaCodec codec = new MediaCodec();
        field("codec").set(renderer, codec);
        MirrorClock clock = (MirrorClock) field("pacing").get(renderer);
        Method drain = VideoRenderer.class.getDeclaredMethod("drainOutput");
        drain.setAccessible(true);
        checkClockJump(drain);

        // Place the decoder ~120 ms behind the expected display time for each output.
        codec.beforeOutput = () -> {
            clock.reset();
            clock.deadline(500, System.nanoTime() - 153_000_000L, 0);
        };
        codec.queue.addAll(List.of(-2, 0, 1, 2, 3)); // format change followed by a burst
        drain.invoke(renderer);
        check(frames.getOutput() != null && frames.getOutput() >= frames.getInput(), "missing first decode");
        check(frames.getSubmitted() == null, "a decode alone counted as a window submission");
        check(codec.skipped.equals(List.of(0, 1, 2)), "stale outputs not skipped in order");
        check(codec.rendered.equals(List.of(3)), "last slide lost");
        check(renderer.getCaughtUp() == 3 && renderer.getDroppedFrames() == 0, "wrong counters");

        // Even under pressure the renderer must release every dequeued index exactly once.
        for (int i = 4; i < 24; i++) codec.queue.add(i);
        drain.invoke(renderer);
        check(codec.queue.size() == 8 && codec.queue.peek() == 16, "read past output budget");
        check(codec.rendered.equals(List.of(3, 15)), "last dequeued index leaked");
        drain.invoke(renderer);
        check(codec.rendered.equals(List.of(3, 15, 23)), "second batch lost");
        check(codec.skipped.size() == 21 && codec.queue.isEmpty(), "unexpected queue length");

        renderer.setProtect(false);
        renderer.setScheduledOutputBufferRelease(false);
        field("correctionMs").setInt(renderer, 40);
        codec.queue.addAll(List.of(24, 25));
        drain.invoke(renderer);
        check(codec.rendered.equals(List.of(3, 15, 23, 24, 25)) && codec.scheduled == 2,
                "manual adjustment lost when protection disabled");
        check(renderer.getOutputFrames() == 26, "incorrect output count");
        renderer.setProtect(true);
        field("correctionMs").setInt(renderer, 0);
        codec.queue.addAll(List.of(-2, 26)); // one slide, no further input or replacement
        drain.invoke(renderer);
        check(codec.rendered.equals(List.of(3, 15, 23, 24, 25, 26)), "isolated slide lost");
        check(codec.queue.isEmpty() && renderer.getOutputFrames() == 27, "slide not consumed");
        checkLegacyOutput(renderer, codec, drain);
        checkDecoderSetup();
        checkKeyframes(renderer);
        checkTail();
        System.out.println("PASS mirror output, final frame, budget, manual timing and tail cancellation");
    }

    // The first clock call can also load classes and initialize the JVM's math helpers.
    // Exercise a discontinuity first: any extra startup time keeps this over 250 ms.
    // Only then start the narrow 65–250 ms catch-up case on a fresh renderer.
    private static void checkClockJump(Method drain) throws Exception {
        VideoRenderer renderer = new VideoRenderer(new android.content.Context());
        MediaCodec codec = new MediaCodec();
        field("codec").set(renderer, codec);
        MirrorClock clock = (MirrorClock) field("pacing").get(renderer);
        codec.beforeOutput = () -> {
            clock.reset();
            clock.deadline(500, System.nanoTime() - 400_000_000L, 0);
        };
        try {
            codec.queue.addAll(List.of(0, 1));
            drain.invoke(renderer);
            check(codec.rendered.equals(List.of(0, 1)) && codec.skipped.isEmpty(),
                    "clock jump incorrectly treated as stale frames");
            check(renderer.getCaughtUp() == 0 && !clock.getLate(), "clock jump did not reset pacing");
        } finally {
            renderer.release();
        }
    }

    private static void checkDecoderSetup() throws Exception {
        Method start = VideoRenderer.class.getDeclaredMethod("_startWithLadder",
                MediaCodecInfo.class, String.class, Surface.class, boolean.class);
        start.setAccessible(true);
        for (boolean compatible : new boolean[]{true, false}) {
            for (var policy : MediaCodec.Policy.values()) {
                MediaCodec.policy = policy;
                MediaCodec.creates = MediaCodec.releases = MediaCodec.starts = MediaCodec.optionalAttempts = 0;
                var renderer = new VideoRenderer(new android.content.Context());
                renderer.setResolution(1280, 720);
                field("compatibility").setBoolean(renderer, compatible);
                field("maxFps").setInt(renderer, 30);
                boolean success = policy == MediaCodec.Policy.NORMAL || policy == MediaCodec.Policy.BASIC_ONLY;
                int limit = compatible ? 2 : 5;
                try {
                    start.invoke(renderer, new MediaCodecInfo(), "video/avc", new Surface(), false);
                    check(success && MediaCodec.starts == 1, "unexpected codec start");
                } catch (InvocationTargetException rejected) {
                    if (success) throw rejected;
                    check(MediaCodec.starts == 0, "failed setup left codec started");
                } finally { renderer.release(); }
                int attempts = switch (policy) {
                    case NORMAL, UNAVAILABLE -> 1;
                    case REJECT_ALL, BASIC_ONLY -> limit;
                };
                check(MediaCodec.creates == attempts, "unexpected attempts for " + policy);
                int resources = policy == MediaCodec.Policy.UNAVAILABLE ? 0 : attempts;
                check(MediaCodec.releases == resources, "decoder leaked for " + policy);
                if (attempts > 1) check(MediaCodec.optionalAttempts == attempts - 1, "missing basic format retry");
            }
        }
        System.out.println("PASS 8 codec startup scenarios, bounded format retries and instance cleanup");
    }

    private static void checkLegacyOutput(VideoRenderer renderer, MediaCodec codec, Method drain) throws Exception {
        codec.queue.addAll(List.of(-3, -2, -3, 27, -2, 28));
        drain.invoke(renderer);
        check(codec.queue.isEmpty(), "legacy format or buffer notice ended the drain");
        check(codec.skipped.contains(27) && codec.rendered.contains(28), "wrong frame after buffer change");
        for (int i = 0; i < 100; i++) codec.queue.add(-3);
        drain.invoke(renderer);
        check(codec.queue.size() == 96, "driver status loop not bounded");
    }

    private static void checkKeyframes(VideoRenderer renderer) throws Exception {
        Method key = VideoRenderer.class.getDeclaredMethod("_isKeyframe", byte[].class, boolean.class);
        key.setAccessible(true);
        for (boolean hevc : List.of(false, true)) {
            byte header = (byte) (hevc ? 38 : 0x65);
            check((boolean) key.invoke(renderer, new byte[]{0, 0, 1, header}, hevc), "three-byte start");
            check((boolean) key.invoke(renderer, new byte[]{0, 0, 0, 1, header}, hevc), "four-byte start");
            check(!(boolean) key.invoke(renderer, new byte[]{0, 0, 1, 2}, hevc), "delta frame misidentified");
            check(!(boolean) key.invoke(renderer, new byte[]{0, 0, 1}, hevc), "incomplete start");
        }
    }

    private static void checkTail() throws Exception {
        Object lock = new Object();
        AtomicInteger count = new AtomicInteger();
        CountDownLatch ready = new CountDownLatch(3);
        DrainTail tail = new DrainTail(lock, () -> {
            check(Thread.holdsLock(lock), "drain outside renderer lock");
            count.incrementAndGet();
            ready.countDown();
            return Unit.INSTANCE;
        });
        try {
            synchronized (lock) {
                tail.fed(SystemClock.elapsedRealtime());
                Thread.sleep(80); // allow the old callback to queue behind the renderer lock
                tail.cancel();
            }
            Thread.sleep(120);
            check(count.get() == 0, "cancelled callback drained a new session");
            synchronized (lock) {
                for (int i = 0; i < 10000; i++) tail.fed(SystemClock.elapsedRealtime());
            }
            check(ready.await(10, TimeUnit.SECONDS), "tail did not finish");
            Thread.sleep(160);
            check(count.get() == 3, "unbounded tail work");
        } finally {
            synchronized (lock) { tail.close(); }
        }
    }
}
