#!/usr/bin/env python3
"""Tests of the Emoji Studio pack tools and of the pack that is committed.

    python3 -B -m unittest -v tools/emoji-studio/test_build_pack.py

The artwork is not needed: the tool is exercised on a few shapes written here, and the committed pack
is compared with its own record (``PROVENANCE.json``) and with ``docs/ASSET_PROVENANCE.json``. With
``AKSHAR_FLUENT_EMOJI_SOURCE`` set to a checkout of the pinned revision, the whole pack is built again
and compared byte for byte.

Python standard library only.
"""

from __future__ import annotations

import contextlib
import hashlib
import io
import json
import os
import re
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import build_pack  # noqa: E402
import studio_rules as rules  # noqa: E402
import svgnorm  # noqa: E402

REPO_ROOT = HERE.parents[1]
PACK = REPO_ROOT / "app/src/main/assets/ime/emojistudio"
ASSET_PREFIX = "ime/emojistudio/"
PATH_RE = re.compile(r"(?:[MLCQ]-?\d+(?: -?\d+)*|Z)+")
ID_RE = re.compile(r"[0-9a-f]+(?:-[0-9a-f]+)*")
FILL_RE = re.compile(r"(?:[0-9A-F]{6}|[0-9A-F]{8})")
ROLES = {"head", "cheeks", "mouth", "eyes", "extra", "top", "body"}
KINDS = set(rules.KIND_ORDER)
WEAR_SLOTS = {"top", "eyes", "side"}

FACE_SVG = """<svg width="32" height="32" viewBox="0 0 32 32" fill="none" xmlns="http://www.w3.org/2000/svg">
<path d="M15.9989 29.9978C25.3333 29.9978 29.9978 23.7303 29.9978 15.9989C29.9978 8.26751 25.3333 2 15.9989 2
C6.66443 2 2 8.26751 2 15.9989C2 23.7303 6.66443 29.9978 15.9989 29.9978Z" fill="#FFB02E"/>
<circle cx="10.5" cy="13" r="2" fill="#402A32"/>
<circle cx="21.5" cy="13" r="2" fill="#402A32"/>
<path d="M10 20C10 20 12 24 16 24C20 24 22 20 22 20Z" fill="#BB1D80"/>
</svg>
"""

THING_SVG = """<svg width="32" height="32" viewBox="0 0 32 32" fill="none" xmlns="http://www.w3.org/2000/svg">
<rect x="4" y="6" width="24" height="20" rx="3" fill="#F8312F"/>
<g transform="translate(2 0)"><ellipse cx="14" cy="16" rx="4" ry="3" fill="white" fill-opacity="0.5"/></g>
</svg>
"""


def run_tool(args: list) -> int:
    """The command line of the tool, without its report on the console."""
    with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
        return build_pack.main(args)


def write_source(root: Path) -> None:
    """A tiny tree in the layout of the artwork repository, with shapes written for this test."""
    (root / "LICENSE").write_text("MIT License (test text)\n", encoding="utf-8")
    entries = {
        "Grinning face": ("1f600", "\U0001F600", "Smileys & Emotion", FACE_SVG, "Flat"),
        "Red apple": ("1f34e", "\U0001F34E", "Food & Drink", THING_SVG, "Flat"),
        "Waving hand": ("1f44b", "\U0001F44B", "People & Body", THING_SVG, "Default/Flat"),
    }
    for name, (code, glyph, group, svg, folder) in entries.items():
        base = root / "assets" / name
        (base / folder).mkdir(parents=True)
        (base / folder / "art.svg").write_text(svg, encoding="utf-8")
        (base / "metadata.json").write_text(json.dumps({
            "cldr": name.lower(), "glyph": glyph, "group": group, "keywords": [name.lower(), "test"],
            "unicode": code,
        }), encoding="utf-8")


