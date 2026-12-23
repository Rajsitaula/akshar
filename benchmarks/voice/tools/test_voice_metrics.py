#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Alignment and metric definitions, with hand-computed Nepali cases."""

from __future__ import annotations

import random
import sys
import unittest
from pathlib import Path

import voice_metrics as vm
import voice_normalize as vn

sys.path.append(str(Path(__file__).resolve().parents[2] / "tools"))
import metrics as repo_metrics  # noqa: E402  (benchmarks/tools/metrics.py)

# (reference, hypothesis, substitutions, insertions, deletions), computed by hand.
CASES = (
    ("म घर जान्छु", "म घर जान्छु", 0, 0, 0),
    ("म घर जान्छु", "म घर जान्छ", 1, 0, 0),
    ("म घर जान्छु", "घर जान्छु", 0, 0, 1),
    ("म घर जान्छु", "म घर घर जान्छु", 0, 1, 0),
    ("म घर जान्छु", "", 0, 0, 3),
    ("धन्यवाद", "धन्य वाद", 1, 1, 0),
    ("सबैजना सँगै जाऔँला", "सबैजनासँगै जाऔँला", 1, 0, 1),
    ("आज मौसम राम्रो छ", "आज मोसम राम्रो थियो", 2, 0, 0),
    ("तिमी कहाँ छौ", "तिमी कहा छौ नि", 1, 1, 0),
    ("हामी पोखरा जान्छौँ", "पोखरा जान्छौँ अब", 0, 1, 1),
    ("नेपाल सुन्दर देश हो", "नेपाली सुन्दर देस", 2, 0, 1),
    ("क ख ग घ", "घ ग ख क", 4, 0, 0),
    ("मलाई पानी देऊ", "पानी", 0, 0, 2),
    ("ढोका बन्द गर", "अब ढोका बन्द गर है", 0, 2, 0),
)


class AlignmentTests(unittest.TestCase):
    def test_hand_computed_cases(self) -> None:
        self.assertGreaterEqual(len(CASES), 12)
        for ref, hyp, sub, ins, delete in CASES:
            counts = vm.count_ops(vm.align(ref.split(), hyp.split()), len(ref.split()))
            self.assertEqual((counts.sub, counts.ins, counts.delete), (sub, ins, delete),
                             f"{ref} / {hyp}")

    def test_agrees_with_the_repository_metrics(self) -> None:
        rng = random.Random(7)
        vocabulary = ["म", "घर", "घ", "र", "जान्छु", "छ", "गर्\u200dयो", "गर्यो"]
        pairs = [(vn.normalize(r), vn.normalize(h)) for r, h, *_ in CASES]
        for _ in range(300):
            pairs.append((" ".join(rng.choices(vocabulary, k=rng.randint(1, 8))),
                          " ".join(rng.choices(vocabulary, k=rng.randint(0, 8)))))
        for ref, hyp in pairs:
            ours = vm.count_ops(vm.align(ref.split(), hyp.split()), len(ref.split()))
            self.assertEqual(ours.errors / ours.ref, repo_metrics.word_error_rate(ref, hyp))

    def test_banded_alignment_equals_the_full_table(self) -> None:
        rng = random.Random(11)
        for _ in range(200):
            ref = rng.choices("कखगघ", k=rng.randint(0, 60))
            hyp = rng.choices("कखगघ", k=rng.randint(0, 60))
            distance, back = vm._fill(ref, hyp, False, 1000)
            ops = vm.align(ref, hyp)
            self.assertEqual(sum(o.kind != "ok" for o in ops), distance)
            i, j = len(ref), len(hyp)
            for op in reversed(ops):
                kind, n, m = back[i][j]
                self.assertEqual((op.kind, op.n, op.m), (kind, n, m))
                i, j = i - n, j - m

    def test_ties_prefer_substitution_then_deletion(self) -> None:
        self.assertEqual([o.kind for o in vm.align(["क", "ख"], ["ग"])], ["del", "sub"])
        self.assertEqual([o.kind for o in vm.align(["क"], ["ग", "घ"])], ["ins", "sub"])

    def test_boundary_alignment_joins_and_splits_for_free(self) -> None:
        join = vm.align(["सबैजना", "सँगै"], ["सबैजनासँगै"], boundaries=True)
        self.assertEqual([(o.kind, o.n, o.m) for o in join], [("join", 2, 1)])
        split = vm.align(["धन्यवाद"], ["धन्य", "वाद"], boundaries=True)
        self.assertEqual([(o.kind, o.n, o.m) for o in split], [("split", 1, 2)])
        wrong = vm.align(["सबैजना", "सँगै"], ["सबैजनासंगै"], boundaries=True)
        self.assertNotIn("join", [o.kind for o in wrong])


