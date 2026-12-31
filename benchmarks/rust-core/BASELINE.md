# Akshar Kotlin Linguistic Engine Baseline (commit `36bcf5a79`)

> **PROVISIONAL BASELINE (SHARED/LOADED HOST):** Captured while other tasks were active on this machine (1m load average 4.29 > limit 0.75; post-run: 1m load average 2.88 > limit 0.75). Re-run on an idle machine with `benchmarks/rust-core/run.sh full` before taking final before/after deltas.

> **Runtime Disclaimer:** Measured on Linux arm64 **HotSpot JVM 17**, NOT Android ART. HotSpot is not ART (different JIT/AOT compiler, GC, and allocator). The `c1-only` and `c1-smallheap` profiles are rough JVM proxy bounds only, never phone measurements. Physical Android metrics remain `NOT_MEASURED` here.

## 1. Measurement Conditions

- **Profile:** `full` (`measured_full.jsonl`, SHA-256 `451eb30c55998a1e...`)
- **Baseline Commit:** `36bcf5a79` (reference Kotlin engine before optimization)
- **Measured UTC:** `2026-12-31T07:11:03Z` (total duration `542.0 s`)
- **Machine:** `Raspberry Pi 5 Model B Rev 1.0` (`aarch64`, 4 cores, 7937 MiB RAM, Linux `6.8.0-1068-raspi`, pinned core `cpu2`)
- **Runtime:** `openjdk version "17.0.21.1" 2026-11-17 / OpenJDK Runtime Environment Temurin-17.0.21.1+2 (build 17.0.21.1+2)` (`HotSpot JVM`, `-Pakshar.kmpOnly=true`)
- **Host Load (start -> end):** 1m `4.29` -> `2.88`, 5m `4.94` -> `4.09`, CPU busy `1.43%` -> `4.29%`
- **Thermal / Freq (start -> end):** `53.45 C` -> `52.9 C`, governor `ondemand`, ceiling throttled `False` / `False`, vcgencmd `Can't open device file: /dev/vcio`
- **Parity Reference:** `parity_baseline.jsonl.gz` (7879 steps, SHA-256 `aa1067ce4459090b...`)
- **Status:** `PROVISIONAL`

## 2. Priority Targets Spotlight (`c2-warm`)

| Target Area | Metric / Class | p50 | p95 | p99 | Alloc / Op |
| :--- | :--- | ---: | ---: | ---: | ---: |
| **Start-up** | Cold ready (`c2-warm`, 10 procs) | 3625.1 ms | 4263.2 ms | - | - |
| **Start-up (Glide build)** | `glide_build_ms` | 1450.2 ms | - | - | - |
| **Start-up (English+Names)** | `english_load_ms` | 1205.1 ms | - | - | - |
| **Glide** | `glide_path` (49 ops) | 36694.6 us | 101438.1 us | 186953.2 us | 11,828,302 B |
| **Romanized typing** | `romanized_typing` (3870 ops) | 541.1 us | 3927.3 us | 5940.7 us | 145,987 B |
| **Romanized auto-commit** | `auto_commit` (643 ops) | 656.0 us | 4337.7 us | 6483.7 us | 196,522 B |
| **Devanagari compose** | `devanagari_compose` (288 ops) | 13.8 us | 49.7 us | 116.1 us | 1,547 B |
| **Devanagari suggest** | `devanagari_suggest` (185 ops) | 315.8 us | 1989.4 us | 5605.4 us | 80,222 B |
| **Devanagari spelling** | `spelling_faults` (163 ops) | 403.7 us | 4866.2 us | 7875.7 us | 33,346 B |
| **English / mixed** | `mixed_english` (1161 ops) | 398.2 us | 4475.5 us | 8768.4 us | 82,150 B |
| **Next-word prediction** | `next_word` (392 ops) | 199.4 us | 678.9 us | 3786.4 us | 31,961 B |

## 3. Start-Up / Cold Start Breakdown (Fresh OS Processes)

