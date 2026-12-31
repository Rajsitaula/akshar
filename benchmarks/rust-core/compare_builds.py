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

"""Before-and-after comparator for two Akshar Kotlin engine benchmark runs.

Compares either:
  1. Two run directories (`compare-dirs --before-dir ... --after-dir ...`) containing
     `baseline_summary.json`, `metrics_*.jsonl`, and `parity_baseline.jsonl[.gz]`; or
  2. Direct result files (`compare-files --before-metrics ... --after-metrics ...
     --before-parity ... --after-parity ... --workload ...`).

Computes:
  - Per-operation-class p50, p95, p99, mean, throughput, CPU, and allocations/op
    with percentage deltas, speedup factors, and 95% Student-t confidence intervals;
  - Priority spotlight on Glide, Romanized typing, Devanagari typing, English, and Start-up;
  - Memory (live heap, RssAnon, RssFile, PSS, VmHWM) and GC pause deltas;
  - Accuracy across all tracks (Top-1/3/5, FAR, English preservation, Unicode,
    Smart Phrase, and private-session isolation);
  - Line-by-line parity check over the full candidate list of every step to prove
    that suggestions did not change after a Kotlin optimization.

Pure Python 3 standard library.
"""

from __future__ import annotations

import argparse
import gzip
import json
import math
import pathlib
import statistics
import sys
import unicodedata
from collections import defaultdict
from typing import Any, Dict, List, Mapping, Optional, Sequence, Tuple

T_CRIT_95: Dict[int, float] = {
    1: 12.7062, 2: 4.3027, 3: 3.1824, 4: 2.7764, 5: 2.5706,
    6: 2.4469, 7: 2.3646, 8: 2.3060, 9: 2.2622, 10: 2.2281,
    11: 2.2010, 12: 2.1788, 13: 2.1604, 14: 2.1448, 15: 2.1314,
    16: 2.1199, 17: 2.1098, 18: 2.1009, 19: 2.0930, 20: 2.0860,
    21: 2.0796, 22: 2.0739, 23: 2.0687, 24: 2.0639, 25: 2.0595,
    26: 2.0555, 27: 2.0518, 28: 2.0484, 29: 2.0452, 30: 2.0423,
}

PRIORITY_CLASSES: Tuple[str, ...] = (
    "glide_path",
    "romanized_typing",
    "auto_commit",
    "devanagari_compose",
    "devanagari_suggest",
    "spelling_faults",
    "mixed_english",
    "next_word",
)


def nfc(text: str) -> str:
    return unicodedata.normalize("NFC", text)


def t_critical_95(df: int) -> float:
    if df <= 0:
        return float("nan")
    return T_CRIT_95.get(df, 1.96)


def open_text_auto(path: pathlib.Path):
    """Open plain UTF-8 text or gzip-compressed UTF-8 text transparently."""
    if path.suffix == ".gz":
        return gzip.open(path, "rt", encoding="utf-8")
    return path.open("r", encoding="utf-8")


def read_jsonl(path: pathlib.Path) -> List[Dict[str, Any]]:
    rows: List[Dict[str, Any]] = []
    with open_text_auto(path) as fh:
        for line in fh:
            s = line.strip()
            if s:
                rows.append(json.loads(s))
    return rows


def summarize_samples(values: Sequence[float]) -> Dict[str, Any]:
    """Compute mean, median, std dev, min, max, and 95% Student-t CI over repeated runs."""
    vals = [float(v) for v in values]
    n = len(vals)
    if n == 0:
        return {"n": 0, "mean": None, "median": None, "sd": None, "ci95_half": None, "ci95_low": None, "ci95_high": None}
    mean_v = statistics.mean(vals)
    med_v = statistics.median(vals)
    if n == 1:
        return {
            "n": 1,
            "mean": round(mean_v, 4),
            "median": round(med_v, 4),
            "sd": 0.0,
            "min": round(vals[0], 4),
            "max": round(vals[0], 4),
            "ci95_half": None,
            "ci95_low": None,
            "ci95_high": None,
        }
    sd = statistics.stdev(vals)
    half = t_critical_95(n - 1) * (sd / math.sqrt(n))
    return {
        "n": n,
        "mean": round(mean_v, 4),
        "median": round(med_v, 4),
        "sd": round(sd, 4),
        "min": round(min(vals), 4),
        "max": round(max(vals), 4),
        "ci95_half": round(half, 4),
        "ci95_low": round(mean_v - half, 4),
        "ci95_high": round(mean_v + half, 4),
    }


