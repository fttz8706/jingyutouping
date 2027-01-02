// Jingyu Cast · GPL-3.0
// Host-only interoperability study against fixture.py. No production endpoints.
import com.emc.ecs.nfsclient.mount.*;
import com.emc.ecs.nfsclient.nfs.*;
import com.emc.ecs.nfsclient.nfs.nfs3.*;
import com.emc.ecs.nfsclient.rpc.*;
import okhttp3.*;
import org.w3c.dom.Element;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

public final class MediaProbe {
    static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    static final class FileChanged extends IOException {}

    interface Probe {
        void open() throws Exception;
        byte[] read(int offset) throws IOException;
        void rejected() throws IOException;
    }

    static void exercise(String label, Probe probe, byte[] sample) throws Exception {
        probe.open();
        int retries = 0;
        for (int offset : new int[]{0, sample.length / 2, sample.length - 73, 129}) {
            byte[] bytes;
            try {
                bytes = probe.read(offset);
            } catch (IOException connectionLost) {
                if (offset != sample.length / 2 || retries++ != 0) throw connectionLost;
                probe.open();
                bytes = probe.read(offset);
            }
            check(Arrays.equals(bytes, Arrays.copyOfRange(sample, offset,
                    Math.min(sample.length, offset + 4096))), "seek mismatch");
        }
        check(retries == 1, "disconnect was not observed");
        probe.rejected();
        // A second disconnect leaves the same name and length but a new ETag or mtime.
        try {
            probe.read(sample.length / 2 + 1);
            throw new AssertionError("missing replacement fixture");
        } catch (IOException disconnected) {
            try {
                probe.open();
                throw new AssertionError("replacement accepted");
            } catch (FileChanged expected) {
                System.out.println(label + " PASS  listing, auth denial, 4 seeks, reconnect, stale identity, EOF, replacement");
            }
        }
    }

    static final class Dav implements Probe {
        final OkHttpClient client = new OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY).followRedirects(false).retryOnConnectionFailure(false)
                .callTimeout(10, TimeUnit.SECONDS).build();
        final HttpUrl root;
        final String auth = Credentials.basic("viewer", "demo");
        HttpUrl file;
        String tag;
        long size;

        Dav(int port) {
            root = HttpUrl.get("http://127.0.0.1:" + port + "/films/");
        }

        Response list(boolean authorized) throws IOException {
            Request.Builder request = new Request.Builder().url(root)
                    .method("PROPFIND", null).header("Depth", "1");
            if (authorized) request.header("Authorization", auth);
            return client.newCall(request.build()).execute();
        }

        String field(Element e, String key) {
            var list = e.getElementsByTagNameNS("DAV:", key);
            check(list.getLength() == 1, "missing or ambiguous DAV property");
            return list.item(0).getTextContent();
        }

        public void open() throws Exception {
            try (Response response = list(true)) {
                check(response.code() == 207, "PROPFIND");
                var factory = DocumentBuilderFactory.newInstance();
                factory.setNamespaceAware(true);
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                var doc = factory.newDocumentBuilder().parse(response.body().byteStream());
                var items = doc.getElementsByTagNameNS("DAV:", "response");
                int matched = 0;
                for (int i = 0; i < items.getLength(); i++) {
                    Element e = (Element) items.item(i);
                    HttpUrl path = root.resolve(field(e, "href"));
                    if (root.equals(path)) continue;
                    check(root.newBuilder().addPathSegment("山海 01.mp4").build().equals(path), "unexpected href");
                    check(field(e, "status").contains(" 200 "), "DAV status");
                    String etag = field(e, "getetag");
                    long length = Long.parseLong(field(e, "getcontentlength"));
                    check(etag.startsWith("\"") && etag.endsWith("\""), "strong ETag");
                    if (file != null && (!file.equals(path) || !tag.equals(etag) || size != length)) throw new FileChanged();
                    file = path;
                    size = length;
                    tag = etag;
                    matched++;
                }
                check(matched == 1, "expected one DAV file");
            }
        }

        Response range(long offset, String version) throws IOException {
            Request request = new Request.Builder().url(file).header("Authorization", auth)
                    .header("If-Match", version).header("Accept-Encoding", "identity")
                    .header("Range", "bytes=" + offset + "-" + (offset + 4095)).build();
            return client.newCall(request).execute();
        }