| Profile | Processes | External Wall p50 (ms) | External Wall p95 (ms) | Engine Ready p50 (ms) | AKD Read+Parse (ms) | Aliases+Warmup (ms) | English+Names (ms) | AKLM Map (ms) | Glide Build (ms) | First Key (ms) |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `c2-warm` | 10 | 4108.6 | 4901.8 | 3625.1 | 293.5 | 297.7 | 1205.1 | 98.57 | 1450.2 | 236.32 |
| `c1-smallheap` | 10 | 2023.6 | 2190.4 | 1646.6 | 152.3 | 128.8 | 525.5 | 40.01 | 657.1 | 110.86 |

## 4. Warm Latency, Throughput, CPU, and Allocations by Operation Class

### 4.1 `c2-warm` (5 repeated runs)

| Operation Class | Ops/Run | p50 (us) | p95 (us) | p99 (us) | Mean (us) | Throughput (ops/s) | CPU Total (ms) | Alloc / Op (B) |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `glide_path` | 49 | 36694.60 | 101438.05 | 186953.16 | 43514.00 | 23.0 | 979.69 | 11828302 |
| `romanized_typing` | 3870 | 541.06 | 3927.28 | 5940.73 | 911.18 | 1099.1 | 2547.90 | 145987 |
| `auto_commit` | 643 | 655.98 | 4337.67 | 6483.71 | 1064.84 | 939.3 | 492.21 | 196522 |
| `devanagari_compose` | 288 | 13.82 | 49.70 | 116.14 | 28.92 | 37311.2 | 6.49 | 1547 |
| `devanagari_suggest` | 185 | 315.82 | 1989.43 | 5605.35 | 621.72 | 1613.5 | 77.11 | 80222 |
| `spelling_faults` | 163 | 403.72 | 4866.16 | 7875.75 | 973.46 | 1067.1 | 98.71 | 33346 |
| `mixed_english` | 1161 | 398.19 | 4475.50 | 8768.40 | 856.88 | 1184.0 | 665.93 | 82150 |
| `next_word` | 392 | 199.44 | 678.91 | 3786.37 | 330.19 | 3034.3 | 85.11 | 31961 |
| `backspace_retype` | 223 | 709.24 | 4265.79 | 6321.45 | 1056.60 | 989.9 | 162.46 | 147315 |
| `capitals` | 361 | 555.25 | 3352.54 | 5286.44 | 876.62 | 1171.9 | 234.46 | 141042 |
| `cursor_in_word` | 38 | 223.76 | 2539.94 | 5049.13 | 614.25 | 1703.8 | 14.39 | 56932 |
| `personal_mutate` | 23 | 56.76 | 2968.11 | 3686.39 | 564.05 | 2277.8 | 6.39 | 6668 |
| `personal_words` | 54 | 1927.41 | 14125.51 | 49100.45 | 4645.43 | 311.1 | 81.48 | 207957 |
| `smart_phrase` | 198 | 8.73 | 27.30 | 143.60 | 16.36 | 63887.5 | 3.32 | 382 |
| `smart_phrase_build` | 2 | 6336.73 | 9491.13 | 9771.52 | 6336.73 | 160.9 | 6.10 | 516040 |
| `smart_phrase_search` | 16 | 15636.81 | 32320.63 | 33872.97 | 15572.49 | 64.3 | 119.08 | 319334 |
| `unseen_words` | 213 | 841.94 | 5973.02 | 7769.96 | 1574.46 | 644.2 | 210.15 | 225020 |

### 4.2 `c1-only` (3 repeated runs)

