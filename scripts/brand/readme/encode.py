#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Joins the pictures of capture.mjs: steps into moving GIFs, the rest into WebP. Needs Pillow.

usage: encode.py <work folder> <output folder>"""
import json, pathlib, sys
from PIL import Image

work, out = map(pathlib.Path, sys.argv[1:3])
out.mkdir(parents=True, exist_ok=True)

def smaller(path):
    """Sharp on dense screens at the width the README uses, and no bigger."""
    image = Image.open(path).convert("RGBA")
    return image.resize((image.width * 3 // 4, image.height * 3 // 4), Image.LANCZOS)

for steps in sorted(work.glob("*.json")):
    frames, times = [], []
    for name, ms in json.loads(steps.read_text()):
        frames.append(smaller(work / name)); times.append(ms)
    # One palette for all frames, made from a few of them, so that colours do not flicker.
    pick = frames[:: max(1, len(frames) // 8)]
    strip = Image.new("RGB", (pick[0].width, pick[0].height * len(pick)))
    for i, image in enumerate(pick):
        strip.paste(image.convert("RGB"), (0, i * image.height))
    palette = strip.quantize(255, Image.Quantize.MEDIANCUT)
    done = []
    for image in frames:
        flat = image.convert("RGB").quantize(palette=palette, dither=Image.Dither.NONE)
        # A GIF has no half-transparent points, so the round corners are cut hard.
        flat.paste(255, mask=image.getchannel("A").point(lambda a: 255 if a < 128 else 0))
        done.append(flat)
    done[0].save(out / f"{steps.stem}.gif", save_all=True, append_images=done[1:], duration=times, loop=0,
                 transparency=255, disposal=1, optimize=False)

for name in ("hero", "themes", "calendar", "stickers", "emoji"):
    source = work / f"{name}.png"
    if source.exists():
        Image.open(source).save(out / f"{name}.webp", quality=90, method=6)

# Cards of shared links. JPEG in the size the networks ask for: some of them do not read WebP, and WhatsApp skips large files.
share = pathlib.Path(__file__).resolve().parents[3] / "website/static/share"
for source in sorted(work.glob("share-*.png")):
    share.mkdir(exist_ok=True)
    target = share / f"{source.stem.removeprefix('share-')}.jpg"
    Image.open(source).convert("RGB").resize((1200, 630), Image.LANCZOS).save(target, quality=88, optimize=True, progressive=True)
    print(f"{target.name:22} {target.stat().st_size // 1024:5} KB")

for file in sorted(out.iterdir()):
    print(f"{file.name:16} {file.stat().st_size // 1024:5} KB")
