// Jingyu Cast · GPL-3.0
import io.github.jqssun.airplay.renderer.MirrorClock;
import io.github.jqssun.airplay.renderer.MirrorHealth;
import io.github.jqssun.airplay.renderer.MirrorLimit;
import io.github.jqssun.airplay.renderer.MirrorQuality;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/** N12. Compare release scheduling decisions on identical decoder-ready timestamps, without a TV. */
public final class MirrorPacing {
    static final long MS = 1_000_000L, SECOND = 1000 * MS, ORIGIN = 5 * SECOND;
    static final int BUDGET = 12; // VideoRenderer.drainOutput
    private static final Field BEHIND;
    static {
        // Test-only intervention: do not count a skipped frame as evidence of a persistent route change.
        try {
            BEHIND = MirrorClock.class.getDeclaredField("behind");
            BEHIND.setAccessible(true);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Recheck the experiment against the current MirrorClock", e);
        }
    }

    enum Trace {
        CLEAN, JITTER, BURST_80, BURST_150, BURST_220, SERIAL_220, ROUTE;

        long[] ready(long[] pts) {
            long[] times = new long[pts.length];
            for (int i = 0; i < pts.length; i++) {
                long t = pts[i];
                long previous = i == 0 ? 0 : times[i - 1];
                // One head-of-line stall every two seconds, then a clean tail after the clip.
                long stall = t >= SECOND && t < 19 * SECOND && (t - SECOND) % (2 * SECOND) == 0
                        ? switch (this) {
                            case BURST_80 -> 80;
                            case BURST_150 -> 150;
                            case BURST_220, SERIAL_220 -> 220;
                            default -> 0;
                        } : 0;
                if (this == JITTER && t >= SECOND && t < 19 * SECOND && i % 5 == 0) stall = 22;
                if (this == ROUTE && t >= SECOND && t < 19 * SECOND) stall = 170;
                // SERIAL has the same stall but replacements are not yet available at dequeue.
                times[i] = Math.max(t + stall * MS, previous + (this == SERIAL_220 && i > 0 ? 2 * MS : 0));
            }
            return times;
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    /** Use the app's two-second sampling and next-connection policy, including the extra skips in B. */
    static final class Monitor {
        final MirrorHealth health = new MirrorHealth();
        final MirrorQuality quality = new MirrorQuality(MirrorLimit.FAST);
        long next;
        int changes;
        MirrorLimit atEnd;

        void before(long time, int frames, int skipped) {
            while (next <= time) {
                health.sample(new MirrorHealth.Sample(next / MS, frames, 0, 0, 0, skipped));
                MirrorLimit prior = quality.getProposed();
                quality.suggest(1, health.getStep());
                check(quality.getCurrent() == MirrorLimit.FAST, "changed active offer");
                if (prior != quality.getProposed()) changes++;
                if (next == 20 * SECOND) atEnd = quality.getProposed();
                next += 2 * SECOND;
            }
        }
    }

    record Result(int skips, int backwards, int gaps, long maxGap, long p95, long peak,
                  long recovery, MirrorLimit atEnd, int changes) {}

    static Result replay(long[] pts, long[] ready, int fps, int manual, boolean experimental)
            throws IllegalAccessException {
        MirrorClock clock = new MirrorClock();
        Monitor monitor = new Monitor();
        long[] offsets = new long[20 * fps];
        int used = 0, skips = 0, backwards = 0, gaps = 0, batch = 0, stable = 0;
        long previous = -1, maxGap = 0, recovery = -1;
        int lastLate = pts.length - 1;
        while (lastLate >= 0 && ready[lastLate] == pts[lastLate]) lastLate--;
        if (lastLate < 0) recovery = 0;

        for (int i = 0; i < pts.length; i++) {
            long now = ready[i];
            monitor.before(now, i, skips);
            if (i == 0 || now != ready[i - 1] || batch == BUDGET) batch = 0;
            batch++;
            long due = clock.deadline((ORIGIN + pts[i]) / 1000, ORIGIN + now, manual) - ORIGIN;
            check(due >= now && due - now <= MirrorClock.MAX_WAIT_NS, "unbounded wait");
            check(clock.getCushionMs() >= 0 && clock.getCushionMs() <= 24, "unbounded cushion");
            boolean replacement = batch < BUDGET && i + 1 < ready.length && ready[i + 1] == now;
            if (clock.getLate() && replacement) {
                if (experimental) BEHIND.setInt(clock, 0);
                skips++;
                stable = 0;
                continue;
            }
            long offset = due - pts[i] - manual * MS;
            if (i < offsets.length) {
                offsets[used++] = offset;
                if (previous >= 0) {
                    long gap = due - previous;
                    if (gap < 0) backwards++;
                    if (gap > 2 * SECOND / fps + 1000) gaps++;
                    maxGap = Math.max(maxGap, gap);
                }
            }
            previous = due;
            if (i > lastLate && recovery < 0) {
                stable = Math.abs(offset) <= 5 * MS ? stable + 1 : 0;
                if (stable == 5) recovery = now - ready[lastLate];
            }
        }
        check(used + skips == offsets.length && previous >= pts[pts.length - 1], "lost output");
        check(recovery >= 0, "pacing failed to recover during clean tail");
        check(monitor.quality.getProposed() == MirrorLimit.FAST && monitor.changes <= 2, "unstable tier");
        Arrays.sort(offsets, 0, used);
        return new Result(skips, backwards, gaps, maxGap, offsets[(95 * used - 1) / 100],
                offsets[used - 1], recovery, monitor.atEnd, monitor.changes);
    }

    private static void print(int fps, int delay, Trace trace, String policy, Result r) {
        System.out.printf(Locale.ROOT, "%d,%d,%s,%s,%d,%d,%d,%.3f,%.3f,%.3f,%.3f,%s,%d%n",
                fps, delay, trace, policy, r.skips, r.backwards, r.gaps, r.maxGap / 1e6,
                r.p95 / 1e6, r.peak / 1e6, r.recovery / 1e6, r.atEnd, r.changes);
    }

    private static void checkOffer() {
        MirrorQuality quality = new MirrorQuality(MirrorLimit.FAST);
        for (int i = 0; i < 10; i++) quality.suggest(7, -1);
        check(quality.getProposed() == MirrorLimit.FULL, "stacked proposals");
        check(quality.idle(6) == null && quality.getCurrent() == MirrorLimit.FAST, "stale disconnect");
        check(quality.idle(7) == MirrorLimit.FULL && quality.idle(7) == null, "offer applied more than once");
        MirrorQuality disabled = new MirrorQuality(null);
        disabled.suggest(7, -1);
        check(disabled.idle(7) == null, "automatic quality disabled");
    }

    public static void main(String[] args) throws Exception {
        checkOffer();
        long[] clip = Files.readAllLines(Path.of(args[0])).stream().mapToLong(Long::parseLong).toArray();
        check(clip.length == 600, "expected the 20-second reference clip");
        for (int i = 0; i < clip.length; i++)
            check(clip[i] == i * 1_000_000L / 30, "unexpected reference PTS at " + i);

        System.out.println("fps,manual_ms,trace,policy,skips,backwards,gaps,max_gap_ms,p95_ms,peak_ms,recovery_ms,next,changes");
        for (int fps : new int[]{30, 60}) {
            // The second run is synthetic 60 fps. Append 36 seconds of clean motion for tier recovery.
            long[] pts = new long[56 * fps];
            for (int i = 0; i < pts.length; i++)
                pts[i] = (fps == 30 && i < clip.length ? clip[i] : i * 1_000_000L / fps) * 1000;
            for (Trace trace : Trace.values()) {
                long[] ready = trace.ready(pts);
                for (int delay : new int[]{0, 80}) {
                    Result a = replay(pts, ready, fps, delay, false);
                    Result b = replay(pts, ready, fps, delay, true);
                    print(fps, delay, trace, "A", a);
                    print(fps, delay, trace, "B", b);
                    if (trace == Trace.CLEAN) check(a.peak == 0 && a.gaps == 0 && a.skips == 0, "clean cadence");
                    if (trace == Trace.SERIAL_220) check(a.skips == 0, "skipped without a ready frame");
                    if (trace == Trace.BURST_220)
                        check(b.skips > 0 && b.backwards == 0, "candidate failed to drain a burst in order");
                    if (a.skips == 0) check(a.equals(b), "changed pacing without replacement");
                }
            }
        }
    }
}
