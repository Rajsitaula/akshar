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

"""Orchestrator for Akshar Kotlin linguistic engine before-and-after benchmarks.

Measures the existing Kotlin engine on JVM across:
  - Cold start / start-up breakdown across fresh OS processes
  - Warm latency, throughput, CPU time, and allocations per op across all
    operation classes (highlighting Glide, Romanized typing, Devanagari typing,
    English, and Start-up) under C2-warm, C1-only, and C1-smallheap JVM bounds
  - Full candidate-list parity stream (`parity_baseline.jsonl.gz`) so every
    Kotlin optimization can be checked line by line for zero suggestion drift
  - Idle, active, post-GC, and peak memory (live heap, RssAnon, RssFile, PSS, VmHWM)
  - Sustained typing with HotSpot GC pause log parsing and heap drift tracking

Pure Python 3 standard library.
"""

from __future__ import annotations

import argparse
import gzip
import json
import math
import os
import pathlib
import re
import statistics
import subprocess
import sys
import time
from typing import Any, Dict, List, Mapping, Optional, Sequence, Tuple

THIS_DIR = pathlib.Path(__file__).resolve().parent
REPO_ROOT = THIS_DIR.parents[1]
sys.path.insert(0, str(THIS_DIR))

import compare_builds as cmp_mod  # noqa: E402
import generate_workloads as wl_mod  # noqa: E402
import system_guard as guard_mod  # noqa: E402

GC_PAUSE_RE = re.compile(r"^\[(\d+(?:\.\d+)?)s\].*Pause\s+[^\n]*?\s(\d+(?:\.\d+)?)ms\s*$")


def default_assets(repo_root: pathlib.Path) -> Dict[str, pathlib.Path]:
    return {
        "ne_akd": repo_root / "app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd",
        "ne_aliases": repo_root / "app/src/main/assets/ime/dict/ne_NP/akshar_ne_aliases_v1.tsv",
        "ne_roman": repo_root / "app/src/main/assets/ime/dict/ne_NP/akshar_ne_roman_v1.tsv",
        "en_dict": repo_root / "app/src/main/assets/ime/dict/en_US/akshar_en_v1.tsv",
        "names": repo_root / "app/src/main/assets/ime/dict/names/akshar_names_v1.txt",
        "aklm": repo_root / "app/src/main/assets/ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm",
        "layout": repo_root / "app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/characters/nepali_romanized.json",
    }


def jvm_profiles(small_heap_mb: int, is_smoke: bool = False) -> Dict[str, Dict[str, Any]]:
    return {
        "c2-warm": {
            "label": "HotSpot C2-warm (default tiered JIT, 512 MiB heap)",
            "jvm_flags": ["-Xms64m", "-Xmx512m"],
            "warmup_passes": 10 if is_smoke else 45,
        },
        "c1-only": {
            "label": "HotSpot C1-only (-XX:TieredStopAtLevel=1, 512 MiB heap; proxy bound without C2)",
            "jvm_flags": ["-XX:TieredStopAtLevel=1", "-Xms64m", "-Xmx512m"],
            "warmup_passes": 2 if is_smoke else 3,
        },
        "c1-smallheap": {
            "label": (
                f"HotSpot C1-only + small heap (-XX:TieredStopAtLevel=1 -Xms32m -Xmx{small_heap_mb}m; "
                "rough Pi JVM proxy bound for constrained phones, NOT Android ART)"
            ),
            "jvm_flags": ["-XX:TieredStopAtLevel=1", "-Xms32m", f"-Xmx{small_heap_mb}m"],
            "warmup_passes": 2 if is_smoke else 3,
        },
    }


def git_head_sha(repo_root: pathlib.Path) -> str:
    try:
        res = subprocess.run(
            ["git", "-C", str(repo_root), "rev-parse", "--short=9", "HEAD"],
            capture_output=True,
            text=True,
            check=True,
        )
        return res.stdout.strip()
    except Exception:
        return "unknown"


def percentile_r7(values: Sequence[float], p: float) -> float:
    if not values:
        return 0.0
    s = sorted(float(v) for v in values)
    if len(s) == 1:
        return s[0]
    rank = (len(s) - 1) * (p / 100.0)
    lo = math.floor(rank)
    hi = math.ceil(rank)
    if lo == hi:
        return s[lo]
    return s[lo] + (s[hi] - s[lo]) * (rank - lo)


