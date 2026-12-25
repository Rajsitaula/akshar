#!/usr/bin/env python3
"""Builds the Emoji Studio parts pack from the Fluent Emoji Flat artwork.

    python3 tools/emoji-studio/build_pack.py --source <checkout of microsoft/fluentui-emoji>
    python3 tools/emoji-studio/build_pack.py --source <checkout> --check     # compare, write nothing

The pack is what the keyboard blends stickers from. It holds no finished combination: every emoji is
stored once, as filled outlines that each carry a role (``head``, ``eyes``, ``mouth``, ``cheeks``,
``extra``, ``top``, ``body``), together with the circle where a face sits on it. The app's composer
(``ime/media/studio/StudioComposer.kt``) puts two emojis together from these parts on the device.

Input: a checkout of https://github.com/microsoft/fluentui-emoji at ``PINNED_COMMIT`` (MIT License,
Copyright (c) Microsoft Corporation). Only the ``Flat`` style and ``metadata.json`` are read. The
output is written under ``app/src/main/assets/ime/emojistudio/`` and is the same byte for byte on every
run with the same input, so ``--check`` can prove that the committed pack comes from that revision.

Python standard library only.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import math
import subprocess
import sys
from pathlib import Path
from typing import Dict, List, Optional, Sequence, Tuple

sys.path.insert(0, str(Path(__file__).resolve().parent))

import studio_rules as rules  # noqa: E402
import svgnorm  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_OUT = REPO_ROOT / "app/src/main/assets/ime/emojistudio"
SOURCE_REPOSITORY = "https://github.com/microsoft/fluentui-emoji"
PINNED_COMMIT = "1ffb34c752ecf5d402f04cfb4b392c77f57c54bc"
PACK_FORMAT = 1
SHARD_SIZE = 64
GRID = 96  # Cells per side of the coverage grid used to find where a face fits.
MIT_LICENSE_SHA256 = "c2cfccb812fe482101a8f04597dfc5a9991a6b2748266c47ac91b6a5aae15383"

Part = Dict[str, object]


def emoji_id(meta: Dict[str, object]) -> str:
    return "-".join(str(meta["unicode"]).lower().split())


def flat_file(folder: Path) -> Optional[Path]:
    for pattern in ("Flat/*.svg", "Default/Flat/*.svg"):
        found = sorted(folder.glob(pattern))
        if found:
            return found[0]
    return None


def describe(shapes: Sequence[svgnorm.Shape]) -> List[Part]:
    parts: List[Part] = []
    for index, shape in enumerate(shapes):
        polygons = svgnorm.flatten(shape.segments)
        box = svgnorm.bounds(polygons)
        parts.append({
            "index": index,
            "fill": shape.fill,
            "even_odd": shape.even_odd,
            "opacity": shape.opacity,
            "path": svgnorm.encode_path(shape.segments),
            "polygons": polygons,
            "box": box,
            "area": svgnorm.area(polygons),
            "cx": (box[0] + box[2]) / 2.0,
            "cy": (box[1] + box[3]) / 2.0,
            "role": "body",
        })
    return parts


def coverage(parts: Sequence[Part], size: float) -> List[List[bool]]:
    scale = GRID / size
    grid = [[False] * GRID for _ in range(GRID)]
    for part in parts:
        if float(part["opacity"]) < 0.5:  # type: ignore[arg-type]
            continue
        one = svgnorm.covered(part["polygons"], bool(part["even_odd"]), GRID, scale)  # type: ignore[arg-type]
        for row in range(GRID):
            line, src = grid[row], one[row]
            for column in range(GRID):
                if src[column]:
                    line[column] = True
    return grid


def inscribed_circle(grid: Sequence[Sequence[bool]], size: float) -> Tuple[float, float, float]:
    """Centre and radius (canvas units) of the largest circle that fits inside the covered cells.

    Two-pass chamfer distance to the nearest uncovered cell; among cells within 6 % of the largest
    distance the one closest to the middle of the covered area wins, so a round body gets a centred face.
    """
    inf = 10 ** 6
    dist = [[0 if not grid[r][c] else inf for c in range(GRID)] for r in range(GRID)]
    straight, diagonal = 1.0, math.sqrt(2.0)
    for r in range(GRID):
        for c in range(GRID):
            if dist[r][c] == 0:
                continue
            best = dist[r][c]
            if r == 0 or c == 0 or r == GRID - 1 or c == GRID - 1:
                best = min(best, straight)
            if r > 0:
                best = min(best, dist[r - 1][c] + straight)
                if c > 0:
                    best = min(best, dist[r - 1][c - 1] + diagonal)
                if c < GRID - 1:
                    best = min(best, dist[r - 1][c + 1] + diagonal)
            if c > 0:
                best = min(best, dist[r][c - 1] + straight)
            dist[r][c] = best
    for r in range(GRID - 1, -1, -1):
        for c in range(GRID - 1, -1, -1):
            if dist[r][c] == 0:
                continue
            best = dist[r][c]
            if r < GRID - 1:
                best = min(best, dist[r + 1][c] + straight)
                if c > 0:
                    best = min(best, dist[r + 1][c - 1] + diagonal)
                if c < GRID - 1:
                    best = min(best, dist[r + 1][c + 1] + diagonal)
            if c < GRID - 1:
                best = min(best, dist[r][c + 1] + straight)
            dist[r][c] = best
    top = max(max(row) for row in dist)
    if top <= 0:
        return (size / 2.0, size / 2.0, 0.0)
    cells = [(r, c) for r in range(GRID) for c in range(GRID) if grid[r][c]]
    mid_r = sum(r for r, _ in cells) / len(cells)
    mid_c = sum(c for _, c in cells) / len(cells)
    best_cell = (0, 0)
    best_score = float("inf")
    for r in range(GRID):
        for c in range(GRID):
            if dist[r][c] >= top * 0.94:
                score = (r - mid_r) ** 2 + (c - mid_c) ** 2
                if score < best_score:
                    best_score, best_cell = score, (r, c)
    unit = size / GRID
    r, c = best_cell
    return ((c + 0.5) * unit, (r + 0.5) * unit, max(0.0, (dist[r][c] - 0.5) * unit))


def heart_circle(grid: Sequence[Sequence[bool]], size: float) -> Tuple[float, float, float]:
    """Where a face sits on a heart: across both lobes, not inside one of them.

    The largest circle inside a heart lies in one lobe or low in the middle; a face reads better
    centred a little above the middle of the heart and somewhat wider than that circle.
    """
    rows = [r for r in range(GRID) if any(grid[r])]
    cols = [c for c in range(GRID) if any(grid[r][c] for r in range(GRID))]
    if not rows or not cols:
        return (size / 2.0, size / 2.0, 0.0)
    unit = size / GRID
    left, right = cols[0] * unit, (cols[-1] + 1) * unit
    top, bottom = rows[0] * unit, (rows[-1] + 1) * unit
    return ((left + right) / 2.0, top + rules.HEART_FACE_HEIGHT * (bottom - top), rules.HEART_FACE_WIDTH * (right - left))


def palette(parts: Sequence[Part]) -> List[str]:
    """Up to three fill colours by painted area, strongest first.

    Greys come after the colours, unless one grey is at least half of everything painted (a ghost, a
    panda, a football) or the greys together are at least three quarters of it (a skull, a snowman):
    then the largest grey is the main colour and leads the list.
    """
    totals: Dict[str, float] = {}
    for part in parts:
        totals[str(part["fill"])] = totals.get(str(part["fill"]), 0.0) + float(part["area"])  # type: ignore[arg-type]
    ranked = sorted(totals.items(), key=lambda item: (-item[1], item[0]))
    whole = sum(totals.values())
    vivid = [colour for colour, _ in ranked if not rules.is_neutral(colour)]
    greys = [colour for colour, _ in ranked if rules.is_neutral(colour)]
    grey_total = sum(totals[colour] for colour in greys)
    mostly_grey = whole > 0 and grey_total >= rules.MAIN_GREY_TOTAL_SHARE * whole
    if greys and whole > 0 and (totals[greys[0]] >= rules.MAIN_GREY_SHARE * whole or mostly_grey):
        chosen = [greys[0]] + vivid
    else:
        chosen = vivid if vivid else greys
    return chosen[:3]


def build_entry(folder: Path) -> Tuple[Optional[Dict[str, object]], str]:
    """One emoji of the pack, or ``None`` and the reason it is left out."""
    meta = json.loads((folder / "metadata.json").read_text(encoding="utf-8"))
    name = folder.name
    group = str(meta.get("group", ""))
    kind = rules.kind_of(name, group)
    if kind is None:
        return None, f"group {group}" if group in rules.EXCLUDED_GROUPS else "listed as left out"
    source = flat_file(folder)
    if source is None:
        return None, "no Flat file"
    try:
        (width, height), shapes = svgnorm.read_svg(source.read_text(encoding="utf-8"))
    except svgnorm.Unsupported as error:
        return None, f"unsupported: {error}"
    if not shapes:
        return None, "nothing painted"
    parts = describe(shapes)
    size = max(width, height)
    frame = None
    if kind in ("face", "creature"):
        frame = rules.assign_face_roles(name, parts)
    elif kind == "animal":
        frame = rules.assign_animal_roles(name, parts)
    if kind in ("face", "creature", "animal") and frame is None:
        raise SystemExit(f"{name}: listed as {kind}, but its head or eyes were not found")
    if frame is not None:
        anchor = frame
    elif name in rules.ANCHOR_OVERRIDES:
        anchor = rules.ANCHOR_OVERRIDES[name]
    elif kind == "heart":
        anchor = heart_circle(coverage(parts, size), size)
    else:
        anchor = inscribed_circle(coverage(parts, size), size)
    wear = rules.WEARABLES.get(name)
    return {
        "id": emoji_id(meta),
        "glyph": str(meta["glyph"]),
        "name": name,
        "cldr": str(meta.get("cldr", name)).strip(),
        "keywords": [str(k).strip() for k in meta.get("keywords", []) if str(k).strip()],  # type: ignore[union-attr]
        "group": group,
        "kind": kind,
        "anchor": anchor,
        "palette": palette([p for p in parts if p["role"] in ("head", "body")] or parts),
        "wear": wear,
        "parts": parts,
        "source": source.relative_to(folder.parent.parent).as_posix(),
    }, ""


def clean(text: str) -> str:
    return " ".join(text.replace("\t", " ").replace("|", " ").split())


def render_index(entries: Sequence[Dict[str, object]]) -> str:
    lines = [
        "# Akshar Emoji Studio parts index, format %d. Made by tools/emoji-studio/build_pack.py." % PACK_FORMAT,
        "# Artwork: Fluent Emoji (Flat style), Copyright (c) Microsoft Corporation, MIT License, modified:",
        "# split into reusable parts. See PROVENANCE.json and LICENSE-FLUENT-EMOJI.txt in this folder.",
        "# id\tglyph\tshard\tgroup\tkind\tanchor\tpalette\twear\tname\tkeywords",
    ]
    for entry in entries:
        ax, ay, ar = entry["anchor"]  # type: ignore[misc]
        wear = entry["wear"]
        lines.append("\t".join([
            str(entry["id"]),
            str(entry["glyph"]),
            str(entry["shard"]),
            rules.GROUP_CODES[str(entry["group"])],
            str(entry["kind"]),
            "%d,%d,%d" % (round(ax * 100), round(ay * 100), round(ar * 100)),
            ",".join(entry["palette"]),  # type: ignore[arg-type]
            "-" if not wear else "%s,%d,%d,%d" % (
                wear["slot"], round(wear["scale"] * 100), round(wear["dx"] * 100), round(wear["dy"] * 100),  # type: ignore[index]
            ),
            clean(str(entry["cldr"])),
            "|".join(clean(k) for k in entry["keywords"]),  # type: ignore[union-attr]
        ]))
    return "\n".join(lines) + "\n"


def render_shard(entries: Sequence[Dict[str, object]]) -> str:
    lines: List[str] = []
    for entry in entries:
        lines.append("E\t%s" % entry["id"])
        for part in entry["parts"]:  # type: ignore[union-attr]
            alpha = int(round(float(part["opacity"]) * 255))
            fill = str(part["fill"]) if alpha >= 255 else "%02X%s" % (alpha, part["fill"])
            lines.append("P\t%s\t%s\t%s\t%s" % (
                part["role"], fill, "e" if part["even_odd"] else "-", part["path"],
            ))
    return "\n".join(lines) + "\n"


def source_commit(source: Path) -> Optional[str]:
    try:
        done = subprocess.run(
            ["git", "-C", str(source), "rev-parse", "HEAD"], capture_output=True, text=True, check=True,
        )
    except (OSError, subprocess.CalledProcessError):
        return None
    return done.stdout.strip()


def build(source: Path) -> Tuple[Dict[str, bytes], Dict[str, object], List[Dict[str, object]]]:
    """Every file of the pack by name, the summary, and the entries (for the debug dump)."""
    entries: List[Dict[str, object]] = []
    left_out: Dict[str, List[str]] = {}
    folders = sorted(p.parent for p in (source / "assets").glob("*/metadata.json"))
    for folder in folders:
        entry, reason = build_entry(folder)
        if entry is None:
            left_out.setdefault(reason, []).append(folder.name)
        else:
            entries.append(entry)
    seen: Dict[str, str] = {}
    for entry in entries:
        if entry["id"] in seen:
            raise SystemExit(f"two emoji share the id {entry['id']}: {seen[str(entry['id'])]} and {entry['name']}")
        seen[str(entry["id"])] = str(entry["name"])
    entries.sort(key=lambda e: (rules.GROUP_ORDER.index(str(e["group"])), rules.KIND_ORDER.index(str(e["kind"])), str(e["name"])))
    for position, entry in enumerate(entries):
        entry["shard"] = position // SHARD_SIZE
    files: Dict[str, bytes] = {"index.tsv": render_index(entries).encode("utf-8")}
    shard_count = (len(entries) + SHARD_SIZE - 1) // SHARD_SIZE
    for shard in range(shard_count):
        members = [e for e in entries if e["shard"] == shard]
        files["parts-%02d.tsv" % shard] = render_shard(members).encode("utf-8")
    licence = (source / "LICENSE").read_bytes()
    files["LICENSE-FLUENT-EMOJI.txt"] = licence
    kinds: Dict[str, int] = {}
    roles: Dict[str, int] = {}
    for entry in entries:
        kinds[str(entry["kind"])] = kinds.get(str(entry["kind"]), 0) + 1
        for part in entry["parts"]:  # type: ignore[union-attr]
            roles[str(part["role"])] = roles.get(str(part["role"]), 0) + 1
    summary: Dict[str, object] = {
        "emoji": len(entries),
        "parts": sum(len(e["parts"]) for e in entries),  # type: ignore[arg-type]
        "kinds": dict(sorted(kinds.items())),
        "roles": dict(sorted(roles.items())),
        "wearable": sum(1 for e in entries if e["wear"]),
        "shards": shard_count,
        "left_out": {reason: len(names) for reason, names in sorted(left_out.items())},
        "left_out_unsupported": sorted(
            name for reason, names in left_out.items() if reason.startswith("unsupported") for name in names
        ),
        "licence_sha256": hashlib.sha256(licence).hexdigest(),
    }
    return files, summary, entries


def provenance(files: Dict[str, bytes], summary: Dict[str, object]) -> bytes:
    record = {
        "schema": "akshar-emoji-studio-pack-v1",
        "name": "Akshar Emoji Studio parts pack",
        "pack_format": PACK_FORMAT,
        "distribution_class": "production",
        "license_spdx": "MIT",
        "copyright": "Copyright (c) Microsoft Corporation.",
        "attribution": (
            "Fluent Emoji (Flat style), Copyright (c) Microsoft Corporation, MIT License. Modified by The "
            "Akshar Contributors: converted to plain outlines, split into reusable parts and recombined."
        ),
        "source": {
            "repository": SOURCE_REPOSITORY,
            "commit": PINNED_COMMIT,
            "paths": ["LICENSE", "assets/*/Flat/*.svg", "assets/*/Default/Flat/*.svg", "assets/*/metadata.json"],
            "licence_file": "LICENSE",
            "licence_file_sha256": summary["licence_sha256"],
        },
        "changes": (
            "Each Flat SVG was converted to filled outlines in absolute coordinates rounded to 1/100 of a "
            "canvas unit (rectangles, circles, ellipses, arcs and transforms resolved), every outline was "
            "given a role, and a circle for the place of a face was computed. Names and keywords come from "
            "metadata.json. People, flags, symbols, a short list of emoji that do not suit blending and "
            "emoji drawn with gradients or strokes are left out. No colour or outline was redrawn; nothing "
            "from any other artwork set is included."
        ),
        "built_by": "tools/emoji-studio/build_pack.py",
        "summary": {k: v for k, v in summary.items() if k != "licence_sha256"},
        "files": {
            name: {"bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}
            for name, data in sorted(files.items())
        },
    }
    return (json.dumps(record, ensure_ascii=False, indent=2) + "\n").encode("utf-8")


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--source", required=True, type=Path, help="checkout of microsoft/fluentui-emoji")
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT)
    parser.add_argument("--check", action="store_true", help="compare with the files in --out, write nothing")
    parser.add_argument("--allow-other-commit", action="store_true", help="do not insist on the pinned revision")
    parser.add_argument("--debug-json", type=Path, help="also write every part with its box, area and role")
    args = parser.parse_args(argv)

    commit = source_commit(args.source)
    if commit != PINNED_COMMIT and not args.allow_other_commit:
        print(f"source is at {commit}, the pack is pinned to {PINNED_COMMIT}", file=sys.stderr)
        return 2
    files, summary, entries = build(args.source)
    if summary["licence_sha256"] != MIT_LICENSE_SHA256:
        print("the LICENSE file of the source differs from the recorded MIT text", file=sys.stderr)
        return 2
    files["PROVENANCE.json"] = provenance(files, summary)
    if args.debug_json:
        dump = [
            {
                **{k: v for k, v in entry.items() if k != "parts"},
                "parts": [{k: v for k, v in part.items() if k != "polygons"} for part in entry["parts"]],  # type: ignore[union-attr]
            }
            for entry in entries
        ]
        args.debug_json.write_text(json.dumps(dump, ensure_ascii=False), encoding="utf-8")
    if args.check:
        problems = []
        present = {p.name for p in args.out.iterdir()} if args.out.is_dir() else set()
        for name, data in sorted(files.items()):
            path = args.out / name
            if not path.is_file():
                problems.append(f"missing {name}")
            elif path.read_bytes() != data:
                problems.append(f"differs {name}")
        problems.extend(f"unexpected {name}" for name in sorted(present - set(files)))
        for problem in problems:
            print(problem, file=sys.stderr)
        print("pack check: %s" % ("FAILED" if problems else "OK, %d files match" % len(files)))
        return 1 if problems else 0
    args.out.mkdir(parents=True, exist_ok=True)
    for stale in args.out.iterdir():
        if stale.is_file() and stale.name not in files:
            stale.unlink()
    for name, data in files.items():
        (args.out / name).write_bytes(data)
    total = sum(len(data) for data in files.values())
    print(json.dumps({**summary, "files": len(files), "bytes": total}, ensure_ascii=False, indent=1))
    return 0


if __name__ == "__main__":
    sys.exit(main())
