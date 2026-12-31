# Akshar Kotlin Linguistic Engine Benchmark Harness

Reproducible JVM benchmark harness for measuring Akshar's Kotlin linguistic engine **before and after**
optimization changes, with a line-by-line full-candidate parity file that proves suggestions did not change.

Priority areas covered: **Glide**, **Romanized typing**, **Devanagari typing**, **English**, and **Start-up**
(plus spelling faults, backspace/retype, cursor in word, personal words, next word, Smart Phrase, and unseen words).

## Commands: Before and After a Kotlin Change

### 1. Fast Smoke Run (~1 minute)

```bash
# On an idle machine:
benchmarks/rust-core/run.sh smoke --raw-out-dir "$AKSHAR_SCRATCH/rust-core/after-smoke"

# On a shared/loaded machine (marks output PROVISIONAL instead of refusing):
benchmarks/rust-core/run.sh smoke --raw-out-dir "$AKSHAR_SCRATCH/rust-core/after-smoke" --allow-provisional
```

### 2. Full Run (Before / Baseline, or After an Optimization)

```bash
# Refresh the committed baseline (on an idle machine):
benchmarks/rust-core/run.sh full

# Measure an optimized Kotlin build into a separate directory:
benchmarks/rust-core/run.sh full \
  --raw-out-dir "$AKSHAR_SCRATCH/rust-core/after-full" \
  --markdown-out "$AKSHAR_SCRATCH/rust-core/after-full/REPORT.md"
```

### 3. Compare Two Kotlin Builds (Speedup + Exact Suggestion Parity Gate)

Compare your new full run directly against the committed baseline at `36bcf5a79` (`benchmarks/rust-core/raw/`):

```bash
benchmarks/rust-core/run.sh compare \
  --before-dir benchmarks/rust-core/raw \
  --after-dir "$AKSHAR_SCRATCH/rust-core/after-full" \
  --fail-on-parity-diff
```

To compare two smoke runs (or select `--variant c1-only` / `c1-smallheap`, or allow comparing provisional runs):

```bash
benchmarks/rust-core/run.sh compare \
  --profile smoke \
  --before-dir "$AKSHAR_SCRATCH/rust-core/before-smoke" \
  --after-dir "$AKSHAR_SCRATCH/rust-core/after-smoke" \
  --fail-on-parity-diff
```

Add `--allow-provisional` if either directory was captured on a loaded machine (otherwise `compare` refuses with exit `3`).

Or compare two individual metrics/parity files directly:

```bash
benchmarks/rust-core/run.sh compare-files \
  --workload "$AKSHAR_SCRATCH/rust-core/workloads/measured_full.jsonl" \
  --before-metrics benchmarks/rust-core/raw/metrics_c2-warm_r*.jsonl \
  --after-metrics "$AKSHAR_SCRATCH/rust-core/after-full"/metrics_c2-warm_r*.jsonl \
  --before-parity benchmarks/rust-core/raw/parity_baseline.jsonl.gz \
  --after-parity "$AKSHAR_SCRATCH/rust-core/after-full/parity_baseline.jsonl.gz" \
  --fail-on-parity-diff
```

`--fail-on-parity-diff` exits `1` and prints the first 25 differing steps if any candidate text, order,
`auto_commit`, or `is_verbatim` flag changed between the two Kotlin builds.

### 4. Tooling Unit Tests

```bash
benchmarks/rust-core/run.sh test
```

## Layout

- [`generate_workloads.py`](generate_workloads.py): seeded, reproducible workload generator (`warmup`, `measured_smoke`, `measured_full`, `heldout_final`).
- [`workloads/MANIFEST.json`](workloads/MANIFEST.json): SHA-256 checksums, event counts, sources, and licences.
- [`workloads/sample_events.jsonl`](workloads/sample_events.jsonl): one example event of each operation type.
- [`jvm-runner/`](jvm-runner/): standalone Kotlin JVM runner compiled outside `commonMain`/`jvmMain` via `:core:nepali-linguistics:prepareRustBench`.
- [`system_guard.py`](system_guard.py): load, CPU busy %, thermal, cpufreq throttling, and `taskset` core pinning guard.
- [`compare_builds.py`](compare_builds.py): compares two Kotlin builds (startup, warm p50/p95/p99 + 95% CIs, allocations/op, accuracy/FAR, and line-by-line parity).
- [`run_baseline.py`](run_baseline.py) and [`run.sh`](run.sh): one-command `smoke`, `full`, `compare`, and `test` entrypoints.
- [`BASELINE.md`](BASELINE.md) and `raw/`: Kotlin baseline report at commit `36bcf5a79`, compact per-run metrics, and gzipped full parity file.