def parse_gc_pause_log(
    gc_log_path: pathlib.Path,
    duration_s: float,
    uptime_start_s: Optional[float] = None,
    uptime_end_s: Optional[float] = None,
) -> Dict[str, Any]:
    """Parse HotSpot -Xlog:gc* unified log for individual STW pauses within the measured window."""
    if not gc_log_path.is_file():
        return {"log_found": False, "pause_count": 0}
    pauses: List[float] = []
    full_gc_count = 0
    for line in gc_log_path.read_text(encoding="utf-8", errors="replace").splitlines():
        if "System.gc()" in line:
            continue
        m = GC_PAUSE_RE.search(line)
        if m:
            ts = float(m.group(1))
            if uptime_start_s is not None and ts < uptime_start_s:
                continue
            if uptime_end_s is not None and ts > uptime_end_s:
                continue
            pauses.append(float(m.group(2)))
            if "Pause Full" in line:
                full_gc_count += 1
    total_ms = sum(pauses)
    overhead_pct = (total_ms / (duration_s * 1000.0) * 100.0) if duration_s > 0 else 0.0
    return {
        "log_found": True,
        "pause_count": len(pauses),
        "full_gc_count": full_gc_count,
        "total_pause_ms": round(total_ms, 3),
        "overhead_pct": round(overhead_pct, 4),
        "p50_ms": round(percentile_r7(pauses, 50.0), 3) if pauses else 0.0,
        "p95_ms": round(percentile_r7(pauses, 95.0), 3) if pauses else 0.0,
        "p99_ms": round(percentile_r7(pauses, 99.0), 3) if pauses else 0.0,
        "max_ms": round(max(pauses), 3) if pauses else 0.0,
        "mean_ms": round(statistics.mean(pauses), 3) if pauses else 0.0,
    }


def run_runner_cmd(
    base_cmd: Sequence[str],
    run_args: Sequence[str],
    pin_core: Optional[int],
    cwd: pathlib.Path,
) -> Tuple[float, subprocess.CompletedProcess[str]]:
    full_cmd = guard_mod.pinned_command([*base_cmd, *run_args], pin_core)
    t0 = time.perf_counter()
    res = subprocess.run(full_cmd, cwd=str(cwd), capture_output=True, text=True, check=False)
    wall_ms = (time.perf_counter() - t0) * 1000.0
    if res.returncode != 0:
        raise RuntimeError(
            f"Runner failed (exit {res.returncode}): {' '.join(full_cmd)}\n"
            f"STDOUT:\n{res.stdout}\nSTDERR:\n{res.stderr}"
        )
    return wall_ms, res


def kotlin_base_cmd(
    java_bin: str,
    classpath: str,
    jvm_flags: Sequence[str],
    extra_jvm_flags: Sequence[str] = (),
) -> List[str]:
    return [java_bin, *jvm_flags, *extra_jvm_flags, "-cp", classpath, "org.akshar.bench.KotlinBenchRunner"]


def build_common_run_args(
    assets: Mapping[str, pathlib.Path],
    *,
    workload: Optional[pathlib.Path] = None,
    warmup: Optional[pathlib.Path] = None,
    warmup_passes: int = 3,
    metrics_out: Optional[pathlib.Path] = None,
    parity_out: Optional[pathlib.Path] = None,
    summary_out: pathlib.Path,
    engine_variant: str,
    mode: str,
    enable_glide: bool = True,
    sustained_seconds: Optional[int] = None,
    bucket_seconds: Optional[int] = None,
) -> List[str]:
    args = [
        "run",
        "--mode", mode,
        "--ne-akd", str(assets["ne_akd"]),
        "--ne-aliases", str(assets["ne_aliases"]),
        "--ne-roman", str(assets["ne_roman"]),
        "--en-dict", str(assets["en_dict"]),
        "--names", str(assets["names"]),
        "--aklm", str(assets["aklm"]),
        "--layout", str(assets["layout"]),
        "--summary-out", str(summary_out),
        "--engine-name", "kotlin-jvm",
        "--engine-variant", engine_variant,
        "--enable-glide", "true" if enable_glide else "false",
    ]
    if workload is not None:
        args.extend(["--workload", str(workload)])
    if warmup is not None:
        args.extend(["--warmup", str(warmup), "--warmup-passes", str(warmup_passes)])
    if metrics_out is not None:
        args.extend(["--metrics-out", str(metrics_out)])
    if parity_out is not None:
        args.extend(["--parity-out", str(parity_out)])
    if sustained_seconds is not None:
        args.extend(["--sustained-seconds", str(sustained_seconds)])
    if bucket_seconds is not None:
        args.extend(["--bucket-seconds", str(bucket_seconds)])
    return args


def ensure_workloads(repo_root: pathlib.Path, workloads_dir: pathlib.Path) -> Dict[str, pathlib.Path]:
    manifest_path = repo_root / "benchmarks/rust-core/workloads/MANIFEST.json"
    needed = ["warmup.jsonl", "measured_smoke.jsonl", "measured_full.jsonl", "heldout_final.jsonl"]
    if not all((workloads_dir / f).is_file() for f in needed):
        rc = wl_mod.main([
            "--repo-root", str(repo_root),
            "--out-dir", str(workloads_dir),
            "--verify-manifest", str(manifest_path),
        ])
        if rc != 0:
            raise RuntimeError("Workload generation or SHA-256 verification failed")
    else:
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        for fname in needed:
            actual = wl_mod.sha256_file(workloads_dir / fname)
            expected = manifest["files"][fname]["sha256"]
            if actual != expected:
                raise RuntimeError(f"Workload SHA-256 mismatch for {fname}: {actual} != {expected}")
    return {name.replace(".jsonl", ""): workloads_dir / name for name in needed}


def gzip_copy(src: pathlib.Path, dst: pathlib.Path) -> int:
    dst.parent.mkdir(parents=True, exist_ok=True)
    with src.open("rb") as fin, gzip.open(dst, "wb", compresslevel=9) as fout:
        while True:
            chunk = fin.read(65536)
            if not chunk:
                break
            fout.write(chunk)
    return dst.stat().st_size


