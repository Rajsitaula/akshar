#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Accepted variants, spoken references and the manifest join."""

from __future__ import annotations

import contextlib
import io
import json
import tempfile
import unittest
from pathlib import Path
from typing import Any

import voice_manifest_join as join
import voice_normalize as vn
import voice_report
import voice_score as vs
from test_voice_score import row, score_rows

MANIFEST = Path(__file__).resolve().parents[1] / "manifests" / "akshar-realworld-v0.1.0.jsonl"


def one(ref: str, hyp: str, **meta: Any) -> dict:
    report = score_rows([row("1", ref, {"raw": hyp}, meta=meta)])
    return report["stages"]["raw"]


class VariantViewTests(unittest.TestCase):
    def test_spelling_variant_is_rescued_and_listed(self) -> None:
        stage = one("ठूलो घर छ।", "ठुलो घर छ", variants=[["ठूलो", "ठुलो"]])
        view = stage["views"][vs.VARIANT_VIEW]
        self.assertEqual(stage["profiles"]["normalized"]["wer"]["errors"], 1)
        self.assertEqual(stage["profiles"]["strict"]["wer"]["errors"], 2)
        self.assertEqual((view["wer"]["errors"], view["cer"]["errors"]), (0, 0))
        self.assertEqual(view["by_variant"], [{"reference": "ठूलो", "hypothesis": "ठुलो",
                                               "matches": 1, "word_errors_removed": 1}])

    def test_join_and_split_variants(self) -> None:
        for ref, hyp, words in (("हामी एक जना छौँ", "हामी एकजना छौँ", 4),
                                ("सबैजना आए", "सबै जना आए", 2)):
            stage = one(ref, hyp, variants=[["एक जना", "एकजना"], ["सबैजना", "सबै जना"]])
            view = stage["views"][vs.VARIANT_VIEW]
            self.assertEqual(stage["profiles"]["normalized"]["wer"]["errors"], 2)
            self.assertEqual((view["wer"]["errors"], view["word_errors_removed"]), (0, 2))
            self.assertEqual(view["wer"]["reference_units"], words)

    def test_real_errors_are_not_rescued(self) -> None:
        variants = [["ठूलो", "ठुलो"], ["एक जना", "एकजना"]]
        for hyp in ("ठूली घर", "ठुलो घ", "एकजन आयो", "एक जन आयो"):
            ref = "ठूलो घर" if "घ" in hyp else "एक जना आयो"
            stage = one(ref, hyp, variants=variants)
            view = stage["views"][vs.VARIANT_VIEW]
            self.assertGreater(view["wer"]["errors"], 0, hyp)
        # The variant counts, the other wrong word still does.
        view = one("ठूलो घर", "ठुलो बन", variants=variants)["views"][vs.VARIANT_VIEW]
        self.assertEqual(view["wer"]["errors"], 1)

    def test_variant_only_applies_at_the_aligned_word(self) -> None:
        view = one("सहर र गाउँ", "गाउँ र शहर",
                   variants=[["सहर", "शहर"]])["views"][vs.VARIANT_VIEW]
        self.assertGreater(view["wer"]["errors"], 0)

    def test_variants_of_one_utterance_do_not_leak_to_another(self) -> None:
        report = score_rows([
            row("1", "ठूलो", {"raw": "ठुलो"}, meta={"variants": [["ठूलो", "ठुलो"]]}),
            row("2", "ठूलो", {"raw": "ठुलो"})])
        self.assertEqual(report["stages"]["raw"]["views"][vs.VARIANT_VIEW]["wer"]["errors"], 1)

    def test_sets_without_metadata_are_not_applicable(self) -> None:
        stage = one("म घर", "म घर")
        self.assertTrue(all(isinstance(v, str) for v in stage["views"].values()))

    def test_headline_view_depends_on_the_dataset(self) -> None:
        item = row("1", "ठूलो", {"raw": "ठुलो"}, meta={"variants": [["ठूलो", "ठुलो"]]})
        self.assertEqual(score_rows([item])["headline_view"], "normalized")
        item["dataset"] = "akshar-realworld"
        report = score_rows([item])
        self.assertEqual(report["headline_view"], vs.VARIANT_VIEW)
        self.assertIn("## Accepted spelling variants", voice_report.markdown(report))

    def test_variants_are_part_of_the_reference_identity(self) -> None:
        plain = score_rows([row("1", "ठूलो", {"raw": "ठुलो"})])
        extra = score_rows([row("1", "ठूलो", {"raw": "ठुलो"},
                                meta={"variants": [["ठूलो", "ठुलो"]]})])
        self.assertNotEqual(plain["corpus"]["reference_sha256"],
                            extra["corpus"]["reference_sha256"])

    def test_malformed_variants_are_rejected(self) -> None:
        for bad in ([["क"]], ["क", "ख"], {"क": "ख"}):
            with self.assertRaises(vs.InputError):
                one("क", "क", variants=bad)


