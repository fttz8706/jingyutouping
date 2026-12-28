import io.github.jqssun.airplay.discovery.OneTimeReport;
import io.github.jqssun.airplay.discovery.QuickGate;
import io.github.jqssun.airplay.discovery.QuickTask;
import io.github.jqssun.airplay.network.LinkReceiver;
import io.github.jqssun.airplay.network.NetworkSession;
import java.nio.file.Files;
import java.nio.file.Path;
import kotlin.jvm.functions.Function0;

/** No Android runtime or external website. The harness stands in for a TV accepting the Link task only. */
public final class ToolsHarness {
    private static String page(String name) throws Exception {
        return Files.readString(Path.of("app/src/main/assets/" + name + ".html"));
    }

    public static void main(String[] args) throws Exception {
        String loopback = "127.0.0.1";
        Function0<Long> time = () -> System.nanoTime() / 1_000_000L;
        var gate = new QuickGate(loopback, page("quick"), time);
        var report = new OneTimeReport(loopback, page("report"), "短片 · 声音输出\n检查电视声音输出。", time);
        var playback = new NetworkSession();
        var link = new LinkReceiver(loopback, page("link"), playback, time);
        gate.start(10000, true);
        report.start(10000, true);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            gate.retire(); report.retire(); link.retire(); playback.retire();
            gate.stop(); report.stop(); link.stop();
        }));
        System.out.println(gate.getAddress() + " " + report.getAddress());
        while (gate.getRequested().getValue() == null) Thread.sleep(30);
        if (!gate.approve(QuickTask.LINK)) throw new AssertionError("Unexpected task");
        link.start(10000, true);
        gate.handOff(QuickTask.LINK, link.getAddress());
        while (playback.getState().getValue().getRequest() == null) Thread.sleep(30);
        var state = playback.getState().getValue();
        if (state.getAccepted() || !state.getRequest().getLink().getRaw().equals("https://example.com/a.mp4"))
            throw new AssertionError("Unexpected video or implicit acceptance");
        System.out.println("PASS real video submission is still pending explicit playback approval");
        Thread.currentThread().join();
    }
}
