#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Tests of the production-list reader and of the recognition tail of the binary lexicon.

The lists here are written by the test: no file of a run of the vocabulary pipeline is read.
"""

from __future__ import annotations

import gzip
import struct
import sys
import tempfile
import unittest
import zlib
from pathlib import Path
from typing import Dict, List

PIPELINE_DIR = Path(__file__).resolve().parent
if str(PIPELINE_DIR) not in sys.path:
    sys.path.insert(0, str(PIPELINE_DIR))

import akd_compiler as akd  # noqa: E402
import production_list as pl  # noqa: E402
import tiers  # noqa: E402

COLUMNS = [
    "word", "kind", "stored", "stem", "rule", "w_cleared", "w_all", "tier", "flags", "tier_strict", "flags_strict",
    "tier_cleared", "flags_cleared", "tier_cleared_strict", "flags_cleared_strict", "validity_band",
    "validity_band_strict", "spelling", "category", "starter", "distribution", "count_all", "count_cleared",
    "text_groups", "text_groups_cleared", "pm_pooled_all", "pm_pooled_cleared", "pm_balanced_all",
    "pm_balanced_cleared",
]


def row(word: str, **cells: object) -> Dict[str, str]:
    base: Dict[str, object] = {
        "word": word, "kind": "root", "stored": "root", "stem": "-", "rule": "-", "w_cleared": 400, "w_all": 500,
        "tier": "COMMON", "flags": 0, "tier_strict": "COMMON", "flags_strict": 0, "tier_cleared": "COMMON",
        "flags_cleared": 0, "tier_cleared_strict": "COMMON", "flags_cleared_strict": 0, "validity_band": "valid",
        "validity_band_strict": "valid", "spelling": "standard", "category": "word", "starter": 0,
        "distribution": "eligible", "count_all": 900, "count_cleared": 600, "text_groups": 4,
        "text_groups_cleared": 3, "pm_pooled_all": "40.0", "pm_pooled_cleared": "30.0", "pm_balanced_all": "35.0",
        "pm_balanced_cleared": "25.0",
    }
    base.update(cells)
    return {name: str(base[name]) for name in COLUMNS}


def write_list(path: Path, rows: List[Dict[str, str]], columns: List[str] = COLUMNS) -> None:
    with gzip.open(path, "wt", encoding="utf-8") as out:
        out.write("\t".join(columns) + "\n")
        for r in rows:
            out.write("\t".join(r[name] for name in columns) + "\n")


class ProductionListReaderTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.path = Path(self.tmp.name) / "production-cleared.tsv.gz"

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def test_columns_are_found_by_name_and_the_policy_picks_the_pair(self) -> None:
        rows = [row("घर", w_cleared=700, w_all=900, tier="COMMON", tier_cleared="RARE", flags_cleared=32,
                    tier_cleared_strict="UNVERIFIED", flags_cleared_strict=116, spelling="contested")]
        shuffled = list(reversed(COLUMNS))
        shuffled.remove("word")
        write_list(self.path, rows, ["word"] + shuffled)
        cleared = list(pl.read_rows(self.path, "cleared"))[0]
        self.assertEqual((cleared.weight, cleared.tier, cleared.flags), (700, tiers.TIER_RARE, 32))
        self.assertEqual(cleared.count, 600)
        self.assertEqual(cleared.per_million, 30.0)
        strict = list(pl.read_rows(self.path, "cleared-strict"))[0]
        self.assertEqual(strict.tier, tiers.TIER_UNVERIFIED)
        self.assertTrue(strict.doubted_spelling)
        everything = list(pl.read_rows(self.path, "all"))[0]
        self.assertEqual((everything.weight, everything.tier, everything.count), (900, tiers.TIER_COMMON, 900))

    def test_only_rows_of_the_named_distribution_and_validity_are_read(self) -> None:
        write_list(self.path, [
            row("घर"),
            row("पानी", distribution="eligible:unresolved-only"),
            row("बाटो", validity_band="doubtful"),
            row("खेत", validity_band_strict="doubtful"),
        ])
        self.assertEqual([r.word for r in pl.read_rows(self.path)], ["घर", "खेत"])
        strict = pl.read_rows(self.path, validity_column="validity_band_strict")
        self.assertEqual([r.word for r in strict], ["घर", "बाटो"])
        both = pl.read_rows(self.path, distribution=("eligible", "eligible:unresolved-only"))
        self.assertEqual([r.word for r in both], ["घर", "पानी", "खेत"])

    def test_an_unknown_validity_column_or_policy_is_refused_with_the_choices(self) -> None:
        write_list(self.path, [row("घर")])
        with self.assertRaises(pl.ListError) as raised:
            list(pl.read_rows(self.path, validity_column="validity_band_other"))
        self.assertIn("validity_band_strict", str(raised.exception))
        with self.assertRaises(pl.ListError):
            list(pl.read_rows(self.path, policy="internal"))

    def test_a_short_row_and_an_unknown_tier_are_refused(self) -> None:
        with gzip.open(self.path, "wt", encoding="utf-8") as out:
            out.write("\t".join(COLUMNS) + "\nघर\troot\n")
        with self.assertRaises(pl.ListError):
            list(pl.read_rows(self.path))
        write_list(self.path, [row("घर", tier_cleared="FREQUENT")])
        with self.assertRaises(pl.ListError):
            list(pl.read_rows(self.path))

    def test_evidence_order_is_weight_then_count_then_word(self) -> None:
        write_list(self.path, [
            row("ख", w_cleared=300, count_cleared=10),
            row("क", w_cleared=300, count_cleared=10),
            row("ग", w_cleared=300, count_cleared=50),
            row("घ", w_cleared=900, count_cleared=1),
        ])
        ordered = sorted(pl.read_rows(self.path), key=pl.evidence_order)
        self.assertEqual([r.word for r in ordered], ["घ", "ग", "क", "ख"])

    def test_reconcile_agrees_with_the_rule_and_names_a_difference(self) -> None:
        frequent = dict(count_cleared=600, text_groups_cleared=3, pm_pooled_cleared="30.0", pm_balanced_cleared="25.0")
        seldom = dict(count_cleared=2, text_groups_cleared=1, pm_pooled_cleared="0.2", pm_balanced_cleared="0.1")
        facts = [row("घर", **frequent), row("ओखर", **seldom)]
        write_list(self.path, facts)
        rows = list(pl.read_rows(self.path))
        # The tier the rule gives each of the two rows is what a list made with the same rule holds.
        expected = {}
        for r in rows:
            f = pl.word_facts(r)
            expected[r.word] = tiers.TIER_NAMES[tiers.form_of_common_entry(tiers.assign_tier(f), f, False)[0]]
        self.assertNotEqual(expected["घर"], expected["ओखर"])
        write_list(self.path, [row(r["word"], **{**(frequent if r["word"] == "घर" else seldom),
                                                 "tier_cleared": expected[r["word"]]}) for r in facts])
        table, differences = pl.reconcile(list(pl.read_rows(self.path)), strict=False)
        self.assertEqual(differences, [])
        self.assertEqual(sum(table.values()), 2)
        # A list whose tier was not made by the rule is reported, never silently accepted.
        write_list(self.path, [row("घर", **{**frequent, "tier_cleared": expected["ओखर"]})])
        table, differences = pl.reconcile(list(pl.read_rows(self.path)), strict=False)
        self.assertEqual(len(differences), 1)
        self.assertEqual(differences[0].word, "घर")
        self.assertEqual(differences[0].build_tier, expected["घर"])

    def test_strict_reconcile_holds_back_a_doubted_spelling(self) -> None:
        write_list(self.path, [row("घर", spelling="undecided", tier_cleared_strict="UNVERIFIED")])
        _, differences = pl.reconcile(list(pl.read_rows(self.path, "cleared-strict")), strict=True)
        self.assertEqual(differences, [])


class RecognitionTailTest(unittest.TestCase):
    ENTRIES = {"घर": (500, 0), "पानी": (400, 0), "बाटो": (300, 0)}

    def compile(self, tail: List[str]) -> bytes:
        return akd.compile_akd_bytes(dict(self.ENTRIES), provenance_tag="tail-test", recognition_tail=tail)[0]

    def test_a_file_without_a_tail_is_what_it_was(self) -> None:
        image, stats = akd.compile_akd_bytes(dict(self.ENTRIES), provenance_tag="tail-test")
        self.assertEqual(stats["recognition_tail_words"], 0)
        reader = akd.AkdReader(image)
        self.assertEqual(reader.tail_section_offset, 0)
        self.assertEqual(reader.header_flags & akd.HEADER_FLAG_RECOGNITION_TAIL, 0)
        self.assertEqual(reader.tail_words(), [])

    def test_tail_words_are_stored_sorted_without_a_word_that_has_a_record(self) -> None:
        tail = ["हिमाल", "घर", "आकाश", "आकाशमा", "आकाश", "खेतबारी"]
        image, stats = akd.compile_akd_bytes(dict(self.ENTRIES), provenance_tag="tail-test", recognition_tail=tail)
        reader = akd.AkdReader(image)
        words = reader.tail_words()
        self.assertEqual(words, sorted({"हिमाल", "आकाश", "आकाशमा", "खेतबारी"}, key=akd.tail_labels))
        self.assertEqual(stats["recognition_tail_words"], 4)
        self.assertTrue(reader.header_flags & akd.HEADER_FLAG_RECOGNITION_TAIL)
        # A tail word has no record: it is in no word table and no index, so nothing can offer it.
        self.assertIsNone(reader.lookup_word("आकाश"))
        self.assertEqual(reader.word_count, len(self.ENTRIES))
        self.assertEqual(reader.prefix_search("आका"), [])
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "tail.akd"
            path.write_bytes(image)
            info = akd.verify_akd(path)
        self.assertTrue(info["valid"])
        self.assertEqual(info["recognition_tail_words"], 4)

    def test_a_tail_of_many_blocks_reads_back(self) -> None:
        tail = ["क" + chr(0x0915 + i % 30) + chr(0x0915 + i // 30) for i in range(600)]
        reader = akd.AkdReader(self.compile(tail))
        self.assertEqual(reader.tail_words(), sorted(set(tail), key=akd.tail_labels))

    def test_the_tail_is_exact_and_shares_what_words_have_in_common(self) -> None:
        stems = ["क" + chr(0x0915 + i % 30) + chr(0x0915 + i // 30) for i in range(300)]
        endings = ["", "को", "का", "लाई", "हरू", "हरूको", "हरूलाई", "मा", "बाट", "ले"]
        tail = [stem + ending for stem in stems for ending in endings]
        image, stats = akd.compile_akd_bytes(dict(self.ENTRIES), provenance_tag="tail-test", recognition_tail=tail)
        reader = akd.AkdReader(image)
        self.assertEqual(set(reader.tail_words()), set(tail))
        # Ten forms of three hundred stems share their endings: far fewer transitions than letters.
        letters = sum(len(word) for word in tail)
        self.assertLess(stats["recognition_tail_bytes"], letters)
        self.assertEqual(stats["recognition_tail_skipped"], 0)

    def test_a_word_with_a_character_the_tail_cannot_label_is_left_out_and_counted(self) -> None:
        image, stats = akd.compile_akd_bytes(
            dict(self.ENTRIES), provenance_tag="tail-test", recognition_tail=["हिमाल", "हिमालA", "र\u200dय", "५ औं"]
        )
        self.assertEqual(akd.AkdReader(image).tail_words(), ["र\u200dय", "हिमाल"])
        self.assertEqual(stats["recognition_tail_skipped"], 2)
        self.assertIsNone(akd.tail_labels("abc"))
        self.assertEqual(akd.tail_word(akd.tail_labels("क्\u200dष") or b""), "क्\u200dष")

    def test_a_broken_tail_is_refused(self) -> None:
        image = bytearray(self.compile(["हिमाल", "आकाश", "आकाशमा"]))
        offset = akd.AkdReader(bytes(image)).tail_section_offset

        def resealed(data: bytearray) -> bytes:
            struct.pack_into(">I", data, 40, zlib.crc32(bytes(data[akd.AKD_HEADER_SIZE:])) & 0xFFFFFFFF)
            return bytes(data)

        # The flag without the offset.
        flagged = bytearray(self.compile([]))
        struct.pack_into(">I", flagged, 8, struct.unpack_from(">I", flagged, 8)[0] | akd.HEADER_FLAG_RECOGNITION_TAIL)
        with self.assertRaises(ValueError):
            akd.AkdReader(bytes(flagged))
        # A word count the automaton does not hold, with the checksum made right again.
        wrong_count = bytearray(image)
        struct.pack_into(">I", wrong_count, offset, 99)
        with self.assertRaises(ValueError):
            akd.AkdReader(resealed(wrong_count)).tail_words()
        # A transition that points at itself would never end: it is refused, not followed.
        looping = bytearray(image)
        root = struct.unpack_from(">I", looping, offset + 8)[0]
        at = offset + akd.TAIL_SECTION_HEADER + 4 * root
        first = struct.unpack_from(">I", looping, at)[0]
        struct.pack_into(">I", looping, at, (first & ~akd.TAIL_TARGET_MASK) | root)
        with self.assertRaises(ValueError):
            akd.AkdReader(resealed(looping)).tail_words()


if __name__ == "__main__":
    unittest.main()