| Operation Class | Ops/Run | p50 (us) | p95 (us) | p99 (us) | Mean (us) | Throughput (ops/s) | CPU Total (ms) | Alloc / Op (B) |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `glide_path` | 49 | 17652.23 | 45515.55 | 76505.27 | 20381.07 | 49.2 | 851.85 | 12016273 |
| `romanized_typing` | 3870 | 423.57 | 1767.98 | 2921.63 | 596.66 | 1676.1 | 2196.22 | 163675 |
| `auto_commit` | 643 | 537.25 | 2109.67 | 3815.74 | 756.78 | 1321.6 | 455.17 | 222296 |
| `devanagari_compose` | 288 | 10.51 | 43.90 | 524.50 | 28.71 | 36084.6 | 5.04 | 1554 |
| `devanagari_suggest` | 185 | 393.49 | 2536.92 | 4570.79 | 707.89 | 1412.8 | 98.43 | 120544 |
| `spelling_faults` | 163 | 258.87 | 1871.29 | 3523.11 | 515.81 | 1938.9 | 68.91 | 33848 |
| `mixed_english` | 1161 | 327.39 | 1267.49 | 2164.47 | 416.04 | 2403.7 | 477.42 | 92028 |
| `next_word` | 392 | 185.35 | 781.13 | 2497.41 | 262.39 | 3821.0 | 76.85 | 32101 |
| `backspace_retype` | 223 | 541.25 | 1232.99 | 1852.40 | 574.17 | 1745.1 | 126.24 | 177560 |
| `capitals` | 361 | 417.24 | 1463.01 | 2234.88 | 535.69 | 1868.3 | 191.56 | 171659 |
| `cursor_in_word` | 38 | 161.79 | 1094.55 | 1483.10 | 304.13 | 3301.9 | 11.19 | 68426 |
| `personal_mutate` | 23 | 31.12 | 1106.54 | 1464.57 | 231.40 | 4443.3 | 3.99 | 6866 |
| `personal_words` | 54 | 793.68 | 4858.57 | 5968.10 | 1557.00 | 644.2 | 57.97 | 232280 |
| `smart_phrase` | 198 | 5.22 | 21.06 | 203.28 | 17.13 | 59529.4 | 2.08 | 382 |
| `smart_phrase_build` | 2 | 3259.82 | 4162.97 | 4243.25 | 3259.82 | 308.1 | 3.90 | 516104 |
| `smart_phrase_search` | 16 | 4404.89 | 7945.94 | 9219.02 | 3877.75 | 257.9 | 54.37 | 319287 |
| `unseen_words` | 213 | 656.46 | 4157.98 | 5310.95 | 1159.42 | 870.0 | 198.47 | 280598 |

### 4.3 `c1-smallheap` (3 repeated runs)

| Operation Class | Ops/Run | p50 (us) | p95 (us) | p99 (us) | Mean (us) | Throughput (ops/s) | CPU Total (ms) | Alloc / Op (B) |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `glide_path` | 49 | 18855.37 | 42877.38 | 76558.21 | 21134.15 | 47.3 | 845.76 | 12016273 |
| `romanized_typing` | 3870 | 438.69 | 1817.34 | 2929.37 | 612.08 | 1635.7 | 2262.19 | 163675 |
| `auto_commit` | 643 | 556.78 | 2039.17 | 3517.40 | 761.66 | 1315.1 | 469.10 | 222296 |
| `devanagari_compose` | 288 | 10.71 | 51.01 | 675.70 | 34.86 | 31781.1 | 5.35 | 1554 |
| `devanagari_suggest` | 185 | 390.34 | 1990.59 | 5390.58 | 681.90 | 1466.7 | 101.28 | 120544 |
| `spelling_faults` | 163 | 317.64 | 2385.01 | 4182.50 | 616.20 | 1691.5 | 78.58 | 33848 |
| `mixed_english` | 1161 | 342.54 | 1347.24 | 2349.25 | 453.64 | 2206.4 | 505.92 | 92028 |
| `next_word` | 392 | 184.26 | 753.59 | 2145.49 | 262.21 | 3813.8 | 78.16 | 32101 |
| `backspace_retype` | 223 | 562.01 | 1185.69 | 1777.05 | 579.39 | 1734.3 | 128.63 | 177560 |
| `capitals` | 361 | 414.96 | 1478.52 | 2199.11 | 534.51 | 1873.8 | 189.96 | 171659 |
| `cursor_in_word` | 38 | 165.20 | 1151.87 | 1350.13 | 318.88 | 3140.1 | 11.46 | 68426 |
| `personal_mutate` | 23 | 38.09 | 932.67 | 1214.10 | 200.96 | 5040.1 | 4.01 | 6866 |
| `personal_words` | 54 | 784.36 | 4711.14 | 5627.48 | 1460.50 | 686.2 | 57.51 | 232280 |
| `smart_phrase` | 198 | 5.03 | 21.45 | 155.46 | 15.62 | 67960.3 | 1.91 | 382 |
| `smart_phrase_build` | 2 | 2223.01 | 2547.52 | 2576.37 | 2223.01 | 462.3 | 3.55 | 516104 |
| `smart_phrase_search` | 16 | 4764.81 | 8810.03 | 10303.63 | 4027.88 | 249.2 | 54.32 | 319287 |
| `unseen_words` | 213 | 622.80 | 2281.64 | 4512.89 | 976.28 | 1025.7 | 191.19 | 280598 |

