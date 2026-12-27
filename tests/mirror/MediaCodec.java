package android.media;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** A synchronous decoder output queue for tests/mirror.sh. Negative values are status codes. */
public class MediaCodec {
    public static class BufferInfo { public long presentationTimeUs; }
    public enum Policy { NORMAL, BASIC_ONLY, REJECT_ALL, UNAVAILABLE }
    public static Policy policy = Policy.NORMAL;
    public static int creates, releases, starts, optionalAttempts;
    private boolean released;
    private android.view.Surface output;
    private final java.nio.ByteBuffer input = java.nio.ByteBuffer.allocate(256);

    public static MediaCodec createByCodecName(String name) throws java.io.IOException {
        creates++;
        if (policy == Policy.UNAVAILABLE) throw new java.io.IOException("decoder busy");
        return new MediaCodec();
    }

    public void configure(MediaFormat format, android.view.Surface window, MediaCrypto crypto, int flags) {
        output = window;
        if (format.options > 0) optionalAttempts++;
        if (policy == Policy.BASIC_ONLY && format.options > 0) throw new IllegalArgumentException("optional parameter");
    }
    public String getName() { return "OMX.tv.decoder.avc"; }
    public void start() {
        if (policy == Policy.REJECT_ALL) throw new IllegalStateException("decoder failed");
        starts++;
    }
    public void stop() {}
    public void release() {
        if (released) throw new AssertionError("double release");
        releases++;
        released = true;
    }
    public final ArrayDeque<Integer> queue = new ArrayDeque<>();
    public final List<Integer> rendered = new ArrayList<>(), skipped = new ArrayList<>();
    public Runnable beforeOutput = () -> {};
    public int scheduled;

    public int dequeueInputBuffer(long timeoutUs) { return 0; }
    public java.nio.ByteBuffer getInputBuffer(int index) { return input; }
    public void queueInputBuffer(int index, int offset, int size, long timestamp, int flags) {
        if (released || !output.isValid()) throw new AssertionError("input on retired decoder");
        queue.add(index);
    }

    private void frame() {
        if (output != null && output.texture != null) {
            if (released || !output.isValid()) throw new AssertionError("output on retired surface");
            output.texture.burst(1);
        }
    }

    public int dequeueOutputBuffer(BufferInfo info, long timeoutUs) {
        if (timeoutUs != 0) throw new AssertionError("blocking output poll");
        if (queue.isEmpty()) return -1;
        int index = queue.remove();
        if (index >= 0) {
            info.presentationTimeUs = 33500;
            beforeOutput.run();
        }
        return index;
    }

    public void releaseOutputBuffer(int index, boolean render) {
        (render ? rendered : skipped).add(index);
        if (render) frame();
    }

    public void releaseOutputBuffer(int index, long presentationNs) {
        rendered.add(index);
        scheduled++;
        frame();
    }
}
