#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""End-to-end scoring, honesty safeguards and the committed smoke report."""

from __future__ import annotations

import contextlib
import io
import json
import tempfile
import unittest
from pathlib import Path
from typing import Any, List

import voice_metrics
import voice_report
import voice_score as vs

SMOKE = Path(__file__).resolve().parents[1] / "smoke"


def row(ident: str, ref: str, stages: dict, **extra: Any) -> dict:
    return {"schema": vs.HYP_SCHEMA, "dataset": "t", "split": "dev", "id": ident,
            "ref_raw": ref, "stages": stages, **extra}


def score_rows(rows: List[dict], lexicon: str = "") -> dict:
    with tempfile.TemporaryDirectory() as folder:
        path = Path(folder, "h.jsonl")
        path.write_text("".join(json.dumps(r, ensure_ascii=False) + "\n" for r in rows),
                        encoding="utf-8")
        words = None
        if lexicon:
            words = str(Path(folder, "lex.txt"))
            Path(words).write_text(lexicon, encoding="utf-8")
        return vs.build_report([str(path)], lexicon_path=words)


def smoke_report() -> dict:
    return vs.build_report([str(SMOKE / "fixtures.hyp.jsonl")], [str(SMOKE / "run_info.json")],
                           str(SMOKE / "lexicon.txt"))


class PerfectHypothesisTests(unittest.TestCase):
    """A hypothesis equal to the reference must score zero error in every metric."""

    def test_reference_as_hypothesis(self) -> None:
        refs = [json.loads(line)["ref_raw"] for line in
                (SMOKE / "fixtures.hyp.jsonl").read_text(encoding="utf-8").splitlines()]
        refs.append("गर्\u200dयो (FTIR)मार्फत १,५०० रु. “हो” बिस्तारै बिस्तारै।")
        rows = [row(str(i), ref, {s: ref for s in vs.STAGES},
                    meta={"proper_nouns": [ref.split()[0]], "latin_tokens": []})
                for i, ref in enumerate(refs)]
        lexicon = "".join(w + "\n" for ref in refs for w in vs.vn.words(ref))
        report = score_rows(rows, lexicon)
        for name, stage in report["stages"].items():
            for profile, block in stage["profiles"].items():
                self.assertEqual((block["wer"]["errors"], block["cer"]["errors"]), (0, 0),
                                 (name, profile))
                self.assertEqual(block["sentence_exact"]["rate"], 1.0)
            boundary = stage["word_boundaries"]
            self.assertEqual(boundary["word_boundary_accuracy"], 1.0)
            self.assertEqual(boundary["wer_points_due_to_boundaries"], 0)
            self.assertEqual(boundary["join_events"] + boundary["split_events"], 0)
            self.assertEqual(stage["unicode"]["unicode_accuracy"], 1.0)
            self.assertEqual(stage["spelling"]["substitutions"], 0)
            self.assertEqual(stage["spelling"]["word_list"]["non_word_rate"], 0)
            self.assertEqual(stage["capture"]["first_word"]["capture_rate"], 1.0)
            self.assertEqual(stage["capture"]["last_word"]["capture_rate"], 1.0)
            self.assertEqual(stage["repetition"]["count"], 0)
            self.assertEqual(stage["proper_nouns"]["recall"], 1.0)
            if name in vs.PUNCT_STAGES:
                marks = stage["punctuation"]["all_marks"]
                self.assertEqual((marks["fp"], marks["fn"]), (0, 0))
        for step in report["contributions"]:
            for block in step["profiles"].values():
                self.assertEqual((block["net_error_change"], block["harmful_edits"]), (0, []))


