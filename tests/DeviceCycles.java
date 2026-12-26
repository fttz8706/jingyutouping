import io.github.jqssun.airplay.service.CastControl;
import io.github.jqssun.airplay.service.CastMode;
import io.github.jqssun.airplay.service.PairingRequests;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import kotlin.Unit;

/** Race a delayed TV action against a disconnect and a new sender, reusing both clock and PIN. */
public final class DeviceCycles {
    public static void main(String[] args) throws Exception {
        var muted = new AtomicBoolean();
        var cast = new CastControl(() -> 123L, hidden -> {
            muted.set(hidden);
            return Unit.INSTANCE;
        });
        var pin = new PairingRequests();
        var workers = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 10_000; round++) {
                cast.start(CastMode.MIRROR);
                if (round % 2 == 0) cast.toggle(cast.getSession().getValue());
                var previous = cast.getSession().getValue();
                pin.request("2345", true);
                var pending = pin.getPrompt().getValue();
                var start = new CountDownLatch(1);
                var remote = workers.submit(() -> {
                    start.await();
                    pin.reveal(pending);
                    cast.toggle(previous);
                    return null;
                });
                var replacement = workers.submit(() -> {
                    start.await();
                    cast.end(null);
                    cast.start(CastMode.MIRROR);
                    pin.clear(null);
                    pin.request("2345", true);
                    return null;
                });
                start.countDown();
                remote.get(10, TimeUnit.SECONDS);
                replacement.get(10, TimeUnit.SECONDS);
                var next = cast.getSession().getValue();
                if (next == null || next == previous || next.getHidden() || muted.get() || cast.toggle(previous))
                    throw new AssertionError("New mirror affected by previous remote action at round " + round);
                if (pin.getPrompt().getValue().getDigits() != null || pin.reveal(pending) || pin.clear(pending))
                    throw new AssertionError("New PIN affected by previous approval at round " + round);
                pin.clear(null);
                cast.end(null);
            }
        } finally {
            workers.shutdownNow();
        }
        System.out.println("PASS 10000 concurrent mirror replacements, remote actions and PIN approvals");
    }
}