## 5. Memory Footprint (Live Heap, RssAnon, RssFile, PSS, Peak VmHWM)

| Configuration | Phase | Live Heap (MiB) | Non-Heap (MiB) | RssAnon (MiB) | RssFile (MiB) | Total RSS (MiB) | PSS (MiB) | Private Dirty (MiB) | Peak VmHWM (MiB) |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `c2-core-only` | `before_load` | 1.21 | 3.88 | 26.71 | 18.40 | 45.11 | 35.87 | 27.45 | 45.11 |
| `c2-core-only` | `after_load_idle` | 16.02 | 10.01 | 78.26 | 20.83 | 99.09 | 89.13 | 78.31 | 99.09 |
| `c2-core-only` | `active_mid_run` | 51.86 | 19.32 | 136.93 | 21.00 | 157.94 | 147.99 | 136.99 | 157.94 |
| `c2-core-only` | `after_run_post_gc` | 40.03 | 22.71 | 147.37 | 21.00 | 168.38 | 158.40 | 147.40 | 168.38 |
| `c2-core-and-glide` | `before_load` | 1.21 | 3.88 | 30.11 | 18.40 | 48.50 | 39.73 | 31.31 | 48.50 |
| `c2-core-and-glide` | `after_load_idle` | 24.16 | 11.83 | 95.12 | 20.95 | 116.06 | 106.10 | 95.16 | 116.06 |
| `c2-core-and-glide` | `active_mid_run` | 62.52 | 19.85 | 155.52 | 20.95 | 176.46 | 166.50 | 155.54 | 176.46 |
| `c2-core-and-glide` | `after_run_post_gc` | 49.83 | 20.70 | 173.25 | 21.01 | 194.26 | 184.22 | 173.27 | 194.26 |
| `c1-smallheap-core-only` | `before_load` | 1.03 | 4.12 | 28.24 | 17.16 | 45.40 | 36.82 | 28.84 | 45.40 |
| `c1-smallheap-core-only` | `after_load_idle` | 17.02 | 8.27 | 62.02 | 19.54 | 81.55 | 72.41 | 62.05 | 81.55 |
| `c1-smallheap-core-only` | `active_mid_run` | 54.17 | 12.16 | 113.55 | 19.65 | 133.20 | 124.07 | 113.59 | 133.20 |
| `c1-smallheap-core-only` | `after_run_post_gc` | 40.04 | 12.53 | 114.52 | 19.65 | 134.17 | 125.02 | 114.55 | 134.17 |
| `c1-smallheap-core-and-glide` | `before_load` | 1.03 | 3.55 | 28.09 | 17.16 | 45.25 | 36.53 | 28.54 | 45.25 |
| `c1-smallheap-core-and-glide` | `after_load_idle` | 24.14 | 8.59 | 77.32 | 19.64 | 96.96 | 87.83 | 77.36 | 96.96 |
| `c1-smallheap-core-and-glide` | `active_mid_run` | 51.77 | 11.80 | 117.81 | 19.64 | 137.46 | 128.34 | 117.86 | 137.46 |
| `c1-smallheap-core-and-glide` | `after_run_post_gc` | 49.65 | 12.52 | 123.03 | 19.64 | 142.68 | 133.55 | 123.06 | 142.68 |