        public byte[] read(int offset) throws IOException {
            try (Response r = range(offset, tag)) {
                long end = Math.min(size - 1, offset + 4095L);
                String expected = "bytes " + offset + "-" + end + "/" + size;
                check(r.code() == 206 && expected.equals(r.header("Content-Range"))
                        && tag.equals(r.header("ETag")), "range not honored");
                check(r.body().contentLength() == end - offset + 1, "DAV length");
                return r.body().bytes();
            }
        }

        public void rejected() throws IOException {
            try (Response r = list(false)) { check(r.code() == 401, "DAV anonymous access"); }
            try (Response r = range(0, "\"old\"")) { check(r.code() == 412, "DAV stale version"); }
            try (Response r = range(size, tag)) { check(r.code() == 416, "DAV past EOF"); }
        }
    }

    static final class Nfs implements Probe {
        final int port;
        final CredentialUnix user = new CredentialUnix(501, 20, null);
        byte[] file;
        long size, modified, id;

        Nfs(int port) { this.port = port; }

        // Use the library's NFS codecs, with explicit loopback ports and single-fragment TCP records.
        <T extends RpcResponse> T rpc(RpcRequest request, T reply) throws IOException {
            Xdr x = new Xdr(4096);
            request.marshalling(x);
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress("127.0.0.1", port), 5000);
                socket.setSoTimeout(5000);
                var out = new DataOutputStream(socket.getOutputStream());
                out.writeInt(Integer.MIN_VALUE | x.getOffset());
                out.write(x.getBuffer(), 0, x.getOffset());
                var in = new DataInputStream(socket.getInputStream());
                int marker = in.readInt();
                int length = marker & Integer.MAX_VALUE;
                check(marker < 0 && length >= 24 && length <= 65536, "invalid RPC record");
                byte[] bytes = new byte[length];
                in.readFully(bytes);
                reply.unmarshalling(new Xdr(bytes));
                check(reply.getXid() == x.getXid() && reply.getReplyStatus() == 0
                        && reply.getAcceptStatus() == 0, "RPC reply");
                return reply;
            }
        }

        boolean same(NfsGetAttributes a) {
            return a != null && a.getFileid() == id && a.getSize() == size
                    && a.getMtime().getTimeInMillis() == modified;
        }

        public void open() throws IOException {
            var mount = rpc(new MountRequest(3, "/films", user), new MountResponse(3));
            check(mount.getMountStatus() == 0 && Arrays.stream(mount.getAuthenticationFlavors())
                    .anyMatch(f -> f == 1), "MOUNT v3 AUTH_SYS");
            var page = rpc(new Nfs3ReaddirplusRequest(mount.getRootFileHandle(), 0, 0, 4096, 8192, user),
                    new Nfs3ReaddirplusResponse());
            check(page.getState() == 0 && page.isEof() && page.getEntries().size() == 1, "READDIRPLUS");
            var entry = page.getEntries().get(0);
            var a = entry.getAttributes();
            check("山海 01.mp4".equals(entry.getFileName()) && a.getType().getValue() == 1
                    && entry.getFileHandle() != null, "NFS file");
            if (file != null && (!Arrays.equals(file, entry.getFileHandle()) || !same(a))) throw new FileChanged();
            file = entry.getFileHandle();
            id = a.getFileid();
            size = a.getSize();
            modified = a.getMtime().getTimeInMillis();
        }

        Nfs3ReadResponse fetch(byte[] handle, long offset) throws IOException {
            return rpc(new Nfs3ReadRequest(handle, offset, 4096, user), new Nfs3ReadResponse(null, 0));
        }

        public byte[] read(int offset) throws IOException {
            var r = fetch(file, offset);
            check(r.getState() == 0 && same(r.getAttributes()), "NFS read");
            check(r.isEof() == (offset + r.getBytesRead() == size), "NFS EOF flag");
            return r.getBytes();
        }

        public void rejected() throws IOException {
            var denied = rpc(new MountRequest(3, "/films", new CredentialUnix(502, 20, null)), new MountResponse(3));
            check(denied.getMountStatus() == 13, "NFS unauthorized UID");
            check(fetch(new byte[]{9}, 0).getState() == 70, "stale NFS handle");
            var eof = fetch(file, size);
            check(eof.getState() == 0 && eof.isEof() && eof.getBytesRead() == 0, "NFS past EOF");
        }
    }

    public static void main(String[] args) throws Exception {
        byte[] sample = Files.readAllBytes(Path.of(args[0]));
        exercise("WebDAV", new Dav(Integer.parseInt(args[1])), sample);
        exercise("NFSv3", new Nfs(Integer.parseInt(args[2])), sample);
    }
}
