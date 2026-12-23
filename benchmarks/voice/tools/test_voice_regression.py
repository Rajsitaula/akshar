#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Regression check, baseline identity and history."""

from __future__ import annotations

import contextlib
import copy
import io
import json
import tempfile
import unittest
from pathlib import Path

import voice_regression as vr
import voice_score as vs

ROOT = Path(__file__).resolve().parents[1]
REPORT = json.loads((ROOT / "smoke" / "expected_report.json").read_text(encoding="utf-8"))
BASELINE = json.loads((ROOT / "baselines" / "smoke.json").read_text(encoding="utf-8"))
PATH = "stages.raw.profiles.normalized.wer.wer"


class RegressionTests(unittest.TestCase):
    def test_committed_baseline_passes(self) -> None:
        self.assertEqual(vr.compare(REPORT, BASELINE)[1], [])

    def test_a_summary_report_checks_like_the_full_one(self) -> None:
        summary = vs.summary_report(REPORT)
        self.assertEqual(vr.compare(summary, BASELINE), vr.compare(REPORT, BASELINE))
        self.assertEqual(vr.default_metrics(summary), vr.default_metrics(REPORT))
        self.assertEqual(vr.history_record(summary, "abc", "2026-12-24"),
                         vr.history_record(REPORT, "abc", "2026-12-24"))

    def test_worse_fails_and_better_passes(self) -> None:
        worse = copy.deepcopy(REPORT)
        worse["stages"]["raw"]["profiles"]["normalized"]["wer"]["wer"] += 0.01
        self.assertEqual(len(vr.compare(worse, BASELINE)[1]), 1)
        better = copy.deepcopy(REPORT)
        better["stages"]["raw"]["profiles"]["normalized"]["wer"]["wer"] -= 0.01
        self.assertEqual(vr.compare(better, BASELINE)[1], [])

    def test_tolerance_is_inclusive(self) -> None:
        baseline = copy.deepcopy(BASELINE)
        baseline["metrics"][PATH]["tolerance"] = 0.01
        worse = copy.deepcopy(REPORT)
        worse["stages"]["raw"]["profiles"]["normalized"]["wer"]["wer"] += 0.01
        self.assertEqual(vr.compare(worse, baseline)[1], [])

    def test_changed_scoring_or_set_is_incomparable(self) -> None:
        for section, key in (("scorer", "normalization_fingerprint"),
                             ("corpus", "reference_sha256"), ("corpus", "utterances")):
            changed = copy.deepcopy(REPORT)
            changed[section][key] = 1
            with self.assertRaises(vr.Incomparable):
                vr.compare(changed, BASELINE)

    def test_a_pinned_metric_that_disappears_is_an_error(self) -> None:
        changed = copy.deepcopy(REPORT)
        changed["stages"]["raw"]["proper_nouns"] = "NOT_MEASURED"
        with self.assertRaises(vr.Incomparable):
            vr.compare(changed, BASELINE)

    def test_default_tolerance_follows_the_interval(self) -> None:
        rule = vr.default_metrics(REPORT)[PATH]
        ci = REPORT["stages"]["raw"]["profiles"]["normalized"]["wer"]["ci95"]
        self.assertAlmostEqual(rule["tolerance"], (ci["high"] - ci["low"]) / 8, places=3)

    def test_history_is_written_only_on_request(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            history = Path(folder, "h.jsonl")
            args = ["check", str(ROOT / "smoke" / "expected_report.json"), "--baseline",
                    str(ROOT / "baselines" / "smoke.json")]
            self.run_history(args, history)

    def run_history(self, args: list, history: Path) -> None:
        with contextlib.redirect_stdout(io.StringIO()), \
                contextlib.redirect_stderr(io.StringIO()):
                self.assertEqual(vr.main(args), 0)
                self.assertFalse(history.exists())
                self.assertEqual(vr.main(args + ["--append-history", str(history)]), 2)
                self.assertEqual(vr.main(args + ["--append-history", str(history),
                                                 "--commit", "abc", "--date", "2026-12-23"]), 0)
                record = json.loads(history.read_text(encoding="utf-8"))
                self.assertEqual(record["model_sha256"], "NOT_MEASURED")
                self.assertEqual(record["dataset_version"], "smoke-1")


if __name__ == "__main__":
    unittest.main()
