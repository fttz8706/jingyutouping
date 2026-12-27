// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay;

import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Looper;
import io.github.jqssun.airplay.audio.DacpController;
import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, shadows = DacpControllerTest.Resolver.class)
@SuppressWarnings("deprecation")
public class DacpControllerTest {
    @Implements(NsdManager.class)
    public static class Resolver {
        static final ArrayList<NsdManager.ResolveListener> requests = new ArrayList<>();
        @Implementation protected void resolveService(NsdServiceInfo info, NsdManager.ResolveListener reply) {
            requests.add(reply);
        }
    }

    private static NsdServiceInfo result() {
        var target = new NsdServiceInfo();
        target.setHost(InetAddress.getLoopbackAddress());
        target.setPort(12345);
        return target;
    }

    @Test public void lateDiscoveryCannotRestoreControlOfAFormerSender() {
        Resolver.requests.clear();
        var audio = new DacpController(RuntimeEnvironment.getApplication());
        try {
            for (int i = 0; i < 100; i++) audio.update("testA", "1");
            assertEquals(1, Resolver.requests.size());
            audio.update("testB", "2");
            Resolver.requests.get(0).onServiceResolved(result());
            assertFalse(audio.getReady());
            Resolver.requests.get(1).onResolveFailed(result(), NsdManager.FAILURE_INTERNAL_ERROR);
            audio.update("testB", "2");
            assertEquals(3, Resolver.requests.size());
            // Lost callback. A later advertisement must get another chance.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6));
            audio.update("testB", "2");
            Resolver.requests.get(2).onServiceResolved(result());
            assertFalse(audio.getReady());
            Resolver.requests.get(3).onServiceResolved(result());
            assertTrue(audio.getReady());
            audio.reset();
            Resolver.requests.get(3).onServiceResolved(result());
            assertFalse(audio.getReady());
            audio.update("testC", "3");
        } finally { audio.release(); }
        Resolver.requests.get(4).onServiceResolved(result());
        assertFalse(audio.getReady());
    }

    @Test public void keyRepeatsAreBoundedAndCancelledBeforeSenderSwitch() throws Exception {
        Resolver.requests.clear();
        var audio = new DacpController(RuntimeEnvironment.getApplication());
        var busy = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        ThreadPoolExecutor pool = ReflectionHelpers.getField(audio, "exec");
        try {
            // Block the only worker as a slow sender would. No network connection is made.
            pool.execute(() -> {
                busy.countDown();
                try { release.await(); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            });
            assertTrue(busy.await(15, TimeUnit.SECONDS));
            audio.update("testA", "1");
            Resolver.requests.get(0).onServiceResolved(result());
            var queued = new ArrayList<Future<?>>();
            for (int i = 0; i < 100; i++) queued.add(audio.volumeUp());
            assertEquals(12, pool.getQueue().size());
            assertTrue(queued.get(99).isDone());
            audio.update("testB", "2");
            assertTrue(pool.getQueue().isEmpty());
            assertTrue(queued.stream().allMatch(Future::isDone));
            assertTrue(queued.get(0).isCancelled());
            Resolver.requests.get(1).onServiceResolved(result());
            var latest = audio.pause();
            assertFalse(latest.isDone());
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3));
            release.countDown();
            pool.submit(() -> {}).get(15, TimeUnit.SECONDS);
            assertTrue(latest.isCancelled());
        } finally {
            audio.release();
            release.countDown();
        }
        assertTrue(pool.awaitTermination(15, TimeUnit.SECONDS));
    }
}