def delta_pct(before_vals: Sequence[float], after_vals: Sequence[float]) -> Dict[str, Any]:
    """Compute percentage change (after - before) / before * 100 and speedup with 95% CI."""
    if not before_vals or not after_vals:
        return {"delta_pct": None, "ci95_low_pct": None, "ci95_high_pct": None, "speedup": None}
    mean_b = statistics.mean(before_vals)
    mean_a = statistics.mean(after_vals)
    if mean_b == 0.0:
        return {"delta_pct": None, "ci95_low_pct": None, "ci95_high_pct": None, "speedup": None}
    overall_delta = (mean_a - mean_b) / mean_b * 100.0
    speedup = (mean_b / mean_a) if mean_a > 0.0 else None

    if len(before_vals) == len(after_vals) and len(before_vals) >= 2:
        trial_deltas = [
            ((a - b) / b * 100.0) for b, a in zip(before_vals, after_vals) if b != 0.0
        ]
        if len(trial_deltas) >= 2:
            sd = statistics.stdev(trial_deltas)
            mean_d = statistics.mean(trial_deltas)
            half = t_critical_95(len(trial_deltas) - 1) * (sd / math.sqrt(len(trial_deltas)))
            return {
                "delta_pct": round(mean_d, 2),
                "ci95_low_pct": round(mean_d - half, 2),
                "ci95_high_pct": round(mean_d + half, 2),
                "speedup": round(speedup, 3) if speedup is not None else None,
            }
    return {
        "delta_pct": round(overall_delta, 2),
        "ci95_low_pct": None,
        "ci95_high_pct": None,
        "speedup": round(speedup, 3) if speedup is not None else None,
    }


def extract_candidate_texts(parity_rec: Mapping[str, Any]) -> List[str]:
    cands = parity_rec.get("candidates") or []
    out: List[str] = []
    for c in cands:
        if isinstance(c, dict):
            out.append(str(c.get("text", "")))
        else:
            out.append(str(c))
    return out


def score_accuracy(
    workload_events: Sequence[Mapping[str, Any]],
    parity_records: Sequence[Mapping[str, Any]],
) -> Dict[str, Any]:
    """Score Top-1/Top-3/Top-5, FAR, English preservation, Unicode, SmartPhrase, and privacy."""
    parity_by_id = {str(r["id"]): r for r in parity_records}

    rank_tracks: Dict[str, Dict[str, int]] = defaultdict(
        lambda: {"total": 0, "top1": 0, "top3": 0, "top5": 0}
    )
    far_total = 0
    far_false_commits = 0
    sp_total = 0
    sp_correct = 0
    sp_false_positives = 0
    priv_total = 0
    priv_leaks = 0

    for ev in workload_events:
        ev_eval = ev.get("eval")
        if not ev_eval:
            continue
        eid = str(ev["id"])
        prec = parity_by_id.get(eid)
        if prec is None:
            continue
        track = str(ev_eval.get("track", "other"))

        if track == "spelling_protected":
            far_total += 1
            auto = prec.get("auto_commit")
            inp = nfc(str(ev_eval.get("input_text", ev.get("composing", ""))))
            if auto is not None and nfc(str(auto)) != inp:
                far_false_commits += 1
            continue

        if track == "smart_phrase":
            sp_total += 1
            must_match = bool(ev_eval.get("must_match", False))
            cands = extract_candidate_texts(prec)
            top1 = nfc(cands[0]) if cands else ""
            if must_match:
                expected = nfc(str(ev_eval.get("expected", "")))
                if top1 == expected:
                    sp_correct += 1
            else:
                if not cands:
                    sp_correct += 1
                else:
                    sp_false_positives += 1
            continue

        if track == "private_isolation":
            priv_total += 1
            forbidden = {nfc(str(x)) for x in (ev_eval.get("forbidden_candidates") or [])}
            cands = {nfc(t) for t in extract_candidate_texts(prec)}
            if cands & forbidden:
                priv_leaks += 1
            continue

        stats = rank_tracks[track]
        stats["total"] += 1
        expected = nfc(str(ev_eval.get("expected", "")))
        accepted = {expected}
        for alt in ev_eval.get("acceptable_alternatives") or []:
            accepted.add(nfc(str(alt)))

        if track == "unicode":
            actual = nfc(str(prec.get("output_text", "")))
            if actual in accepted:
                stats["top1"] += 1
                stats["top3"] += 1
                stats["top5"] += 1
            continue

        cands = [nfc(t) for t in extract_candidate_texts(prec)]
        if cands and cands[0] in accepted:
            stats["top1"] += 1
        if any(c in accepted for c in cands[:3]):
            stats["top3"] += 1
        if any(c in accepted for c in cands[:5]):
            stats["top5"] += 1

    tracks_out: Dict[str, Any] = {}
    for track, st in sorted(rank_tracks.items()):
        tot = st["total"]
        tracks_out[track] = {
            "total": tot,
            "top1": round(st["top1"] / tot, 4) if tot > 0 else None,
            "top3": round(st["top3"] / tot, 4) if tot > 0 else None,
            "top5": round(st["top5"] / tot, 4) if tot > 0 else None,
            "top1_hits": st["top1"],
            "top3_hits": st["top3"],
            "top5_hits": st["top5"],
        }

    return {
        "tracks": tracks_out,
        "false_autocorrection": {
            "protected_total": far_total,
            "false_corrections": far_false_commits,
            "far": round(far_false_commits / far_total, 4) if far_total > 0 else None,
        },
        "smart_phrase": {
            "total": sp_total,
            "correct": sp_correct,
            "false_positives": sp_false_positives,
            "accuracy": round(sp_correct / sp_total, 4) if sp_total > 0 else None,
        },
        "private_isolation": {
            "total": priv_total,
            "leaks": priv_leaks,
            "pass": (priv_leaks == 0 and priv_total > 0),
        },
    }