def mb(b: Optional[int]) -> str:
    if b is None or b < 0:
        return "NOT_MEASURED"
    return f"{b / (1024.0 * 1024.0):.2f}"


def mb_from_kb(kb: Optional[int]) -> str:
    if kb is None or kb < 0:
        return "NOT_MEASURED"
    return f"{kb / 1024.0:.2f}"


def render_baseline_markdown(bundle: Mapping[str, Any]) -> str:
    lines: List[str] = []
    meta = bundle["meta"]
    lines.append(f"# Akshar Kotlin Linguistic Engine Baseline (commit `{meta['git_sha']}`)")
    lines.append("")
    if meta["provisional"]:
        lines.append(
            "> **PROVISIONAL BASELINE (SHARED/LOADED HOST):** Captured while other tasks were active on this machine ("
            + "; ".join(meta["provisional_reasons"])
            + "). Re-run on an idle machine with `benchmarks/rust-core/run.sh full` before taking final before/after deltas."
        )
        lines.append("")
    lines.append(
        "> **Runtime Disclaimer:** Measured on Linux arm64 **HotSpot JVM 17**, NOT Android ART. "
        "HotSpot is not ART (different JIT/AOT compiler, GC, and allocator). The `c1-only` and `c1-smallheap` "
        "profiles are rough JVM proxy bounds only, never phone measurements. Physical Android metrics remain `NOT_MEASURED` here."
    )
    lines.append("")

    # 1. Measurement Conditions
    start_snap = meta["host_start"]["snapshot"]
    end_snap = meta["host_end"]
    mach = start_snap["machine"]
    lines.append("## 1. Measurement Conditions")
    lines.append("")
    lines.append(f"- **Profile:** `{meta['profile']}` (`{meta['workload_name']}`, SHA-256 `{meta['workload_sha256'][:16]}...`)")
    lines.append(f"- **Baseline Commit:** `{meta['git_sha']}` (reference Kotlin engine before optimization)")
    lines.append(f"- **Measured UTC:** `{meta['measured_at_utc']}` (total duration `{meta['total_duration_s']:.1f} s`)")
    lines.append(
        f"- **Machine:** `{mach['cpu_model']}` (`{mach['arch']}`, {mach['cpu_count']} cores, "
        f"{mach['mem_total_mb']} MiB RAM, Linux `{mach['kernel']}`, pinned core `cpu{mach['pin_core']}`)"
    )
    lines.append(f"- **Runtime:** `{meta['java_version']}` (`HotSpot JVM`, `-Pakshar.kmpOnly=true`)")
    lines.append(
        f"- **Host Load (start -> end):** 1m `{start_snap['loadavg']['load1']}` -> `{end_snap['loadavg']['load1']}`, "
        f"5m `{start_snap['loadavg']['load5']}` -> `{end_snap['loadavg']['load5']}`, "
        f"CPU busy `{start_snap['cpu_busy_pct']}%` -> `{end_snap['cpu_busy_pct']}%`"
    )
    lines.append(
        f"- **Thermal / Freq (start -> end):** `{start_snap['cpu_temp_c']} C` -> `{end_snap['cpu_temp_c']} C`, "
        f"governor `{start_snap['cpufreq'].get('governor')}`, "
        f"ceiling throttled `{start_snap['cpufreq'].get('ceiling_throttled')}` / `{end_snap['cpufreq'].get('ceiling_throttled')}`, "
        f"vcgencmd `{start_snap['vcgencmd'].get('raw') or start_snap['vcgencmd'].get('reason')}`"
    )
    lines.append(f"- **Parity Reference:** `{meta['parity_file']}` ({meta['parity_steps']} steps, SHA-256 `{meta['parity_sha256'][:16]}...`)")
    lines.append(f"- **Status:** `{'PROVISIONAL' if meta['provisional'] else 'CLEAN_IDLE'}`")
    lines.append("")

    # 2. Priority Classes Spotlight (Glide, Romanized, Devanagari, English, Start-up)
    c2 = bundle["warm_profiles"]["c2-warm"]["by_op_class"]
    cs_c2 = bundle["cold_start"]["c2-warm"]
    lines.append("## 2. Priority Targets Spotlight (`c2-warm`)")
    lines.append("")
    lines.append("| Target Area | Metric / Class | p50 | p95 | p99 | Alloc / Op |")
    lines.append("| :--- | :--- | ---: | ---: | ---: | ---: |")
    lines.append(
        f"| **Start-up** | Cold ready (`c2-warm`, {cs_c2['processes']} procs) | "
        f"{cs_c2['total_ready_ms']['median']:.1f} ms | {cs_c2['total_ready_p95_ms']:.1f} ms | - | - |"
    )
    lines.append(
        f"| **Start-up (Glide build)** | `glide_build_ms` | "
        f"{cs_c2['glide_build_ms']['median']:.1f} ms | - | - | - |"
    )
    lines.append(
        f"| **Start-up (English+Names)** | `english_load_ms` | "
        f"{cs_c2['english_load_ms']['median']:.1f} ms | - | - | - |"
    )
    spotlight = [
        ("**Glide**", "glide_path"),
        ("**Romanized typing**", "romanized_typing"),
        ("**Romanized auto-commit**", "auto_commit"),
        ("**Devanagari compose**", "devanagari_compose"),
        ("**Devanagari suggest**", "devanagari_suggest"),
        ("**Devanagari spelling**", "spelling_faults"),
        ("**English / mixed**", "mixed_english"),
        ("**Next-word prediction**", "next_word"),
    ]
    for label, cls in spotlight:
        if cls not in c2:
            continue
        r = c2[cls]
        alloc = f"{r['alloc_bytes_per_op']['mean']:,.0f} B" if r.get("alloc_bytes_per_op") else "NOT_MEASURED"
        lines.append(
            f"| {label} | `{cls}` ({r['op_count_per_run']} ops) | "
            f"{r['p50_us']['mean']:.1f} us | {r['p95_us']['mean']:.1f} us | {r['p99_us']['mean']:.1f} us | {alloc} |"
        )
    lines.append("")

    # 3. Cold Start Breakdown
    lines.append("## 3. Start-Up / Cold Start Breakdown (Fresh OS Processes)")
    lines.append("")
    lines.append(
        "| Profile | Processes | External Wall p50 (ms) | External Wall p95 (ms) | Engine Ready p50 (ms) | "
        "AKD Read+Parse (ms) | Aliases+Warmup (ms) | English+Names (ms) | AKLM Map (ms) | Glide Build (ms) | First Key (ms) |"
    )
    lines.append("| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |")
    for variant, cs in bundle["cold_start"].items():
        lines.append(
            f"| `{variant}` | {cs['processes']} | {cs['external_wall_ms']['median']:.1f} | "
            f"{cs['external_wall_p95_ms']:.1f} | {cs['total_ready_ms']['median']:.1f} | "
            f"{cs['akd_read_parse_ms']['median']:.1f} | {cs['aliases_warmup_ms']['median']:.1f} | "
            f"{cs['english_load_ms']['median']:.1f} | {cs['aklm_map_ms']['median']:.2f} | "
            f"{cs['glide_build_ms']['median']:.1f} | {cs['first_key_ms']['median']:.2f} |"
        )
    lines.append("")

    # 4. Warm Latency, Throughput, CPU, and Allocations
    lines.append("## 4. Warm Latency, Throughput, CPU, and Allocations by Operation Class")
    lines.append("")
    for idx, variant in enumerate(("c2-warm", "c1-only", "c1-smallheap"), start=1):
        if variant not in bundle["warm_profiles"]:
            continue
        vdata = bundle["warm_profiles"][variant]
        lines.append(f"### 4.{idx} `{variant}` ({vdata['repeats']} repeated runs)")
        lines.append("")
        lines.append(
            "| Operation Class | Ops/Run | p50 (us) | p95 (us) | p99 (us) | Mean (us) | "
            "Throughput (ops/s) | CPU Total (ms) | Alloc / Op (B) |"
        )
        lines.append("| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |")
        ordered = [c for c in cmp_mod.PRIORITY_CLASSES if c in vdata["by_op_class"]] + [
            c for c in sorted(vdata["by_op_class"].keys()) if c not in cmp_mod.PRIORITY_CLASSES
        ]
        for cls in ordered:
            row = vdata["by_op_class"][cls]
            p50 = row["p50_us"]["mean"]
            p95 = row["p95_us"]["mean"]
            p99 = row["p99_us"]["mean"]
            mean_v = row["mean_us"]["mean"]
            tp = row["throughput_ops_sec"]["mean"]
            cpu = row["total_cpu_ms"]["mean"]
            alloc = f"{row['alloc_bytes_per_op']['mean']:.0f}" if row.get("alloc_bytes_per_op") else "NOT_MEASURED"
            lines.append(
                f"| `{cls}` | {row['op_count_per_run']} | {p50:.2f} | {p95:.2f} | {p99:.2f} | "
                f"{mean_v:.2f} | {tp:.1f} | {cpu:.2f} | {alloc} |"
            )
        lines.append("")

    # 5. Memory Footprint
    lines.append("## 5. Memory Footprint (Live Heap, RssAnon, RssFile, PSS, Peak VmHWM)")
    lines.append("")
    lines.append(
        "| Configuration | Phase | Live Heap (MiB) | Non-Heap (MiB) | RssAnon (MiB) | "
        "RssFile (MiB) | Total RSS (MiB) | PSS (MiB) | Private Dirty (MiB) | Peak VmHWM (MiB) |"
    )
    lines.append("| :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |")
    for cfg_name, mem_map in bundle["memory"].items():
        for phase in ("before_load", "after_load_idle", "active_mid_run", "after_run_post_gc"):
            snap = mem_map.get(phase)
            if not snap:
                continue
            lines.append(
                f"| `{cfg_name}` | `{phase}` | {mb(snap.get('live_heap_bytes'))} | "
                f"{mb(snap.get('non_heap_bytes'))} | {mb_from_kb(snap.get('rss_anon_kb'))} | "
                f"{mb_from_kb(snap.get('rss_file_kb'))} | {mb_from_kb(snap.get('rss_total_kb'))} | "
                f"{mb_from_kb(snap.get('pss_total_kb'))} | {mb_from_kb(snap.get('private_dirty_kb'))} | "
                f"{mb_from_kb(snap.get('vm_hwm_kb'))} |"
            )
    lines.append("")

    # 6. Sustained Typing & GC Pauses
    lines.append("## 6. Sustained Typing and GC Pause Behaviour")
    lines.append("")
    lines.append(
        "| Profile | Duration (s) | Total Ops | Overall Throughput (ops/s) | GC Pauses | Full GCs | "
        "GC p50 (ms) | GC p95 (ms) | GC Max (ms) | GC Overhead (%) | Heap Drift (start -> end MiB) |"
    )
    lines.append("| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | :--- |")
    for variant, sus in bundle["sustained"].items():
        gc = sus["gc_log"]
        buckets = sus.get("buckets") or []
        drift = (
            f"{mb(buckets[0]['live_heap_bytes'])} -> {mb(buckets[-1]['live_heap_bytes'])}"
            if len(buckets) >= 2
            else "NOT_MEASURED"
        )
        lines.append(
            f"| `{variant}` | {sus['duration_s']:.1f} | {sus['total_ops']} | {sus['throughput_ops_sec']:.1f} | "
            f"{gc.get('pause_count', 0)} | {gc.get('full_gc_count', 0)} | {gc.get('p50_ms', 0.0):.2f} | "
            f"{gc.get('p95_ms', 0.0):.2f} | {gc.get('max_ms', 0.0):.2f} | {gc.get('overhead_pct', 0.0):.3f}% | {drift} |"
        )
    lines.append("")

    # 7. Reference Accuracy & Safety Gates
    acc = bundle["accuracy"]
    lines.append("## 7. Reference Accuracy and Safety Gates")
    lines.append("")
    lines.append("| Evaluation Track | Items | Top-1 | Top-3 | Top-5 |")
    lines.append("| :--- | ---: | ---: | ---: | ---: |")
    for track, st in sorted(acc["tracks"].items()):
        def fp(v: Optional[float]) -> str:
            return f"{v * 100.0:.2f}%" if v is not None else "NOT_MEASURED"
        lines.append(f"| `{track}` | {st['total']} | {fp(st['top1'])} | {fp(st['top3'])} | {fp(st['top5'])} |")
    lines.append("")
    far = acc["false_autocorrection"]
    sp = acc["smart_phrase"]
    priv = acc["private_isolation"]
    far_s = f"{far['far'] * 100.0:.2f}% ({far['false_corrections']}/{far['protected_total']})" if far["far"] is not None else "NOT_MEASURED"
    sp_s = f"{sp['accuracy'] * 100.0:.2f}% ({sp['correct']}/{sp['total']}, false positives: {sp['false_positives']})" if sp["accuracy"] is not None else "NOT_MEASURED"
    lines.append(f"- **False Autocorrection Rate (FAR):** `{far_s}`")
    lines.append(f"- **Smart Phrase Accuracy:** `{sp_s}`")
    lines.append(
        f"- **Private Session Isolation:** `{'PASS' if priv['pass'] else 'FAIL'}` "
        f"(leaks: {priv['leaks']}/{priv['total']})"
    )
    lines.append("")

    # 8. Caveats & Not Measured Here
    lines.append("## 8. Caveats and Not Measured Here")
    lines.append("")
    lines.append("- **Single-core pinning vs C2 JIT:** Pinning the whole JVM with `taskset -c` keeps `c1-only` and `c1-smallheap` tight (~1-2% CV), while `c2-warm` background C2 compiler threads compete with the main thread on the pinned core during the measured loop (inflating `c2-warm` wall time relative to `total_cpu_ms`). Compare before/after runs with both `--variant c1-only` and `--variant c2-warm`, plus `alloc_bytes_per_op` (which is immune to host CPU load).")
    lines.append("- **Post-run live heap scope:** `after_load_idle` is captured before reading the JSONL workload (pure engine heap). `after_run_post_gc` retains the in-memory parsed `workloadEvents` list (~24 MiB on `measured_full.jsonl`, ~9 MiB on `measured_smoke.jsonl`) alongside lazy engine caches, so use `after_load_idle` for absolute engine heap and `after_run_post_gc` for relative before/after deltas on identical workloads.")
    lines.append("- **Glide and Smart Phrase mirrors:** `GlideMirror.kt` mirrors `app/`'s pure-Kotlin `GlideGestureMatcher.kt` and `AksharSwipeTypingPolicy.kt`, and `SmartPhraseMirror.kt` mirrors `SmartPhraseIndex.kt` from `feat/smart-phrase` (`32bce54f4`), because `-Pakshar.kmpOnly=true` excludes `:app`. Changes inside `:core:nepali-linguistics` are measured directly; changes inside `app/`'s glide matcher must be synced to `GlideMirror.kt` or moved into `:core:nepali-linguistics`.")
    lines.append("- **Provisional benchmark datasets and synthetic polylines:** Accuracy tracks reuse Akshar's provisional curated datasets (`0.1.0-seed` + `0.2.0-expanded`, awaiting native linguist review), and `glide_path` uses seeded synthetic QWERTY polylines rather than human touch logs.")
    lines.append("- **Android ART, mobile PSS, battery, and touch-to-frame latency:** `NOT_MEASURED` on this Raspberry Pi 5 (no Android SDK or phone attached).")
    lines.append("")
    return "\n".join(lines)


