# Akshar Kotlin Engine Benchmark Schemas (`v1`)

All files are UTF-8 encoded, Unicode NFC normalized, and use newline-delimited JSON (JSONL, plain or `.jsonl.gz`) or standard JSON.

## 1. Workload Event Stream (`akshar-rust-bench-workload-v1`)

Generated deterministically by `generate_workloads.py` (pinned by SHA-256 in `workloads/MANIFEST.json`).
Each line is one event inside a recorded typing session (`session_id`).

Common fields:

| Field | Type | Meaning |
| :--- | :--- | :--- |
| `id` | `string` | Unique step ID (`wu-*`, `ms-*`, `mf-*`, `ho-*`) |
| `session_id` | `string` | Active input session identifier |
| `op` | `string` | Engine API operation to execute |
| `op_class` | `string` | Operation class bucket for metrics aggregation |
| `text_before` | `string` | Editor text before cursor, including `composing` |
| `text_after` | `string` | Editor text after cursor (non-empty for `cursor_in_word`) |
| `composing` | `string` | Active composing token at cursor |
| `prev_word` | `string \| null` | Word immediately before `composing` |
| `prev_prev_word` | `string \| null` | Word two positions before `composing` |
| `max_candidates` | `int` | Row limit (`8` suggest, `5` spelling, `4` auto-commit) |
| `is_private_session` | `bool` | Incognito/sensitive session flag |
| `can_use_personal_data` | `bool` | Whether personal overlay may be read |
| `timed` | `bool` | `true` for measured steps, `false` for session control |
| `eval` | `object \| omitted` | Optional ground truth; runner MUST ignore this field during execution |

Priority operation classes:
- `glide_path`: 2D QWERTY polylines through `GlideGestureMatcher` + `AksharSwipeTypingPolicy` fusion
- `romanized_typing` and `auto_commit`: `RomanizedNepaliTransliterator.transliterate` (Architecture A + AKLM + English engine)
- `devanagari_compose`, `devanagari_suggest`, `spelling_faults`: `DevanagariUnicodeComposer`, `NepaliWordPredictor`, `NepaliAutocorrectEngine`
- `mixed_english`: code-switched tokens + `EnglishWordEngine.suggest`
- `next_word`: post-space bigram/trigram prediction with AKLM
- Plus `capitals`, `backspace_retype`, `cursor_in_word`, `personal_words`, `personal_mutate`, `smart_phrase`, `smart_phrase_build`, `smart_phrase_search`, `unseen_words`.

## 2. Per-Class Metrics (`akshar-kotlin-bench-metrics-v1`, JSONL)

Strictly one JSON object per line, one line per measured `op_class`:

```json
{
  "schema_version": "akshar-kotlin-bench-metrics-v1",
  "engine": "kotlin-jvm",
  "engine_variant": "c2-warm",
  "op_class": "romanized_typing",
  "count": 3870,
  "p50_us": 450.123,
  "p95_us": 1820.500,
  "p99_us": 3910.200,
  "mean_us": 680.410,
  "min_us": 22.100,
  "max_us": 9420.000,
  "total_wall_ms": 2633.187,
  "total_cpu_ms": 2590.110,
  "throughput_ops_sec": 1469.70,
  "alloc_measured": true,
  "alloc_bytes_total": 541205120,
  "alloc_bytes_per_op": 139846.28
}
```

Percentiles use R-7 linear interpolation (`rank = (n - 1) * p / 100`).

## 3. Line-by-Line Parity Stream (`akshar-kotlin-bench-parity-v1`, JSONL / `.jsonl.gz`)

Strictly one JSON line per timed event in exact workload order, holding the FULL candidate list and flags (`text`, `confidence`, `is_auto_commit`, `is_verbatim`, `auto_commit`, `output_text`) so two Kotlin builds can be compared line by line to prove an optimization did not change suggestions.

## 4. Baseline Summary (`akshar-kotlin-bench-baseline-v1`, JSON)

Written to `baseline_summary.json` with host load/thermal/throttling metadata, cold-start breakdown, repeated-run latency/allocation summaries (`c2-warm`, `c1-only`, `c1-smallheap`), multi-phase memory snapshots (`live_heap_bytes`, `rss_anon_kb`, `rss_file_kb`, `pss_total_kb`, `private_dirty_kb`, `vm_hwm_kb`), sustained typing GC pause stats, and accuracy/FAR/privacy results.
