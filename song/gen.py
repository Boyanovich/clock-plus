#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Generate a full Russian song (vocals + music) with DiffRhythm 1.2 on CPU,
then stretch it to exactly 309.2 s and export MP3.

Must be run with CWD = cloned DiffRhythm repository root.
"""
import os
import sys
import json
import types
import time
import gc
import subprocess
import resource

SONG_DIR = os.environ.get("SONG_DIR", os.path.abspath(os.path.join(os.getcwd(), "..", "song")))
DR_DIR = os.getcwd()
sys.path.insert(0, DR_DIR)
sys.path.insert(0, os.path.join(DR_DIR, "infer"))

import numpy as np
import torch
import torch.nn.functional as F

MAX_FRAMES = 6144
MAX_SECS = 285
TARGET_DURATION = 309.2
STEPS = int(os.environ.get("DIFFRHYTHM_STEPS", "16"))
SEED = int(os.environ.get("DIFFRHYTHM_SEED", "42"))
CFG = float(os.environ.get("DIFFRHYTHM_CFG", "4.0"))
STYLE = os.environ.get(
    "STYLE_PROMPT",
    "hip hop, rap, new year holiday, russian pop, energetic, upbeat, male vocal",
)
OUT_DIR = os.path.join(SONG_DIR, "out")
os.makedirs(OUT_DIR, exist_ok=True)

try:
    _threads = len(os.sched_getaffinity(0))
except Exception:
    _threads = os.cpu_count() or 4
torch.set_num_threads(_threads)
print(f"torch {torch.__version__}, threads {torch.get_num_threads()}, steps {STEPS}, seed {SEED}", flush=True)

# ---------------------------------------------------------------- lyrics / LRC
raw_text = open(os.path.join(SONG_DIR, "lyrics.txt"), encoding="utf-8").read()
lines = []
section_starts = set()
for raw in raw_text.splitlines():
    s = raw.strip()
    if not s:
        if lines:
            section_starts.add(len(lines))
        continue
    lines.append(s)
section_starts.discard(len(lines))
print(f"LINES: {len(lines)}; section_starts: {sorted(section_starts)}", flush=True)

# ------------------------------------------------- Russian IPA tokenizer patch
with open(os.path.join(DR_DIR, "g2p", "g2p", "vocab.json"), encoding="utf-8") as f:
    VOCAB = json.load(f)["vocab"]

# Only real phoneme tokens: single-character IPA symbols plus Russian affricates
# / soft clusters. Avoid accidentally matching pinyin multi-char keys such as
# "in", "an", "ia", "uo", "a→" across phoneme boundaries.
_SPECIAL = set(",.?!_:;'…→↑↓`⁼ʰ̧̃ᵝ")
_SINGLE_KEYS = {
    k: v for k, v in VOCAB.items()
    if len(k) == 1 and k not in _SPECIAL
}
_MULTI_KEYS = {
    k: VOCAB[k]
    for k in ("tɕ", "dʑ", "tʃ", "dʒ", "ts", "dz", "ɡʲ", "nʲ")
    if k in VOCAB
}
PHONE_KEYS = sorted(_MULTI_KEYS.keys(), key=len, reverse=True)
UNKNOWN_CHARS = {}


def clean_ipa(s: str) -> str:
    s = (
        s.replace("t\u0361\u0255", "t\u0255")
        .replace("d\u0361\u0291", "d\u0291")
        .replace("t\u0361s", "ts")
        .replace("d\u0361z", "dz")
        .replace("t\u0361\u0283", "t\u0283")
        .replace("d\u0361\u0292", "d\u0292")
        .replace("\u02c8", "")
        .replace("\u02cc", "")
        .replace("\u0361", "")
        .replace("\u035c", "")
        .replace("\u0268", "\u026f")   # ɨ -> ɯ
        .replace("\u0282", "\u0283")   # ʂ -> ʃ
        .replace("\u0290", "\u0292")   # ʐ -> ʒ
        .replace("\u0263", "\u0261")   # ɣ -> ɡ
        .replace("\u0255\u02d0", "\u0255")  # ɕː -> ɕ
        .replace("\u0291\u02d0", "\u0291")  # ʑː -> ʑ
        .replace("\u027b", "r")
        .replace("\u027e", "r")
        .replace("\u0273", "n")
        .replace("\u026d", "l")
        .replace("\u0288", "t")
        .replace("\u0256", "d")
        .replace("\u025f", "d")
        .replace("\u0272", "n\u02b2")
        .replace("\u028e", "l\u02b2")
        .replace("\u00e7", "x")
        .replace("\u02d0", "")        # drop length mark
    )
    return "".join(ch for ch in s if not ch.isspace())


def espeak_ipa(text: str) -> str:
    r = subprocess.run(
        ["espeak-ng", "-v", "ru", "--ipa", "-q", text],
        capture_output=True, text=True, timeout=60,
    )
    if r.returncode != 0:
        print("espeak stderr:", r.stderr[:300], flush=True)
    return clean_ipa(r.stdout)


def ipa_to_ids(ipa: str):
    ids = []
    i, n = 0, len(ipa)
    while i < n:
        matched = False
        for k in PHONE_KEYS:
            if ipa.startswith(k, i):
                ids.append(_MULTI_KEYS[k])
                i += len(k)
                matched = True
                break
        if matched:
            continue
        ch = ipa[i]
        if ch in _SINGLE_KEYS:
            ids.append(_SINGLE_KEYS[ch])
        else:
            UNKNOWN_CHARS[ch] = UNKNOWN_CHARS.get(ch, 0) + 1
        i += 1
    return ids


def ru_encode(text: str):
    ipa = espeak_ipa(text)
    ids = ipa_to_ids(ipa)
    if not ids:
        ids = [VOCAB["\u0259"]]
    return [x + 1 for x in ids]


# ---------------------------------------------------------------- build LRC
ipa_lines = []
token_lists = []
for l in lines:
    ipa = espeak_ipa(l)
    ids = ipa_to_ids(ipa)
    if not ids:
        ids = [VOCAB["\u0259"]]
    ipa_lines.append(ipa)
    token_lists.append([x + 1 for x in ids])
counts = [len(t) for t in token_lists]
print("TOKEN_COUNTS:", counts, "TOTAL:", sum(counts), flush=True)
print("UNKNOWN_CHARS:", UNKNOWN_CHARS, flush=True)
for l, ipa, c in zip(lines, ipa_lines, counts):
    print(f"  [{c:2d}] {l}", flush=True)
    print(f"       {ipa}", flush=True)
if sum(counts) < 350:
    raise SystemExit("Russian G2P produced too few tokens; aborting")

weights = []
for i, c in enumerate(counts):
    w = max(2.0, c / 9.0) + 1.0
    if i in section_starts:
        w += 2.0
    weights.append(w)

INTRO = 8.0
END_LIMIT = 274.0
scale = (END_LIMIT - INTRO) / sum(weights)
cursor = INTRO
times = []
for w in weights:
    times.append(cursor)
    cursor += w * scale

lrc_lines = []
for t, l in zip(times, lines):
    mm = int(t // 60)
    ss = t - mm * 60
    lrc_lines.append(f"[{mm:02d}:{ss:05.2f}] {l}")
lrc_text = "\n".join(lrc_lines)
with open(os.path.join(OUT_DIR, "lrc.txt"), "w", encoding="utf-8") as f:
    f.write(lrc_text + "\n")
print("=== LRC ===", flush=True)
print(lrc_text, flush=True)
print("last line time:", round(times[-1], 2), flush=True)

# ---------------------------------------------------------------- model
from infer_utils import (  # noqa: E402
    prepare_model,
    get_lrc_token,
    get_style_prompt,
    get_negative_style_prompt,
    get_reference_latent,
    decode_audio,
)

# Speed/memory: the model attention is fully bidirectional. Avoid feeding the
# huge all-zero additive mask and use SDPA with is_causal=False (CPU flash path).
import transformers.modeling_utils as _tf_mu  # noqa: E402


def _sdpa_bidirectional(module, query, key, value, attention_mask=None, dropout=0.0, scaling=None, is_causal=None, **kwargs):
    if hasattr(module, "num_key_value_groups") and module.num_key_value_groups > 1:
        from transformers.integrations.sdpa_attention import repeat_kv
        key = repeat_kv(key, module.num_key_value_groups)
        value = repeat_kv(value, module.num_key_value_groups)
    query = query.contiguous()
    key = key.contiguous()
    value = value.contiguous()
    out = F.scaled_dot_product_attention(
        query, key, value, attn_mask=None,
        dropout_p=0.0, scale=scaling, is_causal=False,
    )
    return out.transpose(1, 2).contiguous(), None


_tf_mu.ALL_ATTENTION_FUNCTIONS["sdpa"] = _sdpa_bidirectional
try:
    import model.dit as _dit_mod  # noqa: E402
    _dit_mod._prepare_decoder_attention_mask = lambda *a, **k: None
except Exception as e:
    print("attention patch warning:", e, flush=True)

t0 = time.time()
cfm, tokenizer, muq, vae = prepare_model(MAX_FRAMES, "cpu")
print(f"prepare_model: {time.time() - t0:.1f}s", flush=True)

tokenizer.encode = types.MethodType(lambda self, text: ru_encode(text), tokenizer)

t0 = time.time()
style_prompt = get_style_prompt(muq, prompt=STYLE).float()
print(f"style prompt: {tuple(style_prompt.shape)} {style_prompt.dtype} in {time.time() - t0:.1f}s", flush=True)
del muq
gc.collect()

negative_style_prompt = get_negative_style_prompt("cpu").float()
latent_prompt, pred_frames = get_reference_latent("cpu", MAX_FRAMES, False, None, None, vae)
latent_prompt = latent_prompt.float()

lrc_prompt, start_time, end_frame, song_duration = get_lrc_token(
    MAX_FRAMES, lrc_text, tokenizer, MAX_SECS, "cpu"
)
start_time = start_time.float()
song_duration = song_duration.float()
print(
    f"end_frame={end_frame} ({(end_frame * 2048 / 44100):.2f}s), "
    f"lrc_prompt={tuple(lrc_prompt.shape)}, start={start_time.tolist()}, dur={song_duration.tolist()}",
    flush=True,
)

cfm = cfm.float().eval()
gc.collect()
print("model ready, sampling...", flush=True)

# progress logging wrapper around the DiT forward
_orig_forward = cfm.transformer.forward
_state = {"n": 0, "t0": time.time()}


def _wrapped_forward(*args, **kwargs):
    _state["n"] += 1
    t = time.time()
    out = _orig_forward(*args, **kwargs)
    dt = time.time() - t
    el = time.time() - _state["t0"]
    rss = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024.0
    n = _state["n"]
    if n <= 4 or n % 2 == 0:
        print(f"[forward {n}/2*steps] {dt:.1f}s elapsed {el:.0f}s rss {rss:.0f}MB", flush=True)
    return out


cfm.transformer.forward = _wrapped_forward

torch.manual_seed(SEED)
np.random.seed(SEED)
t0 = time.time()
with torch.inference_mode():
    latents, _ = cfm.sample(
        cond=latent_prompt,
        text=lrc_prompt,
        duration=end_frame,
        style_prompt=style_prompt,
        max_duration=end_frame,
        song_duration=song_duration,
        negative_style_prompt=negative_style_prompt,
        steps=STEPS,
        cfg_strength=CFG,
        start_time=start_time,
        latent_pred_segments=pred_frames,
        batch_infer_num=1,
        seed=SEED,
    )
print(f"diffusion: {time.time() - t0:.1f}s", flush=True)

# Free the diffusion model (peak ~9 GB) before VAE decoding to reduce
# peak memory; the VAE decoder needs its own (smaller) footprint.
# Also drop the bound method _orig_forward, which still holds a
# reference to cfm.transformer.
del cfm
try:
    del _orig_forward
except UnboundLocalError:
    pass
gc.collect()
import resource as _res  # noqa: E402
print(
    f"after del cfm: rss {int(_res.getrusage(_res.RUSAGE_SELF).ru_maxrss/1024.0)}MB",
    flush=True,
)

from einops import rearrange  # noqa: E402
import soundfile as sf  # noqa: E402

t0 = time.time()
outs = []
for i, latent in enumerate(latents):
    print(f"vae decode latent {i}/{len(latents)}...", flush=True)
    latent = latent.to(torch.float32).transpose(1, 2)
    o = decode_audio(latent, vae, chunked=True)
    o = rearrange(o, "b d n -> d (b n)")
    o = o.to(torch.float32)
    o = o / o.abs().max().clamp(min=1e-8)
    o = o.clamp(-1, 1)
    outs.append(o.cpu())
print(f"vae decode: {time.time() - t0:.1f}s", flush=True)

wav = outs[0].T.numpy().astype(np.float32)  # (samples, channels)
out_wav = os.path.join(OUT_DIR, "output.wav")
sf.write(out_wav, wav, 44100, subtype="PCM_16")
raw_dur = len(wav) / 44100.0
print(f"raw audio: {raw_dur:.3f}s, saved {out_wav}", flush=True)

# ---------------------------------------------------------------- postprocess
tempo = raw_dur / TARGET_DURATION
if tempo < 0.5:
    tempo = 0.5
res_mp3 = os.path.join(OUT_DIR, "result.mp3")
af = (
    f"atempo={tempo:.8f},loudnorm=I=-14:TP=-1.5:LRA=11,"
    f"apad=whole_dur={TARGET_DURATION},atrim=0:{TARGET_DURATION},"
    f"afade=t=in:st=0:d=0.4,afade=t=out:st={TARGET_DURATION - 2.0:.2f}:d=2.0"
)
subprocess.run(
    [
        "ffmpeg", "-y", "-i", out_wav,
        "-af", af, "-ar", "44100", "-ac", "2",
        "-c:a", "libmp3lame", "-b:a", "320k",
        "-metadata", "title=Рашен Новый год (AI)",
        "-metadata", "artist=DiffRhythm AI",
        res_mp3,
    ],
    check=True,
)
print(f"tempo={tempo:.6f}; mp3 saved: {res_mp3}", flush=True)

probe = subprocess.run(
    ["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=nw=1:nk=1", res_mp3],
    capture_output=True, text=True,
)
print("FFPROBE_DURATION:", probe.stdout.strip(), flush=True)
try:
    from mutagen.mp3 import MP3
    m = MP3(res_mp3)
    dur = m.info.length
    print("MUTAGEN_DURATION:", round(dur, 3), "size", os.path.getsize(res_mp3), flush=True)
    with open(os.path.join(OUT_DIR, "info.txt"), "w", encoding="utf-8") as f:
        f.write(f"raw_dur={raw_dur:.3f}\nmp3_dur={dur:.3f}\nsteps={STEPS}\nseed={SEED}\ncfg={CFG}\nstyle={STYLE}\n")
        f.write(f"lines={len(lines)}\ntokens={sum(counts)}\nunknown={UNKNOWN_CHARS}\n")
except Exception as e:
    print("mutagen err", e, flush=True)
