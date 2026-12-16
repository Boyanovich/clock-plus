#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Phase: Russian TTS vocals over the original song's instrumental bed.

Inputs (produced by the workflow before this script runs):
  - song/stems/htdemucs/original/no_vocals.wav  (Demucs instrumental)
  - song/stems/htdemucs/original/vocals.wav     (Demucs vocals, for timing)
  - song/voice/ru_RU-irina-medium.onnx(.json)   (Piper Russian voice)
  - song/lyrics.txt

Output: song/out/result.mp3, exactly TARGET_DURATION (309.2 s).

Why this exists: DiffRhythm only knows EN/ZH phonemes, so Russian lyrics
turn into wordless mumbling. Piper (ru_RU) reads the words clearly.
The original backing keeps the user's melody; the Demucs vocals stem
gives phrase timings so TTS lines land where singing phrases were.
"""
import os
import sys
import subprocess
import time

import numpy as np
import soundfile as sf

TARGET_DURATION = float(os.environ.get("TARGET_DURATION", "309.2"))
SR = 44100
SONG_DIR = os.environ.get("SONG_DIR", os.path.abspath(os.path.join(os.path.dirname(__file__))))
OUT_DIR = os.path.join(SONG_DIR, "out")
LINES_DIR = os.path.join(OUT_DIR, "tts_lines")
STEMS_DIR = os.path.join(SONG_DIR, "stems", "htdemucs", "original")
VOICE = os.path.join(SONG_DIR, "voice", "ru_RU-irina-medium.onnx")
os.makedirs(LINES_DIR, exist_ok=True)
os.makedirs(OUT_DIR, exist_ok=True)


def box_smooth(x, win):
    if win <= 1:
        return x
    c = np.concatenate([[0.0], np.cumsum(x)])
    out = np.empty_like(x)
    half = win // 2
    idx_hi = np.minimum(np.arange(len(x)) + half + 1, len(x))
    idx_lo = np.maximum(np.arange(len(x)) - half, 0)
    out[:] = (c[idx_hi] - c[idx_lo]) / (idx_hi - idx_lo)
    return out


def read_stereo(path):
    data, sr = sf.read(path, always_2d=True, dtype="float32")
    assert sr == SR, f"{path}: sr={sr}"
    if data.shape[1] == 1:
        data = np.repeat(data, 2, axis=1)
    return data[:, :2]


def synth_lines(lines):
    durs = []
    paths = []
    for i, line in enumerate(lines):
        out = os.path.join(LINES_DIR, f"line_{i:02d}.wav")
        paths.append(out)
        if os.path.exists(out):
            data, sr = sf.read(out, always_2d=True)
            durs.append(len(data) / sr)
            continue
        t0 = time.time()
        r = subprocess.run(
            [
                "piper",
                "--model", VOICE,
                "--output_file", out,
                "--length-scale", "1.12",
                "--sentence-silence", "0.25",
            ],
            input=(line + "\n").encode("utf-8"),
            capture_output=True,
            timeout=180,
        )
        if r.returncode != 0:
            print(f"piper failed line {i}: {r.stderr.decode('utf-8', 'replace')[:500]}", flush=True)
            raise SystemExit(f"piper failed on line {i}")
        data, sr = sf.read(out, always_2d=True)
        durs.append(len(data) / sr)
        print(f"tts {i:02d} ({durs[-1]:.2f}s, {time.time()-t0:.1f}s): {line}", flush=True)
    return paths, durs


def phrase_starts(vocals):
    mono = vocals.mean(axis=1)
    hop = 512
    n_frames = len(mono) // hop
    rms = np.sqrt(np.mean(mono[:n_frames * hop].reshape(n_frames, hop) ** 2, axis=1) + 1e-12)
    rms = box_smooth(rms, 25)  # ~0.3 s
    thr = np.percentile(rms, 62)
    active = rms > thr
    starts = []
    i = 0
    min_gap_frames = int(0.8 * SR / hop)
    min_dur_frames = int(0.5 * SR / hop)
    last_end = -10 ** 9
    while i < n_frames:
        if active[i]:
            j = i
            while j < n_frames and active[j]:
                j += 1
            if j - i >= min_dur_frames and i - last_end >= 0:
                starts.append(i * hop / SR)
                last_end = j
            i = j
        else:
            i += 1
    # merge starts closer than 0.8 s (keep the first)
    merged = []
    for s in starts:
        if not merged or s - merged[-1] >= 0.8:
            merged.append(s)
    print(f"VAD: thr={thr:.4f}, phrase starts={len(merged)}", flush=True)
    print("phrase starts (first 40):", [round(x, 1) for x in merged[:40]], flush=True)
    return merged


def place_lines(lines, durs, starts):
    n = len(lines)
    placements = []
    prev_end = 0.0
    for i in range(n):
        desired = 6.0 + i * (282.0 - 6.0) / max(1, n - 1)
        dur = durs[i]
        cands = [
            s for s in starts
            if s >= prev_end + 0.2 and desired - 3.0 <= s <= desired + 4.0
        ]
        if cands:
            start = min(cands, key=lambda s: abs(s - desired))
        else:
            start = max(desired, prev_end + 0.3)
        start = min(start, TARGET_DURATION - 2.0 - dur)
        start = max(start, prev_end + 0.2)
        placements.append(start)
        prev_end = start + dur
        print(f"place {i:02d} start={start:.2f}s dur={dur:.2f}s: {lines[i][:60]}", flush=True)
    return placements


# ---------------------------------------------------------------------------
# Optional autotune: pitch-shift TTS chunks toward the original vocal
# melody (median F0 per ~0.28 s chunk from the Demucs vocals stem).
# This turns plain speech into a chant/sung-like delivery that follows
# the original tune. Ratios are clamped to avoid chipmunk artifacts.
# ---------------------------------------------------------------------------
AUTOTUNE = os.environ.get("AUTOTUNE", "0") == "1"


def _median_f0_in(f0, voiced, t0, t1, hop=256, sr=SR):
    if f0 is None or len(f0) == 0:
        return float("nan")
    i0 = max(0, int(t0 * sr / hop))
    i1 = min(len(f0), int(t1 * sr / hop) + 1)
    if i1 <= i0:
        return float("nan")
    vals = f0[i0:i1]
    v = voiced[i0:i1] if voiced is not None else np.ones(len(vals), dtype=bool)
    vals = vals[v & np.isfinite(vals) & (vals > 40) & (vals < 800)]
    if len(vals) < 2:
        return float("nan")
    return float(np.median(vals))


def _pyin(y, sr):
    import librosa
    f0, voiced, _prob = librosa.pyin(
        y.astype(np.float32), fmin=50, fmax=600, sr=sr,
        frame_length=1024, hop_length=256,
    )
    if f0 is None:
        return None, None
    return f0, voiced


def _ffmpeg_pitch_shift(samples, sr, ratio, tmpdir, tag):
    src = os.path.join(tmpdir, f"{tag}_in.wav")
    dst = os.path.join(tmpdir, f"{tag}_out.wav")
    sf.write(src, samples.astype(np.float32), sr, subtype="PCM_16")
    probe = subprocess.run(
        ["ffmpeg", "-hide_banner", "-h", "filter=rubberband"],
        capture_output=True, text=True,
    )
    if probe.returncode == 0 and "pitch" in (probe.stdout + probe.stderr):
        af = f"rubberband=pitch={ratio:.5f}"
    else:
        af = f"asetrate={int(sr * ratio)},atempo={1.0 / ratio:.6f},aresample={sr}"
    subprocess.run(
        ["ffmpeg", "-y", "-v", "error", "-i", src, "-af", af, "-ar", str(sr), dst],
        check=True, capture_output=True, timeout=120,
    )
    data, sr2 = sf.read(dst, always_2d=True, dtype="float32")
    return data.mean(axis=1)


def autotune_line(mono, orig_seg, sr, tag):
    try:
        src_f0, src_voiced = _pyin(mono, sr)
        tgt_f0, tgt_voiced = _pyin(orig_seg, sr)
    except Exception as e:
        print(f"autotune {tag}: pyin failed ({e}), keeping plain voice", flush=True)
        return mono
    dur = len(mono) / sr
    tgt_all = _median_f0_in(tgt_f0, tgt_voiced, 0.0, dur, sr=sr)
    tmpdir = os.path.join(OUT_DIR, "autotune_chunks")
    os.makedirs(tmpdir, exist_ok=True)
    out = np.zeros_like(mono)
    chunk_len = int(0.28 * sr)
    pos = 0
    ci = 0
    ratios = []
    while pos < len(mono):
        end = min(len(mono), pos + chunk_len)
        t0, t1 = pos / sr, end / sr
        src_med = _median_f0_in(src_f0, src_voiced, t0, t1, sr=sr)
        tgt_med = _median_f0_in(tgt_f0, tgt_voiced, t0, t1, sr=sr)
        if not np.isfinite(tgt_med):
            tgt_med = tgt_all
        ratio = 1.0
        if np.isfinite(src_med) and np.isfinite(tgt_med) and src_med > 0:
            ratio = float(np.clip(tgt_med / src_med, 0.55, 1.9))
        ratios.append(ratio)
        chunk = mono[pos:end]
        if abs(ratio - 1.0) < 0.03:
            proc = chunk
        else:
            try:
                proc = _ffmpeg_pitch_shift(chunk, sr, ratio, tmpdir, f"{tag}_{ci}")
            except Exception as e:
                print(f"autotune {tag} chunk {ci} shift failed ratio={ratio:.2f}: {e}", flush=True)
                proc = chunk
        if len(proc) < len(chunk):
            proc = np.pad(proc, (0, len(chunk) - len(proc)))
        else:
            proc = proc[:len(chunk)]
        # short fades at chunk edges to hide joins
        fl = min(int(0.015 * sr), len(proc) // 2)
        if fl > 0 and ci > 0:
            proc = proc.copy()
            proc[:fl] *= np.linspace(0.6, 1.0, fl, dtype=np.float32)
        out[pos:end] = proc
        pos = end
        ci += 1
    if ratios:
        print(
            f"autotune {tag}: chunks={len(ratios)} ratio mean={np.mean(ratios):.2f} "
            f"min={np.min(ratios):.2f} max={np.max(ratios):.2f} tgt_med={tgt_all:.0f}Hz",
            flush=True,
        )
    return out


def main():
    raw = open(os.path.join(SONG_DIR, "lyrics.txt"), encoding="utf-8").read()
    lines = [s.strip() for s in raw.splitlines() if s.strip()]
    print(f"LINES: {len(lines)}", flush=True)

    backing_path = os.path.join(STEMS_DIR, "no_vocals.wav")
    vocals_path = os.path.join(STEMS_DIR, "vocals.wav")
    print("loading stems...", flush=True)
    backing = read_stereo(backing_path)
    vocals = read_stereo(vocals_path)
    n_total = int(TARGET_DURATION * SR)
    if len(backing) < n_total:
        backing = np.pad(backing, ((0, n_total - len(backing)), (0, 0)))
    backing = backing[:n_total]

    paths, durs = synth_lines(lines)
    starts = phrase_starts(vocals[:len(backing)])
    vocals_mono = vocals.mean(axis=1)
    placements = place_lines(lines, durs, starts)

    # ducking envelope from TTS activity
    activity = np.zeros(len(backing), dtype=np.float32)
    tts_mix = np.zeros_like(backing)
    for li, (path, start) in enumerate(zip(paths, placements)):
        seg, sr = sf.read(path, always_2d=True, dtype="float32")
        if sr != SR:
            # Piper voices are 22050 Hz; resample to the backing's 44100 Hz
            from math import gcd
            from scipy.signal import resample_poly
            g = gcd(SR, sr)
            seg = resample_poly(seg, SR // g, sr // g, axis=0).astype(np.float32)
        mono = seg.mean(axis=1)
        peak = np.max(np.abs(mono)) if len(mono) else 0.0
        if peak > 1e-6:
            mono = mono / peak * 1.0
        if AUTOTUNE:
            s0a = int(start * SR)
            orig_seg = vocals_mono[s0a:s0a + len(mono)]
            if len(orig_seg) < len(mono):
                orig_seg = np.pad(orig_seg, (0, len(mono) - len(orig_seg)))
            mono = autotune_line(mono, orig_seg, SR, f"line{li:02d}")
        s0 = int(start * SR)
        s1 = min(len(backing), s0 + len(mono))
        if s1 <= s0:
            continue
        chunk = mono[:s1 - s0]
        # tiny edge fades against clicks
        fade = min(int(0.01 * SR), len(chunk) // 2)
        if fade > 0:
            ramp = np.linspace(0.0, 1.0, fade, dtype=np.float32)
            chunk = chunk.copy()
            chunk[:fade] *= ramp
            chunk[-fade:] *= ramp[::-1]
        tts_mix[s0:s1, 0] += chunk
        tts_mix[s0:s1, 1] += chunk
        activity[s0:s1] = 1.0

    env = box_smooth(activity, int(0.8 * SR))
    env = np.clip(env * 2.2, 0.0, 1.0).astype(np.float32)
    gain = (1.0 - 0.88 * env).astype(np.float32)
    # Balanced v3: backing at 0.6, ducked to 12% under speech; voice forward
    # so words stay clear without completely burying the melody.
    mix = backing * 0.6 * gain[:, None] + tts_mix * 1.05

    peak = np.max(np.abs(mix))
    if peak > 0.99:
        mix *= 0.99 / peak
    # gentle fades
    fin = int(0.3 * SR)
    mix[:fin] *= np.linspace(0.0, 1.0, fin, dtype=np.float32)[:, None]
    fout = int(2.0 * SR)
    mix[-fout:] *= np.linspace(1.0, 0.0, fout, dtype=np.float32)[:, None]

    out_wav = os.path.join(OUT_DIR, "mix.wav")
    sf.write(out_wav, mix, SR, subtype="PCM_16")
    print(f"mix wav: {len(mix)/SR:.3f}s saved {out_wav}", flush=True)

    res_mp3 = os.path.join(OUT_DIR, "result.mp3")
    af = (
        f"loudnorm=I=-14:TP=-1.5:LRA=11,"
        f"apad=whole_dur={TARGET_DURATION},atrim=0:{TARGET_DURATION}"
    )
    subprocess.run(
        [
            "ffmpeg", "-y", "-i", out_wav,
            "-af", af, "-ar", "44100", "-ac", "2",
            "-c:a", "libmp3lame", "-b:a", "320k",
            "-metadata", "title=Рашен Новый год (TTS over original backing)",
            "-metadata", "artist=Комбинация / Алёна Апина (backing), Piper ru_RU-irina (voice)",
            res_mp3,
        ],
        check=True,
    )
    probe = subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", "format=duration",
         "-of", "default=nw=1:nk=1", res_mp3],
        capture_output=True, text=True,
    )
    print("FFPROBE_DURATION:", probe.stdout.strip(), flush=True)
    try:
        from mutagen.mp3 import MP3
        m = MP3(res_mp3)
        print("MUTAGEN_DURATION:", round(m.info.length, 3), "size", os.path.getsize(res_mp3), flush=True)
        with open(os.path.join(OUT_DIR, "info.txt"), "w", encoding="utf-8") as f:
            f.write(f"mp3_dur={m.info.length:.3f}\n")
            f.write(f"lines={len(lines)}\nphrase_starts={len(starts)}\n")
            f.write(f"tts_total={sum(durs):.2f}s\n")
            for i, (ln, st, du) in enumerate(zip(lines, placements, durs)):
                f.write(f"{i:02d} start={st:.2f} dur={du:.2f} {ln}\n")
    except Exception as e:
        print("mutagen err", e, flush=True)
    print("DONE", flush=True)


if __name__ == "__main__":
    main()
