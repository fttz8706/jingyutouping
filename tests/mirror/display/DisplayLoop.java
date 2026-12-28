import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.opengl.EGL14;
import android.view.Surface;
import io.github.jqssun.airplay.renderer.VideoPipeline;
import io.github.jqssun.airplay.renderer.FirstFrames;
import io.github.jqssun.airplay.renderer.VideoRenderer;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Run the production GL loop against a scripted TV driver, including failures and quiet senders. */
public final class DisplayLoop {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void until(BooleanSupplier done, String message) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (!done.getAsBoolean() && System.nanoTime() < end) Thread.sleep(5);
        check(done.getAsBoolean(), message);
    }

    public static void main(String[] args) throws Exception {
        // Keep initial class loading out of the 1.5 s driver startup timeout on slow CI machines.
        new android.os.Looper();
        new android.opengl.GLES20();
        if (args.length > 0) {
            SurfaceTexture.legacy = args[0].equals("baseline");
            profile();
            return;
        }
        Surface first = new Surface();
        first.failedBinds = 2;
        VideoPipeline pipeline = new VideoPipeline();
        SurfaceTexture texture;
        Surface input;
        try {
            pipeline.setDisplaySurface(first);
            pipeline.setVideoSize(1920, 1080);
            pipeline.start();
            input = pipeline.getInputSurface();
            check(input != null && input.isValid(), "no decoder input");
            texture = SurfaceTexture.newest;
            check(texture.owner != Thread.currentThread(), "rendering on the caller");
            texture.burst(10_000);
            until(() -> first.swaps.get() == 1, "quiet slide lost during first bind");
            check(first.binds.get() == 3, "window bind retries");
            check(texture.updates.get() == 1, "burst caused needless draws");

            int current = EGL14.makes.get();
            for (int i = 0; i < 20; i++) {
                int target = i + 2;
                texture.burst(1);
                until(() -> first.swaps.get() == target, "frame missed");
            }
            check(EGL14.makes.get() == current, "context rebound for ordinary frames");

            pipeline.setDisplaySurface(null);
            long start = android.os.SystemClock.elapsedRealtime();
            FirstFrames frames = new FirstFrames(start);
            frames.received(start);
            frames.decoded(start);
            var timing = VideoPipeline.class.getDeclaredField("firstFrames");
            timing.setAccessible(true);
            timing.set(pipeline, frames);
            texture.burst(1);
            until(() -> texture.updates.get() == 22, "hidden source stopped draining");
            check(first.swaps.get() == 21, "frame displayed while hidden");
            check(frames.getSubmitted() == null, "an offscreen update counted as a submission");

            Surface second = new Surface();
            second.failedSwaps = 1;
            pipeline.setDisplaySurface(second);
            until(() -> second.swaps.get() == 1, "reattached window did not repaint");
            until(() -> frames.getSubmitted() != null, "no first window submission after reattaching");
            long submitted = frames.getSubmitted();
            check(second.binds.get() == 2, "swap failure left a bad window attached");
            check(pipeline.getInputSurface() == input, "decoder input replaced during display change");

            Surface bad = new Surface();
            bad.failedBinds = 1000;
            pipeline.setDisplaySurface(bad);
            until(() -> bad.binds.get() >= 5, "recovery was not attempted");
            Thread.sleep(1250);
            check(bad.binds.get() == 5, "unbounded display retries");
            Surface third = new Surface();
            pipeline.setDisplaySurface(third);
            until(() -> third.swaps.get() == 1, "new valid display never recovered");
            check(!pipeline.getFailed(), "recoverable window problem killed the decoder");
            check(frames.getSubmitted() == submitted, "window replacement overwrote the first submission");
        } finally { pipeline.release(); }
        until(() -> texture.released && !input.isValid(), "decoder surface leaked");
        until(() -> !texture.owner.isAlive(), "GL owner thread did not finish");

        EGL14.rejectContext = true;
        VideoPipeline failed = new VideoPipeline();
        try {
            failed.start();
            check(failed.getFailed() && failed.getInputSurface() == null, "partial EGL startup");
        } finally { failed.release(); }
        until(() -> EGL14.terminated.get() == 2, "EGL display leaked after startup failure");
        EGL14.rejectContext = false;
        checkSurfaceLock();
        checkLostTexture();
        System.out.println("PASS GL callback bursts, window retries, redraw, hide, shutdown and partial setup failure");
    }

    // One warmup frame, then drive exactly one callback per completed swap. Count driver calls,
    // not elapsed time. This double does not model presentation or hardware decoder latency.
    private static void profile() throws Exception {
        var window = new Surface();
        var pipeline = new VideoPipeline();
        try {
            pipeline.setDisplaySurface(window);
            pipeline.setVideoSize(1920, 1080);
            pipeline.start();
            check(pipeline.getInputSurface() != null, "profile setup");
            var source = SurfaceTexture.newest;
            source.burst(1);
            until(() -> window.swaps.get() == 1, "profile warmup");
            int initial = EGL14.makes.get();
            for (int i = 0; i < 300; i++) {
                final int expected = i + 2;
                source.burst(1);
                until(() -> window.swaps.get() == expected, "profile lost frame");
            }
            int binds = EGL14.makes.get() - initial;
            System.out.printf("%s frames=%d makeCurrent=%d%n",
                    SurfaceTexture.legacy ? "Baseline" : "Current", window.swaps.get() - 1, binds);
            if (!SurfaceTexture.legacy) check(binds == 0, "steady window should stay current");
        } finally { pipeline.release(); }
    }

    private static void checkLostTexture() throws Exception {
        var renderer = new VideoRenderer(new android.content.Context());
        var decoder = VideoRenderer.class.getDeclaredField("avcDecoder");
        decoder.setAccessible(true);
        decoder.set(renderer, new MediaCodecInfo());
        var window = new Surface();
        byte[] key = {0, 0, 1, 0x65, 1}, delta = {0, 0, 1, 0x41, 2};
        int creates = MediaCodec.creates, releases = MediaCodec.releases;
        try {
            renderer.setSurface(window);
            renderer.setResolution(1280, 720);
            renderer.startSession();
            renderer.feedFrame(key, 0L, false, 0);
            until(() -> window.swaps.get() == 1, "first key frame not shown");
            var original = SurfaceTexture.newest;
            original.loseContext = true;
            renderer.feedFrame(delta, 33_000_000L, false, 0);
            until(() -> original.released && !original.owner.isAlive(), "lost GL context not released");
            renderer.feedFrame(delta, 66_000_000L, false, 0);
            check(window.swaps.get() == 1 && MediaCodec.creates == creates + 1, "resumed on a delta frame");
            renderer.feedFrame(key, 99_000_000L, false, 0);
            until(() -> window.swaps.get() == 2, "next key frame did not recover");
            var repaired = SurfaceTexture.newest;
            check(repaired != original, "old texture reused");
            renderer.stopSession();
            until(() -> repaired.released, "previous sender retained");
            renderer.startSession();
            renderer.feedFrame(delta, 0L, false, 0);
            check(window.swaps.get() == 2 && MediaCodec.creates == creates + 2, "old picture crossed sessions");
            renderer.feedFrame(key, 33_000_000L, false, 0);
            until(() -> window.swaps.get() == 3, "new sender did not start");
        } finally { renderer.release(); }
        until(() -> SurfaceTexture.newest.released, "final texture retained");
        check(MediaCodec.creates == creates + 3 && MediaCodec.releases == releases + 3, "decoder leaked");
        System.out.println("PASS texture failure, keyframe recovery and sender changes");
    }

    private static void checkSurfaceLock() throws Exception {
        var renderer = new VideoRenderer(new android.content.Context());
        var field = VideoRenderer.class.getDeclaredField("lock");
        field.setAccessible(true);
        Surface surface = new Surface();
        synchronized (field.get(renderer)) {
            var ui = new Thread(() -> {
                renderer.setSurface(surface);
                renderer.hideMirror(true);
                renderer.clearSurface(surface);
                renderer.hideMirror(false);
            });
            ui.start();
            ui.join(5000);
            check(!ui.isAlive(), "surface callbacks blocked on the decoder");
        }
    }
}
