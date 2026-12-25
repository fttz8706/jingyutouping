import io.github.jqssun.airplay.library.MovieRemote;
import java.nio.file.Files;
import java.nio.file.Path;

/** Loopback-only fixture. Simulates player callbacks while using the APK's actual HTTP server and page. */
public class RemoteHarness {
    public static void main(String[] args) throws Exception {
        var page = Files.readString(Path.of("app/src/main/assets/remote.html"));
        var server = new MovieRemote("127.0.0.1", page, () -> System.nanoTime() / 1_000_000);
        server.start(4000, false);
        boolean first = true, playing = true, chinese = true, captions = true;
        long position = 754000;
        String id = "first";
        System.out.println(server.getAddress());
        while (!server.expired()) {
            String cmd = server.take(id);
            if (cmd != null) {
                switch (cmd) {
                    case "pause" -> playing = false;
                    case "play" -> playing = true;
                    case "audio" -> chinese = !chinese;
                    case "subtitle" -> captions = !captions;
                    case "back" -> position -= 15000;
                    case "forward" -> position += 15000;
                    case "next" -> { first = false; id = "next"; position = 0; }
                    default -> position = Long.parseLong(cmd.substring(5));
                }
            }
            server.publish(id, String.format("""
              {"episode":"%s","title":"%s","duration":2520000,"position":%d,"playing":%b,
               "buffering":false,"next":%b,"audio":"%s","subtitle":"%s"}
              """, id, first ? "海边的夏天 · 第 2 集.mp4" : "旅行 <b>花絮</b>.mp4",
               position, playing, first, chinese ? "1  中文 · 2 声道" : "2  英语 · 2 声道",
               captions ? "外挂 SRT" : "关闭"));
            Thread.sleep(40);
        }
        // Allow a late request to exercise the revoked session path.
        Thread.sleep(1500);
        server.stop();
    }
}
