-- 011_voice_verification_pipeline.sql: complete Voice Collection, Automated Validation,
-- Moderation, Community Human Verification, Reputation, Diversity & Speaker-Disjoint Export
-- schema for Akshar Playground.
--
-- Expand-only: zero modifications to 001-003 tables, zero destructive changes to 004-010 rows.
-- Repeatable / idempotent across re-runs of website/db/migrate.mjs.

-- 1. Extend voice_recordings with the explicit 11-state dataset lifecycle, untouched original
--    audio archive pointers, standardized 16 kHz metrics, ASR/moderation state, and transcripts.
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS lifecycle_state TEXT NOT NULL DEFAULT 'RAW';
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'voice_recordings_lifecycle_chk') THEN
        ALTER TABLE voice_recordings ADD CONSTRAINT voice_recordings_lifecycle_chk CHECK (
            lifecycle_state IN (
                'RAW', 'PROCESSING', 'PENDING_VERIFICATION', 'NEEDS_ADDITIONAL_REVIEW',
                'TRANSCRIPT_CORRECTION_REQUIRED', 'QUARANTINED', 'HUMAN_VERIFIED',
                'REJECTED', 'TRAINING_APPROVED', 'EVALUATION_RESERVED', 'WITHDRAWN'
            )
        );
    END IF;
END $$;

ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS recording_mode TEXT NOT NULL DEFAULT 'read_aloud';
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'voice_recordings_mode_chk') THEN
        ALTER TABLE voice_recordings ADD CONSTRAINT voice_recordings_mode_chk
            CHECK (recording_mode IN ('read_aloud', 'natural_speech'));
    END IF;
END $$;

ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS prompt_category TEXT NOT NULL DEFAULT 'everyday';
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS expected_transcript TEXT;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS contributor_transcript TEXT;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS final_verified_transcript TEXT;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS active_transcript_revision INTEGER NOT NULL DEFAULT 1;

-- Preserve untouched original upload alongside standardized 16 kHz mono PCM WAV in storage_key.
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS original_storage_key TEXT;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS original_wrapped_key BYTEA;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS original_bytes INTEGER;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS original_sample_rate INTEGER;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS original_sha256 TEXT;

-- Expanded audio quality metrics and perceptual fingerprint (for near-duplicate detection).
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS audio_fingerprint TEXT;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS snr_db REAL;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS noise_floor_dbfs REAL;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS peak_dbfs REAL;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS voiced_ratio REAL;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS overlap_risk REAL;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS quality_flags JSONB NOT NULL DEFAULT '[]'::jsonb;

-- Asynchronous ASR processing queue state & provisional WER confidence tier.
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS asr_status TEXT NOT NULL DEFAULT 'pending';
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'voice_recordings_asr_status_chk') THEN
        ALTER TABLE voice_recordings ADD CONSTRAINT voice_recordings_asr_status_chk
            CHECK (asr_status IN ('pending', 'running', 'completed', 'unavailable', 'failed'));
    END IF;
END $$;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS asr_attempts INTEGER NOT NULL DEFAULT 0;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS asr_next_attempt_at TIMESTAMPTZ;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS confidence_tier TEXT;
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'voice_recordings_confidence_tier_chk') THEN
        ALTER TABLE voice_recordings ADD CONSTRAINT voice_recordings_confidence_tier_chk CHECK (
            confidence_tier IS NULL OR confidence_tier IN (
                'high_confidence', 'normal', 'priority_review', 'suspicious', 'asr_unavailable'
            )
        );
    END IF;
END $$;

-- Moderation, escalation, consensus requirement, diversity snapshot & approval timestamps.
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS moderation_flagged BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS moderation_flags JSONB NOT NULL DEFAULT '[]'::jsonb;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS moderation_cleared_at TIMESTAMPTZ;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS moderation_cleared_by UUID REFERENCES users(id);
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS escalated_to_moderator BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS rejection_reason TEXT;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS speaker_metadata JSONB NOT NULL DEFAULT '{}'::jsonb;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS required_positive_reviews INTEGER NOT NULL DEFAULT 2;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS verified_at TIMESTAMPTZ;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS training_approved_at TIMESTAMPTZ;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS training_approved_by UUID REFERENCES users(id);

-- Backfill any pre-existing recordings cleanly into the lifecycle without altering audio/keys.
UPDATE voice_recordings
SET lifecycle_state = CASE
        WHEN state = 'stored' THEN 'PENDING_VERIFICATION'
        WHEN state IN ('withdrawn', 'purged') THEN 'WITHDRAWN'
        WHEN state = 'invalid' THEN 'REJECTED'
        ELSE 'RAW'
    END,
    expected_transcript = COALESCE(
        expected_transcript,
        (SELECT COALESCE(NULLIF(t.payload->>'reference', ''), t.payload->>'text')
         FROM lab_tasks t WHERE t.id = voice_recordings.task_id)
    )
WHERE lifecycle_state = 'RAW' AND state <> 'awaiting_upload';

CREATE INDEX IF NOT EXISTS voice_recordings_lifecycle_idx
    ON voice_recordings (lifecycle_state, created_at ASC);
CREATE INDEX IF NOT EXISTS voice_recordings_asr_queue_idx
    ON voice_recordings (asr_status, asr_next_attempt_at)
    WHERE state = 'stored' AND asr_status IN ('pending', 'failed');
CREATE INDEX IF NOT EXISTS voice_recordings_fingerprint_idx
    ON voice_recordings (audio_fingerprint)
    WHERE state = 'stored' AND audio_fingerprint IS NOT NULL;
CREATE INDEX IF NOT EXISTS voice_recordings_task_stored_idx
    ON voice_recordings (task_id)
    WHERE state = 'stored' AND lifecycle_state NOT IN ('REJECTED', 'WITHDRAWN');

