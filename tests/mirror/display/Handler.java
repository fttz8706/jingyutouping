package android.os;
public final class Handler {
    private final Looper owner;
    public Handler(Looper owner) { this.owner = owner; }
    public Looper getLooper() { return owner; }
    public boolean post(Runnable action) { return owner.post(action, 0); }
    public boolean postDelayed(Runnable action, long delay) { return owner.post(action, delay); }
    public void removeCallbacks(Runnable action) { owner.remove(action); }
}