def compare_parity(
    before_parity: Sequence[Mapping[str, Any]],
    after_parity: Sequence[Mapping[str, Any]],
    workload_by_id: Mapping[str, Mapping[str, Any]],
    max_diffs: int = 25,
) -> Dict[str, Any]:
    """Compare two parity JSONL streams line by line to prove suggestions did not change."""
    after_by_id = {str(r["id"]): r for r in after_parity}
    per_class: Dict[str, Dict[str, int]] = defaultdict(
        lambda: {"total": 0, "top1_match": 0, "list_match": 0, "autocommit_match": 0, "flag_match": 0}
    )
    diffs: List[Dict[str, Any]] = []
    missing_in_after = 0
    extra_in_after = max(0, len(after_parity) - len(before_parity))

    for brec in before_parity:
        eid = str(brec["id"])
        op_class = str(brec.get("op_class", "unknown"))
        arec = after_by_id.get(eid)
        if arec is None:
            missing_in_after += 1
            continue
        st = per_class[op_class]
        st["total"] += 1
        b_texts = [nfc(t) for t in extract_candidate_texts(brec)]
        a_texts = [nfc(t) for t in extract_candidate_texts(arec)]
        b_top1 = b_texts[0] if b_texts else None
        a_top1 = a_texts[0] if a_texts else None
        b_auto = nfc(str(brec["auto_commit"])) if brec.get("auto_commit") is not None else None
        a_auto = nfc(str(arec["auto_commit"])) if arec.get("auto_commit") is not None else None
        b_flags = [
            (bool(c.get("is_auto_commit", False)), bool(c.get("is_verbatim", False)))
            for c in (brec.get("candidates") or []) if isinstance(c, dict)
        ]
        a_flags = [
            (bool(c.get("is_auto_commit", False)), bool(c.get("is_verbatim", False)))
            for c in (arec.get("candidates") or []) if isinstance(c, dict)
        ]

        top1_eq = b_top1 == a_top1
        list_eq = b_texts == a_texts
        auto_eq = b_auto == a_auto
        flag_eq = b_flags == a_flags
        if top1_eq:
            st["top1_match"] += 1
        if list_eq:
            st["list_match"] += 1
        if auto_eq:
            st["autocommit_match"] += 1
        if list_eq and auto_eq and flag_eq:
            st["flag_match"] += 1

        if (not list_eq or not auto_eq or not flag_eq) and len(diffs) < max_diffs:
            ev = workload_by_id.get(eid, {})
            diffs.append({
                "id": eid,
                "op": brec.get("op"),
                "op_class": op_class,
                "composing": ev.get("composing", ""),
                "prev_word": ev.get("prev_word"),
                "prev_prev_word": ev.get("prev_prev_word"),
                "before_candidates": b_texts,
                "after_candidates": a_texts,
                "before_auto_commit": b_auto,
                "after_auto_commit": a_auto,
                "top1_equal": top1_eq,
                "auto_commit_equal": auto_eq,
                "flags_equal": flag_eq,
            })

    total = sum(v["total"] for v in per_class.values())
    top1_total = sum(v["top1_match"] for v in per_class.values())
    list_total = sum(v["list_match"] for v in per_class.values())
    auto_total = sum(v["autocommit_match"] for v in per_class.values())
    flag_total = sum(v["flag_match"] for v in per_class.values())
    exact_parity = (
        missing_in_after == 0
        and extra_in_after == 0
        and total > 0
        and list_total == total
        and auto_total == total
        and flag_total == total
    )

    by_class_out: Dict[str, Any] = {}
    for cls, st in sorted(per_class.items()):
        t = st["total"]
        by_class_out[cls] = {
            "compared": t,
            "top1_match_pct": round(st["top1_match"] / t * 100.0, 2) if t > 0 else None,
            "full_list_match_pct": round(st["list_match"] / t * 100.0, 2) if t > 0 else None,
            "autocommit_match_pct": round(st["autocommit_match"] / t * 100.0, 2) if t > 0 else None,
            "exact_match_pct": round(st["flag_match"] / t * 100.0, 2) if t > 0 else None,
        }

    return {
        "exact_parity": exact_parity,
        "total_compared": total,
        "missing_in_after": missing_in_after,
        "extra_in_after": extra_in_after,
        "diff_count": total - flag_total,
        "overall_top1_match_pct": round(top1_total / total * 100.0, 2) if total > 0 else None,
        "overall_full_list_match_pct": round(list_total / total * 100.0, 2) if total > 0 else None,
        "overall_autocommit_match_pct": round(auto_total / total * 100.0, 2) if total > 0 else None,
        "overall_exact_match_pct": round(flag_total / total * 100.0, 2) if total > 0 else None,
        "by_op_class": by_class_out,
        "first_differences": diffs,
    }