-- 2. Append-only transcript revisions (original prompt / contributor / ASR / reviewer / moderator).
CREATE TABLE IF NOT EXISTS voice_transcript_revisions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    recording_id UUID NOT NULL REFERENCES voice_recordings(id),
    revision_no INTEGER NOT NULL CHECK (revision_no >= 1),
    source TEXT NOT NULL CHECK (source IN (
        'prompt', 'asr_shrota', 'asr_secondary', 'contributor', 'reviewer_proposal', 'moderator'
    )),
    transcript TEXT NOT NULL CHECK (char_length(transcript) BETWEEN 1 AND 1000),
    author_user_id UUID REFERENCES users(id),
    author_hash TEXT,
    notes TEXT CHECK (char_length(notes) <= 400),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (recording_id, revision_no)
);
CREATE INDEX IF NOT EXISTS voice_transcript_revisions_rec_idx
    ON voice_transcript_revisions (recording_id, revision_no DESC);
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'voice_transcript_revisions_append_only') THEN
        CREATE TRIGGER voice_transcript_revisions_append_only
            BEFORE UPDATE OR DELETE ON voice_transcript_revisions
            FOR EACH ROW EXECUTE FUNCTION akshar_append_only();
    END IF;
END $$;

-- 3. Auditable history of every lifecycle transition and automated/human decision.
CREATE TABLE IF NOT EXISTS voice_lifecycle_events (
    seq BIGSERIAL PRIMARY KEY,
    recording_id UUID NOT NULL REFERENCES voice_recordings(id),
    actor_kind TEXT NOT NULL CHECK (actor_kind IN (
        'system', 'asr', 'moderation', 'community', 'moderator', 'admin', 'user'
    )),
    actor_user_id UUID REFERENCES users(id),
    from_state TEXT,
    to_state TEXT NOT NULL,
    reason TEXT,
    detail JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS voice_lifecycle_events_rec_idx
    ON voice_lifecycle_events (recording_id, seq);
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'voice_lifecycle_events_append_only') THEN
        CREATE TRIGGER voice_lifecycle_events_append_only
            BEFORE UPDATE OR DELETE ON voice_lifecycle_events
            FOR EACH ROW EXECUTE FUNCTION akshar_append_only();
    END IF;
END $$;

-- 4. Automated audio quality reports (append-only diagnostic record).
CREATE TABLE IF NOT EXISTS voice_quality_reports (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    recording_id UUID NOT NULL REFERENCES voice_recordings(id),
    passed BOOLEAN NOT NULL,
    rejection_code TEXT,
    duration_ms INTEGER,
    rms_dbfs REAL,
    peak_dbfs REAL,
    noise_floor_dbfs REAL,
    snr_db REAL,
    clipped_ratio REAL,
    voiced_ratio REAL,
    dc_offset REAL,
    overlap_risk REAL,
    flags JSONB NOT NULL DEFAULT '[]'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS voice_quality_reports_rec_idx
    ON voice_quality_reports (recording_id, created_at DESC);
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'voice_quality_reports_append_only') THEN
        CREATE TRIGGER voice_quality_reports_append_only
            BEFORE UPDATE OR DELETE ON voice_quality_reports
            FOR EACH ROW EXECUTE FUNCTION akshar_append_only();
    END IF;
END $$;

-- 5. Independent ASR outputs (Shrota primary + optional secondary cross-validation).
CREATE TABLE IF NOT EXISTS voice_asr_results (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    recording_id UUID NOT NULL REFERENCES voice_recordings(id),
    model_name TEXT NOT NULL,
    model_version TEXT NOT NULL,
    is_primary BOOLEAN NOT NULL DEFAULT TRUE,
    transcript TEXT NOT NULL,
    normalized_ref TEXT,
    normalized_hyp TEXT,
    wer REAL,
    cer REAL,
    substitutions INTEGER NOT NULL DEFAULT 0,
    deletions INTEGER NOT NULL DEFAULT 0,
    insertions INTEGER NOT NULL DEFAULT 0,
    completeness REAL,
    confidence_tier TEXT,
    latency_ms INTEGER,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS voice_asr_results_rec_idx
    ON voice_asr_results (recording_id, created_at DESC);
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'voice_asr_results_append_only') THEN
        CREATE TRIGGER voice_asr_results_append_only
            BEFORE UPDATE OR DELETE ON voice_asr_results
            FOR EACH ROW EXECUTE FUNCTION akshar_append_only();
    END IF;
END $$;

-- 6. Admin-configurable profanity & inappropriate content moderation dictionary (live editable).
CREATE TABLE IF NOT EXISTS voice_moderation_terms (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    term TEXT NOT NULL CHECK (char_length(term) BETWEEN 2 AND 120),
    normalized_term TEXT NOT NULL CHECK (char_length(normalized_term) BETWEEN 2 AND 120),
    language TEXT NOT NULL CHECK (language IN ('ne_deva', 'ne_roman', 'hi', 'en')),
    category TEXT NOT NULL CHECK (category IN ('profanity', 'harassment', 'sexual', 'threat', 'spam')),
    severity TEXT NOT NULL DEFAULT 'quarantine' CHECK (severity IN ('flag', 'quarantine')),
    match_mode TEXT NOT NULL DEFAULT 'word' CHECK (match_mode IN ('word', 'stem', 'obfuscated')),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    notes TEXT CHECK (char_length(notes) <= 300),
    updated_by UUID REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (normalized_term, language)
);
CREATE INDEX IF NOT EXISTS voice_moderation_terms_active_idx
    ON voice_moderation_terms (active, language);

