import io.github.jqssun.airplay.clip.ClipServer;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.net.URI;
import java.net.HttpURLConnection;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;

/** Optional boundary test on loopback with a fixed 64 MiB Java heap. */
public final class ClipCycles {
    private static ClipServer server;
    private static String session;
    private static int revision;
    private static long size = ClipServer.MAX_BYTES;

    private static String post(String op, long offset, byte[] bytes) throws Exception {
        var c = (HttpURLConnection) URI.create(server.getAddress() + "/" + op).toURL().openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        if (session == null) {
            c.setRequestProperty("X-Client", "7".repeat(32));
            c.setRequestProperty("X-Code", server.getCode());
        } else {
            c.setRequestProperty("X-Session", session);
            c.setRequestProperty("X-Transfer", "8".repeat(32));
            c.setRequestProperty("X-Revision", String.valueOf(revision));
            c.setRequestProperty("X-Size", String.valueOf(size));
            c.setRequestProperty("X-Offset", String.valueOf(offset));
        }
        try {
            c.setFixedLengthStreamingMode(bytes.length);
            try (var out = c.getOutputStream()) { out.write(bytes); }
            if (c.getResponseCode() != 200) throw new AssertionError(op + " " + c.getResponseCode());
            try (var in = c.getInputStream()) { return new String(in.readAllBytes()); }
        } finally { c.disconnect(); }
    }

    public static void main(String[] args) throws Exception {
        var dir = Path.of(args[0]);
        if (dir.toFile().getUsableSpace() < size + ClipServer.RESERVE_BYTES)
            throw new IllegalStateException("At least 384 MiB of free storage required");
        var empty = new byte[0];
        server = new ClipServer("127.0.0.1", dir.toFile(), "",
                () -> System.nanoTime() / 1_000_000L, () -> dir.toFile().getUsableSpace());
        server.start(15000, true);
        try {
            session = post("pair",0,empty);
            var first = new byte[ClipServer.CHUNK_BYTES];
            for (; revision < 50; revision++) {
                post("begin",0,empty);
                post("chunk",0,first);
                post("cancel",0,empty);
                try (var files = Files.list(dir.resolve("local-clips"))) {
                    if (files.count() != 0) throw new AssertionError("Canceled file remained");
                }
            }
            // Extend the sample with an ISO BMFF free-space box instead of holding a large video in RAM.
            var sample = Path.of("docs/JingyuCast-Sync.mp4");
            var box = ByteBuffer.allocate(8).putInt((int)(size - Files.size(sample))).putInt(0x66726565).array();
            var hash = MessageDigest.getInstance("SHA-256");
            post("begin",0,empty);
            try (var in = new SequenceInputStream(Files.newInputStream(sample),new ByteArrayInputStream(box))) {
                for (long n=0; n<size; n+=first.length) {
                    Arrays.fill(first, (byte)(n / first.length));
                    in.readNBytes(first,0,first.length);
                    hash.update(first);
                    post("chunk",n,first);
                    if (server.getState().getValue().getReceived() != n+first.length)
                        throw new AssertionError("Offset not committed");
                }
            }
            post("finish",0,empty);
            var file = server.getState().getValue().getReady();
            if (file == null || file.length() != size) throw new AssertionError("Boundary upload rejected");
            byte[] expected = hash.digest();
            try (InputStream in = Files.newInputStream(file.toPath())) {
                int n;
                while ((n=in.read(first)) != -1) hash.update(first,0,n);
            }
            if (!Arrays.equals(expected,hash.digest())) throw new AssertionError("Received bytes changed");
        } finally {
            server.revoke();
            server.stop();
            server.retire();
        }
        try (var files = Files.list(dir.resolve("local-clips"))) {
            if (files.count() != 0) throw new AssertionError("Ready file remained");
        }
        System.out.println("PASS 50 canceled transfers, 256 MiB in 512 chunks, full byte digest and cleanup");
    }
}