def aggregate_metrics_runs(metrics_files: Sequence[pathlib.Path]) -> Dict[str, Dict[str, Any]]:
    """Aggregate one or more metrics.jsonl files into per-op-class repeated-run summaries."""
    by_class: Dict[str, Dict[str, List[float]]] = defaultdict(lambda: defaultdict(list))
    counts: Dict[str, int] = {}
    alloc_measured: Dict[str, bool] = {}

    for mf in metrics_files:
        for row in read_jsonl(mf):
            cls = str(row["op_class"])
            counts[cls] = int(row.get("count", 0))
            alloc_measured[cls] = bool(row.get("alloc_measured", False))
            for field in ("p50_us", "p95_us", "p99_us", "mean_us", "throughput_ops_sec", "total_cpu_ms"):
                if field in row and row[field] is not None:
                    by_class[cls][field].append(float(row[field]))
            if row.get("alloc_measured") and row.get("alloc_bytes_per_op") is not None:
                by_class[cls]["alloc_bytes_per_op"].append(float(row["alloc_bytes_per_op"]))

    out: Dict[str, Dict[str, Any]] = {}
    for cls in sorted(by_class.keys()):
        entry: Dict[str, Any] = {
            "op_count_per_run": counts[cls],
            "alloc_measured": alloc_measured[cls],
        }
        for field in ("p50_us", "p95_us", "p99_us", "mean_us", "throughput_ops_sec", "total_cpu_ms", "alloc_bytes_per_op"):
            if by_class[cls].get(field):
                entry[field] = summarize_samples(by_class[cls][field])
                entry[f"{field}_raw"] = by_class[cls][field]
        out[cls] = entry
    return out


def compare_metrics(
    before_files: Sequence[pathlib.Path],
    after_files: Sequence[pathlib.Path],
) -> Dict[str, Any]:
    """Compare aggregated metrics of a Before Kotlin build vs an After Kotlin build."""
    before_agg = aggregate_metrics_runs(before_files)
    after_agg = aggregate_metrics_runs(after_files)
    classes = sorted(set(before_agg.keys()) | set(after_agg.keys()))
    rows: Dict[str, Any] = {}
    for cls in classes:
        b = before_agg.get(cls)
        a = after_agg.get(cls)
        if not b or not a:
            rows[cls] = {"status": "missing_in_one_build", "before": b, "after": a}
            continue
        rows[cls] = {
            "op_count_per_run": b["op_count_per_run"],
            "before_p50_us": b.get("p50_us"),
            "after_p50_us": a.get("p50_us"),
            "p50_delta": delta_pct(b.get("p50_us_raw", []), a.get("p50_us_raw", [])),
            "before_p95_us": b.get("p95_us"),
            "after_p95_us": a.get("p95_us"),
            "p95_delta": delta_pct(b.get("p95_us_raw", []), a.get("p95_us_raw", [])),
            "before_p99_us": b.get("p99_us"),
            "after_p99_us": a.get("p99_us"),
            "p99_delta": delta_pct(b.get("p99_us_raw", []), a.get("p99_us_raw", [])),
            "before_mean_us": b.get("mean_us"),
            "after_mean_us": a.get("mean_us"),
            "mean_delta": delta_pct(b.get("mean_us_raw", []), a.get("mean_us_raw", [])),
            "throughput_delta": delta_pct(b.get("throughput_ops_sec_raw", []), a.get("throughput_ops_sec_raw", [])),
            "before_alloc_bytes_per_op": b.get("alloc_bytes_per_op"),
            "after_alloc_bytes_per_op": a.get("alloc_bytes_per_op"),
            "alloc_delta": (
                delta_pct(b.get("alloc_bytes_per_op_raw", []), a.get("alloc_bytes_per_op_raw", []))
                if b.get("alloc_measured") and a.get("alloc_measured")
                else None
            ),
        }
    return rows


def compare_startup(
    before_summary: Optional[Mapping[str, Any]],
    after_summary: Optional[Mapping[str, Any]],
) -> Optional[Dict[str, Any]]:
    """Compare cold-start startup breakdowns when baseline_summary.json is available for both."""
    if not before_summary or not after_summary:
        return None
    b_cs = before_summary.get("cold_start") or {}
    a_cs = after_summary.get("cold_start") or {}
    out: Dict[str, Any] = {}
    for variant in sorted(set(b_cs.keys()) & set(a_cs.keys())):
        bv = b_cs[variant]
        av = a_cs[variant]
        fields: Dict[str, Any] = {}
        for k in ("external_wall_ms", "total_ready_ms", "akd_read_parse_ms", "aliases_warmup_ms", "english_load_ms", "aklm_map_ms", "glide_build_ms", "first_key_ms"):
            bm = bv.get(k, {}).get("median")
            am = av.get(k, {}).get("median")
            if bm is not None and am is not None and bm > 0:
                fields[k] = {
                    "before_ms": bm,
                    "after_ms": am,
                    "delta_pct": round((am - bm) / bm * 100.0, 2),
                }
        out[variant] = fields
    return out