class SpokenViewTests(unittest.TestCase):
    def test_either_reference_may_win(self) -> None:
        rows = [row(str(i), "बिहान ७:३० बजे", {"raw": hyp},
                    meta={"ref_spoken": "बिहान साढे सात बजे"})
                for i, hyp in enumerate(("बिहान साढे सात बजे", "बिहान 7:30 बजे", "बिहान"))]
        rows.append(row("8", "हो।", {"raw": "हो"}, meta={"ref_spoken": "हो"}))
        rows.append(row("9", "म", {"raw": "म"}))
        view = score_rows(rows)["stages"]["raw"]["views"][vs.SPOKEN_VIEW]
        self.assertEqual(view["reference_used"],
                         {"text": 2, "spoken": 1, "tie_text_used": 1, "no_spoken_reference": 1})
        self.assertEqual(view["wer"]["errors"], 2)

    def test_devanagari_rendering_of_latin_words(self) -> None:
        stage = one("WiFi को पासवर्ड", "वाइफाइको पासवर्ड", ref_spoken="वाइफाइको पासवर्ड",
                    latin_tokens=["WiFi"])
        self.assertEqual(stage["views"][vs.SPOKEN_VIEW]["wer"]["errors"], 0)
        self.assertEqual(stage["profiles"]["normalized"]["wer"]["errors"], 2)
        self.assertEqual(stage["code_switching"]["recall"], 0.0)


class CombinedViewTests(unittest.TestCase):
    def stage_for(self, ident: str, hyp: str) -> dict:
        prompt = join.load_manifest(str(MANIFEST))[ident]
        joined = join.join_row({"id": ident, "stages": {"raw": hyp}}, prompt)[0]
        return score_rows([joined])["stages"]["raw"]

    def test_spoken_only_manifest_variant_is_honoured(self) -> None:
        prompt = join.load_manifest(str(MANIFEST))["rw-000443"]
        aloud = prompt["spoken"]
        self.assertIn("दस", vn.words(aloud))
        stage = self.stage_for("rw-000443", aloud.replace("दस", "दश"))
        combined = stage["views"][vs.COMBINED_VIEW]
        self.assertEqual(combined["wer"]["errors"], 0)
        self.assertEqual(combined["reference_used"]["spoken"], 1)
        self.assertIn(("दस", "दश"),
                      [(r["reference"], r["hypothesis"]) for r in combined["by_variant"]])
        # The older views keep their definitions and still count it.
        self.assertGreater(stage["views"][vs.SPOKEN_VIEW]["wer"]["errors"], 0)
        self.assertGreater(stage["views"][vs.VARIANT_VIEW]["wer"]["errors"], 0)

    def test_real_error_is_not_rescued(self) -> None:
        aloud = join.load_manifest(str(MANIFEST))["rw-000443"]["spoken"]
        stage = self.stage_for("rw-000443", aloud.replace("दस", "नौ"))
        combined = stage["views"][vs.COMBINED_VIEW]
        self.assertGreaterEqual(combined["wer"]["errors"], 1)
        self.assertEqual(combined["variant_matches"], 0)

    def test_written_wins_a_tie_and_variants_apply_to_it(self) -> None:
        meta = {"variants": [["ठूलो", "ठुलो"]], "ref_spoken": "ठूलो घर"}
        combined = one("ठूलो घर", "ठुलो घर", **meta)["views"][vs.COMBINED_VIEW]
        self.assertEqual((combined["wer"]["errors"], combined["reference_used"]["tie_text_used"]),
                         (0, 1))


