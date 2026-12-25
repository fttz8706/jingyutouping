import io.github.jqssun.airplay.photo.PhotoServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;

/** Test re-opening the album and enforcing its byte limit separately from the 40-image limit. */
public final class AlbumCycles {
    private static final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(3)).build();
    private static String send(PhotoServer server, String path, String key, byte[] body, int expected)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create(server.getAddress() + "/" + path))
            .timeout(Duration.ofSeconds(5)).header(path.equals("pair") ? "X-Code" : "X-Session", key)
            .header("X-Album", Long.toString(server.getSlide().getValue().getGeneration()))
            .header("X-Revision", Long.toString(server.getSlide().getValue().getRevision()))
            .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != expected)
            throw new AssertionError(path + " expected " + expected + ", got " + response.statusCode());
        return response.body();
    }

    private static void clearDuringUpload(byte[] jpg) throws Exception {
        var validating = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var server = new PhotoServer("127.0.0.1", "", jpg.length * 2, b -> {
            validating.countDown();
            try { return resume.await(4, TimeUnit.SECONDS); }
            catch (InterruptedException ignored) { return false; }
        });
        server.start(5000, true);
        try {
            var key = send(server, "pair", server.getCode(), new byte[0], 200);
            var active = CompletableFuture.runAsync(() -> {
                try { send(server, "photo", key, jpg, 412); }
                catch (Exception e) { throw new AssertionError(e); }
            });
            if (!validating.await(3, TimeUnit.SECONDS)) throw new AssertionError("missing upload");
            send(server, "clear", key, new byte[0], 200);
            resume.countDown();
            active.get(5, TimeUnit.SECONDS);
            if (server.getSlide().getValue().getCount() != 0) throw new AssertionError("late photo");
        } finally {
            resume.countDown();
            server.retire();
            server.stop();
        }
    }

    public static void main(String[] args) throws Exception {
        var buffer = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB), "jpg", buffer);
        var jpg = buffer.toByteArray();
        clearDuringUpload(jpg);
        var empty = new byte[0];
        String previous = "none";
        for (int i = 0; i < 50; i++) {
            // Two photos fit in this deliberately tiny heap budget.
            var server = new PhotoServer("127.0.0.1", "", jpg.length * 2, b -> java.util.Arrays.equals(jpg, b));
            server.start(5000, true);
            try {
                send(server, "status", previous, empty, 401);
                String key = send(server, "pair", server.getCode(), empty, 200);
                previous = key;
                send(server, "photo", key, jpg, 200);
                send(server, "photo", key, jpg, 200);
                send(server, "photo", key, jpg, 409);
                server.getAlbum().change("toggle");
                for (int j = 0; j < 200; j++) {
                    server.getAlbum().tick(server.getSlide().getValue().getSchedule());
                    var slide = server.getSlide().getValue();
                    if (slide.getIndex() != (j + 1) % 2 || slide.getCount() != 2 || slide.getJpeg() == null)
                        throw new AssertionError("slideshow");
                }
                var current = server.getSlide().getValue();
                server.getAlbum().change("remove", current.getPhotoId());
                if (server.getSlide().getValue().getUsedBytes() != jpg.length)
                    throw new AssertionError("space not released");
                send(server, "photo", key, jpg, 200);
                send(server, "clear", key, empty, 200);
                send(server, "photo", key, jpg, 200);
                server.retire();
                send(server, "photo", key, jpg, 410);
                send(server, "status", key, empty, 410);
                send(server, "pair", server.getCode(), empty, 410);
                if (server.getSlide().getValue().getJpeg() != null) throw new AssertionError("retire");
            } finally {
                server.retire();
                server.stop();
            }
        }
        System.out.println("PASS 50 sessions, token isolation, reclaiming capacity, 10000 slide changes, clear during in-flight upload, retirement");
    }
}
