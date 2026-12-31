#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
# http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""Unit tests for the Akshar Kotlin engine benchmark harness."""

from __future__ import annotations

import gzip
import json
import pathlib
import sys
import tempfile
import unittest

THIS_DIR = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(THIS_DIR))

import compare_builds as cmp_mod  # noqa: E402
import generate_workloads as wl_mod  # noqa: E402
import run_baseline as runner_mod  # noqa: E402
import system_guard as guard_mod  # noqa: E402


class TestSystemGuard(unittest.TestCase):
    def test_healthy_snapshot_passes(self) -> None:
        snap = {
            "loadavg": {"load1": 0.15, "load5": 0.20, "load15": 0.18},
            "cpu_busy_pct": 2.5,
            "cpu_temp_c": 48.0,
            "cpufreq": {"available": True, "ceiling_throttled": False, "scaling_max_khz": 2400000, "cpuinfo_max_khz": 2400000},
            "vcgencmd": {"available": True, "currently_throttled": False, "raw": "0x0"},
        }
        ok, reasons = guard_mod.evaluate_health(snap)
        self.assertTrue(ok)
        self.assertEqual(reasons, [])

    def test_loaded_or_hot_or_throttled_refused(self) -> None:
        snap = {
            "loadavg": {"load1": 2.40, "load5": 1.80, "load15": 1.10},
            "cpu_busy_pct": 42.0,
            "cpu_temp_c": 81.2,
            "cpufreq": {"available": True, "ceiling_throttled": True, "scaling_max_khz": 1800000, "cpuinfo_max_khz": 2400000},
            "vcgencmd": {"available": True, "currently_throttled": True, "raw": "0x50005"},
        }
        ok, reasons = guard_mod.evaluate_health(snap)
        self.assertFalse(ok)
        self.assertEqual(len(reasons), 5)


