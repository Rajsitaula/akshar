# Akshar — Large-Scale Synthetic Roman–Nepali Transliteration Dataset & Community Verification Contract

Date: 2026-12-27
Status: Authoritative shared contract for `tools/translit-dataset/`, `website/db/migrations/012_roman_nepali_translit_dataset.sql`, `website/api/internal/translit/`, and `website/src/**`.

## 1. Governing Invariants (Non-Negotiable)
1. **Zero conflation of synthetic and human-verified data:** Nothing generated or automatically validated may ever receive `verification_status = 'HUMAN_VERIFIED'`. Independent human agreement (`>= 2` independent reviewers, or trusted reviewer + 1 agreeing reviewer) is mandatory.
2. **Zero eval contamination:** Never read Nepalipi Devanagari references or Aksharantar splits as training inputs. Load Nepalipi / Aksharantar Romanized inputs and all `$AKSHAR_DATA/eval/translit-independent/{dev,validation,final-heldout}` sentences/words + `eval_exclusions` as hard exclusion blocklists.
3. **Group-locked split isolation:** Every variant and near-duplicate shares a `sentence_group_id`. Once a group is assigned to `train`, `validation`, or `evaluation` in `translit_group_splits`, that assignment is append-only and immutable forever. `EVALUATION_RESERVED` groups can never enter `train` or `validation`.
4. **Akshar engine is a diagnostic tool only:** Running Akshar's compiled Kotlin/JS engine (`akshar-core.mjs`) computes `akshar_engine_output`, `akshar_disagrees`, and `akshar_cer` to surface Akshar weaknesses for active-learning prioritization. Disagreement never auto-rejects a pair, and agreement never auto-verifies one.
5. **Transliteration != grammar correction / translation:** `unicode_text` preserves the intended spoken/typed colloquial wording. Any grammatical polish is stored strictly in `corrected_grammar_text` and never silently replaces `unicode_text`.
6. **Mixed Nepali–English preservation:** English words, technical terms, URLs, emails, usernames, and product names remain in Latin script when intended, recorded in `language_spans`.
7. **Zero paid API spend without explicit approval:** Offline generation defaults to local/provider-independent providers (`ollama`, `agent_batch`, `lexicon_guided`); paid API providers refuse to run unless explicitly unlocked.
8. **Blind verification & anti-self-review:** Reviewers never see prior votes, confidence scores, or Akshar engine outputs. Mode B (`blind_convert`) hides the AI Unicode target until after submission. Contributors cannot validate their own proposed corrections (enforced in both API and PostgreSQL trigger).

## 2. Dataset Lifecycle States (§11)
`SYNTHETIC_RAW`, `SYNTHETIC_VALIDATED`, `SYNTHETIC_HIGH_CONFIDENCE`, `PENDING_HUMAN_VERIFICATION`, `HUMAN_CORRECTED`, `HUMAN_VERIFIED`, `MULTIPLE_VALID_TARGETS`, `QUARANTINED`, `REJECTED`, `TRAINING_APPROVED`, `EVALUATION_RESERVED`.

## 3. 23 Sentence Categories (§3)
`everyday_conversation`, `family_relationships`, `social_media`, `messenger_chat`, `education_exams`, `business_office`, `shopping_finance`, `technology_programming`, `agriculture_rural`, `health_fitness`, `travel_transport`, `nepali_literature`, `news_journalism`, `government_admin`, `festivals_culture`, `regional_expressions`, `colloquial_nepali`, `formal_informal`, `questions_commands`, `humour_idioms`, `numbers_dates_units`, `names_places`, `mixed_nepali_english`.

## 4. Database Schema (`012_roman_nepali_translit_dataset.sql`)
- `translit_dataset_batches`: ingestion batch provenance, phase (`phase1_10k`..`phase5_5m`), provider/model, metrics.
- `translit_sentences`: canonical §13 record (`id`, `sentence_group_id`, `roman_text`, `unicode_text`, immutable `original_roman_text`/`original_unicode_text`, `alternative_unicode_targets`, `alternative_roman_variants`, `corrected_grammar_text`, `language_spans`, `category`, `register`, `length_bucket`, `difficulty`, `has_code_mix`, `has_intentional_typo`, `is_ambiguous`, `vocabulary_coverage`, `roman_variant_tags`, `generation_method`, `generation_model`, `validation_method`, `validation_model`, `akshar_engine_output`, `akshar_engine_version`, `akshar_disagrees`, `akshar_cer`, `confidence_score`, `validator_agreement`, `quality_flags`, `moderation_flags`, `moderation_flagged`, `verification_status`, `priority_score`, `is_audit_sample`, `required_reviews`, `human_review_count`, `escalated_to_moderator`, `active_revision_no`, `provenance`, `license`, `dataset_split`).
- `translit_revisions` (append-only): immutable versioned Unicode/alternative/grammar revision log.
- `translit_reviews`: Mode A/B/C/D human reviews, verdicts (`completely_correct`, `minor_error`, `incorrect`, `another_valid_form`, `unnatural_sentence`, `inappropriate`, `skip`), DB trigger `translit_no_self_correction_review`.
- `translit_roman_contributions`: Mode C human-typed mobile Roman variants.
- `translit_lifecycle_events` (append-only): audit trail of every status transition.
- `translit_group_splits` (append-only): `sentence_group_id` -> `train | validation | evaluation`.
- `translit_dataset_exports` & `translit_dataset_export_items`: versioned immutable export bundles (`jsonl`, `tsv`, `hf_metadata`, `manifest`) across separate buckets (`synthetic_train`, `synthetic_validated`, `human_verified`, `human_corrected`, `validation`, `evaluation`).
- `translit_user_metrics` & `translit_pipeline_config`: reviewer agreement, trusted linguistic reviewer flag, active-learning thresholds, audit sample rate.
- Expanded `points_ledger` reasons (`translit_review_confirmed`, `translit_correction_accepted`, `translit_blind_verified`, `translit_roman_contributed`) + 3 badges (`roman_verifier`, `blind_transliterator`, `roman_collector`).

