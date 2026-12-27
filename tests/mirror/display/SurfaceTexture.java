package android.graphics;
import android.os.Handler;
import java.util.concurrent.atomic.AtomicInteger;

public final class SurfaceTexture {
    public interface OnFrameAvailableListener { void onFrameAvailable(SurfaceTexture texture); }
    public static volatile SurfaceTexture newest;
    public static boolean legacy; // Used only when profiling a previous build.
    private volatile OnFrameAvailableListener listener;
    private Handler handler;
    public final AtomicInteger updates = new AtomicInteger();
    public final Thread owner = Thread.currentThread();
    public volatile boolean released, loseContext;
    public SurfaceTexture(int texture) { newest = this; }
    public void setDefaultBufferSize(int width, int height) {}
    public void setOnFrameAvailableListener(OnFrameAvailableListener callback, Handler target) {
        handler = target;
        listener = callback;
    }
    public void setOnFrameAvailableListener(OnFrameAvailableListener callback) {
        if (callback != null && !legacy) throw new AssertionError("listener on an unspecified looper");
        listener = callback;
    }
    public void burst(int count) {
        if (legacy && handler == null) {
            for (int i = 0; i < count; i++) listener.onFrameAvailable(this);
            return;
        }
        if (!handler.post(() -> {
            for (int i = 0; i < count; i++) listener.onFrameAvailable(this);
        })) throw new AssertionError("missing display thread");
    }
    public void updateTexImage() {
        if (owner != Thread.currentThread()) throw new AssertionError("wrong GL thread");
        if (loseContext) throw new IllegalStateException("simulated texture loss");
        updates.incrementAndGet();
    }
    public void getTransformMatrix(float[] matrix) {}
    public long getTimestamp() { return 0; }
    public void release() {
        if (!legacy && listener != null) throw new AssertionError("listener retained");
        released = true;
    }
}
