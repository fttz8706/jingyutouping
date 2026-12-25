import io.github.jqssun.airplay.photo.PhotoServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;

/** Test re-opening the album and enforcing its byte limit separately from the 40-image limit. */
public final class AlbumCycles {
    private static final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(3)).build();
    private static String send(PhotoServer server, String path, String key, byte[] body, int expected)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create(server.getAddress() + "/" + path))
            .timeout(Duration.ofSeconds(5)).header(path.equals("pair") ? "X-Code" : "X-Session", key)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != expected)
            throw new AssertionError(path + " expected " + expected + ", got " + response.statusCode());
        return response.body();
    }

    public static void main(String[] args) throws Exception {
        var buffer = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB), "jpg", buffer);
        var jpg = buffer.toByteArray();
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
                server.command("toggle");
                for (int j = 0; j < 200; j++) {
                    server.command("tick");
                    var slide = server.getSlide().getValue();
                    if (slide.getIndex() != (j + 1) % 2 || slide.getCount() != 2 || slide.getJpeg() == null)
                        throw new AssertionError("slideshow");
                }
                send(server, "clear", key, empty, 200);
                send(server, "photo", key, jpg, 200);
                server.retire();
                send(server, "photo", key, jpg, 410);
                if (server.getSlide().getValue().getJpeg() != null) throw new AssertionError("retire");
            } finally {
                server.retire();
                server.stop();
            }
        }
        System.out.println("PASS 50 album sessions, token isolation, capacity, 10000 slide changes, late uploads");
    }
}
