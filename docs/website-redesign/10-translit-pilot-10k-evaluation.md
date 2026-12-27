# Akshar Roman–Nepali Transliteration Dataset — Phase 1 (10,000-Pair) Pilot Evaluation Report

Date: 2026-12-27
Pilot artifact directory (outside git): `/home/blackkspydo/data/raj-projects/akshar-data/translit-dataset/pilot-10k/`
Export bundle: `pilot-1` (`jsonl`, `tsv`, `hf_metadata`, `manifest` across 6 separated buckets)

---

## 1. Executive Summary & Honest Provenance

- **Total usable pairs generated & validated:** **10,119** (`10,000` `lexicon_guided` + `119` organic `claude-sonnet-5-6` shard pairs across all **23** categories, `8,861` distinct near-duplicate groups).
- **Exported clean pilot bundle (`pilot-1`):** **10,036** pairs (`83` pairs with validator doubts/unnatural flags automatically excluded from training export and held in `PENDING_HUMAN_VERIFICATION`).
- **Human-verified count:** **0** (`human_verified: 0`, `human_corrected: 0`). No synthetic or AI-validated row is ever marked `HUMAN_VERIFIED`.
- **Evaluation contamination proof (`claimed_leak_free: true`):**
  - Blocklist loaded **100% complete** (`final_heldout_loaded: true`, `missing_sources: []`): `2,182,356` Aksharantar Roman inputs, `4,212` Nepalipi Roman inputs (Devanagari references never parsed), `10,279` `$AKSHAR_DATA/eval/translit-independent` (`dev` + `validation` + `final-heldout`), and `2,223` repo benchmark rows.
  - **27** candidate pairs were caught and refused for eval overlap.
  - **0 groups, 0 texts, 0 patterns** cross `train` (`8,915`), `validation` (`551`), or `evaluation` (`570`) splits.

---

## 2. All 9 Pilot Measures (§18)

| # | Measure | Measured Value | Details & Honest Caveats |
|---:|---|---:|---|
| 1 | **Linguistic accuracy** | `not measured` (human) | Independent cross-model audit (`antigravity-gemini-4-neon`, `n=120`): **95.83% (`115/120`)** spelling/transliteration correct; rule pass rate without spelling/punctuation flags: `88.68%`; mean rule confidence: `0.8742`. Native human verification pending in Playground Mode J. |
| 2 | **Romanization naturalness** | `not measured` (human) | Independent cross-model audit (`n=120`): **50.00% (`60/120`)** natural on slot-filled `lexicon_guided` frames (see §4). Mean **2.91** Roman variants/row; `1.79%` intentional-typo rows (`2.77%` variants separately labeled `isIntentionalTypo: true`). |
| 3 | **Semantic & phonetic alignment** | **99.89%** | Deterministic sound-alignment pass rate (`0.9858` mean phonetic similarity; `0` rejected as translation drift). |
| 4 | **English preservation** | **100.0%** | `1,899` code-mixed Latin rows + `94` URL/email/handle rows checked; `12` `english_written_in_devanagari` rows flagged for human review. |
| 5 | **Vocabulary diversity** | **4,346** stems | `55,992` running content tokens across all **23** categories (`434–455` rows each); `1,913` hapax legomena; `28.33%` rows contain rare vocabulary; top stem share **4.961%** (enforced `< 5.0%` cap; `383` over-represented candidates refused). |
| 6 | **Duplication rate** | **16.94%** | Refused `796` exact + `1,489` near copies (`677` template-cap hits); `5,331` distinct patterns (largest pattern share `0.296%`); `17.26%` rows in multi-variant groups (max group size `6`). |
| 7 | **Generation cost** | **$0.00** | Zero paid API tokens spent (`prompt_tokens: 0`, `completion_tokens: 0`). |
| 8 | **Processing speed** | **19.45 pairs/s** | On Raspberry Pi 5 (4 ARM64 cores, 7.75 GiB RAM): generation **101.4 pairs/s** (`99.7s`, `366 MiB` peak), validation + Akshar JS diagnostic **24.35 pairs/s** (`408.4s`, `430 MiB` peak), `dedup-split` `1.2s`, `export` `15.2s`. |
| 9 | **Human verification agreement** | `not measured` | Ready to compute via `pipeline.py report --reviewed <website-export.jsonl>` once community Playground Mode J reviews accumulate. |

---

## 3. Local Hardware & Ollama Evaluation (§16)

