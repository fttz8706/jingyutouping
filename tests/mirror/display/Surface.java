package android.view;
import android.graphics.SurfaceTexture;
import java.util.concurrent.atomic.AtomicInteger;
public final class Surface {
    public final AtomicInteger binds = new AtomicInteger(), swaps = new AtomicInteger();
    public volatile int failedBinds, failedSwaps;
    private volatile boolean valid = true;
    public final SurfaceTexture texture;
    public Surface() { this(null); }
    public Surface(SurfaceTexture input) { texture = input; }
    public boolean isValid() { return valid; }
    public void release() { valid = false; }
}