## 6. Sustained Typing and GC Pause Behaviour

| Profile | Duration (s) | Total Ops | Overall Throughput (ops/s) | GC Pauses | Full GCs | GC p50 (ms) | GC p95 (ms) | GC Max (ms) | GC Overhead (%) | Heap Drift (start -> end MiB) |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | :--- |
| `c2-warm` | 60.0 | 30909 | 514.9 | 177 | 0 | 1.51 | 6.87 | 12.47 | 0.718% | 54.08 -> 56.71 |
| `c1-smallheap` | 60.0 | 92301 | 1538.1 | 640 | 0 | 1.02 | 1.95 | 9.94 | 1.210% | 53.89 -> 59.73 |

## 7. Reference Accuracy and Safety Gates

| Evaluation Track | Items | Top-1 | Top-3 | Top-5 |
| :--- | ---: | ---: | ---: | ---: |
| `backspace_retype` | 12 | 100.00% | 100.00% | 100.00% |
| `capitals` | 50 | 100.00% | 100.00% | 100.00% |
| `english_preserve` | 121 | 100.00% | 100.00% | 100.00% |
| `glide` | 49 | 97.96% | 100.00% | 100.00% |
| `next_word` | 45 | 93.33% | 97.78% | 97.78% |
| `next_word_sentence` | 262 | 13.36% | 22.90% | 26.72% |
| `personal_word` | 17 | 70.59% | 88.24% | 94.12% |
| `romanized_sentence_word` | 380 | 96.58% | 98.16% | 98.42% |
| `romanized_word` | 329 | 99.39% | 99.70% | 100.00% |
| `spelling_typo` | 80 | 97.50% | 97.50% | 97.50% |
| `unicode` | 25 | 100.00% | 100.00% | 100.00% |

- **False Autocorrection Rate (FAR):** `0.00% (0/70)`
- **Smart Phrase Accuracy:** `100.00% (36/36, false positives: 0)`
- **Private Session Isolation:** `PASS` (leaks: 0/4)

## 8. Caveats and Not Measured Here

- **Single-core pinning vs C2 JIT:** Pinning the whole JVM with `taskset -c` keeps `c1-only` and `c1-smallheap` tight (~1-2% CV), while `c2-warm` background C2 compiler threads compete with the main thread on the pinned core during the measured loop (inflating `c2-warm` wall time relative to `total_cpu_ms`). Compare before/after runs with both `--variant c1-only` and `--variant c2-warm`, plus `alloc_bytes_per_op` (which is immune to host CPU load).
- **Post-run live heap scope:** `after_load_idle` is captured before reading the JSONL workload (pure engine heap). `after_run_post_gc` retains the in-memory parsed `workloadEvents` list (~24 MiB on `measured_full.jsonl`, ~9 MiB on `measured_smoke.jsonl`) alongside lazy engine caches, so use `after_load_idle` for absolute engine heap and `after_run_post_gc` for relative before/after deltas on identical workloads.
- **Glide and Smart Phrase mirrors:** `GlideMirror.kt` mirrors `app/`'s pure-Kotlin `GlideGestureMatcher.kt` and `AksharSwipeTypingPolicy.kt`, and `SmartPhraseMirror.kt` mirrors `SmartPhraseIndex.kt` from `feat/smart-phrase` (`32bce54f4`), because `-Pakshar.kmpOnly=true` excludes `:app`. Changes inside `:core:nepali-linguistics` are measured directly; changes inside `app/`'s glide matcher must be synced to `GlideMirror.kt` or moved into `:core:nepali-linguistics`.
- **Provisional benchmark datasets and synthetic polylines:** Accuracy tracks reuse Akshar's provisional curated datasets (`0.1.0-seed` + `0.2.0-expanded`, awaiting native linguist review), and `glide_path` uses seeded synthetic QWERTY polylines rather than human touch logs.
- **Android ART, mobile PSS, battery, and touch-to-frame latency:** `NOT_MEASURED` on this Raspberry Pi 5 (no Android SDK or phone attached).