def compare_memory_and_gc(
    before_summary: Optional[Mapping[str, Any]],
    after_summary: Optional[Mapping[str, Any]],
) -> Optional[Dict[str, Any]]:
    """Compare memory footprint and sustained GC pauses between two summary JSONs."""
    if not before_summary or not after_summary:
        return None
    b_mem = before_summary.get("memory") or {}
    a_mem = after_summary.get("memory") or {}
    mem_out: Dict[str, Any] = {}
    for cfg in sorted(set(b_mem.keys()) & set(a_mem.keys())):
        b_idle = (b_mem[cfg] or {}).get("after_load_idle") or {}
        a_idle = (a_mem[cfg] or {}).get("after_load_idle") or {}
        b_post = (b_mem[cfg] or {}).get("after_run_post_gc") or {}
        a_post = (a_mem[cfg] or {}).get("after_run_post_gc") or {}

        def pair_mb(bv: Optional[int], av: Optional[int], div: float) -> Optional[Dict[str, Any]]:
            if bv is None or av is None or bv <= 0 or av < 0:
                return None
            return {
                "before_mib": round(bv / div, 2),
                "after_mib": round(av / div, 2),
                "delta_pct": round((av - bv) / bv * 100.0, 2),
            }

        mem_out[cfg] = {
            "idle_live_heap": pair_mb(b_idle.get("live_heap_bytes"), a_idle.get("live_heap_bytes"), 1024.0 * 1024.0),
            "post_gc_live_heap": pair_mb(b_post.get("live_heap_bytes"), a_post.get("live_heap_bytes"), 1024.0 * 1024.0),
            "idle_rss": pair_mb(b_idle.get("rss_total_kb"), a_idle.get("rss_total_kb"), 1024.0),
            "peak_vm_hwm": pair_mb(b_post.get("vm_hwm_kb"), a_post.get("vm_hwm_kb"), 1024.0),
            "post_gc_pss": pair_mb(b_post.get("pss_total_kb"), a_post.get("pss_total_kb"), 1024.0),
        }

    b_sus = before_summary.get("sustained") or {}
    a_sus = after_summary.get("sustained") or {}
    gc_out: Dict[str, Any] = {}
    for variant in sorted(set(b_sus.keys()) & set(a_sus.keys())):
        bg = (b_sus[variant] or {}).get("gc_log") or {}
        ag = (a_sus[variant] or {}).get("gc_log") or {}
        gc_out[variant] = {
            "before_throughput_ops_sec": b_sus[variant].get("throughput_ops_sec"),
            "after_throughput_ops_sec": a_sus[variant].get("throughput_ops_sec"),
            "before_gc_overhead_pct": bg.get("overhead_pct"),
            "after_gc_overhead_pct": ag.get("overhead_pct"),
            "before_gc_p95_ms": bg.get("p95_ms"),
            "after_gc_p95_ms": ag.get("p95_ms"),
            "before_gc_max_ms": bg.get("max_ms"),
            "after_gc_max_ms": ag.get("max_ms"),
        }
    return {"memory": mem_out, "sustained_gc": gc_out}


