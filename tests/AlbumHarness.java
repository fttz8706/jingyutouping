import io.github.jqssun.airplay.photo.PhotoServer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;

/** Exercise the real session and HTTP implementation, using ImageIO for JVM decoding. */
public final class AlbumHarness {
    public static void main(String[] args) throws Exception {
        String html = Files.readString(Path.of("app/src/main/assets/album.html"));
        PhotoServer server = new PhotoServer("127.0.0.1", html, 24*1024*1024, bytes -> {
            try {
                var img = ImageIO.read(new ByteArrayInputStream(bytes));
                return (bytes[0]&255) == 255 && (bytes[1]&255) == 216 && img != null
                    && img.getWidth() <= 1920 && img.getHeight() <= 1920
                    && img.getWidth()*img.getHeight() <= 2100000;
            } catch (Exception badImage) { return false; }
        });
        server.start(10000, true);
        System.out.println(server.getAddress() + "#" + server.getCode());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {server.retire(); server.stop();}));
        long schedule = -1, due = 0;
        while (true) {
            var slide = server.getSlide().getValue();
            if (slide.getSchedule() != schedule) {
                schedule = slide.getSchedule();
                due = System.nanoTime() + slide.getSeconds() * 1_000_000_000L;
            }
            if (slide.getAuto() && System.nanoTime() >= due) server.getAlbum().tick(schedule);
            Thread.sleep(35);
        }
    }
}
