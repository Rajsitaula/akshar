#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""Reproducible evaluation runner for the Akshar (अक्षर) Nepali benchmark suite.

Scores any engine's JSONL prediction file against the manifest-verified datasets
under ``benchmarks/datasets/`` and produces deterministic JSON or Markdown
reports. Hardware, memory, battery, dictionary-size, and cold-start fields not
explicitly provided via ``--device-info`` are strictly emitted as
``NOT_MEASURED`` and never fabricated.
"""

from __future__ import annotations

import argparse
import json
import sys
from collections import defaultdict
from pathlib import Path
from typing import Any, Dict, List, Mapping, Optional, Sequence, Tuple

try:
    from . import check_leakage, metrics
except ImportError:
    _TOOLS_DIR = str(Path(__file__).resolve().parent)
    if _TOOLS_DIR not in sys.path:
        sys.path.insert(0, _TOOLS_DIR)
    import check_leakage  # type: ignore[no-redef]
    import metrics  # type: ignore[no-redef]

NOT_MEASURED = "NOT_MEASURED"
DEFAULT_DATASETS_DIR = Path(__file__).resolve().parent.parent / "datasets"

DEVICE_METADATA_FIELDS = (
    "engine_name",
    "engine_version",
    "git_commit_sha",
    "dictionary_sha256",
    "network_mode",
    "input_mode",
    "device_model",
    "os_version",
    "keyboard_package",
    "personalization_state",
    "measured_at_utc",
)

HARDWARE_METRIC_FIELDS = (
    "memory_rss_mb",
    "memory_pss_mb",
    "battery_mah_per_5k_keys",
    "dictionary_size_bytes",
    "cold_start_p50_ms",
    "cold_start_p95_ms",
    "warm_open_p50_ms",
    "warm_open_p95_ms",
    "contextual_next_word_top1",
    "contextual_next_word_top3",
)


def _round_metric(val: float) -> float:
    return round(float(val), 6)


def load_datasets(datasets_dir: Path) -> Tuple[Dict[str, Any], Dict[str, List[Dict[str, Any]]]]:
    """Load MANIFEST.json and every registered JSONL dataset."""
    manifest_path = datasets_dir / "MANIFEST.json"
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    loaded: Dict[str, List[Dict[str, Any]]] = {}
    for entry in manifest["files"]:
        name = entry["name"]
        path = datasets_dir / entry["path"]
        records: List[Dict[str, Any]] = []
        for raw_line in path.read_text(encoding="utf-8").splitlines():
            line = raw_line.strip()
            if line:
                records.append(json.loads(line))
        loaded[name] = records
    return manifest, loaded


def load_predictions(predictions_path: Path) -> Dict[str, Dict[str, Any]]:
    """Load engine prediction records keyed by benchmark case ``id``."""
    preds: Dict[str, Dict[str, Any]] = {}
    for line_no, raw_line in enumerate(
        predictions_path.read_text(encoding="utf-8").splitlines(), start=1
    ):
        line = raw_line.strip()
        if not line:
            continue
        obj = json.loads(line)
        if not isinstance(obj, dict):
            raise ValueError(f"{predictions_path}:{line_no}: prediction line must be a JSON object")
        rec_id = obj.get("id")
        if not isinstance(rec_id, str) or not rec_id.strip():
            raise ValueError(f"{predictions_path}:{line_no}: missing valid string 'id'")
        if rec_id in preds:
            raise ValueError(f"{predictions_path}:{line_no}: duplicate prediction id '{rec_id}'")

        raw_candidates = obj.get("candidates")
        auto_commit = obj.get("auto_commit")
        if raw_candidates is None:
            candidates: List[str] = [str(auto_commit)] if auto_commit is not None else []
        elif isinstance(raw_candidates, list):
            candidates = [str(c) for c in raw_candidates]
        else:
            raise ValueError(f"{predictions_path}:{line_no}: 'candidates' must be a list")

        latency_ms = obj.get("latency_ms")
        if latency_ms is not None:
            if isinstance(latency_ms, bool) or not isinstance(latency_ms, (int, float)):
                raise ValueError(f"{predictions_path}:{line_no}: 'latency_ms' must be numeric")
            if latency_ms < 0:
                raise ValueError(f"{predictions_path}:{line_no}: 'latency_ms' must be >= 0")

        preds[rec_id] = {
            "id": rec_id,
            "candidates": candidates,
            "auto_commit": str(auto_commit) if auto_commit is not None else None,
            "latency_ms": float(latency_ms) if latency_ms is not None else None,
        }
    return preds


def _summarize_latency(latencies: Sequence[float]) -> Dict[str, Any]:
    if not latencies:
        return {
            "count": 0,
            "p50_ms": NOT_MEASURED,
            "p95_ms": NOT_MEASURED,
            "p99_ms": NOT_MEASURED,
        }
    return {
        "count": len(latencies),
        "p50_ms": _round_metric(metrics.percentile(latencies, 50)),
        "p95_ms": _round_metric(metrics.percentile(latencies, 95)),
        "p99_ms": _round_metric(metrics.percentile(latencies, 99)),
    }


def _top1_from_pred(pred: Mapping[str, Any]) -> str:
    cands = pred.get("candidates") or []
    if cands:
        return str(cands[0])
    if pred.get("auto_commit") is not None:
        return str(pred["auto_commit"])
    return ""


def _evaluate_romanized_words(
    records: Sequence[Dict[str, Any]], predictions: Mapping[str, Dict[str, Any]]
) -> Dict[str, Any]:
    matched: List[Tuple[Dict[str, Any], Dict[str, Any]]] = [
        (rec, predictions[rec["id"]]) for rec in records if rec["id"] in predictions
    ]
    total = len(records)
    if not matched:
        return {
            "status": NOT_MEASURED,
            "evaluated_items": 0,
            "total_items": total,
            "coverage": 0.0,
        }

    cases = [m[0] for m in matched]
    preds_list = [m[1]["candidates"] for m in matched]
    expected_list = [c["expected"] for c in cases]
    alts_list = [c.get("acceptable_alternatives", []) for c in cases]
    top1_outputs = [_top1_from_pred(m[1]) for m in matched]
    latencies = [m[1]["latency_ms"] for m in matched if m[1]["latency_ms"] is not None]

    by_category: Dict[str, List[Tuple[Dict[str, Any], Dict[str, Any]]]] = defaultdict(list)
    for pair in matched:
        by_category[pair[0]["category"]].append(pair)

    category_breakdown: Dict[str, Any] = {}
    for cat in sorted(by_category):
        cat_pairs = by_category[cat]
        cat_cases = [p[0] for p in cat_pairs]
        cat_preds = [p[1]["candidates"] for p in cat_pairs]
        cat_exp = [c["expected"] for c in cat_cases]
        cat_alts = [c.get("acceptable_alternatives", []) for c in cat_cases]
        cat_top1 = [_top1_from_pred(p[1]) for p in cat_pairs]
        category_breakdown[cat] = {
            "items": len(cat_pairs),
            "top1_accuracy": _round_metric(metrics.top_k_accuracy(cat_preds, cat_exp, cat_alts, k=1)),
            "top3_accuracy": _round_metric(metrics.top_k_accuracy(cat_preds, cat_exp, cat_alts, k=3)),
            "top5_accuracy": _round_metric(metrics.top_k_accuracy(cat_preds, cat_exp, cat_alts, k=5)),
            "cer": _round_metric(metrics.corpus_character_error_rate(cat_exp, cat_top1, cat_alts)),
        }

    has_english = any(
        c.get("category") == "english_preservation" or c.get("script_target") == "latin"
        for c in cases
    )
    eng_rate: Any = (
        _round_metric(metrics.english_preservation_rate(cases, top1_outputs))
        if has_english
        else NOT_MEASURED
    )

    return {
        "status": "MEASURED",
        "evaluated_items": len(matched),
        "total_items": total,
        "coverage": _round_metric(len(matched) / total) if total else 0.0,
        "top1_accuracy": _round_metric(metrics.top_k_accuracy(preds_list, expected_list, alts_list, k=1)),
        "top3_accuracy": _round_metric(metrics.top_k_accuracy(preds_list, expected_list, alts_list, k=3)),
        "top5_accuracy": _round_metric(metrics.top_k_accuracy(preds_list, expected_list, alts_list, k=5)),
        "cer": _round_metric(metrics.corpus_character_error_rate(expected_list, top1_outputs, alts_list)),
        "english_preservation_rate": eng_rate,
        "latency": _summarize_latency(latencies),
        "categories": category_breakdown,
    }


def _evaluate_romanized_sentences(
    records: Sequence[Dict[str, Any]], predictions: Mapping[str, Dict[str, Any]]
) -> Dict[str, Any]:
    matched = [(rec, predictions[rec["id"]]) for rec in records if rec["id"] in predictions]
    total = len(records)
    if not matched:
        return {
            "status": NOT_MEASURED,
            "evaluated_items": 0,
            "total_items": total,
            "coverage": 0.0,
        }

    cases = [m[0] for m in matched]
    preds_list = [m[1]["candidates"] for m in matched]
    expected_list = [c["expected"] for c in cases]
    alts_list = [c.get("acceptable_alternatives", []) for c in cases]
    top1_outputs = [_top1_from_pred(m[1]) for m in matched]
    latencies = [m[1]["latency_ms"] for m in matched if m[1]["latency_ms"] is not None]

    by_category: Dict[str, List[Tuple[Dict[str, Any], Dict[str, Any]]]] = defaultdict(list)
    for pair in matched:
        by_category[pair[0]["category"]].append(pair)

    category_breakdown: Dict[str, Any] = {}
    for cat in sorted(by_category):
        cat_pairs = by_category[cat]
        cat_cases = [p[0] for p in cat_pairs]
        cat_preds = [p[1]["candidates"] for p in cat_pairs]
        cat_exp = [c["expected"] for c in cat_cases]
        cat_alts = [c.get("acceptable_alternatives", []) for c in cat_cases]
        cat_top1 = [_top1_from_pred(p[1]) for p in cat_pairs]
        category_breakdown[cat] = {
            "items": len(cat_pairs),
            "top1_accuracy": _round_metric(metrics.top_k_accuracy(cat_preds, cat_exp, cat_alts, k=1)),
            "cer": _round_metric(metrics.corpus_character_error_rate(cat_exp, cat_top1, cat_alts)),
            "wer": _round_metric(metrics.corpus_word_error_rate(cat_exp, cat_top1, cat_alts)),
        }

    return {
        "status": "MEASURED",
        "evaluated_items": len(matched),
        "total_items": total,
        "coverage": _round_metric(len(matched) / total) if total else 0.0,
        "top1_accuracy": _round_metric(metrics.top_k_accuracy(preds_list, expected_list, alts_list, k=1)),
        "top3_accuracy": _round_metric(metrics.top_k_accuracy(preds_list, expected_list, alts_list, k=3)),
        "top5_accuracy": _round_metric(metrics.top_k_accuracy(preds_list, expected_list, alts_list, k=5)),
        "cer": _round_metric(metrics.corpus_character_error_rate(expected_list, top1_outputs, alts_list)),
        "wer": _round_metric(metrics.corpus_word_error_rate(expected_list, top1_outputs, alts_list)),
        "latency": _summarize_latency(latencies),
        "categories": category_breakdown,
    }


def _evaluate_spelling_correction(
    records: Sequence[Dict[str, Any]], predictions: Mapping[str, Dict[str, Any]]
) -> Dict[str, Any]:
    matched = [(rec, predictions[rec["id"]]) for rec in records if rec["id"] in predictions]
    total = len(records)
    if not matched:
        return {
            "status": NOT_MEASURED,
            "evaluated_items": 0,
            "total_items": total,
            "coverage": 0.0,
        }

    cases = [m[0] for m in matched]
    auto_commits = [m[1]["auto_commit"] for m in matched]
    latencies = [m[1]["latency_ms"] for m in matched if m[1]["latency_ms"] is not None]

    typo_pairs = [m for m in matched if not m[0].get("must_not_autocorrect", False)]
    protected_pairs = [m for m in matched if m[0].get("must_not_autocorrect", False)]

    if typo_pairs:
        typo_preds = [m[1]["candidates"] for m in typo_pairs]
        typo_exp = [m[0]["expected"] for m in typo_pairs]
        typo_alts = [m[0].get("acceptable_alternatives", []) for m in typo_pairs]
        typo_top1 = [_top1_from_pred(m[1]) for m in typo_pairs]
        corr_top1: Any = _round_metric(metrics.top_k_accuracy(typo_preds, typo_exp, typo_alts, k=1))
        corr_top3: Any = _round_metric(metrics.top_k_accuracy(typo_preds, typo_exp, typo_alts, k=3))
        corr_top5: Any = _round_metric(metrics.top_k_accuracy(typo_preds, typo_exp, typo_alts, k=5))
        corr_cer: Any = _round_metric(metrics.corpus_character_error_rate(typo_exp, typo_top1, typo_alts))
    else:
        corr_top1 = NOT_MEASURED
        corr_top3 = NOT_MEASURED
        corr_top5 = NOT_MEASURED
        corr_cer = NOT_MEASURED

    if protected_pairs:
        far_val: Any = _round_metric(metrics.false_autocorrection_rate(cases, auto_commits))
        false_count = sum(
            1
            for rec, pred in protected_pairs
            if pred["auto_commit"] is not None
            and metrics.normalize_nfc(pred["auto_commit"]) != metrics.normalize_nfc(rec["input"])
        )
    else:
        far_val = NOT_MEASURED
        false_count = 0

    return {
        "status": "MEASURED",
        "evaluated_items": len(matched),
        "total_items": total,
        "coverage": _round_metric(len(matched) / total) if total else 0.0,
        "typo_items_evaluated": len(typo_pairs),
        "correction_top1_accuracy": corr_top1,
        "correction_top3_accuracy": corr_top3,
        "correction_top5_accuracy": corr_top5,
        "correction_cer": corr_cer,
        "protected_items_evaluated": len(protected_pairs),
        "false_autocorrection_count": false_count,
        "false_autocorrection_rate": far_val,
        "latency": _summarize_latency(latencies),
    }


def _evaluate_unicode_composition(
    records: Sequence[Dict[str, Any]], predictions: Mapping[str, Dict[str, Any]]
) -> Dict[str, Any]:
    matched = [(rec, predictions[rec["id"]]) for rec in records if rec["id"] in predictions]
    total = len(records)
    if not matched:
        return {
            "status": NOT_MEASURED,
            "evaluated_items": 0,
            "total_items": total,
            "coverage": 0.0,
        }

    latencies = [m[1]["latency_ms"] for m in matched if m[1]["latency_ms"] is not None]
    exact_hits = 0
    by_category: Dict[str, List[int]] = defaultdict(list)

    for rec, pred in matched:
        actual = _top1_from_pred(pred)
        # Strict exact codepoint equality (without silently re-normalizing broken output)
        hit = 1 if actual == rec["expected"] else 0
        exact_hits += hit
        by_category[rec["category"]].append(hit)

    category_breakdown = {
        cat: {
            "items": len(hits),
            "exact_match_rate": _round_metric(sum(hits) / len(hits)),
        }
        for cat, hits in sorted(by_category.items())
    }

    return {
        "status": "MEASURED",
        "evaluated_items": len(matched),
        "total_items": total,
        "coverage": _round_metric(len(matched) / total) if total else 0.0,
        "exact_match_rate": _round_metric(exact_hits / len(matched)),
        "exact_match_count": exact_hits,
        "latency": _summarize_latency(latencies),
        "categories": category_breakdown,
    }


def _evaluate_contextual_prediction(
    records: Sequence[Dict[str, Any]], predictions: Mapping[str, Dict[str, Any]]
) -> Dict[str, Any]:
    matched = [(rec, predictions[rec["id"]]) for rec in records if rec["id"] in predictions]
    total = len(records)
    if not matched:
        return {
            "status": NOT_MEASURED,
            "evaluated_items": 0,
            "total_items": total,
            "coverage": 0.0,
        }

    cases = [m[0] for m in matched]
    preds_list = [m[1]["candidates"] for m in matched]
    expected_list = [c["expected"] for c in cases]
    alts_list = [c.get("acceptable_alternatives", []) for c in cases]
    latencies = [m[1]["latency_ms"] for m in matched if m[1]["latency_ms"] is not None]

    by_category: Dict[str, List[Tuple[Dict[str, Any], Dict[str, Any]]]] = defaultdict(list)
    for pair in matched:
        by_category[pair[0]["category"]].append(pair)

    category_breakdown: Dict[str, Any] = {}
    for cat in sorted(by_category):
        cat_pairs = by_category[cat]
        cat_cases = [p[0] for p in cat_pairs]
        cat_preds = [p[1]["candidates"] for p in cat_pairs]
        cat_exp = [c["expected"] for c in cat_cases]
        cat_alts = [c.get("acceptable_alternatives", []) for c in cat_cases]
        category_breakdown[cat] = {
            "items": len(cat_pairs),
            "top1_accuracy": _round_metric(metrics.top_k_accuracy(cat_preds, cat_exp, cat_alts, k=1)),
            "top3_accuracy": _round_metric(metrics.top_k_accuracy(cat_preds, cat_exp, cat_alts, k=3)),
            "top5_accuracy": _round_metric(metrics.top_k_accuracy(cat_preds, cat_exp, cat_alts, k=5)),
        }

    return {
        "status": "MEASURED",
        "evaluated_items": len(matched),
        "total_items": total,
        "coverage": _round_metric(len(matched) / total) if total else 0.0,
        "top1_accuracy": _round_metric(metrics.top_k_accuracy(preds_list, expected_list, alts_list, k=1)),
        "top3_accuracy": _round_metric(metrics.top_k_accuracy(preds_list, expected_list, alts_list, k=3)),
        "top5_accuracy": _round_metric(metrics.top_k_accuracy(preds_list, expected_list, alts_list, k=5)),
        "latency": _summarize_latency(latencies),
        "categories": category_breakdown,
    }


def evaluate_predictions(
    predictions_path: Path,
    datasets_dir: Path = DEFAULT_DATASETS_DIR,
    device_info: Optional[Mapping[str, Any]] = None,
) -> Dict[str, Any]:
    """Run deterministic end-to-end evaluation and assemble the structured report."""
    integrity = check_leakage.run_checks(datasets_dir=datasets_dir)
    if not integrity["passed"]:
        raise RuntimeError(
            "Dataset integrity check failed prior to evaluation: "
            + "; ".join(integrity["errors"])
        )

    manifest, datasets = load_datasets(datasets_dir)
    predictions = load_predictions(predictions_path)

    known_ids = {
        rec["id"] for records in datasets.values() for rec in records
    }
    unknown_ids = sorted(pid for pid in predictions if pid not in known_ids)
    if unknown_ids:
        raise ValueError(f"Unknown prediction IDs not found in benchmark datasets: {unknown_ids[:10]}")

    device_meta: Dict[str, Any] = {}
    hardware_metrics: Dict[str, Any] = {}
    provided_info = dict(device_info or {})
    provided_hw = dict(provided_info.get("hardware_metrics") or {})

    for field in DEVICE_METADATA_FIELDS:
        val = provided_info.get(field)
        device_meta[field] = val if val is not None else NOT_MEASURED

    for field in HARDWARE_METRIC_FIELDS:
        val = provided_hw.get(field, provided_info.get(field))
        hardware_metrics[field] = val if val is not None else NOT_MEASURED

    rw_res = _evaluate_romanized_words(datasets.get("romanized_words", []), predictions)
    rs_res = _evaluate_romanized_sentences(datasets.get("romanized_sentences", []), predictions)
    sc_res = _evaluate_spelling_correction(datasets.get("spelling_correction", []), predictions)
    uc_res = _evaluate_unicode_composition(datasets.get("unicode_composition", []), predictions)
    cp_res = _evaluate_contextual_prediction(datasets.get("contextual_prediction", []), predictions)

    all_latencies = [
        p["latency_ms"] for p in predictions.values() if p["latency_ms"] is not None
    ]

    ds_version = manifest.get("dataset_version")
    total_items = manifest.get("total_items", manifest.get("total_seed_items"))
    suite_label = manifest.get("suite_label") or manifest.get("seed_label")

    results_map: Dict[str, Any] = {
        "romanized_words": rw_res,
        "romanized_sentences": rs_res,
        "spelling_correction": sc_res,
        "unicode_composition": uc_res,
    }
    if "contextual_prediction" in datasets or cp_res["status"] == "MEASURED":
        results_map["contextual_prediction"] = cp_res

    report: Dict[str, Any] = {
        "benchmark_suite": manifest.get("benchmark_suite", "akshar-nepali-benchmark"),
        "dataset_version": ds_version,
        "seed_label": suite_label,
        "dataset_status": manifest.get("status"),
        "dataset_license": manifest.get("license"),
        "target_full_benchmark_size": manifest.get("target_full_benchmark_size", 5000),
        "total_seed_items": total_items,
        "manifest_verified": True,
        "predictions_file": str(predictions_path),
        "predictions_loaded": len(predictions),
        "device_and_environment": device_meta,
        "overall_latency": _summarize_latency(all_latencies),
        "results": results_map,
        "system_and_hardware_metrics": hardware_metrics,
        "integrity_notice": (
            f"Provisional curated dataset ({ds_version} / {total_items} items) toward Akshar's "
            f"5,000-example human-verified benchmark target. Any metric marked "
            f"NOT_MEASURED was not measured in this run and must not be inferred."
        ),
    }
    return report


def _fmt(value: Any, pct: bool = False) -> str:
    if value == NOT_MEASURED or value is None:
        return NOT_MEASURED
    if isinstance(value, float):
        if pct:
            return f"{value * 100:.2f}%"
        return f"{value:.4f}"
    return str(value)


def render_markdown(report: Mapping[str, Any]) -> str:
    """Render deterministic GitHub-Flavored Markdown benchmark report."""
    env = report["device_and_environment"]
    res = report["results"]
    rw = res["romanized_words"]
    rs = res["romanized_sentences"]
    sc = res["spelling_correction"]
    uc = res["unicode_composition"]
    cp = res.get("contextual_prediction")
    lat = report["overall_latency"]
    hw = report["system_and_hardware_metrics"]

    lines: List[str] = [
        "# Akshar (अक्षर) Benchmark Evaluation Report",
        "",
        f"> **Dataset:** `{report['dataset_version']}` (`{report['seed_label']}`) - "
        f"status: `{report['dataset_status']}` ({report['total_seed_items']} curated seed items "
        f"toward {report['target_full_benchmark_size']}-item human-verified target)  ",
        f"> **Manifest SHA-256 Verified:** `{report['manifest_verified']}`  ",
        f"> **Integrity Notice:** {report['integrity_notice']}",
        "",
        "## 1. Test Environment & Software Configuration",
        "",
        "| Field | Value |",
        "| :--- | :--- |",
    ]
    for field in DEVICE_METADATA_FIELDS:
        lines.append(f"| `{field}` | `{env.get(field, NOT_MEASURED)}` |")

    lines.extend([
        "",
        "## 2. Core Linguistic & Unicode Evaluation Summary",
        "",
        "| Benchmark Dataset | Coverage | Primary Metrics | Latency (p50 / p95 / p99 ms) |",
        "| :--- | :--- | :--- | :--- |",
    ])

    if rw["status"] == "MEASURED":
        rw_metrics = (
            f"Top-1: {_fmt(rw['top1_accuracy'], pct=True)}, "
            f"Top-3: {_fmt(rw['top3_accuracy'], pct=True)}, "
            f"Top-5: {_fmt(rw.get('top5_accuracy'), pct=True)}, "
            f"CER: {_fmt(rw['cer'])}, "
            f"English Pres.: {_fmt(rw['english_preservation_rate'], pct=True)}"
        )
        rw_lat = (
            f"{_fmt(rw['latency']['p50_ms'])} / "
            f"{_fmt(rw['latency']['p95_ms'])} / "
            f"{_fmt(rw['latency']['p99_ms'])}"
        )
    else:
        rw_metrics = NOT_MEASURED
        rw_lat = NOT_MEASURED
    lines.append(
        f"| `romanized_words` | {rw['evaluated_items']}/{rw['total_items']} | {rw_metrics} | {rw_lat} |"
    )

    if rs["status"] == "MEASURED":
        rs_metrics = (
            f"Top-1: {_fmt(rs['top1_accuracy'], pct=True)}, "
            f"Top-3: {_fmt(rs['top3_accuracy'], pct=True)}, "
            f"CER: {_fmt(rs['cer'])}, "
            f"WER: {_fmt(rs['wer'])}"
        )
        rs_lat = (
            f"{_fmt(rs['latency']['p50_ms'])} / "
            f"{_fmt(rs['latency']['p95_ms'])} / "
            f"{_fmt(rs['latency']['p99_ms'])}"
        )
    else:
        rs_metrics = NOT_MEASURED
        rs_lat = NOT_MEASURED
    lines.append(
        f"| `romanized_sentences` | {rs['evaluated_items']}/{rs['total_items']} | {rs_metrics} | {rs_lat} |"
    )

    if sc["status"] == "MEASURED":
        sc_metrics = (
            f"Corr Top-1: {_fmt(sc['correction_top1_accuracy'], pct=True)}, "
            f"Corr Top-3: {_fmt(sc['correction_top3_accuracy'], pct=True)}, "
            f"FAR: {_fmt(sc['false_autocorrection_rate'], pct=True)} "
            f"({sc['false_autocorrection_count']}/{sc['protected_items_evaluated']})"
        )
        sc_lat = (
            f"{_fmt(sc['latency']['p50_ms'])} / "
            f"{_fmt(sc['latency']['p95_ms'])} / "
            f"{_fmt(sc['latency']['p99_ms'])}"
        )
    else:
        sc_metrics = NOT_MEASURED
        sc_lat = NOT_MEASURED
    lines.append(
        f"| `spelling_correction` | {sc['evaluated_items']}/{sc['total_items']} | {sc_metrics} | {sc_lat} |"
    )

    if uc["status"] == "MEASURED":
        uc_metrics = (
            f"Exact Match: {_fmt(uc['exact_match_rate'], pct=True)} "
            f"({uc['exact_match_count']}/{uc['evaluated_items']})"
        )
        uc_lat = (
            f"{_fmt(uc['latency']['p50_ms'])} / "
            f"{_fmt(uc['latency']['p95_ms'])} / "
            f"{_fmt(uc['latency']['p99_ms'])}"
        )
    else:
        uc_metrics = NOT_MEASURED
        uc_lat = NOT_MEASURED
    lines.append(
        f"| `unicode_composition` | {uc['evaluated_items']}/{uc['total_items']} | {uc_metrics} | {uc_lat} |"
    )

    if cp is not None:
        if cp["status"] == "MEASURED":
            cp_metrics = (
                f"Top-1: {_fmt(cp['top1_accuracy'], pct=True)}, "
                f"Top-3: {_fmt(cp['top3_accuracy'], pct=True)}, "
                f"Top-5: {_fmt(cp['top5_accuracy'], pct=True)}"
            )
            cp_lat = (
                f"{_fmt(cp['latency']['p50_ms'])} / "
                f"{_fmt(cp['latency']['p95_ms'])} / "
                f"{_fmt(cp['latency']['p99_ms'])}"
            )
        else:
            cp_metrics = NOT_MEASURED
            cp_lat = NOT_MEASURED
        lines.append(
            f"| `contextual_prediction` | {cp['evaluated_items']}/{cp['total_items']} | {cp_metrics} | {cp_lat} |"
        )

    lines.extend([
        "",
        "## 3. Latency & System / Device Metrics",
        "",
        "| Metric | Value |",
        "| :--- | :--- |",
        f"| Overall Prediction Latency p50 (ms) | `{_fmt(lat['p50_ms'])}` |",
        f"| Overall Prediction Latency p95 (ms) | `{_fmt(lat['p95_ms'])}` |",
        f"| Overall Prediction Latency p99 (ms) | `{_fmt(lat['p99_ms'])}` |",
    ])
    for field in HARDWARE_METRIC_FIELDS:
        lines.append(f"| `{field}` | `{hw.get(field, NOT_MEASURED)}` |")

    if rw["status"] == "MEASURED" and rw.get("categories"):
        lines.extend([
            "",
            "## 4. Romanized Words Per-Category Breakdown",
            "",
            "| Category | Items | Top-1 | Top-3 | Top-5 | CER |",
            "| :--- | ---: | ---: | ---: | ---: | ---: |",
        ])
        for cat, stats in rw["categories"].items():
            lines.append(
                f"| `{cat}` | {stats['items']} | "
                f"{_fmt(stats['top1_accuracy'], pct=True)} | "
                f"{_fmt(stats['top3_accuracy'], pct=True)} | "
                f"{_fmt(stats.get('top5_accuracy'), pct=True)} | "
                f"{_fmt(stats['cer'])} |"
            )

    if rs["status"] == "MEASURED" and rs.get("categories"):
        lines.extend([
            "",
            "## 5. Romanized Sentences Per-Category Breakdown",
            "",
            "| Category | Items | Top-1 | CER | WER |",
            "| :--- | ---: | ---: | ---: | ---: |",
        ])
        for cat, stats in rs["categories"].items():
            lines.append(
                f"| `{cat}` | {stats['items']} | "
                f"{_fmt(stats['top1_accuracy'], pct=True)} | "
                f"{_fmt(stats['cer'])} | "
                f"{_fmt(stats['wer'])} |"
            )

    if uc["status"] == "MEASURED" and uc.get("categories"):
        lines.extend([
            "",
            "## 6. Unicode Composition Per-Category Breakdown",
            "",
            "| Category | Items | Exact Match |",
            "| :--- | ---: | ---: |",
        ])
        for cat, stats in uc["categories"].items():
            lines.append(
                f"| `{cat}` | {stats['items']} | {_fmt(stats['exact_match_rate'], pct=True)} |"
            )

    if cp is not None and cp["status"] == "MEASURED" and cp.get("categories"):
        lines.extend([
            "",
            "## 7. Contextual Next-Word Prediction Per-Category Breakdown",
            "",
            "| Category | Items | Top-1 | Top-3 | Top-5 |",
            "| :--- | ---: | ---: | ---: | ---: |",
        ])
        for cat, stats in cp["categories"].items():
            lines.append(
                f"| `{cat}` | {stats['items']} | "
                f"{_fmt(stats['top1_accuracy'], pct=True)} | "
                f"{_fmt(stats['top3_accuracy'], pct=True)} | "
                f"{_fmt(stats['top5_accuracy'], pct=True)} |"
            )

    lines.append("")
    return "\n".join(lines)


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        description="Evaluate engine predictions JSONL against Akshar benchmark datasets."
    )
    parser.add_argument(
        "--predictions",
        required=True,
        type=Path,
        help="Path to engine prediction JSONL file",
    )
    parser.add_argument(
        "--datasets-dir",
        type=Path,
        default=DEFAULT_DATASETS_DIR,
        help="Path to benchmark datasets directory containing MANIFEST.json",
    )
    parser.add_argument(
        "--format",
        choices=("markdown", "json"),
        default="markdown",
        help="Output report format (default: markdown)",
    )
    parser.add_argument(
        "--device-info",
        type=Path,
        default=None,
        help="Optional JSON file containing device, software, and measured hardware metrics",
    )
    parser.add_argument(
        "--output",
        type=Path,
        default=None,
        help="Optional output file path (prints to stdout when omitted)",
    )
    parser.add_argument(
        "--json-out",
        type=Path,
        default=None,
        help="Optional path to also write JSON report",
    )
    parser.add_argument(
        "--markdown-out",
        type=Path,
        default=None,
        help="Optional path to also write Markdown report",
    )
    args = parser.parse_args(argv)

    device_info_obj: Optional[Dict[str, Any]] = None
    if args.device_info is not None:
        device_info_obj = json.loads(args.device_info.read_text(encoding="utf-8"))
        if not isinstance(device_info_obj, dict):
            raise ValueError("--device-info JSON must be a top-level object")

    report = evaluate_predictions(
        predictions_path=args.predictions,
        datasets_dir=args.datasets_dir,
        device_info=device_info_obj,
    )

    json_rendered = json.dumps(report, indent=2, ensure_ascii=False) + "\n"
    md_rendered = render_markdown(report)

    if args.json_out is not None:
        args.json_out.parent.mkdir(parents=True, exist_ok=True)
        args.json_out.write_text(json_rendered, encoding="utf-8")
    if args.markdown_out is not None:
        args.markdown_out.parent.mkdir(parents=True, exist_ok=True)
        args.markdown_out.write_text(md_rendered, encoding="utf-8")

    rendered = json_rendered if args.format == "json" else md_rendered
    if args.output is not None:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(rendered, encoding="utf-8")
    elif args.json_out is None and args.markdown_out is None:
        sys.stdout.write(rendered)
    return 0


if __name__ == "__main__":
    sys.exit(main())
