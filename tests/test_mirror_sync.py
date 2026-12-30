"""Regression tests for the offline mirror timing probe. No TV or microphone needed."""
import argparse
import sys
import tempfile
import unittest
from fractions import Fraction
from pathlib import Path

import av
import numpy as np

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
import mirror_sync as probe

CLIP = ROOT / "docs/JingyuCast-Sync.mp4"
FULL = (0, 0, 1, 1)
TIMES = np.arange(1, 20, 2, dtype=float)


def remux(path, late_track, delay_ms):
    # Move both PTS and DTS of just one track. Keep AAC priming and the H.264 frame order.
    with av.open(str(CLIP)) as src, av.open(str(path), "w") as dest:
        outputs = {s.index: dest.add_stream_from_template(s) for s in src.streams}
        for packet in src.demux():
            if packet.dts is None:
                continue
            if packet.stream.type == late_track:
                offset = round(Fraction(delay_ms, 1000) / packet.time_base)
                packet.pts += offset
                packet.dts += offset
            packet.stream = outputs[packet.stream.index]
            dest.mux(packet)


class SyncProbeTests(unittest.TestCase):
    def test_reference_clip(self):
        video, audio, period = probe.decode(CLIP, FULL)
        np.testing.assert_allclose(video, TIMES, atol=.001)
        np.testing.assert_allclose(audio, TIMES, atol=.005)
        self.assertAlmostEqual(1 / 30, period)
        self.assertEqual(len(probe.compare(video, audio, period)["events"]), 10)

    def test_video_and_audio_track_start_offsets_survive_decoding(self):
        with tempfile.TemporaryDirectory() as folder:
            for stream, expected in [("audio", 80), ("video", -60)]:
                with self.subTest(stream=stream):
                    path = Path(folder) / (stream + ".mp4")
                    remux(path, stream, abs(expected))
                    measured = probe.compare(*probe.decode(path, FULL))
                    self.assertAlmostEqual(measured["median_ms"], expected, delta=5)
                    self.assertLessEqual(measured["range_ms"], 5)

    def test_missing_duplicate_or_truncated_markers(self):
        t = np.arange(600) / 30
        for events in (TIMES[:-1], np.r_[TIMES, 1.5], TIMES + .95):
            active = np.any((t[:, None] >= events) & (t[:, None] < events + .1), axis=1)
            with self.assertRaises(ValueError):
                probe.detect_pulses(t, active, "画面")

    def test_slight_speed_change_rejected_even_if_both_tracks_stay_in_sync(self):
        t = np.arange(600) / 30
        active = np.any((t[:, None] >= TIMES) & (t[:, None] < TIMES + .1), axis=1)
        with self.assertRaisesRegex(ValueError, "18 秒"):
            probe.detect_pulses(t / 1.04, active, "画面")

    def test_irregular_frames_or_no_marker(self):
        frames = [(i / 30, 50 if 30 <= i % 60 <= 32 else 0) for i in range(600)]
        np.testing.assert_allclose(probe.flashes(frames)[0], TIMES)
        for bad in [frames[:30] + frames[31:], frames + frames, [(i / 30, 0) for i in range(600)]]:
            with self.assertRaises(ValueError):
                probe.flashes(bad)

    def test_off_center_screen_and_noisy_audio_at_44100_hz(self):
        # Embed the first marker off-center to exercise --screen without creating a recording.
        area = probe.screen_area("0.2,0.1,0.6,0.8")
        pixels = []
        with av.open(str(CLIP)) as media:
            media.streams.video[0].thread_count = 1
            for i, frame in enumerate(media.decode(video=0)):
                if i >= 29:
                    picture = np.zeros((170, 400, 3), dtype=np.uint8)
                    picture[17:153, 80:320] = frame.reformat(240, 136, "rgb24").to_ndarray()
                    captured = av.VideoFrame.from_ndarray(picture, format="rgb24")
                    pixels.append(probe.orange_pixels(captured, area))
                if i == 32:
                    break
        self.assertEqual(4, len(pixels))
        self.assertGreater(min(pixels[1:]), pixels[0] + 10)

        rate = 44100
        time = np.arange(rate * 20) / rate
        samples = np.random.default_rng(11).normal(0, .004, len(time))
        on = (time % 2 >= 1) & (time % 2 < 1.075)
        samples += .09 * np.sin(time * 2 * np.pi * 880) * on
        np.testing.assert_allclose(probe.beeps(samples, rate, 3), TIMES + 3, atol=.005)

    def test_silence_and_non_matching_tones(self):
        rate = 16000
        t = np.arange(rate * 20) / rate
        active = (t % 2 >= 1) & (t % 2 < 1.075)
        for frequency in (0, 440, 800, 960, 1760):
            with self.assertRaises(ValueError):
                probe.beeps(np.sin(t * 2 * np.pi * frequency) * active, rate, 0)

    def test_no_fixed_offset_when_measurement_drifts_or_jumps(self):
        for delta in (np.linspace(0, .06, 10), np.r_[.2, np.zeros(9)], np.full(10, .6)):
            with self.assertRaises(ValueError):
                probe.compare(TIMES, TIMES + delta, 1 / 60)

    def test_common_timeline_and_small_jitter(self):
        delta = np.array([.04, .04, .05, .04, .03] * 2)
        report = probe.compare(TIMES + 17, TIMES + 17 + delta, 1 / 60)
        self.assertEqual(report["median_ms"], 40)
        self.assertEqual(report["range_ms"], 20)
        self.assertEqual(report["events"][0]["picture_ms"], 18000)

    def test_screen_boundaries(self):
        self.assertEqual(probe.screen_area(".2,.1,.8,.9"), (.2, .1, .8, .9))
        for area in ("x", "0,0,.49,.5", "0,.6,.7,.7", "0,0,1", "0,nan,1,1"):
            with self.assertRaises(argparse.ArgumentTypeError):
                probe.screen_area(area)


if __name__ == "__main__":
    unittest.main()
