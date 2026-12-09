#!/usr/bin/env python3
import argparse
import glob
import os
import shutil
import subprocess
import zipfile

ROOT = os.path.dirname(os.path.abspath(__file__))
BUILD = os.path.join(ROOT, "build")
GEN = os.path.join(BUILD, "gen")
OBJ = os.path.join(BUILD, "obj")
RES_ZIP = os.path.join(BUILD, "compiled_res.zip")
RES_APK = os.path.join(BUILD, "res.apk")
DEX_DIR = os.path.join(BUILD, "dex")
UNALIGNED_APK = os.path.join(BUILD, "unaligned.apk")
ALIGNED_APK = os.path.join(BUILD, "aligned.apk")
DEFAULT_APK = os.path.join(BUILD, "ClockPlus.apk")
DOWNLOAD_APK = "/sdcard/Download/SamsungClockAI.apk"


def run(cmd):
    print("+", " ".join(cmd))
    subprocess.check_call(cmd)


def resolve_sdk_jar():
    env_jar = os.environ.get("ANDROID_JAR", "").strip()
    if env_jar and os.path.exists(env_jar):
        return env_jar
    local_jar = os.path.join(ROOT, ".sdk", "android.jar")
    if os.path.exists(local_jar):
        return local_jar
    sdk_root = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or ""
    if sdk_root:
        candidates = sorted(glob.glob(os.path.join(sdk_root, "platforms", "android-*", "android.jar")))
        if candidates:
            return candidates[-1]
    raise FileNotFoundError("android.jar not found; set ANDROID_JAR or ANDROID_HOME, or place .sdk/android.jar")


def resolve_bridge_token():
    env_tok = os.environ.get("SCLOCK_BRIDGE_TOKEN", "").strip()
    if env_tok:
        return env_tok
    tok_file = os.path.join(ROOT, ".bridge_token")
    if os.path.exists(tok_file):
        with open(tok_file, "r", encoding="utf-8") as f:
            txt = f.read().strip()
            if txt:
                return txt
    return "change_me_local_bridge_token"


def generate_build_config(token):
    pkg_dir = os.path.join(GEN, "com", "antigem", "sclock")
    os.makedirs(pkg_dir, exist_ok=True)
    escaped = token.replace("\\", "\\\\").replace('"', '\\"')
    src = (
        "package com.antigem.sclock;\n\n"
        "public final class BuildConfig {\n"
        f'    public static final String BRIDGE_TOKEN = "{escaped}";\n'
        "}\n"
    )
    with open(os.path.join(pkg_dir, "BuildConfig.java"), "w", encoding="utf-8") as f:
        f.write(src)


def align_apk(src_apk, dst_apk):
    # Ensure resources.arsc is uncompressed and 4-byte aligned for Android 11+
    with zipfile.ZipFile(src_apk, "r") as zin, zipfile.ZipFile(dst_apk, "w") as zout:
        for info in zin.infolist():
            data = zin.read(info.filename)
            zi = zipfile.ZipInfo(info.filename, date_time=(2026, 1, 1, 0, 0, 0))
            if info.filename == "resources.arsc" or info.filename.endswith(".so"):
                zi.compress_type = zipfile.ZIP_STORED
                cur_offset = zout.fp.tell()
                header_len = 30 + len(zi.filename.encode("utf-8"))
                pad = (4 - ((cur_offset + header_len) % 4)) % 4
                if pad:
                    zi.extra = b"\x00" * pad
            else:
                zi.compress_type = zipfile.ZIP_DEFLATED
            zout.writestr(zi, data)


def ensure_keystore(keystore_path, store_pass, key_alias, key_pass):
    if os.path.exists(keystore_path):
        return
    parent = os.path.dirname(os.path.abspath(keystore_path))
    if parent:
        os.makedirs(parent, exist_ok=True)
    run([
        "keytool", "-genkeypair", "-v",
        "-keystore", keystore_path,
        "-storepass", store_pass,
        "-keypass", key_pass,
        "-alias", key_alias,
        "-keyalg", "RSA",
        "-keysize", "2048",
        "-validity", "10000",
        "-dname", "CN=ClockPlus,O=OpenSource,C=US",
    ])


def main():
    parser = argparse.ArgumentParser(description="Build Clock+ APK without Gradle")
    parser.add_argument("--out", default=DEFAULT_APK, help="Output signed APK path")
    parser.add_argument("--copy-download", action="store_true", help="Also copy APK to /sdcard/Download/SamsungClockAI.apk")
    args = parser.parse_args()

    sdk_jar = resolve_sdk_jar()
    token = resolve_bridge_token()
    keystore_path = os.environ.get("SCLOCK_KEYSTORE", "").strip() or os.path.join(ROOT, "debug.keystore")
    store_pass = os.environ.get("SCLOCK_KEYSTORE_PASS", "android")
    key_alias = os.environ.get("SCLOCK_KEY_ALIAS", "clockplus")
    key_pass = os.environ.get("SCLOCK_KEY_PASS", "android")

    if os.path.exists(BUILD):
        shutil.rmtree(BUILD)
    os.makedirs(GEN, exist_ok=True)
    os.makedirs(OBJ, exist_ok=True)
    os.makedirs(DEX_DIR, exist_ok=True)

    run([
        "aapt2", "compile",
        "--dir", os.path.join(ROOT, "res"),
        "-o", RES_ZIP,
    ])

    run([
        "aapt2", "link",
        "-I", sdk_jar,
        "--manifest", os.path.join(ROOT, "AndroidManifest.xml"),
        "--java", GEN,
        "-o", RES_APK,
        RES_ZIP,
    ])

    generate_build_config(token)

    java_files = []
    for base in (os.path.join(ROOT, "src"), GEN):
        for r, _, files in os.walk(base):
            for f in files:
                if f.endswith(".java"):
                    java_files.append(os.path.join(r, f))

    run([
        "javac",
        "-source", "17", "-target", "17",
        "-encoding", "UTF-8",
        "-classpath", sdk_jar,
        "-d", OBJ,
    ] + java_files)

    class_files = []
    for r, _, files in os.walk(OBJ):
        for f in files:
            if f.endswith(".class"):
                class_files.append(os.path.join(r, f))

    run([
        "d8",
        "--release",
        "--min-api", "29",
        "--lib", sdk_jar,
        "--output", DEX_DIR,
    ] + class_files)

    shutil.copyfile(RES_APK, UNALIGNED_APK)
    with zipfile.ZipFile(UNALIGNED_APK, "a") as zf:
        zf.write(os.path.join(DEX_DIR, "classes.dex"), "classes.dex")

    align_apk(UNALIGNED_APK, ALIGNED_APK)
    ensure_keystore(keystore_path, store_pass, key_alias, key_pass)

    out_apk = os.path.abspath(args.out)
    out_dir = os.path.dirname(out_apk)
    if out_dir:
        os.makedirs(out_dir, exist_ok=True)

    run([
        "apksigner", "sign",
        "--ks", keystore_path,
        "--ks-pass", f"pass:{store_pass}",
        "--ks-key-alias", key_alias,
        "--key-pass", f"pass:{key_pass}",
        "--out", out_apk,
        ALIGNED_APK,
    ])
    run(["apksigner", "verify", "--verbose", out_apk])

    if args.copy_download:
        shutil.copyfile(out_apk, DOWNLOAD_APK)
        print("Copied APK to:", DOWNLOAD_APK)

    print("\nSUCCESS! APK built:", out_apk, "size:", os.path.getsize(out_apk))


if __name__ == "__main__":
    main()
