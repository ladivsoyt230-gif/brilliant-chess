#!/usr/bin/env python3
"""Собирает bootanimation.zip (без звука) из видео игры.

Кадры видео масштабируются под ширину экрана и вписываются по центру в
портретную «простыню» width x height (сверху/снизу чёрные поля), затем
пакуются в part0 как JPEG. desc.txt: один проход, зациклен до конца загрузки.
"""
import argparse
import os
import shutil
import subprocess
import sys
import tempfile
import zipfile


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("video")
    ap.add_argument("out")
    ap.add_argument("--width", type=int, default=1080)
    ap.add_argument("--height", type=int, default=2400)
    ap.add_argument("--fps", type=int, default=24)
    ap.add_argument("--quality", type=int, default=6, help="ffmpeg -q:v (2 = лучше, 31 = хуже)")
    ap.add_argument("--scale", type=float, default=1.0, help="доп. масштаб кадра (0.5 = в 2 раза меньше)")
    ap.add_argument("--ss", default=None, help="начало фрагмента (для теста)")
    ap.add_argument("--t", default=None, help="длительность фрагмента (для теста)")
    ap.add_argument("--ffmpeg", default=shutil.which("ffmpeg") or "ffmpeg")
    a = ap.parse_args()

    tmp = tempfile.mkdtemp(prefix="bootanim_")
    try:
        part0 = os.path.join(tmp, "part0")
        os.makedirs(part0)
        vw = int(a.width * a.scale) // 2 * 2
        vh = int(a.height * a.scale) // 2 * 2
        vf = (
            f"scale={vw}:{vw}:force_original_aspect_ratio=decrease:flags=lanczos,"
            f"pad={vw}:{vh}:(ow-iw)/2:(oh-ih)/2:black,fps={a.fps}"
        )
        cmd = [a.ffmpeg, "-v", "error", "-y"]
        if a.ss:
            cmd += ["-ss", a.ss]
        cmd += ["-i", a.video]
        if a.t:
            cmd += ["-t", a.t]
        cmd += ["-vf", vf, "-q:v", str(a.quality), os.path.join(part0, "%05d.jpg")]
        subprocess.run(cmd, check=True)
        frames = sorted(f for f in os.listdir(part0) if f.endswith(".jpg"))
        if not frames:
            print("no frames produced", file=sys.stderr)
            return 1
        os.makedirs(os.path.dirname(os.path.abspath(a.out)), exist_ok=True)
        with zipfile.ZipFile(a.out, "w", zipfile.ZIP_STORED) as z:
            z.writestr("desc.txt", f"{vw} {vh} {a.fps}\np 0 0 part0\n")
            for f in frames:
                z.write(os.path.join(part0, f), "part0/" + f)
        size = os.path.getsize(a.out)
        print(f"bootanimation: {len(frames)} frames, {vw}x{vh} @ {a.fps} fps, {size / 1048576:.1f} MiB -> {a.out}")
        return 0
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    sys.exit(main())