-- Seed baseline configurable terms across Nepali Devanagari, Romanized Nepali, Hindi & English.
-- Administrators can add, edit, or deactivate terms live in /moderate without redeploying.
INSERT INTO voice_moderation_terms (term, normalized_term, language, category, severity, match_mode, notes)
VALUES
    ('मुजी', 'मुजी', 'ne_deva', 'profanity', 'quarantine', 'stem', 'Nepali Devanagari profanity'),
    ('माचिक्ने', 'माचिक्ने', 'ne_deva', 'profanity', 'quarantine', 'stem', 'Nepali Devanagari profanity'),
    ('चिक्ने', 'चिक्ने', 'ne_deva', 'profanity', 'quarantine', 'stem', 'Nepali Devanagari profanity'),
    ('रान्डी', 'रान्डी', 'ne_deva', 'profanity', 'quarantine', 'word', 'Nepali Devanagari slur'),
    ('खाते', 'खाते', 'ne_deva', 'harassment', 'flag', 'word', 'Contextual derogatory term; flag for moderator review'),
    ('लाँडो', 'लाँडो', 'ne_deva', 'sexual', 'quarantine', 'word', 'Nepali Devanagari explicit'),
    ('पुती', 'पुती', 'ne_deva', 'sexual', 'quarantine', 'word', 'Nepali Devanagari explicit'),
    ('मार्दिन्छु', 'मार्दिन्छु', 'ne_deva', 'threat', 'quarantine', 'word', 'Violent threat'),
    ('muji', 'muji', 'ne_roman', 'profanity', 'quarantine', 'obfuscated', 'Romanized Nepali profanity'),
    ('machikne', 'machikne', 'ne_roman', 'profanity', 'quarantine', 'obfuscated', 'Romanized Nepali profanity'),
    ('chikne', 'chikne', 'ne_roman', 'profanity', 'quarantine', 'obfuscated', 'Romanized Nepali profanity'),
    ('randi', 'randi', 'ne_roman', 'profanity', 'quarantine', 'obfuscated', 'Romanized slur'),
    ('lado', 'lado', 'ne_roman', 'sexual', 'flag', 'word', 'Contextual; flag for moderator review'),
    ('puti', 'puti', 'ne_roman', 'sexual', 'quarantine', 'word', 'Romanized explicit'),
    ('madarchod', 'madarchod', 'hi', 'profanity', 'quarantine', 'obfuscated', 'Hindi profanity'),
    ('behenchod', 'behenchod', 'hi', 'profanity', 'quarantine', 'obfuscated', 'Hindi profanity'),
    ('bhenchod', 'bhenchod', 'hi', 'profanity', 'quarantine', 'obfuscated', 'Hindi profanity'),
    ('chutiya', 'chutiya', 'hi', 'profanity', 'quarantine', 'obfuscated', 'Hindi profanity'),
    ('मादरचोद', 'मादरचोद', 'hi', 'profanity', 'quarantine', 'stem', 'Hindi Devanagari profanity'),
    ('बहनचोद', 'बहनचोद', 'hi', 'profanity', 'quarantine', 'stem', 'Hindi Devanagari profanity'),
    ('चूतिया', 'चूतिया', 'hi', 'profanity', 'quarantine', 'word', 'Hindi Devanagari profanity'),
    ('fuck', 'fuck', 'en', 'profanity', 'quarantine', 'obfuscated', 'English profanity'),
    ('motherfucker', 'motherfucker', 'en', 'profanity', 'quarantine', 'obfuscated', 'English profanity'),
    ('bitch', 'bitch', 'en', 'harassment', 'quarantine', 'obfuscated', 'English harassment/profanity'),
    ('asshole', 'asshole', 'en', 'harassment', 'quarantine', 'obfuscated', 'English harassment'),
    ('kill yourself', 'kill yourself', 'en', 'threat', 'quarantine', 'word', 'Self-harm harassment')
ON CONFLICT (normalized_term, language) DO NOTHING;

-- 7. Community Human Verification votes (independent, blind, one vote per reviewer per revision).
CREATE TABLE IF NOT EXISTS voice_verifications (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    recording_id UUID NOT NULL REFERENCES voice_recordings(id),
    transcript_revision INTEGER NOT NULL CHECK (transcript_revision >= 1),
    reviewer_user_id UUID NOT NULL REFERENCES users(id),
    verdict TEXT NOT NULL CHECK (verdict IN (
        'exact_match', 'partial_match', 'mismatch', 'poor_audio',
        'inappropriate', 'personal_info', 'skip'
    )),
    audio_quality_ok BOOLEAN,
    transcript_correct BOOLEAN,
    proposed_transcript TEXT CHECK (proposed_transcript IS NULL OR char_length(proposed_transcript) BETWEEN 1 AND 1000),
    listen_ms INTEGER NOT NULL DEFAULT 0 CHECK (listen_ms >= 0),
    review_duration_ms INTEGER NOT NULL DEFAULT 0 CHECK (review_duration_ms >= 0),
    notes TEXT CHECK (char_length(notes) <= 400),
    invalidated_at TIMESTAMPTZ,
    invalidated_by UUID REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (recording_id, transcript_revision, reviewer_user_id)
);
CREATE INDEX IF NOT EXISTS voice_verifications_rec_idx
    ON voice_verifications (recording_id, transcript_revision)
    WHERE invalidated_at IS NULL;
CREATE INDEX IF NOT EXISTS voice_verifications_reviewer_idx
    ON voice_verifications (reviewer_user_id, created_at DESC);

