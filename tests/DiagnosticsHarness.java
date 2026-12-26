import io.github.jqssun.airplay.discovery.LinkProbe;
import java.nio.file.Files;
import java.nio.file.Path;

/** Serve the same read-only diagnosis page as the TV, only on localhost. */
public class DiagnosticsHarness {
    public static void main(String[] args) throws Exception {
        var page = Files.readString(Path.of("app/src/main/assets/diagnostics.html"));
        var server = new LinkProbe("127.0.0.1", page);
        server.start(5000, false);
        System.out.println(server.getAddress());
        try { Thread.sleep(120000); } finally { server.stop(); }
    }
}