def run_baseline_suite(args: argparse.Namespace) -> int:
    t_suite_start = time.perf_counter()
    repo_root = args.repo_root.resolve()
    scratch_dir = args.scratch_dir.resolve()
    scratch_dir.mkdir(parents=True, exist_ok=True)
    raw_dir = args.raw_out_dir.resolve()
    raw_dir.mkdir(parents=True, exist_ok=True)

    classpath = args.classpath_file.read_text(encoding="utf-8").strip()
    assets = default_assets(repo_root)
    is_smoke = args.profile == "smoke"

    try:
        host_start = guard_mod.check_or_refuse(
            pin_core=args.pin_core,
            allow_provisional=args.allow_provisional,
        )
    except guard_mod.MachineLoadedError as exc:
        print(f"REFUSED: {exc}", file=sys.stderr)
        print("Re-run on an idle host or pass --allow-provisional to record provisional results.", file=sys.stderr)
        return 3

    provisional = bool(host_start["provisional"])
    provisional_reasons = list(host_start["provisional_reasons"])

    workloads = ensure_workloads(repo_root, scratch_dir / "workloads")
    wl_key = "measured_smoke" if is_smoke else "measured_full"
    wl_path = workloads[wl_key]
    wu_path = workloads["warmup"]
    wl_sha = wl_mod.sha256_file(wl_path)

    profiles = jvm_profiles(args.small_heap_mb, is_smoke=is_smoke)
    run_scratch = scratch_dir / f"run-{args.profile}-{int(time.time())}"
    run_scratch.mkdir(parents=True, exist_ok=True)

    # 1. Cold start across fresh OS processes (interleaved across profiles)
    cold_procs = 2 if is_smoke else args.cold_processes
    cold_variants = ("c2-warm", "c1-smallheap")
    cold_buckets: Dict[str, Dict[str, List[float]]] = {
        v: {k: [] for k in ("ext", "ready", "akd_rp", "alias_w", "en", "aklm", "glide", "first")}
        for v in cold_variants
    }
    for idx in range(cold_procs):
        order = cold_variants if idx % 2 == 0 else tuple(reversed(cold_variants))
        for variant in order:
            pinfo = profiles[variant]
            s_out = run_scratch / f"cold_{variant}_{idx}.json"
            base = kotlin_base_cmd(args.java_bin, classpath, pinfo["jvm_flags"])
            rargs = build_common_run_args(
                assets,
                summary_out=s_out,
                engine_variant=variant,
                mode="cold",
                enable_glide=True,
            )
            w_ms, _ = run_runner_cmd(base, rargs, args.pin_core, repo_root)
            data = json.loads(s_out.read_text(encoding="utf-8"))
            lt = data["load_timing_ms"]
            cb = cold_buckets[variant]
            cb["ext"].append(w_ms)
            cb["ready"].append(float(lt["total_ready_ms"]))
            cb["akd_rp"].append(float(lt["akd_read_ms"]) + float(lt["akd_parse_ms"]))
            cb["alias_w"].append(float(lt["aliases_attach_ms"]) + float(lt["warmup_indexes_ms"]))
            cb["en"].append(float(lt["english_load_ms"]))
            cb["aklm"].append(float(lt["aklm_map_ms"]))
            cb["glide"].append(float(lt["glide_build_ms"]))
            cb["first"].append(float(lt["first_key_ms"]))
    cold_results: Dict[str, Any] = {}
    for variant in cold_variants:
        cb = cold_buckets[variant]
        cold_results[variant] = {
            "processes": cold_procs,
            "external_wall_ms": cmp_mod.summarize_samples(cb["ext"]),
            "external_wall_p95_ms": round(percentile_r7(cb["ext"], 95.0), 2),
            "total_ready_ms": cmp_mod.summarize_samples(cb["ready"]),
            "total_ready_p95_ms": round(percentile_r7(cb["ready"], 95.0), 2),
            "akd_read_parse_ms": cmp_mod.summarize_samples(cb["akd_rp"]),
            "aliases_warmup_ms": cmp_mod.summarize_samples(cb["alias_w"]),
            "english_load_ms": cmp_mod.summarize_samples(cb["en"]),
            "aklm_map_ms": cmp_mod.summarize_samples(cb["aklm"]),
            "glide_build_ms": cmp_mod.summarize_samples(cb["glide"]),
            "first_key_ms": cmp_mod.summarize_samples(cb["first"]),
        }

    # 2. Warm latency, throughput, CPU, allocations, accuracy & full parity
    warm_repeats_by_variant = (
        {"c2-warm": 1, "c1-only": 1, "c1-smallheap": 1}
        if is_smoke
        else {"c2-warm": args.repeats, "c1-only": min(3, args.repeats), "c1-smallheap": min(3, args.repeats)}
    )
    max_reps = max(warm_repeats_by_variant.values())
    warm_variants = ("c2-warm", "c1-only", "c1-smallheap")
    warm_metric_files: Dict[str, List[pathlib.Path]] = {v: [] for v in warm_variants}
    canonical_parity_path: Optional[pathlib.Path] = None

    for rep in range(max_reps):
        order = warm_variants if rep % 2 == 0 else tuple(reversed(warm_variants))
        for variant in order:
            if rep >= warm_repeats_by_variant[variant]:
                continue
            pinfo = profiles[variant]
            m_out = run_scratch / f"warm_{variant}_r{rep}_metrics.jsonl"
            p_out = run_scratch / f"warm_{variant}_r{rep}_parity.jsonl" if (variant == "c2-warm" and rep == 0) else None
            s_out = run_scratch / f"warm_{variant}_r{rep}_summary.json"
            base = kotlin_base_cmd(args.java_bin, classpath, pinfo["jvm_flags"])
            rargs = build_common_run_args(
                assets,
                workload=wl_path,
                warmup=wu_path,
                warmup_passes=pinfo["warmup_passes"],
                metrics_out=m_out,
                parity_out=p_out,
                summary_out=s_out,
                engine_variant=variant,
                mode="warm",
                enable_glide=True,
            )
            run_runner_cmd(base, rargs, args.pin_core, repo_root)
            warm_metric_files[variant].append(m_out)
            if p_out is not None:
                canonical_parity_path = p_out

    warm_results: Dict[str, Any] = {}
    for variant in warm_variants:
        pinfo = profiles[variant]
        m_files = warm_metric_files[variant]
        agg = cmp_mod.aggregate_metrics_runs(m_files)
        clean_agg = {
            cls: {k: v for k, v in row.items() if not k.endswith("_raw")}
            for cls, row in agg.items()
        }
        warm_results[variant] = {
            "label": pinfo["label"],
            "jvm_flags": pinfo["jvm_flags"],
            "repeats": len(m_files),
            "by_op_class": clean_agg,
        }
        # Save every repeat's metrics JSONL in raw/ so compare_builds.py computes exact 95% CIs!
        for rep_idx, mf in enumerate(m_files):
            (raw_dir / f"metrics_{variant}_r{rep_idx}.jsonl").write_text(
                mf.read_text(encoding="utf-8"),
                encoding="utf-8",
            )
        (raw_dir / f"metrics_{variant}.jsonl").write_text(
            m_files[0].read_text(encoding="utf-8"),
            encoding="utf-8",
        )

    assert canonical_parity_path is not None
    parity_gz_path = raw_dir / "parity_baseline.jsonl.gz"
    gzip_copy(canonical_parity_path, parity_gz_path)
    parity_sha = wl_mod.sha256_file(canonical_parity_path)
    workload_events = cmp_mod.read_jsonl(wl_path)
    parity_events = cmp_mod.read_jsonl(canonical_parity_path)
    accuracy = cmp_mod.score_accuracy(workload_events, parity_events)

    # 3. Memory probes (core-only vs core+glide)
    memory_results: Dict[str, Any] = {}
    mem_matrix = (
        [
            ("c2-core-and-glide", "c2-warm", True),
            ("c1-smallheap-core-only", "c1-smallheap", False),
        ]
        if is_smoke
        else [
            ("c2-core-only", "c2-warm", False),
            ("c2-core-and-glide", "c2-warm", True),
            ("c1-smallheap-core-only", "c1-smallheap", False),
            ("c1-smallheap-core-and-glide", "c1-smallheap", True),
        ]
    )
    for cfg_name, variant, glide_on in mem_matrix:
        pinfo = profiles[variant]
        s_out = run_scratch / f"mem_{cfg_name}.json"
        base = kotlin_base_cmd(args.java_bin, classpath, pinfo["jvm_flags"])
        rargs = build_common_run_args(
            assets,
            workload=wl_path,
            warmup=wu_path,
            warmup_passes=1,
            summary_out=s_out,
            engine_variant=variant,
            mode="memory-only",
            enable_glide=glide_on,
        )
        run_runner_cmd(base, rargs, args.pin_core, repo_root)
        memory_results[cfg_name] = json.loads(s_out.read_text(encoding="utf-8"))["memory"]

    # 4. Sustained typing with GC pause logging
    sustained_results: Dict[str, Any] = {}
    sus_configs = (
        [("c2-warm", 10, 4)]
        if is_smoke
        else [
            ("c2-warm", args.sustained_seconds, 10),
            ("c1-smallheap", args.sustained_seconds, 10),
        ]
    )
    for variant, dur_s, bkt_s in sus_configs:
        pinfo = profiles[variant]
        gc_log = run_scratch / f"gc_{variant}.log"
        if gc_log.exists():
            gc_log.unlink()
        m_out = run_scratch / f"sus_{variant}_metrics.jsonl"
        s_out = run_scratch / f"sus_{variant}_summary.json"
        base = kotlin_base_cmd(
            args.java_bin,
            classpath,
            pinfo["jvm_flags"],
            extra_jvm_flags=[f"-Xlog:gc*:file={gc_log}:uptime,level,tags"],
        )
        rargs = build_common_run_args(
            assets,
            workload=wl_path,
            warmup=wu_path,
            warmup_passes=3 if is_smoke else pinfo["warmup_passes"],
            metrics_out=m_out,
            summary_out=s_out,
            engine_variant=variant,
            mode="sustained",
            enable_glide=True,
            sustained_seconds=dur_s,
            bucket_seconds=bkt_s,
        )
        run_runner_cmd(base, rargs, args.pin_core, repo_root)
        sdata = json.loads(s_out.read_text(encoding="utf-8"))
        exec_info = sdata["execution"]
        wall_s = exec_info["measured_wall_ms"] / 1000.0
        tot_ops = int(exec_info["total_timed_ops"])
        sustained_results[variant] = {
            "requested_s": dur_s,
            "duration_s": round(wall_s, 2),
            "total_ops": tot_ops,
            "throughput_ops_sec": round(tot_ops / wall_s, 2) if wall_s > 0 else 0.0,
            "gc_mxbean_count": exec_info["gc_count_delta"],
            "gc_mxbean_time_ms": exec_info["gc_time_ms_delta"],
            "gc_log": parse_gc_pause_log(
                gc_log,
                wall_s,
                uptime_start_s=exec_info.get("uptime_start_s"),
                uptime_end_s=exec_info.get("uptime_end_s"),
            ),
            "buckets": sdata.get("sustained_buckets") or [],
        }

    host_end = guard_mod.capture_system_snapshot(pin_core=args.pin_core, sample_cpu=True)
    end_ok, end_reasons = guard_mod.evaluate_health(host_end)
    if not end_ok:
        provisional = True
        for r in end_reasons:
            if r not in provisional_reasons:
                provisional_reasons.append(f"post-run: {r}")

    java_ver_lines = [
        ln.strip()
        for ln in subprocess.run([args.java_bin, "-version"], capture_output=True, text=True, check=False).stderr.splitlines()
        if ln.strip() and not ln.strip().startswith("Picked up ")
    ]
    java_ver = " / ".join(java_ver_lines[:2]) if java_ver_lines else "unknown"

    bundle = {
        "schema_version": "akshar-kotlin-bench-baseline-v1",
        "meta": {
            "profile": args.profile,
            "workload_name": f"{wl_key}.jsonl",
            "workload_sha256": wl_sha,
            "git_sha": git_head_sha(repo_root),
            "measured_at_utc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
            "total_duration_s": round(time.perf_counter() - t_suite_start, 2),
            "java_version": java_ver,
            "parity_file": parity_gz_path.name,
            "parity_steps": len(parity_events),
            "parity_sha256": parity_sha,
            "parity_gz_bytes": parity_gz_path.stat().st_size,
            "provisional": provisional,
            "provisional_reasons": provisional_reasons,
            "host_start": host_start,
            "host_end": host_end,
        },
        "cold_start": cold_results,
        "warm_profiles": warm_results,
        "memory": memory_results,
        "sustained": sustained_results,
        "accuracy": accuracy,
    }

    (raw_dir / "baseline_summary.json").write_text(
        json.dumps(bundle, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    (raw_dir / "accuracy.json").write_text(
        json.dumps(accuracy, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    if args.markdown_out:
        md = render_baseline_markdown(bundle)
        args.markdown_out.parent.mkdir(parents=True, exist_ok=True)
        args.markdown_out.write_text(md, encoding="utf-8")

    print(
        f"Baseline ({args.profile}) finished in {bundle['meta']['total_duration_s']:.1f}s "
        f"[{'PROVISIONAL' if provisional else 'CLEAN_IDLE'}] "
        f"parity={len(parity_events)} steps ({parity_gz_path.stat().st_size} B gz) -> {raw_dir}"
    )
    return 0


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Akshar Kotlin engine benchmark orchestrator.")
    parser.add_argument("--repo-root", type=pathlib.Path, default=REPO_ROOT)
    parser.add_argument(
        "--scratch-dir",
        type=pathlib.Path,
        default=pathlib.Path(os.environ.get("AKSHAR_SCRATCH", "/home/blackkspydo/data/raj-projects/akshar-data/scratch")) / "rust-core",
    )
    parser.add_argument(
        "--java-bin",
        default=os.environ.get("JAVA_HOME", "/home/blackkspydo/data/.ktools/jdk-17.0.21.1+2") + "/bin/java",
    )
    parser.add_argument(
        "--classpath-file",
        type=pathlib.Path,
        default=REPO_ROOT / "core/nepali-linguistics/build/rust-bench/classpath.txt",
    )
    parser.add_argument("--profile", choices=("smoke", "full"), default="smoke")
    parser.add_argument("--pin-core", type=int, default=2)
    parser.add_argument("--repeats", type=int, default=5)
    parser.add_argument("--cold-processes", type=int, default=10)
    parser.add_argument("--sustained-seconds", type=int, default=60)
    parser.add_argument("--small-heap-mb", type=int, default=96)
    parser.add_argument("--allow-provisional", action="store_true")
    parser.add_argument("--raw-out-dir", type=pathlib.Path, default=THIS_DIR / "raw")
    parser.add_argument("--markdown-out", type=pathlib.Path, default=THIS_DIR / "BASELINE.md")

    args = parser.parse_args(argv)
    return run_baseline_suite(args)


if __name__ == "__main__":
    raise SystemExit(main())
