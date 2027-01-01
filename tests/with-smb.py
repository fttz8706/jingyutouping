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
        # Only the first episode gets extra tracks. Keep the original default SRT and video list.
        (folder / "第2集.zh-Hans.ass").write_text(
            "[Script Info]\nScriptType: v4.00+\n[Events]\n"
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
            "Dialogue: 0,0:00:00.25,0:00:01.50,Default,,0,0,0,,{\\i1}旅行{\\i0}\\N海边\n",
            encoding="utf-8-sig")
        (folder / "第2集.zh-Hans.ssa").write_text(
            "[Script Info]\nScriptType: v4.00\n[Events]\n"
            "Format: Marked, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
            "Dialogue: Marked=0,0:00:00.25,0:00:01.50,Default,,0,0,0,,旧版字幕\n",
            encoding="gb18030")
        (folder / "第2集.en.vtt").write_text(
            "WEBVTT\n\nintro\n00:00.250 --> 00:01.500\n<i>Trip</i> &amp; sea\n", encoding="utf-8")
        (folder / "第2集.fr.ass").write_text("[Events]\nDialogue: broken\n", encoding="utf-8")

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
