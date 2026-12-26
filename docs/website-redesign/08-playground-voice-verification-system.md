# Akshar Playground — Voice Collection, Automated Validation, Moderation, Human Verification & Export Architecture

This specification locks the shared database schema, Go API interfaces, REST routes, and SvelteKit UI integration for the Playground Voice Verification System on `feat/playground-voice-verification`.

## 1. Existing Infrastructure Reused
- **Database:** PostgreSQL 16 (`website/db/migrations/001`–`010`, extended expand-only by `011_voice_verification_pipeline.sql`).
- **API:** Go service (`website/api`, `/api/v1/*`) proxied through SvelteKit with existing Google/GitHub/email sessions, CSRF, Turnstile, AES-256-GCM encrypted voice storage (`voice.Storage`), append-only `points_ledger`, `badges`, `audit_log`, and moderator/admin RBAC.
- **UI:** SvelteKit 5 (`website/src/routes/playground/+page.svelte`, `/voice`, `/moderate`, `/profile`), reusing `VoiceRecorder.svelte`, `VoiceRecordings.svelte`, `DevanagariHelperStrip.svelte`, `TurnstileWidget.svelte`, and Akshar Parchment / Himalayan Night tokens.
- **Permissions-Policy (`website/src/hooks.server.ts`):** `microphone=(self)` enabled on `/voice`, `/voice/*`, `/playground`, and `/playground/*`; strictly `microphone=()` on all other routes (`/`, `/keyboard`, `/transliteration`, etc.). Microphone is never requested until the user clicks Record.

## 2. Explicit 11-State Lifecycle (`voice_recordings.lifecycle_state`)
`RAW` -> `PROCESSING` -> (`PENDING_VERIFICATION` | `QUARANTINED`) -> (`NEEDS_ADDITIONAL_REVIEW` | `TRANSCRIPT_CORRECTION_REQUIRED` | `HUMAN_VERIFIED` | `REJECTED`) -> (`TRAINING_APPROVED` | `EVALUATION_RESERVED` | `WITHDRAWN`).
- Every state transition writes an append-only row to `voice_lifecycle_events`.
- Original recordings are preserved untouched alongside standardized 16 kHz mono 16-bit PCM WAV (`storage_key`).
- Original transcripts are never overwritten; revisions are appended to `voice_transcript_revisions`.

## 3. Shared Go Package Contract (`website/api/internal/voice`)
### Owned by Audio/ASR/Moderation Engine (`wav.go`, `metrics.go`, `moderation.go`, `asr.go`, `storage.go`, `website/scripts/shrota-asr.mjs`)
- `Validate(data []byte, promptMin, promptMax float64) (*Audio, error)` and `ValidateForPrompt(data []byte, promptText string, promptMin, promptMax float64, recordingMode string) (*Audio, error)`
- `Audio`: `SampleRate`, `OriginalSampleRate`, `DurationMs`, `RMSDBFS`, `PeakDBFS`, `NoiseFloorDBFS`, `SNRDB`, `ClippedRatio`, `VoicedRatio`, `DCOffset`, `OverlapRisk`, `Flagged`, `Flags []string`, `PCMSHA256`, `OriginalSHA256`, `AudioFingerprint`, `File []byte` (16 kHz mono PCM WAV), `OriginalFile []byte` (untouched original)
- `Rejection`: `{ Code, Message, MessageNe string }`
- `FingerprintSimilarity(a, b string) float64`
- `Thresholds`: `{ WERHighMax, WERNormalMax, WERPriorityMax float64 }`
- `TranscriptMetrics`: `{ NormalizedRef, NormalizedHyp string; WER, CER float64; Substitutions, Deletions, Insertions, RefWords int; Completeness float64; ConfidenceTier string }`
- `NormalizeNepali(s string) string`, `CompareTranscripts(reference, hypothesis string, cfg Thresholds) TranscriptMetrics`, `ConfidenceTierForWER(wer float64, cfg Thresholds) string`
- `ModerationTerm`, `ModerationMatch`, `ModerationResult`, `NormalizeForModeration(s string) string`, `LoadModerationTerms(ctx, q)`, `ModerateTranscripts(terms []ModerationTerm, sources map[string]string) ModerationResult`
- `ASRTranscript`, `ASRRunner`, `NewShrotaRunner(cfg)`, `NewSecondaryASRRunner(cfg)`, `(s *Service) ProcessPendingASR(ctx context.Context, limit int) error`, `(s *Service) TriggerAsyncASR()`

### Owned by Workflows, Consensus, Reputation, Admin & Export (`handlers.go`, `verify.go`, `reputation.go`, `admin.go`, `export.go`, `lab/handlers.go`, `points/points.go`, `server/server.go`, `server/jobs.go`, `config/config.go`)
- Contributor routes:
  - `GET /api/v1/voice/consent?locale=en|ne`
  - `GET /api/v1/voice/prompts?mode=read_aloud|natural_speech&category=&limit=`
  - `POST /api/v1/voice/transcribe` (temporary in-memory Shrota draft for Natural Speech; never persisted)
  - `POST /api/v1/voice/recordings`
  - `PUT /api/v1/voice/recordings/{id}/audio`
  - `GET /api/v1/me/speaker-profile`, `PUT /api/v1/me/speaker-profile`
  - `GET /api/v1/me/recordings`, `GET /api/v1/me/recordings/{id}/audio`, `DELETE /api/v1/me/recordings/{id}`, `POST /api/v1/me/voice/withdrawals`
- Community Voice Verification routes (blind; zero ASR/WER/contributor/prior-vote exposure):
  - `GET /api/v1/voice/verify/queue?limit=`
  - `GET /api/v1/voice/verify/{id}/audio`
  - `POST /api/v1/voice/verify/{id}/vote`
  - `GET /api/v1/voice/stats/diversity`
- Moderator & Admin routes:
  - `GET /api/v1/admin/voice/analytics`
  - `GET /api/v1/admin/voice/recordings`
  - `GET /api/v1/admin/voice/recordings/{id}`
  - `POST /api/v1/admin/voice/recordings/{id}/state`
  - `PATCH /api/v1/admin/voice/recordings/{id}/transcript`
  - `POST /api/v1/admin/voice/recordings/bulk`
  - `POST /api/v1/admin/voice/users/{id}/reevaluate`
  - `GET/POST /api/v1/admin/voice/moderation-terms`, `PATCH/DELETE /api/v1/admin/voice/moderation-terms/{id}`
  - `GET/PATCH /api/v1/admin/voice/config`
  - `GET/POST /api/v1/admin/voice/exports`, `GET /api/v1/admin/voice/exports/{id}/download?format=jsonl|tsv|hf_metadata|manifest`

## 4. Non-Negotiable Guarantees
- Never auto-reject solely because Shrota ASR disagrees or fails (`WER > 50%` routes to suspicious/priority human review).
- Never modify or censor original submitted transcripts.
- Never expose flagged/quarantined recordings to community reviewers until cleared by a moderator.
- Never show ASR transcript, WER/CER, contributor identity, or previous votes to community reviewers before they vote.
- Contributors cannot verify their own recordings (enforced in Go AND PostgreSQL trigger).
- Only `TRAINING_APPROVED` (or explicitly requested `EVALUATION_RESERVED`) recordings with valid non-withdrawn consent enter dataset exports; `voice_speaker_splits` enforces strict speaker-disjoint `train` / `validation` / `evaluation` splits forever.
