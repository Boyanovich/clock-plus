#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Transcribe an audio file in 30 s slices (no VAD filter) and print per-slice text."""
import os
import subprocess
import sys

AUDIO = os.environ.get("INPUT_AUDIO", "input.mp3")
OUT_DIR = os.environ.get("OUT_DIR", "transcribe_out")
CHUNK = int(os.environ.get("CHUNK_SEC", "30"))
os.makedirs(OUT_DIR, exist_ok=True)


def duration(path):
    r = subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", "format=duration",
         "-of", "default=nw=1:nk=1", path],
        capture_output=True, text=True,
    )
    return float(r.stdout.strip())


def main():
    from faster_whisper import WhisperModel
    model = WhisperModel(os.environ.get("WHISPER_MODEL", "base"), device="cpu", compute_type="int8")
    dur = duration(AUDIO)
    print(f"audio={AUDIO} dur={dur:.1f}s chunk={CHUNK}s", flush=True)
    lines = []
    start = 0.0
    idx = 0
    while start < dur:
        seg_path = os.path.join(OUT_DIR, f"slice_{idx:02d}.mp3")
        subprocess.run(
            ["ffmpeg", "-y", "-v", "error", "-ss", str(start), "-t", str(CHUNK),
             "-i", AUDIO, "-c:a", "libmp3lame", "-b:a", "192k", seg_path],
            check=True,
        )
        segments, info = model.transcribe(seg_path, language="ru", beam_size=5, vad_filter=False)
        text = " ".join(s.text.strip() for s in segments).strip()
        line = f"[{start:6.1f}s] {text}"
        print(line, flush=True)
        lines.append(line)
        start += CHUNK
        idx += 1
    with open(os.path.join(OUT_DIR, "transcript_slices.txt"), "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("DONE", flush=True)


if __name__ == "__main__":
    main()
