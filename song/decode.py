#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Phase 2 (separate process): decode saved DiffRhythm latents with the VAE
and export the final MP3 stretched to exactly TARGET_DURATION seconds.

Runs in a fresh process (started via os.execv from gen.py) so the ~9 GB
diffusion model is already gone from memory when the VAE decoder runs.
That matters: in-process VAE decoding after diffusion OOM-killed the
GitHub runner three times in a row.

Usage: python decode.py <latents.pt> <out_dir>
Must be run with CWD = cloned DiffRhythm repository root (for the HF cache).
"""
import os
import sys
import time
import subprocess
import resource

import numpy as np
import torch

TARGET_DURATION = float(os.environ.get("TARGET_DURATION", "309.2"))


def rss_mb():
    return int(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024.0)


def decode_audio_chunked(latents, vae_model, overlap=32, chunk_size=64):
    """Same stitching as DiffRhythm infer_utils.decode_audio, smaller chunks."""
    downsampling_ratio = 2048
    io_channels = 2
    hop_size = chunk_size - overlap
    total_size = latents.shape[2]
    batch_size = latents.shape[0]
    chunks = []
    i = 0
    for i in range(0, total_size - chunk_size + 1, hop_size):
        chunks.append(latents[:, :, i:i + chunk_size])
    if i + chunk_size != total_size:
        chunks.append(latents[:, :, -chunk_size:])
    chunks = torch.stack(chunks)
    num_chunks = chunks.shape[0]
    y_size = total_size * downsampling_ratio
    y_final = torch.zeros((batch_size, io_channels, y_size)).to(latents.device)
    ol = (overlap // 2) * downsampling_ratio
    for i in range(num_chunks):
        if i % 10 == 0 or i == num_chunks - 1:
            print(f"vae chunk {i+1}/{num_chunks} rss {rss_mb()}MB", flush=True)
        y_chunk = vae_model.decode_export(chunks[i, :])
        if i == num_chunks - 1:
            t_end = y_size
            t_start = t_end - y_chunk.shape[2]
        else:
            t_start = i * hop_size * downsampling_ratio
            t_end = t_start + chunk_size * downsampling_ratio
        chunk_start = 0
        chunk_end = y_chunk.shape[2]
        if i > 0:
            t_start += ol
            chunk_start += ol
        if i < num_chunks - 1:
            t_end -= ol
            chunk_end -= ol
        y_final[:, :, t_start:t_end] = y_chunk[:, :, chunk_start:chunk_end]
    return y_final


def main():
    if len(sys.argv) < 3:
        raise SystemExit("usage: decode.py <latents.pt> <out_dir>")
    latents_path = sys.argv[1]
    out_dir = sys.argv[2]
    os.makedirs(out_dir, exist_ok=True)

    torch.set_num_threads(os.cpu_count() or 4)
    print(f"decode phase: threads={torch.get_num_threads()} rss={rss_mb()}MB", flush=True)

    from huggingface_hub import hf_hub_download
    t0 = time.time()
    vae_ckpt = hf_hub_download(
        repo_id="ASLP-lab/DiffRhythm-vae",
        filename="vae_model.pt",
        cache_dir="./pretrained",
    )
    vae = torch.jit.load(vae_ckpt, map_location="cpu")
    try:
        vae.eval()
    except Exception:
        pass
    print(f"vae loaded in {time.time()-t0:.1f}s rss={rss_mb()}MB", flush=True)

    t0 = time.time()
    latents = torch.load(latents_path, map_location="cpu", weights_only=True)
    print(f"latents loaded: {len(latents)} item(s), shapes={[tuple(x.shape) for x in latents]}", flush=True)

    outs = []
    with torch.inference_mode():
        for i, latent in enumerate(latents):
            print(f"vae decode latent {i}/{len(latents)}...", flush=True)
            latent = latent.to(torch.float32).transpose(1, 2)  # [b d t]
            o = decode_audio_chunked(latent, vae)
            o = o[0]  # [d n]
            o = o / o.abs().max().clamp(min=1e-8)
            o = o.clamp(-1, 1)
            outs.append(o.cpu())
    print(f"vae decode: {time.time()-t0:.1f}s rss={rss_mb()}MB", flush=True)

    import soundfile as sf
    wav = outs[0].T.numpy().astype(np.float32)  # (samples, channels)
    out_wav = os.path.join(out_dir, "output.wav")
    sf.write(out_wav, wav, 44100, subtype="PCM_16")
    raw_dur = len(wav) / 44100.0
    print(f"raw audio: {raw_dur:.3f}s, saved {out_wav}", flush=True)

    tempo = raw_dur / TARGET_DURATION
    if tempo < 0.5:
        tempo = 0.5
    res_mp3 = os.path.join(out_dir, "result.mp3")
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
        ["ffprobe", "-v", "error", "-show_entries", "format=duration",
         "-of", "default=nw=1:nk=1", res_mp3],
        capture_output=True, text=True,
    )
    print("FFPROBE_DURATION:", probe.stdout.strip(), flush=True)
    try:
        from mutagen.mp3 import MP3
        m = MP3(res_mp3)
        dur = m.info.length
        print("MUTAGEN_DURATION:", round(dur, 3), "size", os.path.getsize(res_mp3), flush=True)
        with open(os.path.join(out_dir, "info.txt"), "w", encoding="utf-8") as f:
            f.write(f"raw_dur={raw_dur:.3f}\nmp3_dur={dur:.3f}\n")
            f.write(f"steps={os.environ.get('DIFFRHYTHM_STEPS','?')}\n")
            f.write(f"seed={os.environ.get('DIFFRHYTHM_SEED','?')}\n")
            f.write(f"cfg={os.environ.get('DIFFRHYTHM_CFG','?')}\n")
            f.write(f"style={os.environ.get('STYLE_PROMPT','?')}\n")
    except Exception as e:
        print("mutagen err", e, flush=True)
    print("DONE", flush=True)


if __name__ == "__main__":
    main()