class SafeguardTests(unittest.TestCase):
    def test_empty_hypothesis_is_all_deletions(self) -> None:
        report = score_rows([row("1", "म घर जान्छु", {"raw": ""})])
        wer = report["stages"]["raw"]["profiles"]["normalized"]["wer"]
        self.assertEqual((wer["deletions"], wer["wer"]), (3, 1.0))

    def test_missing_reference_is_excluded_and_counted(self) -> None:
        report = score_rows([row("1", "म", {"raw": "म"}), row("2", "।", {"raw": "म"})])
        self.assertEqual(report["corpus"]["excluded"], {"reference_empty": 1})
        self.assertEqual(report["corpus"]["utterances"], 1)

    def test_missing_stage_is_counted(self) -> None:
        report = score_rows([row("1", "म", {"raw": "म", "punct": "म।"}),
                             row("2", "घर", {"raw": "घर"})])
        self.assertEqual(report["stages"]["punct"]["missing"], 1)

    def test_bad_input_is_an_error_not_a_skip(self) -> None:
        for bad in (row("1", "म", {"rew": "म"}), row("1", "म", {"raw": None}),
                    {**row("1", "म", {"raw": "म"}), "schema": "other"}):
            with self.assertRaises(vs.InputError):
                score_rows([bad])

    def test_no_option_drops_utterances(self) -> None:
        with self.assertRaises(SystemExit), contextlib.redirect_stderr(io.StringIO()):
            vs.main(["score", "x.jsonl", "--max-wer", "0.5"])

    def test_reference_hash_changes_when_an_utterance_is_dropped(self) -> None:
        rows = [row("1", "म", {"raw": "म"}), row("2", "घर", {"raw": "बाटो"})]
        self.assertNotEqual(score_rows(rows)["corpus"]["reference_sha256"],
                            score_rows(rows[:1])["corpus"]["reference_sha256"])
        self.assertEqual(score_rows(rows)["corpus"]["reference_sha256"],
                         score_rows(rows[::-1])["corpus"]["reference_sha256"])


class MetadataTests(unittest.TestCase):
    def test_absent_data_is_not_measured(self) -> None:
        report = score_rows([row("1", "म घर", {"raw": "म घर"})])
        stage = report["stages"]["raw"]
        self.assertEqual(stage["proper_nouns"], vs.NOT_MEASURED)
        self.assertEqual(stage["code_switching"], vs.NOT_MEASURED)
        self.assertEqual(stage["spelling"]["word_list"], vs.NOT_MEASURED)
        self.assertEqual(stage["breakdowns"]["speaker"], vs.NOT_MEASURED)
        self.assertEqual(report["corpus"]["speakers"], vs.NOT_MEASURED)
        self.assertEqual(report["timing"]["offline_compute_ms"], vs.NOT_MEASURED)
        self.assertIn("NOT_MEASURED", report["grammatical_correctness"])

    def test_zero_timing_is_not_a_measurement(self) -> None:
        zero = {"features_ms": 0.0, "decode_ms": 0.0, "post_ms": 0.0, "live_total_ms": 0.0}
        report = score_rows([row("1", "म", {"raw": "म"}, timing=zero, audio_sec=1.0)])
        self.assertEqual(report["timing"]["live_total_compute_ms"], vs.NOT_MEASURED)

    def test_code_switch_in_devanagari_is_reported(self) -> None:
        report = score_rows([row("1", "मेरो WiFi छ", {"raw": "मेरो वाइफाइ छ"},
                                 meta={"latin_tokens": ["WiFi"]})])
        code = report["stages"]["raw"]["code_switching"]
        self.assertEqual((code["recall"], code["devanagari_word_at_that_position"]), (0.0, 1))

    def test_contribution_reports_harm_and_fix(self) -> None:
        report = score_rows([row("1", "म आएँ नि", {"raw": "म आए नि", "grammar": "म आएँ न"})])
        step = report["contributions"][0]["profiles"]["normalized"]
        self.assertEqual(step["harmful_edits"][0]["correct_before"], "नि")
        self.assertEqual(step["fixes"][0]["correct_after"], "आएँ")
        self.assertEqual(step["utterances"]["unchanged"], 1)


