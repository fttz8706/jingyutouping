#!/usr/bin/env python3
"""Offline timing probe for a single normal-speed recording of JingyuCast-Sync.mp4."""

import argparse
import json
from pathlib import Path

import av
import numpy as np


def screen_area(text):
    try:
        x, y, w, h = map(float, text.split(","))
        if (min(x, y) >= 0 and x + w <= 1 + 1e-9 and y + h <= 1 + 1e-9
                and min(w, h) >= .5):
            return x, y, w, h
    except ValueError:
        pass
    raise argparse.ArgumentTypeError("画面范围需为左、上、宽、高四个比例，宽高均应至少占一半")


def orange_pixels(frame, screen):
    # The dot and center marker turn orange together for three source frames.
    x, y, w, h = screen
    width, height = round(240 / w), round(136 / h)
    left, top = round(x * width), round(y * height)
    small = frame.reformat(width=width, height=height, format="rgb24").to_ndarray()
    roi = small[top + 57:top + 96, left + 102:left + 138]
    r, g, b = roi.astype(np.int16).transpose(2, 0, 1)
    return np.count_nonzero((r > 90) & (r - g > 12) & (g - b > 12) & (r - b > 38))


def detect_pulses(times, active, label):
    # Require the complete pattern. Nearest-neighbor matching can pair different beats.
    edges = np.diff(np.r_[False, active, False].astype(np.int8))
    starts, stops = np.flatnonzero(edges == 1), np.flatnonzero(edges == -1)
    if len(starts) != 10 or starts[0] == 0 or stops[-1] == len(times):
        raise ValueError(f"{label}检测到 {len(starts)} 次，需完整录下 10 次及首尾间隔")
    durations = times[stops] - times[starts]
    events = times[starts]
    if np.any((durations < .03) | (durations > .18)) or np.any(abs(np.diff(events) - 2) > .12):
        raise ValueError(f"{label}持续时间或间隔异常，请检查录制速度、干扰和丢帧")
    if abs(events[-1] - events[0] - 18) > .18:
        raise ValueError(f"{label}首尾标记应相隔约 18 秒，请关闭变速")
    return events


def flashes(frames):
    times, scores = np.asarray(frames).T
    gaps = np.diff(times)
    period = np.median(gaps)
    if period > .043 or np.any(gaps <= 0) or np.max(gaps) > 1.8 * period:
        raise ValueError("画面时间戳异常、帧率过低或存在明显掉帧")
    background = np.median(scores)
    peak = np.percentile(scores, 98)
    if peak - background < 10:
        raise ValueError("未识别到清晰的橙色标记，请核对画面范围")
    active = scores > background + .35 * (peak - background)
    return detect_pulses(times, active, "画面"), period


def beeps(pcm, rate, start):
    # Measure 880 Hz energy over 5 ms blocks, independent of AAC packet boundaries.
    size = round(rate * .005)
    blocks = pcm[:len(pcm) // size * size].reshape(-1, size)
    basis = np.exp(-2j * np.pi * 880 * np.arange(size) / rate).astype(np.complex64)
    tone = 2 * abs(np.einsum("ij,j->i", blocks, basis)) / size
    power = np.einsum("ij,ij->i", blocks, blocks) / size
    noise, peak = np.percentile(tone, [50, 98])
    if peak < max(.001, 8 * noise):
        raise ValueError("未识别到清晰的 880 Hz 提示音")
    active = (tone > max(5 * noise, .3 * peak)) & (tone ** 2 > power)
    times = start + np.arange(len(blocks)) * size / rate
    events = detect_pulses(times, active, "声音")
    # Short blocks locate onsets but cannot distinguish a nearby tone on their own.
    for event in events:
        offset = round((event - start + .01) * rate)
        segment = pcm[offset:offset + round(.04 * rate)]
        spectrum = np.abs(np.fft.rfft(segment * np.hanning(len(segment)), n=rate // 5))
        if abs(5 * spectrum.argmax() - 880) > 25:
            raise ValueError("提示音频率与同步样片不符")
    return events


def decode(path, screen):
    frames, chunks = [], []
    sample_count = 0
    # Keep the original presentation timeline for both streams, including any offset.
    with path.open("rb") as file, av.open(file, format="mov") as media:
        if len(media.streams.video) != 1 or len(media.streams.audio) != 1:
            raise ValueError("需要一条视频轨和一条音轨")
        video, audio = media.streams.video[0], media.streams.audio[0]
        video.thread_count = 2
        mono = av.AudioResampler(format="fltp", layout="mono")
        for frame in media.decode(video, audio):
            if frame.pts is None:
                raise ValueError("缺少音视频时间戳")
            if isinstance(frame, av.VideoFrame):
                if len(frames) >= 4800 or (frames and frame.time - frames[0][0] > 35):
                    raise ValueError("请仅录制一轮，时长不超过 35 秒")
                frames.append((frame.time, orange_pixels(frame, screen)))
            else:
                if not chunks:
                    start, rate = frame.time, frame.sample_rate
                    if not 8000 <= rate <= 96000:
                        raise ValueError("音频采样率超出支持范围")
                if frame.sample_rate != rate or abs(frame.time - start - sample_count / rate) > .002:
                    raise ValueError("音频时间戳跳变或采样率改变")
                if sample_count > rate * 35:
                    raise ValueError("音频超过 35 秒")
                for part in mono.resample(frame):
                    chunks.append(part.to_ndarray()[0])
                    sample_count += part.samples
    if len(frames) < 2 or not chunks or sample_count < rate:
        raise ValueError("缺少有效的音视频数据")
    visual, period = flashes(frames)
    return visual, beeps(np.concatenate(chunks), rate, start), period


def compare(visual, sound, period):
    if not np.isfinite(visual).all() or not np.isfinite(sound).all():
        raise ValueError("音视频时间戳无效")
    offsets = (sound - visual) * 1000
    if np.any(abs(offsets) > 500):
        raise ValueError("偏差超过 500 毫秒，无法可靠配对")
    frame_ms = period * 1000
    spread = np.ptp(offsets)
    drift = np.median(offsets[-3:]) - np.median(offsets[:3])
    if spread > max(40, 2 * frame_ms) or abs(drift) > max(20, frame_ms):
        raise ValueError("偏差波动过大或随时间漂移，不适合估算固定偏差")
    return {
        "frame_ms": round(float(frame_ms), 2),
        "median_ms": round(float(np.median(offsets)), 1),
        "range_ms": round(float(spread), 1),
        "end_minus_start_ms": round(float(drift), 1),
        "events": [
            {"picture_ms": round(float(v * 1000), 1), "sound_ms": round(float(a * 1000), 1),
             "sound_minus_picture_ms": round(float(delta), 1)}
            for v, a, delta in zip(visual, sound, offsets)
        ],
    }


def main():
    parser = argparse.ArgumentParser(description="测量同步样片录像中的声音减画面时差，正值表示声音晚。不会调整电视。")
    parser.add_argument("video", type=Path, help="本地 MP4 或 MOV，横屏正拍，单次正常速度播放")
    parser.add_argument("--screen", type=screen_area, default="0,0,1,1",
                        help="样片画面在视频中的左、上、宽、高比例，例如 0.1,0.1,0.8,0.8")
    args = parser.parse_args()
    try:
        result = compare(*decode(args.video, args.screen))
    except (OSError, ValueError, av.FFmpegError) as error:
        parser.error(str(error))
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
