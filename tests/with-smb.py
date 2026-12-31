"""Run the Android tests against a disposable, read-only share on 127.0.0.1."""
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import sys
import tempfile
import threading

from impacket import ntlm, smbserver


def run(command):
    docs = Path(__file__).resolve().parents[1] / "docs"
    with tempfile.TemporaryDirectory(prefix="jingyu-library-") as share:
        folder = Path(share) / "家庭录像"
        folder.mkdir()
        for sample, name in [
            ("Sync.mp4", "第2集.mp4"),
            ("Sync.srt", "第2集.srt"),
            ("Tracks.mp4", "第10集.mp4"),
            ("Sync.srt", "第10集.zh-Hans.srt"),
            ("Sync.srt", "第10集.en.srt"),
        ]:
            shutil.copyfile(docs / ("JingyuCast-" + sample), folder / name)
        shutil.copyfile(docs / "album-mobile.png", folder / "第2集-poster.png")

        user = "viewer"
        password = secrets.token_hex(16)
        server = smbserver.SimpleSMBServer(listenAddress="127.0.0.1", listenPort=0)
        server.setSMB2Support(True)
        server.addShare("Share", share, readOnly="yes")
        server.addCredential(user, 0, ntlm.compute_lmhash(password), ntlm.compute_nthash(password))
        listener = server.getServer()
        address, port = listener.server_address
        assert address == "127.0.0.1" and port > 0
        worker = threading.Thread(target=listener.serve_forever, daemon=True)
        worker.start()
        env = dict(os.environ, JINGYU_FIXTURE_USER=user, JINGYU_FIXTURE_PASSWORD=password,
                   JINGYU_FIXTURE_PORT=str(port), JINGYU_FIXTURE_LANGUAGES="1")
        try:
            return subprocess.run(command, env=env, check=False).returncode
        finally:
            listener.shutdown()
            listener.server_close()
            worker.join()


if __name__ == "__main__":
    sys.exit(run(sys.argv[1:] or ["./gradlew", ":app:testDebugUnitTest", "--rerun"]))
