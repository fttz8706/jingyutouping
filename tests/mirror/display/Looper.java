package android.os;

import java.util.concurrent.DelayQueue;
import java.util.concurrent.Delayed;
import java.util.concurrent.TimeUnit;

/** Minimal worker looper for the GL pipeline, with real cancellation and delayed callbacks. */
public final class Looper {
    private static final ThreadLocal<Looper> current = new ThreadLocal<>();
    private final DelayQueue<Message> queue = new DelayQueue<>();
    private volatile boolean done;

    private record Message(Runnable action, long when) implements Delayed {
        public int compareTo(Delayed other) { return Long.compare(when, ((Message) other).when); }
        public long getDelay(TimeUnit unit) {
            return unit.convert(when - System.nanoTime(), TimeUnit.NANOSECONDS);
        }
    }

    public static void prepare() { current.set(new Looper()); }
    public static Looper myLooper() { return current.get(); }
    public static void loop() {
        Looper owner = myLooper();
        try {
            while (!owner.done) owner.queue.take().action.run();
        } catch (InterruptedException interrupted) { throw new AssertionError(interrupted); }
    }
    public void quit() {
        done = true;
        queue.clear();
        queue.add(new Message(() -> {}, System.nanoTime()));
    }
    boolean post(Runnable action, long delay) {
        return !done && queue.offer(new Message(action, System.nanoTime() + delay * 1_000_000));
    }
    void remove(Runnable action) { queue.removeIf(message -> action == message.action); }
}
