#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
ACE-Step 1.5 cover in per-section chunks.

A single 309 s cover loses lyric pacing (Whisper slices show singing
only in patches). Here the original is split into one slice per lyric
section (boundaries proportional to section character counts) and each
slice is covered with only that section's lyrics -- mirroring the
60 s test where the opening lines were transcribed perfectly.
Chunks are crossfade-stitched, stretched to exactly TARGET_DURATION,
loudness-normalized and re-transcribed for a word-recall score.
"""
import os
import re
import subprocess
import sys
import time

import numpy as np
import soundfile as sf

SONG_DIR = os.environ.get("SONG_DIR", os.path.abspath(os.path.dirname(__file__)))
ACE_DIR = os.environ.get("ACE_DIR", os.path.abspath(os.path.join(SONG_DIR, "..", "ace")))
OUT_DIR = os.path.join(SONG_DIR, "out")
sys.path.insert(0, ACE_DIR)
os.makedirs(OUT_DIR, exist_ok=True)

TARGET_DURATION = float(os.environ.get("TARGET_DURATION", "309.2"))
COVER_STRENGTH = float(os.environ.get("COVER_STRENGTH", "1.0"))
COVER_NOISE = float(os.environ.get("COVER_NOISE", "0.75"))
MODE = os.environ.get("MODE", "full")
CAPTION = os.environ.get(
    "ACE_CAPTION",
    "energetic Russian pop dance song, clear female vocal singing Russian lyrics, "
    "festive New Year celebration, bright synthesizers, driving beat, cheerful mood",
)
SR = 44100

from acestep.handler import AceStepHandler  # noqa: E402
from acestep.inference import GenerationConfig, GenerationParams, generate_music  # noqa: E402


def read_sections():
    text = open(os.path.join(SONG_DIR, "lyrics.txt"), encoding="utf-8").read()
    sections, cur = [], []
    for line in text.splitlines():
        s = line.strip()
        if not s:
            if cur:
                sections.append(cur)
                cur = []
            continue
        cur.append(s)
    if cur:
        sections.append(cur)
    return sections


def words(text):
    return re.findall(r"[а-яa-z0-9]+", text.lower().replace("ё", "е"))


def boundaries(sections):
    weights = [sum(len(l) for l in sec) for sec in sections]
    total = sum(weights)
    bounds = [0.0]
    acc = 0
    for w in weights[:-1]:
        acc += w
        bounds.append(TARGET_DURATION * acc / total)
    bounds.append(TARGET_DURATION)
    return bounds


def slice_audio(start, end, idx):
    dst = os.path.join(OUT_DIR, f"src_{idx}.mp3")
    subprocess.run(
        ["ffmpeg", "-y", "-v", "error", "-ss", f"{start:.3f}", "-t", f"{end-start:.3f}",
         "-i", os.path.join(SONG_DIR, "original.mp3"), "-c:a", "libmp3lame", "-b:a", "192k", dst],
        check=True,
    )
    return dst


def run_cover(handler, src, lyrics, tag):
    tag_name = "[Chorus]" if "chorus" in tag else "[Verse]"
    params = GenerationParams(
        task_type="cover",
        caption=CAPTION,
        lyrics=tag_name + "\n" + lyrics,
        vocal_language="ru",
        duration=-1,
        inference_steps=int(os.environ.get("INFER_STEPS", "8")),
        guidance_scale=7.0,
        seed=42,
        audio_cover_strength=COVER_STRENGTH,
        cover_noise_strength=COVER_NOISE,
        thinking=False,
        use_cot_metas=False,
        use_cot_caption=False,
        use_cot_language=False,
        reference_audio=None,
        src_audio=src,
    )
    config = GenerationConfig(
        batch_size=1, use_random_seed=False, seeds=[42],
        audio_format="mp3", mp3_bitrate="320k", mp3_sample_rate=SR,
    )
    save_dir = os.path.join(OUT_DIR, tag)
    os.makedirs(save_dir, exist_ok=True)
    t0 = time.time()
    result = generate_music(handler, None, params, config, save_dir=save_dir)
    print(f"{tag}: success={result.success} error={result.error} in {time.time()-t0:.1f}s", flush=True)
    if not result.success or not result.audios:
        raise SystemExit(f"{tag} failed: {result.error} {result.status_message}")
    first = result.audios[0]
    path = first.get("path") if isinstance(first, dict) else first
    dst = os.path.join(OUT_DIR, f"{tag}.mp3")
    subprocess.run(["ffmpeg", "-y", "-v", "error", "-i", str(path), "-ar", str(SR), dst], check=True)
    print(f"{tag} saved {dst}", flush=True)
    return dst


def load_wav(mp3, idx):
    wav = os.path.join(OUT_DIR, f"chunk_{idx}.wav")
    subprocess.run(["ffmpeg", "-y", "-v", "error", "-i", mp3, "-ar", str(SR), wav], check=True)
    data, sr = sf.read(wav, always_2d=True, dtype="float32")
    assert sr == SR
    return data[:, :2]


def stitch(chunk_wavs, overlap_sec=0.8):
    ov = int(overlap_sec * SR)
    out = None
    for i, w in enumerate(chunk_wavs):
        seg = load_wav(w, i)
        if out is None:
            out = seg.copy()
            continue
        n = min(ov, len(seg), len(out))
        fade_out = np.linspace(1.0, 0.0, n, dtype=np.float32)[:, None]
        mixed = out[-n:] * fade_out + seg[:n] * (1.0 - fade_out)
        out = np.concatenate([out[:-n], mixed, seg[n:]], axis=0)
    return out


def postprocess(wav_data, tag):
    raw_wav = os.path.join(OUT_DIR, f"{tag}_stitched.wav")
    sf.write(raw_wav, wav_data, SR, subtype="PCM_16")
    raw_dur = len(wav_data) / SR
    tempo = raw_dur / TARGET_DURATION
    filters = []
    if abs(tempo - 1.0) > 0.001:
        filters.append(f"atempo={tempo:.8f}")
    filters.append("loudnorm=I=-14:TP=-1.5:LRA=11")
    filters.append(f"apad=whole_dur={TARGET_DURATION}")
    filters.append(f"atrim=0:{TARGET_DURATION}")
    filters.append("afade=t=in:st=0:d=0.4")
    filters.append(f"afade=t=out:st={TARGET_DURATION - 2.0:.2f}:d=2.0")
    dst = os.path.join(OUT_DIR, "result.mp3")
    subprocess.run(
        ["ffmpeg", "-y", "-v", "error", "-i", raw_wav, "-af", ",".join(filters),
         "-ar", str(SR), "-ac", "2", "-c:a", "libmp3lame", "-b:a", "320k",
         "-metadata", "title=Рашен Новый год (ACE-Step cover chunks)",
         "-metadata", "artist=ACE-Step 1.5 cover, ru vocal", dst],
        check=True,
    )
    print(f"stitched raw={raw_dur:.3f}s tempo={tempo:.6f} -> {dst}", flush=True)
    return dst, raw_dur


def transcribe(audio, expected_lines):
    from faster_whisper import WhisperModel
    model = WhisperModel("base", device="cpu", compute_type="int8")
    segments, info = model.transcribe(audio, language="ru", beam_size=5, vad_filter=False)
    text = " ".join(s.text.strip() for s in segments)
    exp = words(" ".join(expected_lines))
    got = set(words(text))
    recall = sum(1 for w in exp if w in got) / max(1, len(exp))
    print(f"TRANSCRIPT: {text}", flush=True)
    print(f"WORD_RECALL: {recall:.3f} of {len(exp)} words", flush=True)
    return text, recall


def main():
    sections = read_sections()
    bounds = boundaries(sections)
    print(f"sections={[len(s) for s in sections]} bounds={[round(b,1) for b in bounds]}", flush=True)

    handler = AceStepHandler()
    t0 = time.time()
    status, ok = handler.initialize_service(
        project_root=ACE_DIR, config_path="acestep-v15-turbo", device="cpu",
        use_flash_attention=False, compile_model=False,
        offload_to_cpu=False, offload_dit_to_cpu=False,
    )
    print(f"init ({time.time()-t0:.1f}s): ok={ok}", flush=True)
    if not ok:
        raise SystemExit(f"init failed: {status}")

    if MODE == "test1":
        src = slice_audio(bounds[0], bounds[1], 0)
        mp3 = run_cover(handler, src, "\n".join(sections[0]), "chunk0")
        text, recall = transcribe(mp3, sections[0])
        # melody similarity: chroma correlation source vs output
        import librosa
        def chroma(path):
            y, _sr = librosa.load(path, sr=22050, mono=True)
            return librosa.feature.chroma_cqt(y=y, sr=22050, hop_length=4096)
        c_src = chroma(src)
        c_out = chroma(mp3)
        n = min(c_src.shape[1], c_out.shape[1])
        corr = float(np.corrcoef(c_src[:, :n].ravel(), c_out[:, :n].ravel())[0, 1])
        print(f"TEST1_METRICS cover_noise={COVER_NOISE} cover_strength={COVER_STRENGTH} chroma_corr={corr:.3f} recall={recall:.3f}", flush=True)
        print(f"TEST1_TRANSCRIPT: {text}", flush=True)
        with open(os.path.join(OUT_DIR, "info.txt"), "w", encoding="utf-8") as f:
            f.write(f"mode=test1\ncover_noise={COVER_NOISE}\ncover_strength={COVER_STRENGTH}\n")
            f.write(f"chroma_corr={corr:.3f}\nrecall={recall:.3f}\ntranscript={text}\n")
        print("DONE", flush=True)
        return

    chunk_wavs = []
    for i, sec in enumerate(sections):
        src = slice_audio(bounds[i], bounds[i+1], i)
        tag = f"chunk{i}" + ("_chorus" if i == 1 else "")
        mp3 = run_cover(handler, src, "\n".join(sec), tag)
        chunk_wavs.append(mp3)

    wav = stitch(chunk_wavs)
    dst, raw_dur = postprocess(wav, "ace_chunks")

    all_lines = [l for s in sections for l in s]
    text, recall = transcribe(dst, all_lines)
    with open(os.path.join(OUT_DIR, "info.txt"), "w", encoding="utf-8") as f:
        f.write(f"mode=ace_chunks\nfull_recall={recall:.3f}\nraw_dur={raw_dur:.3f}\n")
        f.write(f"bounds={[round(b,2) for b in bounds]}\ntranscript={text}\n")
    print("DONE", flush=True)


if __name__ == "__main__":
    main()