class ClusterTests(unittest.TestCase):
    """Recordings of one sentence are resampled together, whatever the ids look like."""

    @staticmethod
    def rows(with_sentence: bool) -> List[dict]:
        out = []
        for sentence in range(6):
            for take in range(2):
                wrong = sentence % 3
                hyp = " ".join(["क"] * (4 - wrong) + ["ख"] * wrong)
                meta = {"sentence_id": sentence} if with_sentence else {}
                out.append(row(f"{sentence}:{take}", "क क क क", {"raw": hyp}, meta=meta))
        return out

    def test_sentence_id_groups_recordings_with_distinct_ids(self) -> None:
        grouped = score_rows(self.rows(True))
        single = score_rows(self.rows(False))
        self.assertEqual(grouped["corpus"]["utterances"], 12)
        self.assertEqual(grouped["corpus"]["distinct_prompts"], 6)
        self.assertEqual(grouped["corpus"]["utterances_sharing_a_prompt_id"], 12)
        self.assertEqual(single["corpus"]["distinct_prompts"], 12)
        self.assertEqual(single["corpus"]["utterances_sharing_a_prompt_id"], 0)

        def wer(report: dict) -> dict:
            return report["stages"]["raw"]["profiles"]["normalized"]["wer"]

        self.assertEqual(wer(grouped)["wer"], wer(single)["wer"])
        self.assertEqual(wer(grouped)["errors"], 12)
        pairs = [(float(i % 3), 4) for i in range(6) for _ in range(2)]
        self.assertEqual(wer(grouped)["ci95"],
                         vm_ci(pairs, [str(i) for i in range(6) for _ in range(2)]))
        self.assertEqual(wer(single)["ci95"], vm_ci(pairs, [str(i) for i in range(12)]))
        self.assertNotEqual(wer(grouped)["ci95"], wer(single)["ci95"])
        self.assertEqual(grouped["corpus"]["reference_sha256"],
                         single["corpus"]["reference_sha256"])


def vm_ci(pairs: List[tuple], keys: List[str]) -> dict:
    interval = voice_metrics.bootstrap_ci(pairs, keys)
    return {name: round(value, 6) for name, value in interval.items()}


class ReportTests(unittest.TestCase):
    maxDiff = None

    def test_smoke_report_matches_the_committed_one(self) -> None:
        report = smoke_report()
        expected = (SMOKE / "expected_report.json").read_text(encoding="utf-8")
        self.assertEqual(vs.dump_json(report), expected)
        self.assertEqual(voice_report.markdown(report),
                         (SMOKE / "expected_report.md").read_text(encoding="utf-8"))

    def test_summary_keeps_every_number_and_drops_only_example_lists(self) -> None:
        report = smoke_report()
        summary = vs.summary_report(report)
        self.assertEqual(summary["omitted_lists"], list(vs.SUMMARY_OMITS))

        def numbers(node: Any, path: str = "") -> dict:
            if isinstance(node, dict):
                found: dict = {}
                for key, value in node.items():
                    if not (key in vs.SUMMARY_OMITS and isinstance(value, list)):
                        found.update(numbers(value, f"{path}.{key}"))
                return found
            if isinstance(node, list):
                found = {}
                for index, value in enumerate(node):
                    found.update(numbers(value, f"{path}[{index}]"))
                return found
            return {path: node}

        kept = numbers(summary)
        del kept[".omitted_lists[0]"], kept[".omitted_lists[1]"]
        del kept[".omitted_lists[2]"], kept[".omitted_lists[3]"]
        self.assertEqual(kept, numbers(report))
        self.assertNotIn("failures", summary["stages"]["raw"]["capture"]["first_word"])
        self.assertIn("failures", report["stages"]["raw"]["capture"]["first_word"])
        self.assertLess(len(vs.dump_json(summary)), len(vs.dump_json(report)))
        self.assertEqual(voice_report.comparison([summary, None, None]),
                         voice_report.comparison([report, None, None]))

    def test_comparison_never_invents_numbers(self) -> None:
        text = voice_report.comparison([None, smoke_report(), None])
        self.assertIn("| Sample count | NO_DATA (n=0) | 28 | NO_DATA (n=0) |", text)
        self.assertIn("| Raw model WER |", text)

    def test_comparison_rejects_mixed_rules(self) -> None:
        other = smoke_report()
        other["scorer"]["normalization_fingerprint"] = "x"
        with self.assertRaises(ValueError):
            voice_report.comparison([smoke_report(), other, None])


if __name__ == "__main__":
    unittest.main()
