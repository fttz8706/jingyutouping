package android.media;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** A synchronous decoder output queue for tests/mirror.sh. Negative values are status codes. */
public class MediaCodec {
    public static class BufferInfo { public long presentationTimeUs; }
    public final ArrayDeque<Integer> queue = new ArrayDeque<>();
    public final List<Integer> rendered = new ArrayList<>(), skipped = new ArrayList<>();
    public Runnable beforeOutput = () -> {};
    public int scheduled;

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
    }

    public void releaseOutputBuffer(int index, long presentationNs) {
        rendered.add(index);
        scheduled++;
    }
}