class SvgNormTest(unittest.TestCase):
    def test_relative_commands_become_absolute(self) -> None:
        segments = svgnorm.parse_path("m1 2 l3 0 h2 v4 z")
        self.assertEqual([kind for kind, _ in segments], ["M", "L", "L", "L", "Z"])
        self.assertEqual(segments[0][1], (1.0, 2.0))
        self.assertEqual(segments[1][1], (4.0, 2.0))
        self.assertEqual(segments[2][1], (6.0, 2.0))
        self.assertEqual(segments[3][1], (6.0, 6.0))

    def test_numbers_may_run_together(self) -> None:
        segments = svgnorm.parse_path("M1.5.5L-2-3")
        self.assertEqual(segments[0][1], (1.5, 0.5))
        self.assertEqual(segments[1][1], (-2.0, -3.0))

    def test_smooth_curve_mirrors_the_last_control_point(self) -> None:
        segments = svgnorm.parse_path("M0 0C0 1 1 2 2 2S4 1 4 0")
        self.assertEqual(segments[2][0], "C")
        self.assertEqual(segments[2][1][:2], (3.0, 2.0))

    def test_arc_becomes_curves_that_end_where_the_arc_ends(self) -> None:
        segments = svgnorm.parse_path("M0 5A5 5 0 0 1 10 5")
        self.assertTrue(all(kind in "MC" for kind, _ in segments))
        end = segments[-1][1][-2:]
        self.assertAlmostEqual(end[0], 10.0, places=6)
        self.assertAlmostEqual(end[1], 5.0, places=6)
        highest = min(y for polygon in svgnorm.flatten(segments) for _, y in polygon)
        self.assertAlmostEqual(highest, 0.0, delta=0.05)

    def test_circle_keeps_its_area(self) -> None:
        polygons = svgnorm.flatten(svgnorm.ellipse_path(16, 16, 10, 10), steps=16)
        self.assertAlmostEqual(svgnorm.area(polygons), 314.16, delta=1.0)
        self.assertEqual([round(v, 2) for v in svgnorm.bounds(polygons)], [6.0, 6.0, 26.0, 26.0])

    def test_rectangle_with_round_corners_stays_in_its_box(self) -> None:
        polygons = svgnorm.flatten(svgnorm.rect_path(4, 6, 24, 20, 3, 3))
        self.assertEqual([round(v, 2) for v in svgnorm.bounds(polygons)], [4.0, 6.0, 28.0, 26.0])
        self.assertLess(svgnorm.area(polygons), 24 * 20)

    def test_transform_is_applied_to_the_coordinates(self) -> None:
        matrix = svgnorm.parse_transform("translate(2 3) scale(2)")
        self.assertEqual(svgnorm.apply(matrix, 1.0, 1.0), (4.0, 5.0))
        moved = svgnorm.transform_segments([("M", (1.0, 1.0)), ("L", (2.0, 1.0))], matrix)
        self.assertEqual(moved[1][1], (6.0, 5.0))

    def test_colours(self) -> None:
        self.assertEqual(svgnorm.colour("#ffb02e"), "FFB02E")
        self.assertEqual(svgnorm.colour("#fa0"), "FFAA00")
        self.assertEqual(svgnorm.colour("white"), "FFFFFF")
        with self.assertRaises(svgnorm.Unsupported):
            svgnorm.colour("url(#paint0)")

    def test_reads_shapes_in_drawing_order(self) -> None:
        (width, height), shapes = svgnorm.read_svg(THING_SVG)
        self.assertEqual((width, height), (32.0, 32.0))
        self.assertEqual([shape.fill for shape in shapes], ["F8312F", "FFFFFF"])
        self.assertEqual(shapes[1].opacity, 0.5)
        box = svgnorm.bounds(svgnorm.flatten(shapes[1].segments))
        self.assertEqual([round(v, 2) for v in box], [12.0, 13.0, 20.0, 19.0])

    def test_what_the_pack_cannot_carry_is_refused(self) -> None:
        head = '<svg viewBox="0 0 32 32" xmlns="http://www.w3.org/2000/svg">'
        for body in (
            '<path d="M0 0L1 1" stroke="#000000"/>',
            '<path d="M0 0L1 1Z" fill="url(#g)"/>',
            '<defs/><linearGradient id="g"/>',
            '<text>a</text>',
            '<clipPath id="c"><rect x="4" y="4" width="8" height="8"/></clipPath>'
            '<g clip-path="url(#c)"><path d="M0 0L1 1Z" fill="#000000"/></g>',
        ):
            with self.assertRaises(svgnorm.Unsupported, msg=body):
                svgnorm.read_svg(head + body + "</svg>")
        with self.assertRaises(svgnorm.Unsupported):
            svgnorm.read_svg('<svg viewBox="1 0 32 32" xmlns="http://www.w3.org/2000/svg"/>')

    def test_clip_of_the_whole_canvas_is_accepted(self) -> None:
        text = (
            '<svg viewBox="0 0 32 32" xmlns="http://www.w3.org/2000/svg">'
            '<g clip-path="url(#c)"><path d="M0 0L1 1L0 1Z" fill="#123456"/></g>'
            '<defs><clipPath id="c"><rect width="32" height="32" fill="white"/></clipPath></defs></svg>'
        )
        self.assertEqual(len(svgnorm.read_svg(text)[1]), 1)

    def test_pack_path_form(self) -> None:
        text = svgnorm.encode_path([("M", (1.0, 2.004)), ("L", (-0.5, 3.0)), ("Z", ())])
        self.assertEqual(text, "M100 200L-50 300Z")
        self.assertTrue(PATH_RE.fullmatch(text))


