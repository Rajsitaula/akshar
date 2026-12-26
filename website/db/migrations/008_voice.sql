-- 008_voice.sql: versioned consent, recording metadata (never audio bytes), withdrawal ledger.

CREATE TABLE consent_versions (
    id TEXT NOT NULL,                          -- e.g. 'voice-v1'
    locale TEXT NOT NULL CHECK (locale IN ('en', 'ne')),
    body JSONB NOT NULL,                       -- the four labels and the explanation, as shown
    body_sha256 TEXT NOT NULL,
    published_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    retired_at TIMESTAMPTZ,
    PRIMARY KEY (id, locale)
);

CREATE TABLE voice_consents (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id),
    version_id TEXT NOT NULL,
    locale TEXT NOT NULL,
    allow_store BOOLEAN NOT NULL CHECK (allow_store),
    allow_training_eval BOOLEAN NOT NULL,
    allow_public_dataset BOOLEAN NOT NULL DEFAULT FALSE,
    allow_attribution BOOLEAN NOT NULL DEFAULT FALSE,
    adult_confirmed BOOLEAN NOT NULL CHECK (adult_confirmed),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    FOREIGN KEY (version_id, locale) REFERENCES consent_versions (id, locale)
);
CREATE TRIGGER voice_consents_append_only BEFORE UPDATE OR DELETE ON voice_consents
    FOR EACH ROW EXECUTE FUNCTION akshar_append_only();

CREATE TABLE voice_recordings (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id),
    consent_id UUID NOT NULL REFERENCES voice_consents(id),
    task_id UUID NOT NULL REFERENCES lab_tasks(id),
    state TEXT NOT NULL DEFAULT 'awaiting_upload'
        CHECK (state IN ('awaiting_upload', 'stored', 'invalid', 'withdrawn', 'purged')),
    storage_key TEXT UNIQUE,                   -- random; never derived from the user
    wrapped_key BYTEA,                         -- per-file key, encrypted with the master key
    bytes INTEGER CHECK (bytes BETWEEN 44 AND 3145728),
    sample_rate INTEGER CHECK (sample_rate IN (16000, 48000)),
    duration_ms INTEGER CHECK (duration_ms BETWEEN 500 AND 30000),
    pcm_sha256 TEXT,
    rms_dbfs REAL,
    clipped_ratio REAL,
    failure_code TEXT,
    variety TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    stored_at TIMESTAMPTZ,
    purged_at TIMESTAMPTZ,
    CHECK (state <> 'stored' OR (storage_key IS NOT NULL AND pcm_sha256 IS NOT NULL)),
    CHECK (state <> 'purged' OR (storage_key IS NULL AND wrapped_key IS NULL AND purged_at IS NOT NULL))
);
CREATE UNIQUE INDEX voice_recordings_audio_uq ON voice_recordings (pcm_sha256)
    WHERE state = 'stored';
CREATE INDEX voice_recordings_user_idx ON voice_recordings (user_id, created_at DESC);

ALTER TABLE sub_voice_prompt
    ADD CONSTRAINT sub_voice_prompt_recording_fk
    FOREIGN KEY (recording_id) REFERENCES voice_recordings(id);

CREATE TABLE voice_requests (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id),
    recording_id UUID REFERENCES voice_recordings(id),  -- NULL = every recording of the user
    kind TEXT NOT NULL CHECK (kind IN (
        'delete', 'withdraw_training', 'withdraw_public', 'withdraw_attribution'
    )),
    requested_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at TIMESTAMPTZ
);
CREATE INDEX voice_requests_open_idx ON voice_requests (requested_at) WHERE completed_at IS NULL;

-- Consent wording is evidence: it can be retired, never rewritten.
CREATE FUNCTION consent_version_frozen() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'DELETE' OR (to_jsonb(NEW) - 'retired_at') <> (to_jsonb(OLD) - 'retired_at') THEN
        RAISE EXCEPTION 'consent_versions are immutable; add a new version';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER consent_versions_frozen BEFORE UPDATE OR DELETE ON consent_versions
    FOR EACH ROW EXECUTE FUNCTION consent_version_frozen();

-- voice-v1: DRAFT wording awaiting legal review. Collection stays off until the owner turns on
-- AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED; a wording change after that is voice-v2.
INSERT INTO consent_versions (id, locale, body, body_sha256)
SELECT 'voice-v1', locale, body::jsonb, encode(sha256(convert_to((body::jsonb)::text, 'UTF8')), 'hex')
FROM (VALUES
    ('en', $json${
        "title": "Before you upload a recording",
        "intro": "Nothing leaves your browser until you press Submit. Do not record other people, names, phone numbers, addresses or anything private.",
        "store": "Upload and store this recording so it can be checked.",
        "trainingEval": "Let Akshar use it to train and evaluate Nepali speech technology.",
        "publicDataset": "Also allow it in a future public dataset.",
        "attribution": "Credit me by my chosen name if it is published.",
        "adultConfirmed": "I am 18 or older.",
        "deletion": "Deleting removes your recording from our storage and from future datasets. A model that has already been trained with it cannot be made to forget it, and copies in a public dataset that was already released cannot be recalled."
    }$json$),
    ('ne', $json${
        "title": "रेकर्डिङ पठाउनुअघि",
        "intro": "तपाईंले पठाउनुहोस् बटन नथिचेसम्म केही पनि तपाईंको ब्राउजरबाहिर जाँदैन। अरू मानिसको आवाज, नाम, फोन नम्बर, ठेगाना वा कुनै निजी कुरा रेकर्ड नगर्नुहोस्।",
        "store": "जाँचका लागि यो रेकर्डिङ अपलोड गरेर सुरक्षित राख्नुहोस्।",
        "trainingEval": "नेपाली वाक् प्रविधि तालिम दिन र जाँच्न अक्षरलाई यो प्रयोग गर्न दिनुहोस्।",
        "publicDataset": "भविष्यमा सार्वजनिक डेटासेटमा समावेश गर्न पनि अनुमति दिन्छु।",
        "attribution": "प्रकाशित भएमा मैले रोजेको नामबाट श्रेय दिनुहोस्।",
        "adultConfirmed": "म १८ वर्ष वा सोभन्दा माथिको हुँ।",
        "deletion": "मेटाउँदा तपाईंको रेकर्डिङ हाम्रो भण्डारण र भविष्यका डेटासेटबाट हट्छ। त्यसबाट पहिले नै तालिम पाइसकेको मोडेललाई त्यो बिर्साउन सकिँदैन, र पहिले नै सार्वजनिक भइसकेका डेटासेटका प्रतिलिपि फिर्ता लिन सकिँदैन।"
    }$json$)
) AS seed(locale, body)
ON CONFLICT (id, locale) DO NOTHING;

INSERT INTO schema_migrations (version) VALUES ('008_voice.sql') ON CONFLICT (version) DO NOTHING;