class ComponentTests(unittest.TestCase):
    def test_near_miss_categories(self) -> None:
        for ref, hyp, name in (
            ("गर्\u200dयो", "गर्यो", "zero_width_only"),
            ("भोलि", "भोली", "hrasva_dirgha_only"),
            ("कहाँ", "कहा", "nasal_sign_only"),
            ("सङ्घ", "संघ", "nasal_sign_only"),
            ("विद्या", "विदया", "halant_conjunct_only"),
            ("उसको", "उसका", "matra_only"),
            ("घरमा", "घर", "suffix_marker_only"),
            ("घर", "बाटो", "other"),
        ):
            self.assertEqual(vm.near_miss(ref, hyp), name, f"{ref} {hyp}")

    def test_unicode_differences(self) -> None:
        for a, b, reason in (("\u0929", "\u0928\u093c", "nfc_only"),
                             ("गर्\u200dयो", "गर्यो", "zero_width_only"),
                             ("कां", "क\u0902ा", "mark_order")):
            self.assertEqual(vm.code_point_key(a), vm.code_point_key(b))
            self.assertEqual(vm.unicode_difference(a, b), reason)

    def test_hallucinated_repeats_ignore_reference_reduplication(self) -> None:
        ref = "बिस्तारै बिस्तारै आऊ".split()
        self.assertEqual(vm.hallucinated_repeats(ref, ref), [])
        self.assertEqual(vm.hallucinated_repeats(["आऊ"], ["आऊ", "आऊ", "आऊ"]), ["आऊ", "आऊ"])
        self.assertEqual(vm.hallucinated_repeats(["म", "आएँ"], "म आएँ म आएँ".split()),
                         ["म आएँ"])

    def test_punctuation_is_scored_apart_from_words(self) -> None:
        totals = {m: vm.MarkCount() for m in vn.PUNCT_MARKS}
        vm.punctuation_counts("हो, तर किन? आऊ।", "अनि, हो तर किन? आउ।", totals)
        self.assertEqual((totals[","].tp, totals[","].fp, totals[","].fn), (0, 1, 1))
        self.assertEqual(totals["?"].scores()["f1"], 1.0)
        self.assertEqual(totals["।"].scores()["recall"], 1.0)
        self.assertEqual(vm.doubled_punctuation("आऊ। ? अनि,, हो।"), 2)

    def test_proper_noun_may_carry_a_case_marker(self) -> None:
        self.assertEqual(vm.phrase_count(["भक्तपुर"], "हामी भक्तपुरको बाटो".split()), 1)
        self.assertEqual(vm.phrase_count(["भक्तपुर"], "हामी भक्त पुर".split()), 0)

    def test_bootstrap_is_reproducible_and_clustered(self) -> None:
        pairs = [(1, 4), (0, 4), (2, 4), (3, 4)]
        keys = ["a", "b", "c", "d"]
        first = vm.bootstrap_ci(pairs, keys)
        self.assertEqual(first, vm.bootstrap_ci(pairs, keys))
        self.assertLessEqual(first["low"], 6 / 16)
        self.assertGreaterEqual(first["high"], 6 / 16)
        self.assertIsNone(vm.bootstrap_ci(pairs, ["a"] * 4))


if __name__ == "__main__":
    unittest.main()