class RulesTest(unittest.TestCase):
    def test_kinds(self) -> None:
        self.assertEqual(rules.kind_of("Grinning face", "Smileys & Emotion"), "face")
        self.assertEqual(rules.kind_of("Red heart", "Smileys & Emotion"), "heart")
        self.assertEqual(rules.kind_of("Red apple", "Food & Drink"), "thing")
        self.assertEqual(rules.kind_of("Grinning cat", "Smileys & Emotion"), "creature")
        self.assertIsNone(rules.kind_of("Waving hand", "People & Body"))
        self.assertIsNone(rules.kind_of("Nepal", "Flags"))
        self.assertIsNone(rules.kind_of("Anything", "A group that does not exist"))

    def test_every_group_has_a_one_letter_code(self) -> None:
        codes = list(rules.GROUP_CODES.values())
        self.assertEqual(len(codes), len(set(codes)))
        self.assertTrue(all(len(code) == 1 for code in codes))

    def test_neutral_colours(self) -> None:
        for colour in ("FFFFFF", "000000", "9B9B9B", "D3D3D3"):
            self.assertTrue(rules.is_neutral(colour), colour)
        for colour in ("FFB02E", "F8312F", "00A6ED"):
            self.assertFalse(rules.is_neutral(colour), colour)

    def test_wearables_are_well_formed(self) -> None:
        for name, wear in rules.WEARABLES.items():
            self.assertIn(wear["slot"], WEAR_SLOTS, name)
            self.assertGreater(float(wear["scale"]), 0.0, name)  # type: ignore[arg-type]
            self.assertNotIn(name, rules.LEFT_OUT, name)


