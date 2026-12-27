// Jingyu Cast · GPL-3.0
package home.jingyu.cast.mirrortest;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.PixelFormat;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;
import android.view.Surface;
import io.github.jqssun.airplay.renderer.DecoderSelector;
import io.github.jqssun.airplay.renderer.VideoRenderer;
import java.nio.ByteBuffer;

/** Isolated Android instrumentation. Exercises the TV renderer without pairing a sender. */
public final class MirrorProbe extends Instrumentation {
    // 128x96 H.264 baseline test cards. Each has a different IDR (including SPS/PPS)
    // followed by the same 29 inter frames. See the verification guide for the encoder flags.
    private static final String[] KEY = {
        "AAAAAWdCwAraCDbARAAAAwAEAAADAPI8SJqAAAAAAWjOD8gAAAFliIQ6EYoAAhjxwABA9jgACHlJycnJycnJ11111111111111111111111111111111111111114A==",
        "AAAAAWdCwAraCDbARAAAAwAEAAADAPI8SJqAAAAAAWjOD8gAAAFliIQ6EYoAAgZRwABCVjgACGPJycnJycnJ11111111111111111111111111111111111111114A==",
        "AAAAAWdCwAraCDbARAAAAwAEAAADAPI8SJqAAAAAAWjOD8gAAAFliIQ6EYoAAjFxwABDyjgACAXJycnJycnJ11111111111111111111111111111111111111114A=="
    };
    private static final String[] INTER = {
        "AAABQZogLoGM", "AAABQZpAMoGM", "AAABQZpgMoGM", "AAABQZqAMoGM",
        "AAABQZqgMoGM", "AAABQZrAMoGM", "AAABQZrgMoGM", "AAABQZsAMoGM",
        "AAABQZsgMoGM", "AAABQZtAMoGM", "AAABQZtgMoGM", "AAABQZuAMoGM",
        "AAABQZugMoGM", "AAABQZvAMoGM", "AAABQZvgMoGM", "AAABQZoAMoGM",
        "AAABQZogMoGM", "AAABQZpAMoGM", "AAABQZpgMoGM", "AAABQZqAMoGM",
        "AAABQZqgMoGM", "AAABQZrAMoGM", "AAABQZrgMoGM", "AAABQZsAMoGM",
        "AAABQZsgMoGM", "AAABQZtAMoGM", "AAABQZtgMoGM", "AAABQZuAMoGM",
        "AAABQZugMoGM"
    };
    private static final int RED = 0, GREEN = 1, BLUE = 2;
    private VideoRenderer renderer;
    private int pixelFormat;
    private int inputs;

