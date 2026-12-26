-- 010_voice_collection_ready.sql: encrypted PostgreSQL fallback storage for voice audio when no
-- dedicated disk volume is mounted, plus Turnstile-gated guest voice recording metadata so
-- contributors can record, listen, withdraw, and delete recordings even before OAuth/SMTP are set.
-- Expand-only: no existing table from 001-003 is altered, and all existing 004-009 rows remain valid.

CREATE TABLE IF NOT EXISTS voice_audio_blobs (
    storage_key TEXT PRIMARY KEY,
    ciphertext BYTEA NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

ALTER TABLE voice_consents ALTER COLUMN user_id DROP NOT NULL;
ALTER TABLE voice_consents ADD COLUMN IF NOT EXISTS contributor_hash TEXT;
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'voice_consents_actor_chk') THEN
        ALTER TABLE voice_consents ADD CONSTRAINT voice_consents_actor_chk
            CHECK ((user_id IS NOT NULL) <> (contributor_hash IS NOT NULL));
    END IF;
END $$;

ALTER TABLE voice_recordings ALTER COLUMN user_id DROP NOT NULL;
ALTER TABLE voice_recordings ADD COLUMN IF NOT EXISTS contributor_hash TEXT;
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'voice_recordings_actor_chk') THEN
        ALTER TABLE voice_recordings ADD CONSTRAINT voice_recordings_actor_chk
            CHECK ((user_id IS NOT NULL) <> (contributor_hash IS NOT NULL));
    END IF;
END $$;
CREATE INDEX IF NOT EXISTS voice_recordings_contributor_idx
    ON voice_recordings (contributor_hash, created_at DESC)
    WHERE contributor_hash IS NOT NULL;

ALTER TABLE voice_requests ALTER COLUMN user_id DROP NOT NULL;
ALTER TABLE voice_requests ADD COLUMN IF NOT EXISTS contributor_hash TEXT;
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'voice_requests_actor_chk') THEN
        ALTER TABLE voice_requests ADD CONSTRAINT voice_requests_actor_chk
            CHECK ((user_id IS NOT NULL) <> (contributor_hash IS NOT NULL));
    END IF;
END $$;
CREATE INDEX IF NOT EXISTS voice_requests_contributor_idx
    ON voice_requests (contributor_hash, requested_at DESC)
    WHERE contributor_hash IS NOT NULL;

INSERT INTO schema_migrations (version) VALUES ('010_voice_collection_ready.sql') ON CONFLICT (version) DO NOTHING;