def render_comparison_markdown(report: Mapping[str, Any]) -> str:
    """Render a side-by-side Before vs After Kotlin build Markdown report."""
    lines: List[str] = []
    lines.append(f"# Akshar Kotlin Engine Comparison: {report['before_label']} vs {report['after_label']}")
    lines.append("")
    if report.get("provisional"):
        lines.append(
            "> **PROVISIONAL COMPARISON (MACHINE LOADED OR THROTTLED):** "
            + "; ".join(report.get("provisional_reasons") or ["host load check flagged"])
            + ". Repeat on an idle machine for authoritative latency numbers."
        )
        lines.append("")

    # 1. Start-up comparison (if directory comparison)
    startup = report.get("startup_comparison")
    if startup:
        lines.append("## 1. Start-Up / Cold Start (Median ms)")
        lines.append("")
        lines.append("| Profile | Metric | Before (ms) | After (ms) | Delta % |")
        lines.append("| :--- | :--- | ---: | ---: | ---: |")
        for variant, metrics in startup.items():
            for mname, mv in metrics.items():
                lines.append(
                    f"| `{variant}` | `{mname}` | {mv['before_ms']:.1f} | {mv['after_ms']:.1f} | {mv['delta_pct']:+.1f}% |"
                )
        lines.append("")

    # 2. Latency & Allocations (Priority classes first, then remaining classes)
    lines.append("## 2. Warm Latency and Allocations per Operation Class")
    lines.append("")
    lines.append(
        "| Operation Class | Ops/Run | Before p50 (us) | After p50 (us) | p50 Delta | "
        "Before p95 (us) | After p95 (us) | p95 Delta | Alloc/Op Before (B) | Alloc/Op After (B) | Alloc Delta |"
    )
    lines.append("| :--- | ---: | ---: | ---: | :--- | ---: | ---: | :--- | ---: | ---: | ---: |")

    def fmt_ci(d: Mapping[str, Any]) -> str:
        dp = d.get("delta_pct")
        if dp is None:
            return "NOT_MEASURED"
        lo = d.get("ci95_low_pct")
        hi = d.get("ci95_high_pct")
        if lo is not None and hi is not None:
            return f"{dp:+.1f}% [{lo:+.1f}%, {hi:+.1f}%]"
        return f"{dp:+.1f}%"

    lat_map = report["latency_comparison"]
    ordered_classes = [c for c in PRIORITY_CLASSES if c in lat_map] + [
        c for c in sorted(lat_map.keys()) if c not in PRIORITY_CLASSES
    ]
    for cls in ordered_classes:
        row = lat_map[cls]
        if row.get("status") == "missing_in_one_build":
            lines.append(f"| `{cls}` | - | NOT_MEASURED | NOT_MEASURED | - | NOT_MEASURED | NOT_MEASURED | - | - | - | - |")
            continue
        bp50 = row["before_p50_us"]["mean"]
        ap50 = row["after_p50_us"]["mean"]
        bp95 = row["before_p95_us"]["mean"]
        ap95 = row["after_p95_us"]["mean"]
        ba = row.get("before_alloc_bytes_per_op")
        aa = row.get("after_alloc_bytes_per_op")
        ad = row.get("alloc_delta")
        ba_s = f"{ba['mean']:.0f}" if ba and ba.get("mean") is not None else "NOT_MEASURED"
        aa_s = f"{aa['mean']:.0f}" if aa and aa.get("mean") is not None else "NOT_MEASURED"
        ad_s = f"{ad['delta_pct']:+.1f}%" if ad and ad.get("delta_pct") is not None else "-"
        lines.append(
            f"| `{cls}` | {row['op_count_per_run']} | {bp50:.2f} | {ap50:.2f} | {fmt_ci(row['p50_delta'])} | "
            f"{bp95:.2f} | {ap95:.2f} | {fmt_ci(row['p95_delta'])} | {ba_s} | {aa_s} | {ad_s} |"
        )
    lines.append("")

    mem_gc = report.get("memory_and_gc_comparison")
    if mem_gc and (mem_gc.get("memory") or mem_gc.get("sustained_gc")):
        lines.append("## 2b. Memory and Sustained GC Comparison")
        lines.append("")
        if mem_gc.get("memory"):
            lines.append("| Config | Metric | Before (MiB) | After (MiB) | Delta % |")
            lines.append("| :--- | :--- | ---: | ---: | ---: |")
            for cfg, metrics in mem_gc["memory"].items():
                for mname, mv in metrics.items():
                    if mv is None:
                        continue
                    lines.append(
                        f"| `{cfg}` | `{mname}` | {mv['before_mib']:.2f} | {mv['after_mib']:.2f} | {mv['delta_pct']:+.1f}% |"
                    )
            lines.append("")
        if mem_gc.get("sustained_gc"):
            lines.append("| Sustained Profile | Before ops/s | After ops/s | Before GC p95 (ms) | After GC p95 (ms) | Before GC Overhead | After GC Overhead |")
            lines.append("| :--- | ---: | ---: | ---: | ---: | ---: | ---: |")
            for variant, g in mem_gc["sustained_gc"].items():
                lines.append(
                    f"| `{variant}` | {g.get('before_throughput_ops_sec', 0):.1f} | {g.get('after_throughput_ops_sec', 0):.1f} | "
                    f"{g.get('before_gc_p95_ms', 0):.2f} | {g.get('after_gc_p95_ms', 0):.2f} | "
                    f"{g.get('before_gc_overhead_pct', 0):.3f}% | {g.get('after_gc_overhead_pct', 0):.3f}% |"
                )
            lines.append("")

    # 3. Parity gate (proves suggestions did not change)
    par = report.get("parity")
    if par:
        lines.append("## 3. Line-by-Line Suggestion Parity (Proof Suggestions Did Not Change)")
        lines.append("")
        verdict = "EXACT PARITY PASS" if par["exact_parity"] else f"PARITY DIFFS FOUND ({par['diff_count']} steps)"
        lines.append(f"- **Verdict:** `{verdict}`")
        lines.append(
            f"- **Compared steps:** {par['total_compared']} "
            f"(missing in after: {par['missing_in_after']}, extra in after: {par['extra_in_after']})"
        )
        lines.append(f"- **Exact Top-1 match:** {par['overall_top1_match_pct']}%")
        lines.append(f"- **Exact full candidate list match:** {par['overall_full_list_match_pct']}%")
        lines.append(f"- **Exact auto-commit match:** {par['overall_autocommit_match_pct']}%")
        lines.append(f"- **Exact candidates + flags match:** {par['overall_exact_match_pct']}%")
        lines.append("")
        diffs = par.get("first_differences") or []
        if diffs:
            lines.append(f"### First {len(diffs)} Parity Differences")
            lines.append("")
            lines.append("| ID | Op Class | Input | Prev | Before Candidates | After Candidates | Auto (Before vs After) |")
            lines.append("| :--- | :--- | :--- | :--- | :--- | :--- | :--- |")
            for d in diffs:
                bc = ", ".join(d["before_candidates"][:4])
                ac = ", ".join(d["after_candidates"][:4])
                lines.append(
                    f"| `{d['id']}` | `{d['op_class']}` | `{d['composing']}` | `{d.get('prev_word') or ''}` | "
                    f"{bc} | {ac} | `{d.get('before_auto_commit')}` vs `{d.get('after_auto_commit')}` |"
                )
            lines.append("")

    # 4. Accuracy delta (when parity + workload provided)
    if report.get("before_accuracy") and report.get("after_accuracy"):
        lines.append("## 4. Accuracy and Safety Gates")
        lines.append("")
        bacc = report["before_accuracy"]
        aacc = report["after_accuracy"]
        tracks = sorted(set(bacc["tracks"].keys()) | set(aacc["tracks"].keys()))
        lines.append("| Track | Items | Before Top-1 | After Top-1 | Before Top-3 | After Top-3 |")
        lines.append("| :--- | ---: | ---: | ---: | ---: | ---: |")
        for tr in tracks:
            bt = bacc["tracks"].get(tr, {})
            at = aacc["tracks"].get(tr, {})
            def fp(v: Optional[float]) -> str:
                return f"{v * 100.0:.2f}%" if v is not None else "NOT_MEASURED"
            lines.append(
                f"| `{tr}` | {bt.get('total', at.get('total', 0))} | "
                f"{fp(bt.get('top1'))} | {fp(at.get('top1'))} | {fp(bt.get('top3'))} | {fp(at.get('top3'))} |"
            )
        lines.append("")
        bfar = bacc["false_autocorrection"]
        afar = aacc["false_autocorrection"]
        bfar_s = f"{bfar['far'] * 100.0:.2f}% ({bfar['false_corrections']}/{bfar['protected_total']})" if bfar["far"] is not None else "NOT_MEASURED"
        afar_s = f"{afar['far'] * 100.0:.2f}% ({afar['false_corrections']}/{afar['protected_total']})" if afar["far"] is not None else "NOT_MEASURED"
        lines.append(f"- **False Autocorrection Rate (FAR):** Before `{bfar_s}` vs After `{afar_s}`")
        lines.append(
            f"- **Private Session Isolation:** Before `leaks={bacc['private_isolation']['leaks']}` "
            f"vs After `leaks={aacc['private_isolation']['leaks']}`"
        )
        lines.append("")

    return "\n".join(lines)