    @Override public void onCreate(Bundle args) {
        // The TV requests an RGB window without requiring alpha. Android 7 requires
        // ImageReader to match the driver-selected native format exactly.
        pixelFormat = args != null && "rgba".equals(args.getString("format"))
                ? PixelFormat.RGBA_8888 : PixelFormat.RGBX_8888;
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            runMirror();
            result.putString("stream", "\nPASS mirror pixels, privacy, reattach and session reset\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "\nFAILED " + Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void progress(String value) {
        Bundle status = new Bundle();
        status.putString("stream", "\n" + value);
        sendStatus(0, status);
    }

    private static void check(boolean condition, String issue) {
        if (!condition) throw new AssertionError(issue);
    }

    // Establish a normal stream first. Some decoders retain a few frames internally.
    // Verify the last *displayed* picture can be restored with no further input.
    private void feed(int channel, Output display) {
        long before = renderer.getOutputFrames();
        int pictures = 0;
        for (int i = 0; i <= INTER.length; i++) {
            byte[] bytes = Base64.decode(i == 0 ? KEY[channel] : INTER[i - 1], Base64.DEFAULT);
            renderer.feedFrame(bytes, System.nanoTime(), false, 0);
            inputs++;
            check(renderer.getCodecErrors() == 0, "Decoder failed at input " + inputs);
            SystemClock.sleep(34);
            if (display != null) pictures += display.consume(channel, "playing");
        }
        // Keep reading while the decoder finishes; never signal end-of-stream.
        long idle = SystemClock.elapsedRealtime() + 500;
        do {
            SystemClock.sleep(12);
            if (display != null) pictures += display.consume(channel, "trailing frame");
        } while (SystemClock.elapsedRealtime() < idle);
        long decoded = renderer.getOutputFrames() - before;
        check(decoded > 0, "Decoder emitted no frames");
        check(renderer.getDroppedFrames() == 0, "Decoder dropped input");
        check(display == null || pictures > 0, "No visible picture");
        progress("PASS color=" + channel + " decoded=" + decoded + " visible=" + pictures);
    }

    private static final class Output implements AutoCloseable {
        final ImageReader reader;
        final Surface surface;

        Output(int w, int h, int format) {
            reader = ImageReader.newInstance(w, h, format, 4);
            surface = reader.getSurface();
        }

        // Only sample interior pixels. H.264 levels and YUV conversions differ by driver.
        int consume(int channel, String step) {
            int count = 0;
            while (true) {
                try (Image image = reader.acquireNextImage()) {
                    if (image == null) return count;
                    count++;
                    Image.Plane plane = image.getPlanes()[0];
                    ByteBuffer pixels = plane.getBuffer();
                    for (int x : new int[] {1, 3}) for (int y : new int[] {1, 3}) {
                        int off = (image.getHeight() * y / 4) * plane.getRowStride()
                                + (image.getWidth() * x / 4) * plane.getPixelStride();
                        for (int c = 0; c < 3; c++) {
                            int value = pixels.get(off + c) & 255;
                            check(c == channel ? value > 160 : value < 95,
                                    step + " expected color " + channel + ", channel " + c + "=" + value);
                        }
                    }
                }
            }
        }

        void expect(int channel, String step) {
            long limit = SystemClock.elapsedRealtime() + 5000;
            do {
                if (consume(channel, step) > 0) return;
                SystemClock.sleep(10);
            } while (SystemClock.elapsedRealtime() < limit);
            throw new AssertionError(step + " received no pixels");
        }

        void expectEmpty(String step) {
            try (Image image = reader.acquireNextImage()) {
                check(image == null, step + " received an unexpected frame");
            }
        }

        @Override public void close() {
            reader.close();
        }
    }

    private void runMirror() {
        renderer = new VideoRenderer(getTargetContext());
        DecoderSelector.Request request = new DecoderSelector.Request(128, 96, 30, false);
        renderer.selectDecoders$app(renderer.getSelector().probe$app(request));
        renderer.setResolution(128, 96);
        try (Output first = new Output(128, 96, pixelFormat);
             Output hidden = new Output(128, 96, pixelFormat);
             Output small = new Output(64, 48, pixelFormat);
             Output next = new Output(128, 96, pixelFormat)) {
            try {
                renderer.startSession();
                renderer.setSurface(first.surface);
                feed(RED, first);
                progress("PASS H.264 stream on " + renderer.getCodecName());

                renderer.hideMirror(true);
                renderer.setSurface(hidden.surface);
                feed(BLUE, null);
                renderer.hideMirror(false);
                renderer.setSurface(small.surface);
                renderer.clearSurface(first.surface);
                small.expect(BLUE, "privacy restored");
                first.expectEmpty("detached display");
                hidden.expectEmpty("hidden display");
                progress("PASS hidden frame drained and shown only after reopening");

                for (int i = 0; i < 5; i++) {
                    renderer.setSurface(first.surface);
                    first.expect(BLUE, "restore");
                    renderer.setSurface(small.surface);
                    small.expect(BLUE, "resize");
                }
                check(inputs == 60, "Unexpected source update");
                progress("PASS 10 window changes without another input");

                renderer.stopSession();
                renderer.startSession();
                renderer.setSurface(next.surface);
                check(renderer.getOutputFrames() == 0, "Old session counters survived");
                feed(GREEN, next);
                check(inputs == 90 && renderer.getFrameCount() == 30, "Old inputs survived");
                first.expectEmpty("old sender");
                hidden.expectEmpty("hidden display");
                progress("PASS replacement starts on green with fresh counters");
            } finally {
                renderer.release();
            }
            check(renderer.getOutputFrames() == 0, "Release did not reset output");
        }
    }
}