Measured on the local host via `pipeline.py hardware-check`:
- **Hardware:** Raspberry Pi 5 Model B Rev 1.0 (`aarch64`, 4 CPU cores, 7.75 GiB RAM / 5.06 GiB available, 113.6 GiB free NVMe, no GPU).
- **Ollama:** Not installed / not reachable on `127.0.0.1:11434`.
- **Feasibility verdict:** Models small enough to fit in 5 GiB CPU RAM (1B–2B 4-bit quantized) run at an estimated `20–80 pairs/hour` (52–208 days for 100k pairs) and exhibit weak Nepali `वर्णविन्यास` accuracy. Therefore:
  - Keep deterministic linguistic validation, dedup, Akshar diagnostic, and split/export local on CPU (`~20 pairs/s`, `$0`).
  - For organic sentence generation at Phase 2+ (`100k+`), use **cross-model agent shards** (`export-shards` / `ingest-shards`) or point `--ollama-url` / `--openai-url` at a LAN GPU box running a strong Nepali-capable model (`>= 14B`–`70B`) with a **distinct** model family for validation. Never initiate paid API workloads without explicit approval (`--allow-paid-api`).

---

## 4. Independent Cross-Model Audit Findings & Immediate Improvements Applied

An independent blind audit of 120 pilot pairs by `antigravity-gemini-4-neon` (strictly separate model family from both `lexicon_guided` and `claude-sonnet-5-6`, with scores and Akshar outputs hidden) yielded actionable findings:

1. **Strong transliteration mechanics (`95.83%` correct), 4 concrete defects fixed immediately in `tools/translit-dataset/nepali_content.py`:**
   - Fixed `k garu?` → `के गरूँ?` (1sg) instead of `के गरौँ?` (1pl).
   - Fixed `chowk मा` → `चोकमा` so Nepali words are not left in Latin script.
   - Fixed Hindi-influenced दीर्घ `झूटो` → standard Nepali ह्रस्व `झुटो`.
   - Fixed unrealistic area range (`<n> रोपनी खेत|जोत्` → `<small> रोपनी खेत|जोत्`) and gendered verb mismatch (`हेरिरहेकी थिइन्` → gender-neutral `हेरिरहनुभएको थियो` when paired with ungendered `<name>`).
2. **Slot-filling naturalness ceiling (`50.00%` natural on `lexicon_guided` frames):**
   - Rigid combinatorial frames (`[kin]le [VP1], tara [VP2]`, arbitrary number fills, random food/festival pairings) frequently created semantically incongruous sentences even when orthographically valid.
   - By contrast, the `claude-sonnet-5-6` organic generation shard (`119` pairs) achieved `92.4%` (`110/119`) deterministic high-confidence pass rate and exposed **89.1%** Akshar engine disagreement (`7.67%` mean CER vs `4.79%` overall).
   - **Action for Phase 2 (100k+):** Do **not** scale rigid `lexicon_guided` templates beyond 10k. Require `--pilot-approved` and scale Phase 2+ primarily through **cross-model agent shards or GPU-hosted LLMs** guided by Akshar's vocabulary frequency tracker, validated by a distinct model family, and actively prioritized into Playground Mode J (`रोमन–नेपाली प्रमाणीकरण`) for independent human verification.

---

## 5. Akshar Transliteration Engine Diagnostic Findings (§6 & §10)

Running Akshar's real compiled Kotlin/JS engine (`akshar-core.mjs` + 165k Nepali & 58k English dictionaries) as a diagnostic tool across all `10,119` pairs revealed:
- **Overall engine disagreement:** **6,091 / 10,119 (`60.2%`)**, mean CER **4.79%**.
- **Organic Claude shard disagreement:** **106 / 119 (`89.1%`)**, mean CER **7.67%**.
- **Highest-CER domains (top priorities for active learning & future model improvements):**
  1. `travel_transport`: `9.65%` mean CER (`63.9%` disagree)
  2. `health_fitness`: `7.19%` mean CER (`71.3%` disagree)
  3. `numbers_dates_units`: `7.11%` mean CER (`72.4%` disagree)
  4. `festivals_culture`: `6.49%` mean CER (`75.9%` disagree)
  5. `messenger_chat`: `6.41%` mean CER (`63.5%` disagree)
  6. `colloquial_nepali`: `5.83%` mean CER (`66.4%` disagree)
  7. `family_relationships`: `5.31%` mean CER (`69.9%` disagree)
  8. `government_admin`: `5.19%` mean CER (`73.3%` disagree)