class BuildTest(unittest.TestCase):
    def test_id_from_metadata(self) -> None:
        self.assertEqual(build_pack.emoji_id({"unicode": "1F468 200D 1F373"}), "1f468-200d-1f373")

    def test_builds_the_same_pack_twice_and_leaves_people_out(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            source = Path(folder)
            write_source(source)
            files, summary, entries = build_pack.build(source)
            again, _, _ = build_pack.build(source)
        self.assertEqual(files, again)
        self.assertEqual(summary["emoji"], 2)
        self.assertEqual(summary["left_out"], {"group People & Body": 1})
        self.assertEqual(sorted(files), ["LICENSE-FLUENT-EMOJI.txt", "index.tsv", "parts-00.tsv"])
        by_name = {str(entry["name"]): entry for entry in entries}
        face = by_name["Grinning face"]
        self.assertEqual(face["kind"], "face")
        roles = [part["role"] for part in face["parts"]]  # type: ignore[union-attr]
        self.assertEqual(roles, ["head", "eyes", "eyes", "mouth"])
        self.assertEqual(face["palette"], ["FFB02E"])
        x, y, radius = face["anchor"]  # type: ignore[misc]
        self.assertAlmostEqual(x, 16.0, delta=0.1)
        self.assertAlmostEqual(y, 16.0, delta=0.1)
        self.assertAlmostEqual(radius, 14.0, delta=0.1)
        apple = by_name["Red apple"]
        self.assertEqual(apple["kind"], "thing")
        self.assertEqual({part["role"] for part in apple["parts"]}, {"body"})  # type: ignore[union-attr]
        ax, ay, ar = apple["anchor"]  # type: ignore[misc]
        self.assertTrue(4.0 + ar - 0.6 <= ax <= 28.0 - ar + 0.6, apple["anchor"])
        self.assertTrue(6.0 + ar - 0.6 <= ay <= 26.0 - ar + 0.6, apple["anchor"])
        self.assertGreater(ar, 7.0)
        shard = files["parts-00.tsv"].decode("utf-8")
        self.assertIn("E\t1f600\n", shard)
        self.assertIn("P\tbody\t80FFFFFF\t-\t", shard)

    def test_check_mode_tells_a_changed_pack(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            source = Path(folder) / "source"
            out = Path(folder) / "out"
            source.mkdir()
            write_source(source)
            licence = hashlib.sha256((source / "LICENSE").read_bytes()).hexdigest()
            recorded = build_pack.MIT_LICENSE_SHA256
            build_pack.MIT_LICENSE_SHA256 = licence
            try:
                base = ["--source", str(source), "--out", str(out), "--allow-other-commit"]
                self.assertEqual(run_tool(base), 0)
                self.assertEqual(run_tool(base + ["--check"]), 0)
                record = json.loads((out / "PROVENANCE.json").read_text(encoding="utf-8"))
                self.assertEqual(record["source"]["commit"], build_pack.PINNED_COMMIT)
                self.assertEqual(sorted(record["files"]), ["LICENSE-FLUENT-EMOJI.txt", "index.tsv", "parts-00.tsv"])
                with (out / "parts-00.tsv").open("ab") as handle:
                    handle.write(b"P\tbody\t000000\t-\tM0 0L100 0L0 100Z\n")
                self.assertEqual(run_tool(base + ["--check"]), 1)
                self.assertEqual(run_tool(base), 0)
                (out / "extra.tsv").write_text("x\n", encoding="utf-8")
                self.assertEqual(run_tool(base + ["--check"]), 1)
            finally:
                build_pack.MIT_LICENSE_SHA256 = recorded

    def test_another_revision_or_licence_text_is_refused(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            source = Path(folder) / "source"
            out = Path(folder) / "out"
            source.mkdir()
            write_source(source)
            self.assertEqual(run_tool(["--source", str(source), "--out", str(out)]), 2)
            args = ["--source", str(source), "--out", str(out), "--allow-other-commit"]
            self.assertEqual(run_tool(args), 2)
            self.assertFalse(out.exists())


class CommittedPackTest(unittest.TestCase):
    """The files in the tree, read the way the app reads them."""

    @classmethod
    def setUpClass(cls) -> None:
        cls.record = json.loads((PACK / "PROVENANCE.json").read_text(encoding="utf-8"))
        cls.rows = [
            line.split("\t")
            for line in (PACK / "index.tsv").read_text(encoding="utf-8").splitlines()
            if line and not line.startswith("#")
        ]

    def test_record_names_the_pinned_source_and_licence(self) -> None:
        source = self.record["source"]
        self.assertEqual(source["repository"], build_pack.SOURCE_REPOSITORY)
        self.assertEqual(source["commit"], build_pack.PINNED_COMMIT)
        self.assertEqual(source["licence_file_sha256"], build_pack.MIT_LICENSE_SHA256)
        self.assertEqual(self.record["license_spdx"], "MIT")
        self.assertEqual(self.record["distribution_class"], "production")
        licence = (PACK / "LICENSE-FLUENT-EMOJI.txt").read_bytes()
        self.assertEqual(hashlib.sha256(licence).hexdigest(), build_pack.MIT_LICENSE_SHA256)
        self.assertIn(b"MIT License", licence)
        self.assertIn(b"Copyright (c) Microsoft Corporation", licence)

    def test_every_file_matches_its_recorded_checksum(self) -> None:
        present = sorted(p.name for p in PACK.iterdir())
        self.assertEqual(present, sorted(list(self.record["files"]) + ["PROVENANCE.json"]))
        for name, stated in self.record["files"].items():
            data = (PACK / name).read_bytes()
            self.assertEqual(len(data), stated["bytes"], name)
            self.assertEqual(hashlib.sha256(data).hexdigest(), stated["sha256"], name)

    def test_asset_record_of_the_repository_lists_exactly_these_files(self) -> None:
        document = json.loads((REPO_ROOT / "docs/ASSET_PROVENANCE.json").read_text(encoding="utf-8"))
        text = json.dumps(document)
        groups = []

        def walk(node: object) -> None:
            if isinstance(node, dict):
                if node.get("provenance_file") == "app/src/main/assets/ime/emojistudio/PROVENANCE.json":
                    groups.append(node)
                for value in node.values():
                    walk(value)
            elif isinstance(node, list):
                for value in node:
                    walk(value)

        walk(document)
        self.assertEqual(len(groups), 1)
        listed = sorted(
            value for values in groups[0].values() if isinstance(values, list)
            for value in values if isinstance(value, str) and value.startswith(ASSET_PREFIX)
        )
        self.assertEqual(listed, sorted(ASSET_PREFIX + p.name for p in PACK.iterdir()))
        self.assertIn("MIT", json.dumps(groups[0]))
        self.assertIn("microsoft-fluent-emoji", text)

    def test_index_rows(self) -> None:
        self.assertEqual(len(self.rows), self.record["summary"]["emoji"])
        ids = [row[0] for row in self.rows]
        self.assertEqual(len(ids), len(set(ids)))
        glyphs = [row[1] for row in self.rows]
        self.assertEqual(len(glyphs), len(set(glyphs)))
        codes = set(rules.GROUP_CODES.values())
        wearable = 0
        for row in self.rows:
            self.assertEqual(len(row), 10, row[0])
            self.assertTrue(ID_RE.fullmatch(row[0]), row[0])
            self.assertLess(int(row[2]), self.record["summary"]["shards"], row[0])
            self.assertIn(row[3], codes, row[0])
            self.assertIn(row[4], KINDS, row[0])
            x, y, radius = (int(v) for v in row[5].split(","))
            self.assertTrue(0 <= x <= 3200 and 0 <= y <= 3200 and 0 < radius <= 1700, row[0])
            self.assertTrue(row[6], row[0])
            for colour in row[6].split(","):
                self.assertTrue(re.fullmatch(r"[0-9A-F]{6}", colour), row[0])
            if row[7] != "-":
                wearable += 1
                slot = row[7].split(",")
                self.assertEqual(len(slot), 4, row[0])
                self.assertIn(slot[0], WEAR_SLOTS, row[0])
            self.assertTrue(row[8].strip(), row[0])
        self.assertEqual(wearable, self.record["summary"]["wearable"])

    def test_shards_hold_the_parts_of_exactly_the_indexed_emoji(self) -> None:
        expected = {}
        for row in self.rows:
            expected.setdefault(int(row[2]), []).append(row[0])
        kinds = {row[0]: row[4] for row in self.rows}
        parts = 0
        for shard, members in sorted(expected.items()):
            self.assertLessEqual(len(members), build_pack.SHARD_SIZE)
            found = []
            roles = {}
            for line in (PACK / ("parts-%02d.tsv" % shard)).read_text(encoding="utf-8").splitlines():
                cells = line.split("\t")
                if cells[0] == "E":
                    self.assertEqual(len(cells), 2, line[:60])
                    found.append(cells[1])
                    roles[cells[1]] = set()
                    continue
                self.assertEqual(cells[0], "P", line[:60])
                self.assertEqual(len(cells), 5, line[:60])
                self.assertIn(cells[1], ROLES, line[:60])
                self.assertTrue(FILL_RE.fullmatch(cells[2]), line[:60])
                self.assertIn(cells[3], ("-", "e"), line[:60])
                self.assertTrue(PATH_RE.fullmatch(cells[4]), found[-1])
                self.assertTrue(cells[4].startswith("M"), found[-1])
                roles[found[-1]].add(cells[1])
                parts += 1
            self.assertEqual(found, members, "shard %d" % shard)
            for emoji, seen in roles.items():
                self.assertTrue(seen, emoji)
                if kinds[emoji] in ("face", "creature"):
                    self.assertIn("head", seen, emoji)
                    self.assertTrue(seen & {"eyes", "mouth"}, emoji)
                if kinds[emoji] in ("thing", "being", "heart"):
                    self.assertEqual(seen, {"body"}, emoji)
        self.assertEqual(parts, self.record["summary"]["parts"])

    def test_nothing_but_the_one_artwork_set_is_named(self) -> None:
        text = json.dumps(self.record).lower()
        for word in ("kitchen", "noto", "twemoji", "openmoji", "apple"):
            self.assertNotIn(word, text)

    @unittest.skipUnless(os.environ.get("AKSHAR_FLUENT_EMOJI_SOURCE"), "needs a checkout of the pinned artwork")
    def test_pack_is_what_the_pinned_revision_gives(self) -> None:
        source = os.environ["AKSHAR_FLUENT_EMOJI_SOURCE"]
        self.assertEqual(run_tool(["--source", source, "--out", str(PACK), "--check"]), 0)


if __name__ == "__main__":
    unittest.main()
