import android.media.MediaCodec;
import android.os.SystemClock;
import io.github.jqssun.airplay.renderer.DrainTail;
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
        MediaCodec codec = new MediaCodec();
        field("codec").set(renderer, codec);
        MirrorClock clock = (MirrorClock) field("pacing").get(renderer);
        Method drain = VideoRenderer.class.getDeclaredMethod("drainOutput");
        drain.setAccessible(true);

        // Place the decoder ~120 ms behind the expected display time for each output.
        codec.beforeOutput = () -> {
            clock.reset();
            clock.deadline(500, System.nanoTime() - 153_000_000L, 0);
        };
        codec.queue.addAll(List.of(-2, 0, 1, 2, 3)); // format change followed by a burst
        drain.invoke(renderer);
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
        checkTail();
        System.out.println("PASS mirror output, final frame, budget, manual timing and tail cancellation");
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
