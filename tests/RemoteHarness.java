import io.github.jqssun.airplay.library.MovieRemote;
import io.github.jqssun.airplay.library.RemoteQueue;
import java.util.List;
import java.nio.file.Files;
import java.nio.file.Path;

/** Loopback-only fixture. Simulates player callbacks while using the APK's actual HTTP server and page. */
public class RemoteHarness {
    public static void main(String[] args) throws Exception {
        var page = Files.readString(Path.of("app/src/main/assets/remote.html"));
        var server = new MovieRemote("127.0.0.1", page, () -> System.nanoTime() / 1_000_000);
        server.start(4000, false);
        boolean playing = true, chinese = true, captions = true;
        var names = List.of("海边的夏天 · 第 2 集.mp4", "旅行 & 花絮.mp4", "家庭录像 · 第 7 集.mp4");
        int index = 0, generation = 0;
        String speed = "1×", range = "设置起点 A", offset = "同步";
        boolean stopAfter = false, countdown = false;
        long position = 754000;
        String id = "first";
        System.out.println(server.getAddress());
        while (!server.expired()) {
            String cmd = server.take(id);
            if (cmd != null) {
                switch (cmd) {
                    case "stopAfter" -> stopAfter = true;
                    case "keepPlaying" -> stopAfter = false;
                    case "repeat" -> range = "A 00:00";
                    case "speed" -> speed = "1.25×";
                    case "earlier" -> offset = "提前 0.1 秒";
                    case "later" -> offset = "延后 0.1 秒";
                    case "resetOffset" -> offset = "同步";
                    case "finish" -> { playing = false; countdown = false; position = 0; }
                    case "pause" -> playing = false;
                    case "play" -> playing = true;
                    case "audio" -> chinese = !chinese;
                    case "subtitle" -> captions = !captions;
                    case "back" -> position -= 15000;
                    case "forward" -> position += 15000;
                    case "next" -> { countdown = false; index++; id = "episode" + ++generation; position = 0; }
                    default -> {
                        if (cmd.startsWith("pick:")) {
                            index = Integer.parseInt(cmd.substring(5));
                            id = "episode" + ++generation;
                            position = 90000;
                        } else {
                            position = Long.parseLong(cmd.substring(5));
                            countdown = position == 2520000 && index + 1 < names.size() && !stopAfter;
                        }
                    }
                }
            }
            server.publish(id, String.format("""
              {"episode":"%s","title":"%s","duration":2520000,"position":%d,"playing":%b,
               "buffering":false,"next":%b,"audio":"%s","subtitle":"%s","queueSize":%d,"queueIndex":%d,
               "speed":"%s","repeat":"%s","offset":"%s","autoplay":true,"stopAfter":%b,"countdown":%d,"upNext":"%s"}
              """, id, index == 1 ? "旅行 <b>花絮</b>.mp4" : names.get(index),
               position, playing, index+1 < names.size(), chinese ? "1  中文 · 2 声道" : "2  英语 · 2 声道",
               captions ? "外挂 SRT" : "关闭", names.size(), index, speed, range, offset, stopAfter,
               countdown ? 8 : 0, countdown ? names.get(index + 1) : ""), new RemoteQueue(names, index));
            Thread.sleep(40);
        }
        // remote.sh stops the fixture after both revocation checks. Keep a fallback
        // for standalone runs, including slow browsers on shared build machines.
        Thread.sleep(30_000);
        server.stop();
    }
}