def resolve_parity_file(directory: pathlib.Path) -> Optional[pathlib.Path]:
    for name in ("parity_baseline.jsonl.gz", "parity_baseline.jsonl", "parity.jsonl.gz", "parity.jsonl"):
        p = directory / name
        if p.is_file():
            return p
    return None


def resolve_metrics_files(directory: pathlib.Path, variant: str) -> List[pathlib.Path]:
    multi = sorted(directory.glob(f"metrics_{variant}_r*.jsonl"))
    if multi:
        return multi
    single = directory / f"metrics_{variant}.jsonl"
    if single.is_file():
        return [single]
    raise FileNotFoundError(f"No metrics_{variant}*.jsonl files found in {directory}")


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Compare two Akshar Kotlin build benchmark results.")
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_score = sub.add_parser("score-single", help="Score accuracy of one parity file against a workload.")
    p_score.add_argument("--workload", type=pathlib.Path, required=True)
    p_score.add_argument("--parity", type=pathlib.Path, required=True)
    p_score.add_argument("--json-out", type=pathlib.Path, default=None)

    def add_common_cmp(p: argparse.ArgumentParser) -> None:
        p.add_argument("--workload", type=pathlib.Path, required=True)
        p.add_argument("--before-label", default="Before")
        p.add_argument("--after-label", default="After")
        p.add_argument("--max-diffs", type=int, default=25)
        p.add_argument("--fail-on-parity-diff", action="store_true")
        p.add_argument("--allow-provisional", action="store_true")
        p.add_argument("--json-out", type=pathlib.Path, default=None)
        p.add_argument("--markdown-out", type=pathlib.Path, default=None)

    p_dirs = sub.add_parser("compare-dirs", help="Compare two baseline/run output directories.")
    add_common_cmp(p_dirs)
    p_dirs.add_argument("--before-dir", type=pathlib.Path, required=True)
    p_dirs.add_argument("--after-dir", type=pathlib.Path, required=True)
    p_dirs.add_argument("--variant", choices=("c2-warm", "c1-only", "c1-smallheap"), default="c2-warm")

    p_files = sub.add_parser("compare-files", help="Compare metrics and parity files directly.")
    add_common_cmp(p_files)
    p_files.add_argument("--before-metrics", type=pathlib.Path, nargs="+", required=True)
    p_files.add_argument("--after-metrics", type=pathlib.Path, nargs="+", required=True)
    p_files.add_argument("--before-parity", type=pathlib.Path, default=None)
    p_files.add_argument("--after-parity", type=pathlib.Path, default=None)

    args = parser.parse_args(argv)
    workload = read_jsonl(args.workload)
    workload_by_id = {str(e["id"]): e for e in workload}

    if args.cmd == "score-single":
        parity = read_jsonl(args.parity)
        acc = score_accuracy(workload, parity)
        out_text = json.dumps(acc, ensure_ascii=False, indent=2) + "\n"
        if args.json_out:
            args.json_out.parent.mkdir(parents=True, exist_ok=True)
            args.json_out.write_text(out_text, encoding="utf-8")
        else:
            print(out_text)
        return 0

    before_summary = None
    after_summary = None
    provisional = False
    provisional_reasons: List[str] = []

    if args.cmd == "compare-dirs":
        before_metrics = resolve_metrics_files(args.before_dir, args.variant)
        after_metrics = resolve_metrics_files(args.after_dir, args.variant)
        before_parity_path = resolve_parity_file(args.before_dir)
        after_parity_path = resolve_parity_file(args.after_dir)
        bs_file = args.before_dir / "baseline_summary.json"
        as_file = args.after_dir / "baseline_summary.json"
        if bs_file.is_file():
            before_summary = json.loads(bs_file.read_text(encoding="utf-8"))
        if as_file.is_file():
            after_summary = json.loads(as_file.read_text(encoding="utf-8"))
        for label, s in (("before", before_summary), ("after", after_summary)):
            if s and s.get("meta", {}).get("provisional"):
                provisional = True
                for r in s["meta"].get("provisional_reasons") or []:
                    provisional_reasons.append(f"{label}: {r}")
        if provisional and not args.allow_provisional:
            print(
                "REFUSED: one or both runs were captured on a loaded/throttled host ("
                + "; ".join(provisional_reasons)
                + "). Pass --allow-provisional to emit a provisional comparison.",
                file=sys.stderr,
            )
            return 3
        before_label = args.before_label
        if before_label == "Before" and before_summary:
            before_label = f"Kotlin {before_summary['meta'].get('git_sha', 'before')} ({args.variant})"
        after_label = args.after_label
        if after_label == "After" and after_summary:
            after_label = f"Kotlin {after_summary['meta'].get('git_sha', 'after')} ({args.variant})"
    else:
        before_metrics = list(args.before_metrics)
        after_metrics = list(args.after_metrics)
        before_parity_path = args.before_parity
        after_parity_path = args.after_parity
        before_label = args.before_label
        after_label = args.after_label

    parity_diff = None
    before_acc = None
    after_acc = None
    if before_parity_path and after_parity_path:
        bp = read_jsonl(before_parity_path)
        ap = read_jsonl(after_parity_path)
        parity_diff = compare_parity(bp, ap, workload_by_id, max_diffs=args.max_diffs)
        before_acc = score_accuracy(workload, bp)
        after_acc = score_accuracy(workload, ap)

    report: Dict[str, Any] = {
        "schema_version": "akshar-kotlin-bench-comparison-v1",
        "before_label": before_label,
        "after_label": after_label,
        "provisional": provisional,
        "provisional_reasons": provisional_reasons,
        "startup_comparison": compare_startup(before_summary, after_summary),
        "memory_and_gc_comparison": compare_memory_and_gc(before_summary, after_summary),
        "latency_comparison": compare_metrics(before_metrics, after_metrics),
        "parity": parity_diff,
        "before_accuracy": before_acc,
        "after_accuracy": after_acc,
    }

    md = render_comparison_markdown(report)
    if args.json_out:
        args.json_out.parent.mkdir(parents=True, exist_ok=True)
        args.json_out.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    if args.markdown_out:
        args.markdown_out.parent.mkdir(parents=True, exist_ok=True)
        args.markdown_out.write_text(md, encoding="utf-8")
    else:
        print(md)

    if args.fail_on_parity_diff and parity_diff is not None and not parity_diff["exact_parity"]:
        print(
            f"PARITY FAILURE: {parity_diff['diff_count']} step(s) differed between {before_label} and {after_label}.",
            file=sys.stderr,
        )
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
