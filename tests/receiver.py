#!/usr/bin/env python3
"""Check the running TV receiver through a temporary ADB forward. Use an idle test device."""
import argparse
import contextlib
import math
import plistlib
import socket
import subprocess
import time


def check(ok, message):
    if not ok:
        raise RuntimeError(message)


@contextlib.contextmanager
def forward(serial):
    def adb(*args):
        return subprocess.check_output(["adb", "-s", serial, *args], text=True, timeout=90).strip()

    check(adb("get-state") == "device", "Test device is offline")
    port = int(adb("forward", "tcp:0", "tcp:17000"))
    try:
        yield port
    finally:
        adb("forward", "--remove", f"tcp:{port}")


def request(conn, incoming, command, sequence, expected=200):
    data = (f"{command} RTSP/1.0\r\nCSeq: {sequence}\r\n"
            "User-Agent: JingyuReceiverTest/2.0\r\n\r\n")
    conn.sendall(data.encode("ascii"))
    status = incoming.readline(1024)
    check(status.startswith(f"RTSP/1.0 {expected} ".encode("ascii")),
          f"{command} expected {expected}, received {status[:24]!r}")
    headers = {}
    for _ in range(100):
        line = incoming.readline(8192)
        if line == b"\r\n":
            break
        key, sep, value = line.partition(b":")
        check(sep and line.endswith(b"\r\n"), "Invalid response header")
        headers[key.lower()] = value.strip()
    else:
        raise RuntimeError("Too many response headers")
    check(headers.get(b"cseq") == str(sequence).encode(), "Incorrect sequence number")
    size = int(headers.get(b"content-length", b"0"))
    check(0 <= size <= 1024 * 1024, "Invalid content length")
    body = incoming.read(size)
    check(len(body) == size, "Incomplete response")
    return headers, body


def check_display(info, expected):
    """Check the offer seen by a new sender, without logging receiver or client IDs."""
    items = info.get("displays")
    check(isinstance(items, list) and len(items) == 1 and isinstance(items[0], dict),
          "Expected one advertised display")
    display = items[0]
    width, height, fps = expected
    for key, value in (("width", width), ("widthPixels", width), ("height", height),
                       ("heightPixels", height), ("maxFPS", fps)):
        actual = display.get(key)
        check(type(actual) is int and actual == value, f"Unexpected display {key}, expected {value}")
    # This receiver sends the refresh period in seconds, not the frequency.
    period = display.get("refreshRate")
    check(type(period) is float and math.isclose(period, 1 / fps, rel_tol=1e-5),
          f"Expected display refresh period of 1/{fps} s")
    print(f"PASS receiver offer {width}x{height} @ {fps} fps")


def session(port, timeout, expected_display=None):
    with socket.create_connection(("127.0.0.1", port), timeout=timeout) as conn, conn.makefile("rb") as stream:
        for i in (1, 2, 3):
            if i == 2:
                _, data = request(conn, stream, "GET /info", i)
                info = plistlib.loads(data)
                # Do not print device identifiers, pairing data or personal names.
                check(isinstance(info, dict) and info.get("name") and info.get("model"),
                      "Missing receiver metadata")
                if expected_display is not None:
                    check_display(info, expected_display)
            else:
                headers, _ = request(conn, stream, "OPTIONS *", i)
                check(b"TEARDOWN" in headers.get(b"public", b""), "Incomplete command list")


def check_receiver_power(serial, port, timeout):
    """Optional check on an idle TV with background reception disabled."""
    def expect_lock(needed):
        # Filter on the device. Other processes and network metadata aren't test data.
        query = "dumpsys power | grep -E 'Wake Locks:|PARTIAL_WAKE_LOCK.*airplay:server' || true"
        for attempt in range(8):
            data = subprocess.check_output(
                ["adb", "-s", serial, "shell", query], text=True, timeout=timeout)
            check("Wake Locks:" in data, "Unsupported power report. Omit --check-power on this TV")
            count = sum("airplay:server" in line for line in data.splitlines())
            if count == int(needed):
                return
            if attempt < 7:
                time.sleep(0.3)
        raise RuntimeError(f"Expected {int(needed)} receiver CPU lock(s), observed {count}")

    def connect():
        return socket.create_connection(("127.0.0.1", port), timeout=timeout)

    expect_lock(False)
    with connect() as first, first.makefile("rb") as stream:
        request(first, stream, "OPTIONS *", 1)
        expect_lock(True)
        with connect() as second, second.makefile("rb") as other:
            # Default device priority rejects a competing controller. The original
            # connection must stay usable and keep its CPU lock throughout.
            request(second, other, "OPTIONS *", 1, expected=409)
            expect_lock(True)
        request(first, stream, "OPTIONS *", 2)
        expect_lock(True)
    expect_lock(False)
    print("PASS original connection survives 409 conflict · receiver CPU locks 0 / 1 / 1 / 1 / 0")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="ADB serial of an idle receiver using the default port")
    parser.add_argument("--sessions", type=int, choices=range(1, 21), default=3)
    parser.add_argument("--timeout", type=int, default=30, help="Socket timeout in seconds")
    parser.add_argument("--expect-display", type=int, nargs=3, metavar=("WIDTH", "HEIGHT", "FPS"),
                        help="Check the idle receiver's advertised limits before a new mirror session")
    parser.add_argument("--check-power", action="store_true",
                        help="Also check CPU lock lifetime on an idle 2.0 receiver with default settings")
    args = parser.parse_args()
    if args.timeout < 1:
        parser.error("--timeout must be positive")
    if args.expect_display and min(args.expect_display) < 1:
        parser.error("--expect-display needs positive width, height and fps")
    with forward(args.serial) as local:
        if args.check_power:
            check_receiver_power(args.serial, local, args.timeout)
        for index in range(args.sessions):
            session(local, args.timeout, args.expect_display)
            print(f"PASS session {index + 1} of {args.sessions} · OPTIONS / info / OPTIONS", flush=True)
