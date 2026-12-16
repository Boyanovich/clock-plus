#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
ACE-Step 1.5 cover generation (CPU, GitHub Actions).

Test segment first (60 s, first verse, cover of the original crop):
transcribe it with faster-whisper (Russian) and score word recall
against the expected lyrics. Only if the score passes the threshold
does it generate the full 309.2 s cover and post-process it to
exactly TARGET_DURATION seconds.

Cover tasks in ACE-Step 1.5 skip the LM entirely (direct conditioning),
so llm_handler=None is fine and saves RAM/time on CPU.
"""
import os
import re
import shutil
import subprocess
import sys
import time

SONG_DIR = os.environ.get("SONG_DIR", os.path.abspath(os.path.dirname(__file__)))
ACE_DIR = os.environ.get("ACE_DIR", os.path.abspath(os.path.join(SONG_DIR, "..", "ace")))
OUT_DIR = os.path.join(SONG_DIR, "out")
sys.path.insert(0, ACE_DIR)
os.makedirs(OUT_DIR, exist_ok=True)

TARGET_DURATION = float(os.environ.get("TARGET_DURATION", "309.2"))
COVER_STRENGTH = float(os.environ.get("COVER_STRENGTH", "0.85"))
TEST_THRESHOLD = float(os.environ.get("TEST_THRESHOLD", "0.30"))
CAPTION = os.environ.get(
    "ACE_CAPTION",
    "energetic Russian pop dance song, clear female vocal singing Russian lyrics, "
    "festive New Year celebration, bright synthesizers, driving beat, cheerful mood",
)

from acestep.handler import AceStepHandler  # noqa: E402
from acestep.inference import GenerationConfig, GenerationParams, generate_music  # noqa: E402


def read_lyrics():
    text = open(os.path.join(SONG_DIR, "lyrics.txt"), encoding="utf-8").read()
    sections = []
    cur = []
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


def lyrics_block(sections):
    # Plain lines with a Verse tag; ACE handles [Verse]/[Chorus] tags.
    parts = []
    for i, sec in enumerate(sections):
        tag = "[Chorus]" if i == 1 else "[Verse]"
        parts.append(tag)
        parts.extend(sec)
    return "\n".join(parts)


def run_cover(handler, src, lyrics, tag):
    params = GenerationParams(
        task_type="cover",
        caption=CAPTION,
        lyrics=lyrics,
        vocal_language="ru",
        duration=-1,
        inference_steps=8,
        guidance_scale=7.0,
        seed=42,
        audio_cover_strength=COVER_STRENGTH,
        thinking=False,
        use_cot_metas=False,
        use_cot_caption=False,
        use_cot_language=False,
        reference_audio=None,
        src_audio=src,
    )
    config = GenerationConfig(
        batch_size=1,
        use_random_seed=False,
        seeds=[42],
        audio_format="mp3",
        mp3_bitrate="320k",
        mp3_sample_rate=44100,
    )
    save_dir = os.path.join(OUT_DIR, tag)
    os.makedirs(save_dir, exist_ok=True)
    t0 = time.time()
    result = generate_music(handler, None, params, config, save_dir=save_dir)
    print(f"{tag}: success={result.success} error={result.error} status={result.status_message!r} in {time.time()-t0:.1f}s", flush=True)
    print(f"{tag}: audios={result.audios!r}", flush=True)
    if not result.success or not result.audios:
        raise SystemExit(f"{tag} generation failed: {result.error} {result.status_message}")
    first = result.audios[0]
    path = None
    if isinstance(first, dict):
        path = first.get("path") or first.get("url") or first.get("file") or first.get("audio_path")
    elif isinstance(first, str):
        path = first
    if not path:
        raise SystemExit(f"{tag}: could not find output path in {first!r}")
    dst = os.path.join(OUT_DIR, f"{tag}.mp3")
    if os.path.abspath(str(path)) != os.path.abspath(dst):
        shutil.copy(str(path), dst)
    print(f"{tag} saved: {dst} ({os.path.getsize(dst)/1e6:.2f} MB)", flush=True)
    return dst


def words(text):
    text = text.lower().replace("ё", "е")
    return re.findall(r"[а-яa-z0-9]+", text)


def transcribe_score(audio, expected_lines):
    from faster_whisper import WhisperModel
    model = WhisperModel("base", device="cpu", compute_type="int8")
    segments, info = model.transcribe(audio, language="ru", beam_size=5, vad_filter=True)
    text = " ".join(s.text.strip() for s in segments)
    exp = words(" ".join(expected_lines))
    got = set(words(text))
    recall = (sum(1 for w in exp if w in got) / len(exp)) if exp else 0.0
    prec_hits = sum(1 for w in words(text) if w in set(exp))
    print(f"TRANSCRIPT ({info.language} p={info.language_probability:.2f}): {text}", flush=True)
    print(f"WORD_RECALL: {recall:.3f} (expected {len(exp)} words)", flush=True)
    return text, recall


def probe_duration(path):
    r = subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", "format=duration",
         "-of", "default=nw=1:nk=1", path],
        capture_output=True, text=True,
    )
    return float(r.stdout.strip())


def postprocess(src_mp3):
    raw_dur = probe_duration(src_mp3)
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
        [
            "ffmpeg", "-y", "-v", "error", "-i", src_mp3,
            "-af", ",".join(filters), "-ar", "44100", "-ac", "2",
            "-c:a", "libmp3lame", "-b:a", "320k",
            "-metadata", "title=Рашен Новый год (ACE-Step cover)",
            "-metadata", "artist=ACE-Step 1.5 cover, ru vocal",
            dst,
        ],
        check=True,
    )
    dur = probe_duration(dst)
    print(f"post: raw={raw_dur:.3f}s tempo={tempo:.6f} final={dur:.3f}s -> {dst}", flush=True)
    return dur, raw_dur


def main():
    sections = read_lyrics()
    print(f"sections: {[len(s) for s in sections]}", flush=True)

    handler = AceStepHandler()
    t0 = time.time()
    status, ok = handler.initialize_service(
        project_root=ACE_DIR,
        config_path="acestep-v15-turbo",
        device="cpu",
        use_flash_attention=False,
        compile_model=False,
        offload_to_cpu=False,
        offload_dit_to_cpu=False,
    )
    print(f"init ({time.time()-t0:.1f}s): ok={ok} status={status!r}", flush=True)
    if not ok:
        raise SystemExit(f"handler init failed: {status}")

    if os.environ.get("SKIP_TEST") == "1":
        print("SKIP_TEST=1: going straight to full generation", flush=True)
        full_lyrics = lyrics_block(sections)
        full_mp3 = run_cover(handler, os.path.join(SONG_DIR, "original.mp3"), full_lyrics, "full")
        final_dur, raw_dur = postprocess(full_mp3)
        transcript_full, recall_full = transcribe_score(os.path.join(OUT_DIR, "result.mp3"), [l for s in sections for l in s])
        with open(os.path.join(OUT_DIR, "info.txt"), "w", encoding="utf-8") as f:
            f.write(f"test_recall=skipped\nfull_recall={recall_full:.3f}\n")
            f.write(f"raw_dur={raw_dur:.3f}\nfinal_dur={final_dur:.3f}\n")
            f.write(f"cover_strength={COVER_STRENGTH}\ncaption={CAPTION}\n")
            f.write(f"full_transcript={transcript_full}\n")
        print("DONE", flush=True)
        return

    # ---- test segment (60 s crop, first verse) ----
    crop = os.path.join(OUT_DIR, "orig60.mp3")
    subprocess.run(
        ["ffmpeg", "-y", "-v", "error", "-i", os.path.join(SONG_DIR, "original.mp3"),
         "-t", "60", "-c:a", "libmp3lame", "-b:a", "192k", crop],
        check=True,
    )
    test_lyrics = lyrics_block(sections[:1])
    test_mp3 = run_cover(handler, crop, test_lyrics, "test60")
    transcript, recall = transcribe_score(test_mp3, sections[0])
    with open(os.path.join(OUT_DIR, "transcript_test.txt"), "w", encoding="utf-8") as f:
        f.write(f"recall={recall:.3f}\n{transcript}\n")
    print(f"TEST_RECALL={recall:.3f} threshold={TEST_THRESHOLD}", flush=True)
    if recall < TEST_THRESHOLD:
        print("ACE_TEST_FAIL: Russian singing not intelligible enough, not proceeding to full", flush=True)
        raise SystemExit(7)

    # ---- full cover ----
    full_lyrics = lyrics_block(sections)
    full_mp3 = run_cover(handler, os.path.join(SONG_DIR, "original.mp3"), full_lyrics, "full")
    final_dur, raw_dur = postprocess(full_mp3)

    transcript_full, recall_full = transcribe_score(os.path.join(OUT_DIR, "result.mp3"), [l for s in sections for l in s])
    with open(os.path.join(OUT_DIR, "info.txt"), "w", encoding="utf-8") as f:
        f.write(f"test_recall={recall:.3f}\nfull_recall={recall_full:.3f}\n")
        f.write(f"raw_dur={raw_dur:.3f}\nfinal_dur={final_dur:.3f}\n")
        f.write(f"cover_strength={COVER_STRENGTH}\ncaption={CAPTION}\n")
        f.write(f"full_transcript={transcript_full}\n")
    print("DONE", flush=True)


if __name__ == "__main__":
    main()
