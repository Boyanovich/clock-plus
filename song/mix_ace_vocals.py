#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Put ACE-Step sung vocals (separated from the ACE chunked cover) over the
original song's instrumental backing (Demucs no_vocals stem).

Result: original melody/accompaniment exactly + generated Russian singing.
Backing is only ducked mildly under vocal activity so it is not drowned.
"""
import os
import re
import subprocess

import numpy as np
import soundfile as sf

SR = 44100
TARGET_DURATION = float(os.environ.get("TARGET_DURATION", "309.2"))
SONG_DIR = os.environ.get("SONG_DIR", os.path.abspath(os.path.dirname(__file__)))
OUT_DIR = os.path.join(SONG_DIR, "out")
BACKING = os.environ["BACKING_WAV"]
VOCALS = os.environ["VOCALS_WAV"]
os.makedirs(OUT_DIR, exist_ok=True)


def box_smooth(x, win):
    if win <= 1:
        return x
    c = np.concatenate([[0.0], np.cumsum(x)])
    hi = np.minimum(np.arange(len(x)) + win // 2 + 1, len(x))
    lo = np.maximum(np.arange(len(x)) - win // 2, 0)
    return (c[hi] - c[lo]) / (hi - lo)


def load_stereo(path):
    data, sr = sf.read(path, always_2d=True, dtype="float32")
    assert sr == SR, f"{path} sr={sr}"
    if data.shape[1] == 1:
        data = np.repeat(data, 2, axis=1)
    return data[:, :2]


def main():
    backing = load_stereo(BACKING)
    vocals = load_stereo(VOCALS)
    n = int(TARGET_DURATION * SR)
    def fit(x):
        if len(x) < n:
            x = np.pad(x, ((0, n - len(x)), (0, 0)))
        return x[:n]
    backing = fit(backing)
    vocals = fit(vocals)

    # vocal activity envelope -> mild ducking of the backing
    mono = vocals.mean(axis=1)
    act = (np.abs(mono) > 0.02).astype(np.float32)
    env = np.clip(box_smooth(act, int(0.6 * SR)) * 1.8, 0.0, 1.0).astype(np.float32)
    gain = (1.0 - 0.45 * env).astype(np.float32)  # min 0.55 (~-5 dB) under voice

    mix = backing * 0.9 * gain[:, None] + vocals * 1.15
    peak = np.max(np.abs(mix))
    if peak > 0.99:
        mix *= 0.99 / peak
    fin = int(0.3 * SR)
    mix[:fin] *= np.linspace(0.0, 1.0, fin, dtype=np.float32)[:, None]
    fout = int(2.0 * SR)
    mix[-fout:] *= np.linspace(1.0, 0.0, fout, dtype=np.float32)[:, None]

    wav_path = os.path.join(OUT_DIR, "mix.wav")
    sf.write(wav_path, mix, SR, subtype="PCM_16")
    print(f"mix wav {len(mix)/SR:.3f}s -> {wav_path}", flush=True)

    dst = os.path.join(OUT_DIR, "result.mp3")
    af = (
        f"loudnorm=I=-14:TP=-1.5:LRA=11,"
        f"apad=whole_dur={TARGET_DURATION},atrim=0:{TARGET_DURATION}"
    )
    subprocess.run(
        ["ffmpeg", "-y", "-v", "error", "-i", wav_path, "-af", af,
         "-ar", str(SR), "-ac", "2", "-c:a", "libmp3lame", "-b:a", "320k",
         "-metadata", "title=Рашен Новый год (ACE vocal over original backing)",
         "-metadata", "artist=ACE-Step vocals, original instrumental", dst],
        check=True,
    )
    probe = subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", "format=duration",
         "-of", "default=nw=1:nk=1", dst],
        capture_output=True, text=True,
    )
    final_dur = probe.stdout.strip()
    print(f"FFPROBE_DURATION: {final_dur}", flush=True)

    # slice transcription to verify sung words survived the mix
    lyrics = open(os.path.join(SONG_DIR, "lyrics.txt"), encoding="utf-8").read()
    exp_words = re.findall(r"[а-яa-z0-9]+", lyrics.lower().replace("ё", "е"))
    from faster_whisper import WhisperModel
    model = WhisperModel("base", device="cpu", compute_type="int8")
    lines = []
    start = 0.0
    idx = 0
    while start < TARGET_DURATION:
        seg_path = os.path.join(OUT_DIR, f"slice_{idx:02d}.mp3")
        subprocess.run(
            ["ffmpeg", "-y", "-v", "error", "-ss", str(start), "-t", "30",
             "-i", dst, "-c:a", "libmp3lame", "-b:a", "192k", seg_path],
            check=True,
        )
        segments, _info = model.transcribe(seg_path, language="ru", beam_size=5, vad_filter=False)
        text = " ".join(s.text.strip() for s in segments).strip()
        line = f"[{start:6.1f}s] {text}"
        print(line, flush=True)
        lines.append(line)
        start += 30.0
        idx += 1
    all_text = " ".join(lines).lower().replace("ё", "е")
    got = set(re.findall(r"[а-яa-z0-9]+", all_text))
    recall = sum(1 for w in exp_words if w in got) / max(1, len(exp_words))
    print(f"WORD_RECALL: {recall:.3f} of {len(exp_words)}", flush=True)
    with open(os.path.join(OUT_DIR, "info.txt"), "w", encoding="utf-8") as f:
        f.write(f"final_dur={final_dur}\nrecall_slices={recall:.3f}\n")
        f.write("\n".join(lines) + "\n")
    print("DONE", flush=True)


if __name__ == "__main__":
    main()
