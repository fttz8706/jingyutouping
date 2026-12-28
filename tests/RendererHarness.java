import io.github.jqssun.airplay.network.NetworkSession;
import io.github.jqssun.airplay.network.RendererEvents;
import io.github.jqssun.airplay.network.RendererServer;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.UUID;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import kotlinx.coroutines.CoroutineScopeKt;
import kotlinx.coroutines.CoroutineStart;
import kotlinx.coroutines.Dispatchers;

/** Simulate just the TV user and video clock. No discovery broadcast, decoders or external media access. */
public final class RendererHarness {
    public static void main(String[] args) throws Exception {
        String ip = "127.0.0.1";
        var playback = new NetworkSession();
        try (var events = new RendererEvents(ip, playback)) {
            var http = new RendererServer(ip, "家庭 & 电视", "uuid:" + UUID.randomUUID(), events.getBase(), playback);
            var scope = CoroutineScopeKt.CoroutineScope(Dispatchers.getIO());
            var subscriber = BuildersKt.launch(scope, EmptyCoroutineContext.INSTANCE, CoroutineStart.DEFAULT,
                (s, next) -> events.listen(next));
            try {
                http.start(10000, true);
                System.out.println(http.getLocation());
                var reader = new BufferedReader(new InputStreamReader(System.in));
                for (String line; (line = reader.readLine()) != null; ) {
                    var state = playback.getState().getValue();
                    var request = state.getRequest();
                    switch(line) {
                        case "confirm" -> {
                            if (request == null || state.getAccepted()) throw new AssertionError("Nothing to approve");
                            playback.accept(request);
                            playback.snapshot(request, 1300, 20000, false);
                        }
                        case "seek" -> {
                            if (request == null || state.getSeekTo() == null) throw new AssertionError("Seek missing");
                            playback.snapshot(request, state.getSeekTo(), 20000, false);
                            playback.acknowledgeSeek(request, state.getSeekTo());
                        }
                        case "status" -> {}
                        case "quit" -> { return; }
                        default -> throw new IllegalArgumentException();
                    }
                    state = playback.getState().getValue();
                    System.out.println(state.getTransport() + " " + state.getAccepted());
                }
            } finally {
                subscriber.cancel(null);
                playback.retire();
                http.stop();
            }
        }
    }
}