class TestCompareBuilds(unittest.TestCase):
    def test_delta_and_ci(self) -> None:
        before = [100.0, 102.0, 98.0, 101.0, 99.0]
        after = [50.0, 51.0, 49.0, 50.5, 49.5]
        res = cmp_mod.delta_pct(before, after)
        self.assertAlmostEqual(res["delta_pct"], -50.0, places=2)
        self.assertAlmostEqual(res["speedup"], 2.0, places=2)
        self.assertIsNotNone(res["ci95_low_pct"])
        self.assertIsNotNone(res["ci95_high_pct"])

    def test_accuracy_far_smart_phrase_and_privacy(self) -> None:
        workload = [
            {
                "id": "e1",
                "op": "romanized_suggest",
                "op_class": "romanized_typing",
                "composing": "namaste",
                "eval": {"track": "romanized_word", "expected": "नमस्ते", "acceptable_alternatives": []},
            },
            {
                "id": "e2",
                "op": "devanagari_autocorrect",
                "op_class": "spelling_faults",
                "composing": "स्याङ्जा",
                "eval": {
                    "track": "spelling_protected",
                    "input_text": "स्याङ्जा",
                    "expected": "स्याङ्जा",
                    "must_not_autocorrect": True,
                },
            },
            {
                "id": "e3",
                "op": "devanagari_autocorrect",
                "op_class": "spelling_faults",
                "composing": "ताप्लेजुङ",
                "eval": {
                    "track": "spelling_protected",
                    "input_text": "ताप्लेजुङ",
                    "expected": "ताप्लेजुङ",
                    "must_not_autocorrect": True,
                },
            },
            {
                "id": "e4",
                "op": "smart_phrase_match",
                "op_class": "smart_phrase",
                "composing": "ias",
                "eval": {"track": "smart_phrase", "expected": "मलाई आज सञ्चो छैन ।", "must_match": True},
            },
            {
                "id": "e5",
                "op": "romanized_suggest",
                "op_class": "personal_words",
                "composing": "addr",
                "eval": {"track": "private_isolation", "forbidden_candidates": ["ललितपुर, नेपाल"]},
            },
        ]
        parity = [
            {"id": "e1", "op": "romanized_suggest", "op_class": "romanized_typing", "candidates": [{"text": "नमस्ते"}], "auto_commit": "नमस्ते"},
            {"id": "e2", "op": "devanagari_autocorrect", "op_class": "spelling_faults", "candidates": [{"text": "स्याङ्जा"}], "auto_commit": None},
            {"id": "e3", "op": "devanagari_autocorrect", "op_class": "spelling_faults", "candidates": [{"text": "ताप्लेजुंग"}], "auto_commit": "ताप्लेजुंग"},
            {"id": "e4", "op": "smart_phrase_match", "op_class": "smart_phrase", "candidates": [{"text": "मलाई आज सञ्चो छैन ।"}]},
            {"id": "e5", "op": "romanized_suggest", "op_class": "personal_words", "candidates": [{"text": "अड्ड्र"}]},
        ]
        acc = cmp_mod.score_accuracy(workload, parity)
        self.assertEqual(acc["tracks"]["romanized_word"]["top1"], 1.0)
        self.assertEqual(acc["false_autocorrection"]["false_corrections"], 1)
        self.assertEqual(acc["false_autocorrection"]["far"], 0.5)
        self.assertEqual(acc["smart_phrase"]["accuracy"], 1.0)
        self.assertTrue(acc["private_isolation"]["pass"])

    def test_line_by_line_parity_exact_and_diff_plus_gzip(self) -> None:
        wl = {
            "s1": {"id": "s1", "composing": "namaste", "prev_word": "आज"},
            "s2": {"id": "s2", "composing": "pani", "prev_word": "म"},
        }
        before = [
            {"id": "s1", "op": "romanized_suggest", "op_class": "romanized_typing", "candidates": [{"text": "नमस्ते", "is_auto_commit": True, "is_verbatim": False}], "auto_commit": "नमस्ते"},
            {"id": "s2", "op": "romanized_suggest", "op_class": "romanized_typing", "candidates": [{"text": "पनि", "is_auto_commit": True, "is_verbatim": False}, {"text": "पानी", "is_auto_commit": False, "is_verbatim": False}], "auto_commit": "पनि"},
        ]
        same = cmp_mod.compare_parity(before, before, wl)
        self.assertTrue(same["exact_parity"])
        self.assertEqual(same["diff_count"], 0)

        changed = [
            before[0],
            {"id": "s2", "op": "romanized_suggest", "op_class": "romanized_typing", "candidates": [{"text": "पानी", "is_auto_commit": True, "is_verbatim": False}, {"text": "पनि", "is_auto_commit": False, "is_verbatim": False}], "auto_commit": "पानी"},
        ]
        diff = cmp_mod.compare_parity(before, changed, wl)
        self.assertFalse(diff["exact_parity"])
        self.assertEqual(diff["diff_count"], 1)
        self.assertEqual(diff["first_differences"][0]["id"], "s2")

        with tempfile.TemporaryDirectory() as td:
            gz_path = pathlib.Path(td) / "parity.jsonl.gz"
            with gzip.open(gz_path, "wt", encoding="utf-8") as fh:
                for rec in before:
                    fh.write(json.dumps(rec, ensure_ascii=False) + "\n")
            loaded = cmp_mod.read_jsonl(gz_path)
            self.assertEqual(len(loaded), 2)
            self.assertEqual(loaded[0]["id"], "s1")

    def test_cli_compare_dirs_parity_gate_and_provisional_refusal(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = pathlib.Path(td)
            wl_path = root / "wl.jsonl"
            wl_path.write_text(
                json.dumps({"id": "s1", "op": "romanized_suggest", "op_class": "romanized_typing", "composing": "namaste"}) + "\n",
                encoding="utf-8",
            )
            bdir = root / "before"
            adir = root / "after"
            bdir.mkdir()
            adir.mkdir()
            m_before = {"op_class": "romanized_typing", "count": 10, "p50_us": 100.0, "p95_us": 200.0, "p99_us": 300.0, "mean_us": 120.0, "throughput_ops_sec": 8000.0, "total_cpu_ms": 1.0, "alloc_measured": True, "alloc_bytes_per_op": 1000.0}
            m_after = dict(m_before, p50_us=60.0, p95_us=120.0, alloc_bytes_per_op=500.0)
            (bdir / "metrics_c2-warm.jsonl").write_text(json.dumps(m_before) + "\n", encoding="utf-8")
            (adir / "metrics_c2-warm.jsonl").write_text(json.dumps(m_after) + "\n", encoding="utf-8")
            p_same = {"id": "s1", "op": "romanized_suggest", "op_class": "romanized_typing", "candidates": [{"text": "नमस्ते", "is_auto_commit": True, "is_verbatim": False}], "auto_commit": "नमस्ते"}
            p_diff = {"id": "s1", "op": "romanized_suggest", "op_class": "romanized_typing", "candidates": [{"text": "नमस्कार", "is_auto_commit": True, "is_verbatim": False}], "auto_commit": "नमस्कार"}
            with gzip.open(bdir / "parity_baseline.jsonl.gz", "wt", encoding="utf-8") as fh:
                fh.write(json.dumps(p_same, ensure_ascii=False) + "\n")
            with gzip.open(adir / "parity_baseline.jsonl.gz", "wt", encoding="utf-8") as fh:
                fh.write(json.dumps(p_same, ensure_ascii=False) + "\n")
            (bdir / "baseline_summary.json").write_text(
                json.dumps({"meta": {"git_sha": "aaa", "provisional": True, "provisional_reasons": ["load high"]}}),
                encoding="utf-8",
            )
            (adir / "baseline_summary.json").write_text(
                json.dumps({"meta": {"git_sha": "bbb", "provisional": False, "provisional_reasons": []}}),
                encoding="utf-8",
            )
            # Refuses provisional without --allow-provisional
            rc_refused = cmp_mod.main(["compare-dirs", "--workload", str(wl_path), "--before-dir", str(bdir), "--after-dir", str(adir), "--markdown-out", str(root / "out.md")])
            self.assertEqual(rc_refused, 3)
            # Passes with --allow-provisional and --fail-on-parity-diff when parity matches
            rc_ok = cmp_mod.main(["compare-dirs", "--workload", str(wl_path), "--before-dir", str(bdir), "--after-dir", str(adir), "--allow-provisional", "--fail-on-parity-diff", "--markdown-out", str(root / "out.md")])
            self.assertEqual(rc_ok, 0)
            # Fails with exit 1 when candidate changes
            with gzip.open(adir / "parity_baseline.jsonl.gz", "wt", encoding="utf-8") as fh:
                fh.write(json.dumps(p_diff, ensure_ascii=False) + "\n")
            rc_diff = cmp_mod.main(["compare-dirs", "--workload", str(wl_path), "--before-dir", str(bdir), "--after-dir", str(adir), "--allow-provisional", "--fail-on-parity-diff", "--markdown-out", str(root / "out2.md")])
            self.assertEqual(rc_diff, 1)

            # Direct compare-files mode works on plain/gzipped files and catches parity diff
            rc_files_ok = cmp_mod.main([
                "compare-files",
                "--workload", str(wl_path),
                "--before-metrics", str(bdir / "metrics_c2-warm.jsonl"),
                "--after-metrics", str(adir / "metrics_c2-warm.jsonl"),
                "--before-parity", str(bdir / "parity_baseline.jsonl.gz"),
                "--after-parity", str(bdir / "parity_baseline.jsonl.gz"),
                "--fail-on-parity-diff",
                "--markdown-out", str(root / "files_ok.md"),
            ])
            self.assertEqual(rc_files_ok, 0)
            rc_files_diff = cmp_mod.main([
                "compare-files",
                "--workload", str(wl_path),
                "--before-metrics", str(bdir / "metrics_c2-warm.jsonl"),
                "--after-metrics", str(adir / "metrics_c2-warm.jsonl"),
                "--before-parity", str(bdir / "parity_baseline.jsonl.gz"),
                "--after-parity", str(adir / "parity_baseline.jsonl.gz"),
                "--fail-on-parity-diff",
                "--markdown-out", str(root / "files_diff.md"),
            ])
            self.assertEqual(rc_files_diff, 1)


class TestGcLogParserAndWorkloadManifest(unittest.TestCase):
    def test_gc_log_parser_windows_and_excludes_system_gc(self) -> None:
        sample = (
            "[0.500s][info][gc] GC(0) Pause Full (System.gc()) 18M->10M(64M) 45.000ms\n"
            "[1.234s][info][gc] GC(1) Pause Young (Normal) (G1 Evacuation Pause) 24M->8M(64M) 4.210ms\n"
            "[5.678s][info][gc] GC(2) Pause Young (Concurrent Start) 30M->12M(64M) 6.500ms\n"
            "[9.012s][info][gc] GC(3) Pause Full (Allocation Failure) 58M->14M(64M) 21.300ms\n"
            "[12.500s][info][gc] GC(4) Pause Young (Normal) 24M->8M(64M) 3.000ms\n"
        )
        with tempfile.TemporaryDirectory() as td:
            p = pathlib.Path(td) / "gc.log"
            p.write_text(sample, encoding="utf-8")
            parsed = runner_mod.parse_gc_pause_log(p, duration_s=10.0, uptime_start_s=1.0, uptime_end_s=11.0)
        self.assertEqual(parsed["pause_count"], 3)
        self.assertEqual(parsed["full_gc_count"], 1)
        self.assertAlmostEqual(parsed["max_ms"], 21.3, places=2)
        self.assertAlmostEqual(parsed["total_pause_ms"], 32.01, places=2)

    def test_workload_manifest_reproducible_and_disjoint(self) -> None:
        manifest_path = THIS_DIR / "workloads/MANIFEST.json"
        self.assertTrue(manifest_path.is_file())
        with tempfile.TemporaryDirectory() as td:
            out_dir = pathlib.Path(td)
            rc = wl_mod.main([
                "--repo-root", str(THIS_DIR.parents[1]),
                "--out-dir", str(out_dir),
                "--verify-manifest", str(manifest_path),
            ])
            self.assertEqual(rc, 0)
            wu = wl_mod.read_jsonl(out_dir / "warmup.jsonl")
            full = wl_mod.read_jsonl(out_dir / "measured_full.jsonl")
            ho = wl_mod.read_jsonl(out_dir / "heldout_final.jsonl")
            wu_ids = {e["id"] for e in wu}
            full_ids = {e["id"] for e in full}
            ho_ids = {e["id"] for e in ho}
            self.assertFalse(wu_ids & full_ids)
            self.assertFalse(wu_ids & ho_ids)
            self.assertFalse(full_ids & ho_ids)


if __name__ == "__main__":
    unittest.main()