-- Prevent any contributor from verifying their own recording at the database level.
CREATE OR REPLACE FUNCTION voice_no_self_verification() RETURNS trigger AS $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM voice_recordings v
        WHERE v.id = NEW.recording_id AND v.user_id = NEW.reviewer_user_id
    ) THEN
        RAISE EXCEPTION 'a contributor cannot verify their own recording';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'voice_verifications_no_self') THEN
        CREATE TRIGGER voice_verifications_no_self
            BEFORE INSERT ON voice_verifications
            FOR EACH ROW EXECUTE FUNCTION voice_no_self_verification();
    END IF;
END $$;

-- 8. Voluntary non-identifying speaker diversity metadata (every field optional / prefer_not_to_say).
CREATE TABLE IF NOT EXISTS voice_speaker_profiles (
    user_id UUID PRIMARY KEY REFERENCES users(id),
    age_range TEXT NOT NULL DEFAULT 'prefer_not_to_say' CHECK (age_range IN (
        '18-24', '25-34', '35-44', '45-54', '55-64', '65+', 'prefer_not_to_say'
    )),
    gender TEXT NOT NULL DEFAULT 'prefer_not_to_say' CHECK (gender IN (
        'female', 'male', 'non_binary', 'other', 'prefer_not_to_say'
    )),
    province TEXT NOT NULL DEFAULT 'prefer_not_to_say' CHECK (province IN (
        'koshi', 'madhesh', 'bagmati', 'gandaki', 'lumbini', 'karnali',
        'sudurpashchim', 'diaspora', 'prefer_not_to_say'
    )),
    native_language TEXT NOT NULL DEFAULT 'prefer_not_to_say' CHECK (native_language IN (
        'nepali', 'maithili', 'bhojpuri', 'tharu', 'tamang', 'nepal_bhasha',
        'magar', 'gurung', 'rai_kirat', 'limbu', 'doteli', 'sherpa', 'other', 'prefer_not_to_say'
    )),
    dialect_accent TEXT NOT NULL DEFAULT 'prefer_not_to_say' CHECK (dialect_accent IN (
        'khas_central', 'eastern', 'western', 'far_western_doteli', 'madhesh_terai',
        'himalayan', 'kathmandu_valley', 'diaspora', 'other', 'prefer_not_to_say'
    )),
    recording_environment TEXT NOT NULL DEFAULT 'prefer_not_to_say' CHECK (recording_environment IN (
        'quiet_indoor', 'normal_room', 'outdoor', 'public_noisy', 'prefer_not_to_say'
    )),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 9. Contributor & reviewer reputation, reliability, anti-abuse tracking.
CREATE TABLE IF NOT EXISTS voice_user_metrics (
    user_id UUID PRIMARY KEY REFERENCES users(id),
    contributor_reputation REAL NOT NULL DEFAULT 1.0 CHECK (contributor_reputation BETWEEN 0.0 AND 2.0),
    reviewer_reliability REAL NOT NULL DEFAULT 1.0 CHECK (reviewer_reliability BETWEEN 0.0 AND 2.0),
    recordings_submitted INTEGER NOT NULL DEFAULT 0,
    recordings_verified INTEGER NOT NULL DEFAULT 0,
    recordings_rejected INTEGER NOT NULL DEFAULT 0,
    votes_total INTEGER NOT NULL DEFAULT 0,
    votes_agreed INTEGER NOT NULL DEFAULT 0,
    votes_disagreed INTEGER NOT NULL DEFAULT 0,
    corrections_accepted INTEGER NOT NULL DEFAULT 0,
    rapid_vote_flags INTEGER NOT NULL DEFAULT 0,
    collusion_flags INTEGER NOT NULL DEFAULT 0,
    restricted_until TIMESTAMPTZ,
    restriction_reason TEXT,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS voice_abuse_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id),
    peer_user_id UUID REFERENCES users(id),
    kind TEXT NOT NULL CHECK (kind IN (
        'rapid_voting', 'coordinated_voting', 'repeated_audio_pattern',
        'excessive_rejections', 'manual_restriction', 'reevaluation'
    )),
    severity TEXT NOT NULL DEFAULT 'warning' CHECK (severity IN ('warning', 'restricted', 'revoked')),
    detail JSONB NOT NULL DEFAULT '{}'::jsonb,
    resolved_at TIMESTAMPTZ,
    resolved_by UUID REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS voice_abuse_events_open_idx
    ON voice_abuse_events (user_id, created_at DESC)
    WHERE resolved_at IS NULL;

-- 10. Configurable voice pipeline thresholds (editable live by admins without redeploy).
CREATE TABLE IF NOT EXISTS voice_pipeline_config (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    wer_high_max REAL NOT NULL DEFAULT 0.10 CHECK (wer_high_max > 0 AND wer_high_max < 1),
    wer_normal_max REAL NOT NULL DEFAULT 0.30 CHECK (wer_normal_max > wer_high_max AND wer_normal_max < 1),
    wer_priority_max REAL NOT NULL DEFAULT 0.50 CHECK (wer_priority_max > wer_normal_max AND wer_priority_max <= 1),
    min_positive_reviews INTEGER NOT NULL DEFAULT 2 CHECK (min_positive_reviews BETWEEN 2 AND 5),
    difficult_positive_reviews INTEGER NOT NULL DEFAULT 3 CHECK (difficult_positive_reviews BETWEEN 2 AND 7),
    max_recordings_per_prompt INTEGER NOT NULL DEFAULT 15 CHECK (max_recordings_per_prompt BETWEEN 1 AND 500),
    max_speaker_share_pct REAL NOT NULL DEFAULT 15.0 CHECK (max_speaker_share_pct BETWEEN 1 AND 100),
    min_review_ms INTEGER NOT NULL DEFAULT 1500 CHECK (min_review_ms BETWEEN 0 AND 30000),
    updated_by UUID REFERENCES users(id),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
INSERT INTO voice_pipeline_config (id) VALUES (1) ON CONFLICT (id) DO NOTHING;

-- 11. Speaker-disjoint dataset split registry (append-only: one speaker stays in one split forever).
CREATE TABLE IF NOT EXISTS voice_speaker_splits (
    speaker_key TEXT PRIMARY KEY,
    split TEXT NOT NULL CHECK (split IN ('train', 'validation', 'evaluation')),
    assigned_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'voice_speaker_splits_append_only') THEN
        CREATE TRIGGER voice_speaker_splits_append_only
            BEFORE UPDATE OR DELETE ON voice_speaker_splits
            FOR EACH ROW EXECUTE FUNCTION akshar_append_only();
    END IF;
END $$;

-- Reproducible voice dataset exports (JSONL, TSV, Hugging Face metadata).
CREATE TABLE IF NOT EXISTS voice_dataset_exports (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name TEXT NOT NULL,
    version INTEGER NOT NULL CHECK (version >= 1),
    dataset_version TEXT NOT NULL,
    include_public_only BOOLEAN NOT NULL DEFAULT FALSE,
    include_evaluation BOOLEAN NOT NULL DEFAULT FALSE,
    status TEXT NOT NULL DEFAULT 'sealed' CHECK (status IN ('building', 'sealed')),
    item_count INTEGER NOT NULL DEFAULT 0,
    total_duration_ms BIGINT NOT NULL DEFAULT 0,
    splits JSONB NOT NULL DEFAULT '{}'::jsonb,
    manifest_sha256 TEXT NOT NULL,
    items_sha256 TEXT NOT NULL,
    created_by UUID NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (name, version)
);

CREATE TABLE IF NOT EXISTS voice_dataset_export_items (
    export_id UUID NOT NULL REFERENCES voice_dataset_exports(id),
    recording_id UUID NOT NULL REFERENCES voice_recordings(id),
    anonymous_speaker_id TEXT NOT NULL,
    split TEXT NOT NULL CHECK (split IN ('train', 'validation', 'evaluation')),
    pcm_sha256 TEXT NOT NULL,
    payload JSONB NOT NULL,
    content_sha256 TEXT NOT NULL,
    PRIMARY KEY (export_id, recording_id)
);
CREATE INDEX IF NOT EXISTS voice_dataset_export_items_split_idx
    ON voice_dataset_export_items (export_id, split);

-- 12. Expand points_ledger reasons cleanly & add community voice verification badges.
DO $$
DECLARE
    con_name TEXT;
BEGIN
    SELECT c.conname INTO con_name
    FROM pg_constraint c
    JOIN pg_class t ON t.oid = c.conrelid
    WHERE t.relname = 'points_ledger'
      AND c.contype = 'c'
      AND pg_get_constraintdef(c.oid) LIKE '%submission_pending%';
    IF con_name IS NOT NULL THEN
        EXECUTE format('ALTER TABLE points_ledger DROP CONSTRAINT %I', con_name);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'points_ledger_reason_v2_chk') THEN
        ALTER TABLE points_ledger ADD CONSTRAINT points_ledger_reason_v2_chk CHECK (reason IN (
            'submission_pending', 'pending_released', 'submission_accepted', 'review_confirmed',
            'daily_challenge', 'streak_milestone', 'moderator_reversal',
            'voice_verified', 'voice_review_confirmed', 'voice_correction_accepted', 'voice_diversity_bonus'
        ));
    END IF;
END $$;

INSERT INTO badges (key, name_ne, name_en, rule) VALUES
    ('voice_verifier',    'आवाज परीक्षक',    'Voice Verifier',    '{"voice_reviews_agreed":15}'),
    ('transcript_editor', 'शुद्ध लेखन साथी',  'Transcript Editor', '{"voice_corrections_accepted":5}'),
    ('regional_voice',    'क्षेत्रीय स्वर',   'Regional Voice',    '{"voice_regional_verified":5}')
ON CONFLICT (key) DO NOTHING;

-- 13. Immutable consent version voice-v2 covering all 7 disclosures (retiring draft voice-v1).
INSERT INTO consent_versions (id, locale, body, body_sha256)
SELECT 'voice-v2', locale, body::jsonb, encode(sha256(convert_to((body::jsonb)::text, 'UTF8')), 'hex')
FROM (VALUES
    ('en', $json${
        "title": "Voice contribution consent (18+)",
        "intro": "Nothing leaves your browser until you submit. Do not record other people, full names, phone numbers, addresses, or private information. Recordings are never used for speaker identification, voice cloning, or advertising.",
        "store": "Store my recording securely (encrypted) for quality checks and dataset preparation.",
        "asrAnalysis": "Run automated Nepali speech recognition (Shrota) and audio quality checks on this recording.",
        "humanReview": "Allow independent community reviewers and authorized moderators to listen and verify the transcript.",
        "trainingEval": "Use my verified recording to research, train, and evaluate Nepali speech recognition models (CC BY / research license per dataset manifest).",
        "publicDataset": "Separately allow my verified recording to be included in a future open public Nepali speech dataset (optional; not required for training).",
        "attribution": "Credit my chosen display name in dataset acknowledgements if published (optional).",
        "adultConfirmed": "I confirm I am 18 years or older.",
        "deletion": "You can withdraw consent or delete recordings at any time from your Profile or Voice Lab. Deleting removes the audio from storage and future exports, though copies already released in a published dataset or already absorbed into a trained model cannot be retroactively recalled."
    }$json$),
    ('ne', $json${
        "title": "आवाज योगदान सहमति (१८ वर्षमाथि)",
        "intro": "तपाईंले पठाउनुहोस् नथिचेसम्म केही पनि ब्राउजरबाहिर जाँदैन। अरू मानिसको आवाज, पूरा नाम, फोन नम्बर, ठेगाना वा निजी जानकारी रेकर्ड नगर्नुहोस्। रेकर्डिङ कहिल्यै वक्ता पहिचान, भ्वाइस क्लोनिङ वा विज्ञापनमा प्रयोग गरिँदैन।",
        "store": "गुणस्तर जाँच र डेटासेट तयारीका लागि मेरो रेकर्डिङ सुरक्षित (एन्क्रिप्टेड) रूपमा भण्डारण गर्न अनुमति दिन्छु।",
        "asrAnalysis": "यस रेकर्डिङमा स्वचालित नेपाली वाक् पहिचान (Shrota) र अडियो गुणस्तर जाँच चलाउन अनुमति दिन्छु।",
        "humanReview": "ट्रान्सक्रिप्ट प्रमाणीकरणका लागि स्वतन्त्र सामुदायिक समीक्षक र अधिकृत मोडरेटरलाई यो रेकर्डिङ सुन्न अनुमति दिन्छु।",
        "trainingEval": "प्रमाणित रेकर्डिङलाई नेपाली वाक् प्रविधि अनुसन्धान, तालिम र मूल्याङ्कनमा प्रयोग गर्न अनुमति दिन्छु।",
        "publicDataset": "भविष्यमा प्रकाशित हुने खुला सार्वजनिक नेपाली वाक् डेटासेटमा समावेश गर्न छुट्टै अनुमति दिन्छु (ऐच्छिक; तालिमका लागि अनिवार्य छैन)।",
        "attribution": "प्रकाशित भएमा मैले रोजेको नामबाट श्रेय दिनुहोस् (ऐच्छिक)।",
        "adultConfirmed": "म १८ वर्ष वा सोभन्दा माथिको हुँ भनी पुष्टि गर्छु।",
        "deletion": "तपाईं आफ्नो प्रोफाइल वा भ्वाइस ल्याबबाट जुनसुकै बेला सहमति फिर्ता लिन वा रेकर्डिङ मेटाउन सक्नुहुन्छ। मेटाउँदा भण्डारण र भविष्यका निकासीबाट हट्छ, तर पहिले नै सार्वजनिक डेटासेट वा तालिम पाइसकेको मोडेलबाट पूर्वप्रभावी रूपमा हटाउन सकिँदैन।"
    }$json$)
) AS seed(locale, body)
ON CONFLICT (id, locale) DO NOTHING;

UPDATE consent_versions SET retired_at = NOW()
WHERE id = 'voice-v1' AND retired_at IS NULL;

-- 14. Expanded diverse voice prompts (Read & Record across all 9 categories + Natural Speech)
--     plus expanded Playground text prompts so contributors see fresh, varied tasks.
INSERT INTO lab_tasks (task_key, version, mode, payload, source_id, status, published_at)
SELECT k, 1, m, p::jsonb, 'akshar-starter', 'published', NOW()
FROM (VALUES
    -- Read & Record: Everyday conversational Nepali
    ('voice-everyday-01', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"everyday","text":"ओहो, आज त बिहानैदेखि कस्तो चिसो हावा चलेको छ है!","minSeconds":1,"maxSeconds":15}'),
    ('voice-everyday-02', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"everyday","text":"एकछिन पर्खिनु है, म झोला लिएर तल झर्दै छु।","minSeconds":1,"maxSeconds":15}'),
    ('voice-everyday-03', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"everyday","text":"खाना खाइसक्नुभयो कि अझै बाँकी छ?","minSeconds":1,"maxSeconds":12}'),
    ('voice-everyday-04', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"everyday","text":"बजार जाँदा अलि हरियो साग र टमाटर पनि ल्याइदिनुहोला।","minSeconds":1,"maxSeconds":15}'),

    -- Read & Record: Literary & formal Nepali
    ('voice-literary-01', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"literary","text":"हिमालको काखमा बिहानीको सुनौलो किरण बिस्तारै फैलिँदै थियो।","minSeconds":1,"maxSeconds":16}'),
    ('voice-literary-02', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"literary","text":"भाषा केवल संवादको माध्यम होइन, यो संस्कृति र स्मृतिको जीवित धरोहर हो।","minSeconds":1,"maxSeconds":18}'),
    ('voice-literary-03', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"literary","text":"समयको प्रवाहसँगै परिवर्तन स्वीकार्नु नै प्रगतिको मूल आधार हो।","minSeconds":1,"maxSeconds":16}'),

    -- Read & Record: Regional & cultural vocabulary
    ('voice-regional-01', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"regional","text":"आँगनको डिलमा गुन्द्री ओछ्याएर मकै सुकाइएको छ।","minSeconds":1,"maxSeconds":15}'),
    ('voice-regional-02', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"regional","text":"पँधेराबाट गाग्रीमा पानी भरेर उकालो चढ्दा निकै थाकिन्छ।","minSeconds":1,"maxSeconds":16}'),
    ('voice-regional-03', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"regional","text":"रोपाइँको बेला गाउँभरि पर्म लगाएर खेत रोपिन्छ।","minSeconds":1,"maxSeconds":15}'),
    ('voice-regional-04', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"regional","text":"चिसो मौसममा कोदोको ढिँडो र गुन्द्रुकको झोल साह्रै मीठो हुन्छ।","minSeconds":1,"maxSeconds":16}'),

    -- Read & Record: Numbers, dates, currency & time
    ('voice-numbers-01', 'voice_prompt', '{"promptMode":"read_aloud","kind":"numbers_words","category":"numbers_dates","text":"वि.सं. २०८३ पुस ११ गते बिहान ८ बजेर ४५ मिनेटमा बैठक सुरु हुन्छ।","minSeconds":1,"maxSeconds":20}'),
    ('voice-numbers-02', 'voice_prompt', '{"promptMode":"read_aloud","kind":"numbers_words","category":"numbers_dates","text":"यो टिकटको भाडा एक हजार सात सय पचास रुपैयाँ लाग्यो।","minSeconds":1,"maxSeconds":18}'),
    ('voice-numbers-03', 'voice_prompt', '{"promptMode":"read_aloud","kind":"numbers_words","category":"numbers_dates","text":"वडा नम्बर चारमा जम्मा छब्बीस सय बत्तीस घरधुरी छन्।","minSeconds":1,"maxSeconds":18}'),

    -- Read & Record: Places & addresses (generic public landmarks, no private PII)
    ('voice-address-01', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"addresses","text":"ललितपुर महानगरपालिका, पाटन दरबार चोक नजिकै पुरानो पुस्तकालय छ।","minSeconds":1,"maxSeconds":18}'),
    ('voice-address-02', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"addresses","text":"पोखरा लेकसाइड हुँदै सराङकोट जाने बाटो बिहानै व्यस्त हुन्छ।","minSeconds":1,"maxSeconds":18}'),
    ('voice-address-03', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"addresses","text":"विराटनगर बसपार्कबाट धरान पुग्न करिब एक घण्टा लाग्छ।","minSeconds":1,"maxSeconds":16}'),

    -- Read & Record: Technical terminology
    ('voice-technical-01', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"technical","text":"अफलाइन किबोर्डमा वाक् पहिचान मोडेल फोनको मेमोरीभित्रै चल्छ।","minSeconds":1,"maxSeconds":18}'),
    ('voice-technical-02', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"technical","text":"युनिकोड मानक प्रयोग गर्दा सबै उपकरणमा देवनागरी अक्षर स्पष्ट देखिन्छ।","minSeconds":1,"maxSeconds":18}'),
    ('voice-technical-03', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"technical","text":"पासवर्ड र ओटीपी फिल्डमा गोपनीयता सुरक्षाका लागि सिकाइ बन्द रहन्छ।","minSeconds":1,"maxSeconds":18}'),

    -- Read & Record: Nepali personal/geographic proper names
    ('voice-names-01', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"names","text":"सगरमाथा, अन्नपूर्ण र कञ्चनजङ्घा नेपालका प्रमुख हिमशृङ्खला हुन्।","minSeconds":1,"maxSeconds":18}'),
    ('voice-names-02', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"names","text":"कोशी, गण्डकी र कर्णाली नदीले पहाड र तराईलाई जोड्छन्।","minSeconds":1,"maxSeconds":18}'),
    ('voice-names-03', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"names","text":"लक्ष्मीप्रसाद देवकोटा र भानुभक्त आचार्य नेपाली साहित्यका अग्रज हुन्।","minSeconds":1,"maxSeconds":18}'),

    -- Read & Record: Mixed Nepali-English conversational speech
    ('voice-codemixed-01', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"code_mixed","text":"मेरो ल्यापटपको वाइफाइ कनेक्सन अचानक स्लो भयो।","minSeconds":1,"maxSeconds":16}'),
    ('voice-codemixed-02', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"code_mixed","text":"कृपया त्यो पीडीएफ फाइल इमेलमा फरवार्ड गरिदिनुस् न।","minSeconds":1,"maxSeconds":16}'),
    ('voice-codemixed-03', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"code_mixed","text":"आजको अनलाइन मिटिङ पाँच मिनेट ढिलो सुरु हुने मेसेज आयो।","minSeconds":1,"maxSeconds":18}'),
    ('voice-codemixed-04', 'voice_prompt', '{"promptMode":"read_aloud","kind":"nepali_sentence","category":"code_mixed","text":"एयरपोर्टमा बोर्डिङ पास चेक गर्न लाइन अलि लामो थियो।","minSeconds":1,"maxSeconds":16}'),

    -- Natural Speech (Mode B): Open conversational topics & questions
    ('voice-natural-01', 'voice_prompt', '{"promptMode":"natural_speech","kind":"natural_topic","category":"conversational","text":"तपाईंलाई सबैभन्दा मनपर्ने नेपाली परिकार कुन हो र किन? २-३ वाक्यमा स्वाभाविक रूपमा बोल्नुहोस्।","promptEn":"What is your favorite Nepali dish and why? Speak naturally in 2-3 sentences.","minSeconds":2,"maxSeconds":25}'),
    ('voice-natural-02', 'voice_prompt', '{"promptMode":"natural_speech","kind":"natural_topic","category":"conversational","text":"आज तपाईंको दिन कस्तो बित्यो? बिहानदेखि अहिलेसम्म के-के गर्नुभयो छोटकरीमा भन्नुहोस्।","promptEn":"How has your day been? Briefly describe what you did from morning until now.","minSeconds":2,"maxSeconds":25}'),
    ('voice-natural-03', 'voice_prompt', '{"promptMode":"natural_speech","kind":"natural_topic","category":"conversational","text":"आफ्नो ठाउँको मौसम अहिले कस्तो छ र यो सिजनमा के रमाइलो हुन्छ?","promptEn":"What is the weather like where you are right now, and what do you enjoy in this season?","minSeconds":2,"maxSeconds":25}'),
    ('voice-natural-04', 'voice_prompt', '{"promptMode":"natural_speech","kind":"natural_topic","category":"conversational","text":"दसैँ, तिहार वा तपाईंले मनाउने कुनै चाडपर्वको रमाइलो अनुभव सुनाउनुहोस्।","promptEn":"Share a pleasant memory from Dashain, Tihar, or another festival you celebrate.","minSeconds":2,"maxSeconds":25}'),
    ('voice-natural-05', 'voice_prompt', '{"promptMode":"natural_speech","kind":"natural_topic","category":"regional","text":"तपाईंको गाउँ वा सहरमा चलनचल्तीमा रहेका कुनै खास शब्द वा स्थानीय परम्पराबारे भन्नुहोस्।","promptEn":"Talk about a distinctive local word or tradition from your town or village.","minSeconds":2,"maxSeconds":25}'),
    ('voice-natural-06', 'voice_prompt', '{"promptMode":"natural_speech","kind":"natural_topic","category":"code_mixed","text":"मोबाइल वा कम्प्युटरमा नेपाली टाइप गर्दा तपाईंलाई के सजिलो र के गाह्रो लाग्छ?","promptEn":"What feels easy or difficult when typing Nepali on your phone or computer?","minSeconds":2,"maxSeconds":25}'),
    ('voice-natural-07', 'voice_prompt', '{"promptMode":"natural_speech","kind":"natural_topic","category":"conversational","text":"नेपालमा घुम्न मन लागेको वा घुमिसकेको कुनै सुन्दर ठाउँबारे बताउनुहोस्।","promptEn":"Describe a beautiful place in Nepal you have visited or would like to visit.","minSeconds":2,"maxSeconds":25}'),
    ('voice-natural-08', 'voice_prompt', '{"promptMode":"natural_speech","kind":"natural_topic","category":"conversational","text":"चिया वा कफी कसरी पकाउनुहुन्छ? छोटकरीमा विधि सुनाउनुहोस्।","promptEn":"How do you make tea or coffee? Briefly explain your steps.","minSeconds":2,"maxSeconds":25}'),
    ('voice-natural-09', 'voice_prompt', '{"promptMode":"natural_speech","kind":"natural_topic","category":"numbers_dates","text":"बजारमा तरकारी वा फलफूल किन्दाको एउटा सामान्य संवाद कल्पना गरेर बोल्नुहोस्।","promptEn":"Speak a short everyday exchange about buying vegetables or fruit at the market.","minSeconds":2,"maxSeconds":25}'),
    ('voice-natural-10', 'voice_prompt', '{"promptMode":"natural_speech","kind":"natural_topic","category":"technical","text":"इमेल, सन्देश वा अफिसको काममा तपाईं फोन कसरी प्रयोग गर्नुहुन्छ?","promptEn":"How do you use your phone for messages, email, or daily work?","minSeconds":2,"maxSeconds":25}'),

    -- Additional diverse text tasks for Playground (preventing repetitive prompts across users)
    ('lab-translit-08', 'transliteration', '{"roman":"k cha khabar sathi, aaja bhetaun na"}'),
    ('lab-translit-09', 'transliteration', '{"roman":"yo pustak malai dherai man paryo"}'),
    ('lab-translit-10', 'transliteration', '{"roman":"kathmandu ko traffic bihana nikai jaam hunchha"}'),
    ('lab-translit-11', 'transliteration', '{"roman":"mero sathi ko bihe mangsir ma chha"}'),
    ('lab-translit-12', 'transliteration', '{"roman":"tapaiko sahayog ko lagi dhanyabad"}'),
    ('lab-translit-13', 'transliteration', '{"roman":"chiso paani napinus, ghati dukhna sakchha"}'),
    ('lab-translit-14', 'transliteration', '{"roman":"gaun ma bijuli aayepachhi sabai khushi bhaye"}'),
    ('lab-translit-15', 'transliteration', '{"roman":"hamile bholi bihana chhitai niskinu parchha"}'),
    ('lab-reverse-07', 'reverse_transliteration', '{"devanagari":"आजको मौसम निकै रमाइलो छ।"}'),
    ('lab-reverse-08', 'reverse_transliteration', '{"devanagari":"तपाईं कहिले नेपाल फर्किनुहुन्छ?"}'),
    ('lab-reverse-09', 'reverse_transliteration', '{"devanagari":"मलाई तातो अदुवा हालेको चिया मन पर्छ।"}'),
    ('lab-reverse-10', 'reverse_transliteration', '{"devanagari":"बेलुका समयमै घर पुग्नुहोला।"}'),
    ('lab-translation-08', 'translation', '{"sourceLang":"en","sourceText":"Please wait here until your turn is called."}'),
    ('lab-translation-09', 'translation', '{"sourceLang":"en","sourceText":"We drank warm ginger tea on the terrace."}'),
    ('lab-translation-10', 'translation', '{"sourceLang":"ne","sourceText":"पहाडको बाटोमा गाडी बिस्तारै चलाउनुपर्छ।"}'),
    ('lab-translation-11', 'translation', '{"sourceLang":"ne","sourceText":"हाम्रो पुस्तकालयमा नयाँ नेपाली उपन्यासहरू थपिएका छन्।"}'),
    ('lab-correction-08', 'word_correction', '{"observed":"समाधी"}'),
    ('lab-correction-09', 'word_correction', '{"observed":"गृहमन्त्रि"}'),
    ('lab-correction-10', 'word_correction', '{"observed":"अन्तराष्ट्रिय"}'),
    ('lab-correction-11', 'word_correction', '{"observed":"प्रतीयोगिता"}'),
    ('lab-vocab-08', 'vocabulary_verify', '{"word":"अगेनो"}'),
    ('lab-vocab-09', 'vocabulary_verify', '{"word":"बार्दली"}'),
    ('lab-vocab-10', 'vocabulary_verify', '{"word":"सुकुल"}'),
    ('lab-vocab-11', 'vocabulary_verify', '{"word":"गैह्री"}')
) AS seed(k, m, p)
ON CONFLICT (task_key, version) DO NOTHING;

INSERT INTO schema_migrations (version) VALUES ('011_voice_verification_pipeline.sql') ON CONFLICT (version) DO NOTHING;
