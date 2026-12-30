"""Check the optional mirror limits using binary plist replies, without ADB or a network."""
import io
import plistlib
import unittest
from contextlib import redirect_stdout
from unittest.mock import patch

import receiver


def display(width, height, fps):
    return {"width": width, "widthPixels": width, "height": height, "heightPixels": height,
            "maxFPS": fps, "refreshRate": 1 / fps, "uuid": "private-display"}


class ReceiverOfferTest(unittest.TestCase):
    def run_session(self, displays, expected):
        info = {"name": "private-name", "model": "private-model", "displays": displays}
        options = b"Public: OPTIONS, TEARDOWN\r\n"
        data = bytearray()
        for seq in (1, 2, 3):
            body = plistlib.dumps(info, fmt=plistlib.FMT_BINARY) if seq == 2 else b""
            data.extend(f"RTSP/1.0 200 OK\r\nCSeq: {seq}\r\nContent-Length: {len(body)}\r\n".encode())
            if seq != 2:
                data.extend(options)
            data.extend(b"\r\n" + body)
        with patch.object(receiver.socket, "create_connection") as connect, redirect_stdout(io.StringIO()) as output:
            conn = connect.return_value.__enter__.return_value
            conn.makefile.return_value = io.BytesIO(data)
            receiver.session(12345, 2, expected)
            self.assertEqual(conn.sendall.call_count, 3)
            self.assertNotIn("private-", output.getvalue())
            return output.getvalue()

    def test_all_supported_limits(self):
        for size in [(1280, 720, 30), (1920, 1080, 30), (1920, 1080, 60)]:
            with self.subTest(size=size):
                self.assertIn("PASS receiver offer", self.run_session([display(*size)], size))

    def test_legacy_probe_does_not_require_display_metadata(self):
        self.assertEqual(self.run_session([], None), "")

    def test_rejects_stale_dimensions_rate_and_period_in_hertz(self):
        expected = (1920, 1080, 30)
        for key, wrong in (("width", 1280), ("heightPixels", 720), ("maxFPS", 60),
                           ("refreshRate", 30.0), ("refreshRate", 1 / 60), ("widthPixels", "private-width")):
            with self.subTest(key=key), self.assertRaises(RuntimeError) as error:
                self.run_session([{**display(*expected), key: wrong}], expected)
            self.assertNotIn("private-", str(error.exception))

    def test_incomplete_or_ambiguous_offers_fail_closed(self):
        expected = (1280, 720, 30)
        entry = display(*expected)
        for items in [[], ["private-display"], [entry, entry], [{}], [dict(entry, maxFPS=True)]]:
            with self.assertRaises(RuntimeError):
                self.run_session(items, expected)


if __name__ == "__main__":
    unittest.main()
