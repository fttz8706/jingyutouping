import io.github.jqssun.airplay.clip.ClipServer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/** A loopback server uses a disposable directory and checks the actual bytes passed to the player. */
public final class ClipHarness {
    public static void main(String[] args) throws Exception {
        var cache = Path.of(args[0]);
        var page = Files.readString(Path.of("app/src/main/assets/clip.html"));
        var server = new ClipServer("127.0.0.1", cache.toFile(), page,
                () -> System.nanoTime() / 1_000_000L, () -> Long.MAX_VALUE);
        server.start(15000, false);
        try {
            System.out.println(server.getAddress() + "/#" + server.getCode());
            long end = System.nanoTime() + TimeUnit.MINUTES.toNanos(4);
            while (!Files.exists(cache.resolve("finished")) && System.nanoTime() < end) Thread.sleep(100);
            var ready = server.getState().getValue().getReady();
            var original = Path.of(System.getenv().getOrDefault("CLIP_MANUAL_FILE","docs/JingyuCast-Sync.mp4"));
            if (ready == null || Files.mismatch(ready.toPath(), original) != -1)
                throw new AssertionError("Received bytes do not match sample");
        } finally {
            server.revoke();
            server.stop();
            server.retire();
        }
        try (var files = Files.list(cache.resolve("local-clips"))) {
            if (files.count() != 0) throw new AssertionError("Cache not cleared");
        }
        System.out.println("PASS video matches original bytes and was removed on exit");
    }
}
