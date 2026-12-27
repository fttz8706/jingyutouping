// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay;

import android.media.AudioManager;
import android.os.Looper;
import androidx.lifecycle.ViewModelProvider;
import io.github.jqssun.airplay.service.AirPlayService;
import io.github.jqssun.airplay.viewmodel.MainViewModel;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import kotlinx.coroutines.flow.MutableStateFlow;
import kotlinx.coroutines.flow.StateFlow;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowAudioManager;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** Count actual calls over a virtual minute. Absolute wall time depends on the build host. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "zh-rCN-w960dp-h540dp-land-television-mdpi-notouch-dpad",
        shadows = IdleProfileTest.Audio.class)
public class IdleProfileTest {
    @Implements(AudioManager.class)
    public static class Audio extends ShadowAudioManager {
        static int reads;
        @Implementation protected int getStreamVolume(int stream) {
            reads++;
            return super.getStreamVolume(stream);
        }
    }

    @Test public void visibleReceiverWithNoSender() {
        var settings = RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0);
        settings.edit().putBoolean("auto_start", false).putBoolean("debug_enabled", true).commit();
        var app = Robolectric.buildActivity(MainActivity.class).setup();
        var service = Robolectric.buildService(AirPlayService.class).create();
        var main = shadowOf(Looper.getMainLooper());
        try {
            app.windowFocusChanged(true);
            var receiver = service.get();
            MutableStateFlow<AirPlayService.ServerState> state = ReflectionHelpers.getField(receiver, "_serverState");
            state.setValue(AirPlayService.ServerState.RUNNING);
            var actual = receiver.getServerState();
            var reads = new AtomicInteger();
            Object counting = Proxy.newProxyInstance(StateFlow.class.getClassLoader(),
                    new Class<?>[]{StateFlow.class}, (proxy, method, args) -> {
                        if (method.getName().equals("getValue")) reads.incrementAndGet();
                        return method.invoke(actual, args);
                    });
            ReflectionHelpers.setField(receiver, "serverState", counting);
            var model = new ViewModelProvider(app.get()).get(MainViewModel.class);
            model.bindService(receiver);
            main.idleFor(Duration.ofSeconds(2));
            assertEquals(AirPlayService.ServerState.RUNNING, model.getServerState().getValue());
            assertTrue(reads.get() > 0);
            reads.set(0);
            Audio.reads = 0;
            main.idleFor(Duration.ofMinutes(1));
            int samples = reads.get(), volume = Audio.reads;
            receiver.onDisplayPin("1234");
            main.idle();
            int wait = 0;
            while (model.getPin().getValue() == null && wait < 500) {
                main.idleFor(Duration.ofMillis(1));
                wait++;
            }
            System.out.printf("IDLE minute: receiver=%d volume=%d pinMs=%d%n",
                    samples, volume, wait);
            assertNotNull(model.getPin().getValue());
            assertTrue("idle receiver reads: " + samples, samples <= 2);
            assertEquals("hidden overlay must not query stream volume", 0, volume);
            assertTrue("PIN delayed: " + wait, wait <= 20);
        } finally {
            app.pause().stop().destroy();
            service.destroy();
        }
    }
}
