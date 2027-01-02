"""Local, read-only protocol fixtures. Expose only the bundled test bytes."""
import base64
import io
import re
import socketserver
import struct
import subprocess
import sys
import threading
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from urllib.parse import quote

SAMPLE = Path("docs/JingyuCast-Sync.mp4")
DATA = SAMPLE.read_bytes()
NAME = "山海 01.mp4"
HREF = "/films/" + quote(NAME)
MID = len(DATA) // 2


class Dav(BaseHTTPRequestHandler):
    def end_headers(self):
        self.send_header("Connection", "close")
        super().end_headers()

    def log_message(self, *args):
        pass

    def allowed(self):
        if self.headers.get("Authorization") == "Basic " + base64.b64encode(b"viewer:demo").decode():
            return True
        self.send_response(401)
        self.send_header("WWW-Authenticate", 'Basic realm="fixture"')
        self.end_headers()
        return False

    def do_PROPFIND(self):
        if not self.allowed():
            return
        if self.path != "/films/" or self.headers.get("Depth") != "1":
            return self.send_error(400)
        version = "v2" if self.server.changed else "v1"
        body = f"""<d:multistatus xmlns:d="DAV:">
          <d:response><d:href>/films/</d:href></d:response>
          <d:response><d:href>{HREF}</d:href><d:propstat><d:prop>
          <d:getcontentlength>{len(DATA)}</d:getcontentlength><d:getetag>"{version}"</d:getetag>
          <d:resourcetype/></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
        </d:multistatus>""".encode()
        self.send_response(207)
        self.send_header("Content-Type", "application/xml")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if not self.allowed():
            return
        if self.path != HREF:
            return self.send_error(404)
        if self.headers.get("If-Match") != '"v1"':
            return self.send_error(412)
        match = re.fullmatch(r"bytes=(\d+)-(\d+)", self.headers.get("Range", ""))
        if not match:
            return self.send_error(400)
        start, end = map(int, match.groups())
        if start == MID and not self.server.dropped:
            self.server.dropped = True
            return  # Close before the first middle read gets a response.
        if start == MID + 1:
            self.server.changed = True
            return
        if start >= len(DATA):
            return self.send_error(416)
        end = min(end, len(DATA) - 1)
        self.send_response(206)
        self.send_header("ETag", '"v1"')
        self.send_header("Content-Range", f"bytes {start}-{end}/{len(DATA)}")
        self.send_header("Content-Length", str(end - start + 1))
        self.end_headers()
        self.wfile.write(DATA[start:end + 1])


def words(*values):
    return struct.pack(f">{len(values)}I", *values)


def opaque(data):
    return words(len(data)) + data + bytes(-len(data) % 4)


def blob(stream):
    size, = struct.unpack(">I", stream.read(4))
    return stream.read((size + 3) & ~3)[:size]


def attributes(changed=False):
    # post_op_attr with fattr3 for one regular file.
    return (words(1, 1, 0o444, 1, 501, 20) +
            struct.pack(">QQIIQQ", len(DATA), len(DATA), 0, 0, 1, 42) +
            words(1, 0, 4 if changed else 2, 0, 3, 0))


class Nfs(socketserver.StreamRequestHandler):
    """One TCP record per call. MOUNT v3 and NFS v3 share a test port."""
    def handle(self):
        self.connection.settimeout(5)
        marker, = struct.unpack(">I", self.rfile.read(4))
        if not 0x80000000 < marker <= 0x80001000:
            return
        stream = io.BytesIO(self.rfile.read(marker & 0x7fffffff))
        xid, direction, rpc, program, version, proc, flavor = struct.unpack(">7I", stream.read(28))
        if (direction, rpc, version, flavor) != (0, 2, 3, 1):
            return
        auth = io.BytesIO(blob(stream))
        auth.read(4)
        blob(auth)
        ids = struct.unpack(">II", auth.read(8))
        if stream.read(8) != words(0, 0):
            return
        handle = blob(stream)
        if (program, proc) == (100005, 1) and handle == b"/films":
            result = words(13) if ids != (501, 20) else words(0) + opaque(b"root") + words(1, 1)
        elif ids != (501, 20) or program != 100003:
            return
        elif proc == 17 and handle == b"root":  # READDIRPLUS
            if stream.read(16) != bytes(16):
                return
            result = (words(0, 0, 0, 1, 1, 0, 42) + opaque(NAME.encode()) +
                      words(0, 1) + attributes(self.server.changed) + words(1) + opaque(b"file") + words(0, 1))
        elif proc == 6:  # READ
            offset, count = struct.unpack(">QI", stream.read(12))
            if handle != b"file":
                result = words(70, 0)  # NFS3ERR_STALE, no attributes
            elif offset == MID and not self.server.dropped:
                self.server.dropped = True
                return
            elif offset == MID + 1:
                self.server.changed = True
                return
            else:
                data = DATA[offset:offset + min(count, 4096)]
                result = (words(0) + attributes() + words(len(data), offset + len(data) >= len(DATA))
                          + opaque(data))
        else:
            return
        reply = words(xid, 1, 0, 0, 0, 0) + result
        self.wfile.write(words(0x80000000 | len(reply)) + reply)


@contextmanager
def serve(server_type, handler):
    with server_type(("127.0.0.1", 0), handler) as server:
        server.dropped = server.changed = False
        worker = threading.Thread(target=server.serve_forever, daemon=True)
        worker.start()
        try:
            yield server
        finally:
            server.shutdown()
            worker.join()


if __name__ == "__main__":
    with serve(HTTPServer, Dav) as dav, serve(socketserver.TCPServer, Nfs) as nfs:
        subprocess.run(["java", "-cp", sys.argv[1], "MediaProbe", str(SAMPLE),
                        str(dav.server_port), str(nfs.server_address[1])], check=True, timeout=90)
        if not all(s.dropped and s.changed for s in (dav, nfs)):
            raise RuntimeError("Both transports must hit the disconnect fixture")
