package android.opengl;
import android.view.Surface;
import java.util.concurrent.atomic.AtomicInteger;

/** Driver double. Reject specific windows while leaving the texture context intact. */
public final class EGL14 {
    public static final EGLSurface EGL_NO_SURFACE = new EGLSurface();
    public static final EGLContext EGL_NO_CONTEXT = new EGLContext();
    public static final EGLDisplay EGL_NO_DISPLAY = new EGLDisplay();
    public static final AtomicInteger makes = new AtomicInteger(), terminated = new AtomicInteger();
    public static volatile boolean rejectContext;
    public static EGLDisplay eglGetDisplay(int n) { return new EGLDisplay(); }
    public static boolean eglInitialize(EGLDisplay d, int[] a, int i, int[] b, int j) { return true; }
    public static boolean eglChooseConfig(EGLDisplay d, int[] a, int i, EGLConfig[] configs, int j, int n, int[] b, int k) {
        configs[0] = new EGLConfig();
        return true;
    }
    public static EGLContext eglCreateContext(EGLDisplay d, EGLConfig c, EGLContext share, int[] a, int i) {
        return rejectContext ? EGL_NO_CONTEXT : new EGLContext();
    }
    public static EGLSurface eglCreatePbufferSurface(EGLDisplay d, EGLConfig c, int[] a, int i) {
        return new EGLSurface();
    }
    public static EGLSurface eglCreateWindowSurface(EGLDisplay d, EGLConfig c, Object window, int[] a, int i) {
        Surface target = (Surface) window;
        int n = target.binds.incrementAndGet();
        if (n <= target.failedBinds) return EGL_NO_SURFACE;
        EGLSurface result = new EGLSurface();
        result.target = target;
        return result;
    }
    public static boolean eglMakeCurrent(EGLDisplay d, EGLSurface s, EGLSurface read, EGLContext ctx) {
        makes.incrementAndGet();
        return true;
    }
    public static String eglQueryString(EGLDisplay d, int name) { return ""; }
    public static boolean eglQuerySurface(EGLDisplay d, EGLSurface s, int what, int[] result, int offset) {
        result[offset] = 1080;
        return true;
    }
    public static boolean eglSwapBuffers(EGLDisplay d, EGLSurface s) {
        if (s.target == null) throw new AssertionError("attempt to render to a detached window");
        if (s.target.failedSwaps > 0) { s.target.failedSwaps--; return false; }
        s.target.swaps.incrementAndGet();
        return true;
    }
    public static boolean eglDestroySurface(EGLDisplay d, EGLSurface s) { return true; }
    public static boolean eglDestroyContext(EGLDisplay d, EGLContext c) { return true; }
    public static boolean eglTerminate(EGLDisplay d) { terminated.incrementAndGet(); return true; }
}