## 5. HTTP API Contract (`/api/v1/translit/*` & `/api/v1/admin/translit/*`)

### Community Verification (`/api/v1/translit/*`)
- `GET /api/v1/translit/queue?mode=verify_pair|blind_convert|unicode_to_roman|validate_alternatives&category=&limit=10` (Level: `User`)
  - Returns `{ ok, mode, items: [{ sentenceId, sentenceGroupId, revisionNo, category, difficulty, register, hasCodeMix, isAmbiguous, romanText, unicodeText?, languageSpans?, alternativeTargets?, romanVariantCount? }] }`.
  - **Mode B (`blind_convert`) MUST OMIT `unicodeText` and `alternativeTargets` completely.**
  - **Never returns `confidenceScore`, `aksharEngineOutput`, `aksharDisagrees`, `humanReviewCount`, or prior votes.**
- `POST /api/v1/translit/{id}/review` (Level: `User`, body cap 16 KiB)
  - Body: `{ reviewMode, revisionNo, verdict?, proposedUnicode?, proposedRoman?, acceptedTargets?, correctedGrammar?, reviewDurationMs?, notes? }`.
  - Returns `{ ok, reviewId, verificationStatus, consensusReached, pointsAwarded, comparison?: { submittedUnicode, referenceUnicode, exactMatch, normalizedMatch, cer } }` (`comparison` populated only AFTER Mode B blind submission!).
- `GET /api/v1/translit/stats` (Level: `Anyone`): public honest summary counts (distinguishing synthetic vs human-verified).

### Moderation & Administration (`/api/v1/admin/translit/*`)
- `GET /api/v1/admin/translit/analytics` (Level: `Moderator`): all 13 §17 metrics (`totalPairs`, `uniqueRoman`, `uniqueUnicode`, `byStatus`, `autoValidated`, `humanVerified`, `humanCorrected`, `multipleValidTargets`, `rejected`, `quarantined`, `vocabCoverageCount`, `romanizationDiversityAvg`, `humanVerificationAccuracy`, `reviewerAgreementRate`, `generationErrorRate`, `aksharDisagreementRate`, `auditSampleErrorRate`, `dailyGrowth`, `categoryDistribution`, `flaggedUsers`).
- `GET /api/v1/admin/translit/sentences` (Level: `Moderator`): filterable by `status`, `category`, `difficulty`, `codeMix`, `aksharDisagrees`, `escalated`, `flagged`, `auditSample`, `q`, pagination (`cursor`, `limit`).
- `GET /api/v1/admin/translit/sentences/{id}` (Level: `Moderator`): full provenance, revisions, reviews, Roman contributions, Akshar diagnostic, lifecycle events.
- `POST /api/v1/admin/translit/sentences/{id}/state` (Level: `Moderator`): `{ state, reason, clearModeration?, override? }` (enforces `HUMAN_VERIFIED` or `MULTIPLE_VALID_TARGETS` before `TRAINING_APPROVED`/`EVALUATION_RESERVED` unless explicit `override` + `reason`, and checks `translit_group_splits`).
- `PATCH /api/v1/admin/translit/sentences/{id}/edit` (Level: `Moderator`): append immutable moderator revision (`unicodeText`, `alternativeUnicodeTargets`, `correctedGrammarText`, `notes`).
- `POST /api/v1/admin/translit/batches` (Level: `Admin`, body cap 4 MiB): ingest validated synthetic JSONL/JSON batch with automatic exact dedup and `eval_exclusions` filtering.
- `GET /api/v1/admin/translit/config` & `PATCH /api/v1/admin/translit/config` (Level: `Admin`).
- `PUT /api/v1/admin/translit/reviewers/{id}` (Level: `Admin`): grant/revoke `trusted_reviewer` status.
- `GET /api/v1/admin/translit/exports`, `POST /api/v1/admin/translit/exports` (Level: `Admin`): `{ name, datasetVersion, bucket: 'synthetic_train'|'synthetic_validated'|'human_verified'|'human_corrected'|'validation'|'evaluation'|'all_separated' }`.
- `GET /api/v1/admin/translit/exports/{id}/download?format=jsonl|tsv|hf_metadata|manifest` (Level: `Admin`).

## 6. Playground UI Integration (`website/src/**`)
- Add Mode `J` (`roman_nepali_verify`, label `रोमन–नेपाली प्रमाणीकरण` / `Roman–Nepali Verify`) to `/playground` (`modes.ts` + `playground/+page.svelte` + `RomanNepaliVerifyPanel.svelte`) with clean sub-tabs for Modes A, B, C, D.
- Add `Roman–Nepali Dataset` tab to `/moderate` (`TranslitAdminPanel.svelte`).

## 7. Offline Scalable Pipeline (`tools/translit-dataset/`)
- Pure Python 3 standard library + Node.js bridge `akshar_diagnostic.mjs` invoking `website/src/lib/engine/generated/akshar-core.mjs`.
- Resumable checkpointed CLI (`pipeline.py`) supporting `hardware-check`, `generate`, `validate`, `dedup-split`, `export`, `report`, `export-shards`, `ingest-shards`, and `import-db`.
- Progressive phases (`phase1_10k`, `phase2_100k`, `phase3_500k`, `phase4_1m`, `phase5_5m`), storing large pilot artifacts outside git under `$AKSHAR_DATA/translit-dataset/` (default `/home/blackkspydo/data/raj-projects/akshar-data/translit-dataset/`).