class ManifestJoinTests(unittest.TestCase):
    def test_parsing(self) -> None:
        groups, problems, aloud = join.parse_variants(
            "free text; variant:ठूलो=ठुलो; variant:एक जना=एकजना|१ जना", "एक जना ठूलो।")
        self.assertEqual(groups, [["ठूलो", "ठुलो"], ["एक जना", "एकजना", "१ जना"]])
        self.assertEqual((problems, aloud), ([], []))
        for bad in ("variant:ठूलो", "variant:ठूलो=", "variant:बन=वन", "see variant:ठूलो=ठुलो"):
            self.assertEqual(len(join.parse_variants(bad, "ठूलो")[1]), 1, bad)
        self.assertEqual(join.parse_variants("variant:दस=दश", "१०", "दस")[2], ["variant:दस=दश"])

    def test_join_fills_from_the_manifest(self) -> None:
        prompts = join.load_manifest(str(MANIFEST))
        ident = next(i for i, p in prompts.items() if p.get("spoken") and p["latin_tokens"])
        with tempfile.TemporaryDirectory() as folder:
            source, target = Path(folder, "h.jsonl"), Path(folder, "j.jsonl")
            source.write_text(json.dumps({"id": ident, "stages": {"raw": "क"}}) + "\n",
                              encoding="utf-8")
            with contextlib.redirect_stdout(io.StringIO()):
                code = join.main([str(source), "--manifest", str(MANIFEST), "--out", str(target)])
            self.assertEqual(code, 0)
            joined = json.loads(target.read_text(encoding="utf-8"))
            self.assertEqual(joined["ref_raw"], prompts[ident]["text"])
            self.assertEqual(joined["meta"]["ref_spoken"], prompts[ident]["spoken"])
            self.assertEqual(joined["meta"]["latin_tokens"], prompts[ident]["latin_tokens"])
            self.assertEqual(vs.build_report([str(target)])["corpus"]["utterances"], 1)

    def test_unknown_id_and_changed_reference_are_errors(self) -> None:
        prompts = join.load_manifest(str(MANIFEST))
        with self.assertRaises(join.InputError):
            join.join_row({"id": "rw-000001", "ref_raw": "अर्कै", "stages": {}},
                          prompts["rw-000001"])

    def test_every_manifest_variant_is_usable_and_rescued(self) -> None:
        """Writing any listed alternative costs nothing in the variant view."""
        rows, expected, aloud = [], 0, 0
        for ident, prompt in join.load_manifest(str(MANIFEST)).items():
            groups, problems, spoken_only = join.parse_variants(
                prompt["notes"], prompt["text"], prompt.get("spoken") or "")
            self.assertEqual(problems, [], ident)
            aloud += len(spoken_only)
            text = f" {vn.normalize(prompt['text'])} "
            for group in groups:
                written = f" {vn.normalize(group[0])} "
                if written not in text:
                    continue
                for other in group[1:]:
                    changed = text.replace(written, f" {vn.normalize(other)} ", 1)
                    joined = join.join_row({"id": ident, "stages": {"raw": changed}}, prompt)[0]
                    rows.append(joined)
                    expected += 1
        self.assertEqual(aloud, 41)
        report = score_rows(rows)
        view = report["stages"]["raw"]["views"][vs.VARIANT_VIEW]
        self.assertEqual((view["wer"]["errors"], view["cer"]["errors"]), (0, 0))
        self.assertEqual(view["variant_matches"], expected)


if __name__ == "__main__":
    unittest.main()
