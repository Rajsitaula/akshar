-- Copyright (C) 2026 The Akshar Contributors
-- Licensed under the Apache License, Version 2.0
-- Akshar Language Lab - community vocabulary validation
-- Migration: 003_vocabulary_validation.sql

CREATE TABLE IF NOT EXISTS vocab_items (
    id TEXT PRIMARY KEY,
    task TEXT NOT NULL CHECK (task IN (
        'validity', 'spelling_report', 'regional', 'preferred_spelling',
        'example_sentence', 'romanization', 'morph_form'
    )),
    unit TEXT NOT NULL CHECK (unit IN ('word', 'phrase', 'pair')),
    word TEXT NOT NULL,
    candidates JSONB NOT NULL DEFAULT '[]'::jsonb,
    roman TEXT,
    stem TEXT,
    sentence TEXT,
    region TEXT,
    variety TEXT,
    note TEXT,
    origin TEXT NOT NULL CHECK (origin IN ('community', 'maintainer_import')),
    import_id TEXT UNIQUE,
    import_data JSONB,
    contributor_handle TEXT,
    is_anonymous BOOLEAN NOT NULL DEFAULT TRUE,
    cc0_consent BOOLEAN NOT NULL,
    content_hash TEXT NOT NULL UNIQUE,
    near_key TEXT NOT NULL,
    report_count INTEGER NOT NULL DEFAULT 0 CHECK (report_count >= 0),
    status TEXT NOT NULL DEFAULT 'pending' CHECK (status IN (
        'pending', 'awaiting_signoff', 'disputed', 'verified', 'rejected'
    )),
    decision JSONB,
    basis TEXT CHECK (basis IS NULL OR basis IN (
        'community_consensus', 'maintainer_signed_off', 'maintainer_decision'
    )),
    signoff_by TEXT,
    signoff_at TIMESTAMPTZ,
    decided_at TIMESTAMPTZ,
    round INTEGER NOT NULL DEFAULT 1 CHECK (round >= 1),
    offensive BOOLEAN NOT NULL DEFAULT FALSE,
    hidden BOOLEAN NOT NULL DEFAULT FALSE,
    flags JSONB NOT NULL DEFAULT '[]'::jsonb,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    -- A community submission needs the Lab's licence grant; imported rows carry none.
    CHECK (origin = 'maintainer_import' OR cc0_consent = TRUE)
);

CREATE INDEX IF NOT EXISTS idx_vocab_items_status_task ON vocab_items (status, task);
CREATE INDEX IF NOT EXISTS idx_vocab_items_near_key ON vocab_items (task, near_key);

-- One answer per reviewer, item and review round. A maintainer reopens an item by starting a new
-- round, so earlier answers are kept and never edited.
CREATE TABLE IF NOT EXISTS vocab_votes (
    id TEXT PRIMARY KEY,
    item_id TEXT NOT NULL REFERENCES vocab_items(id),
    round INTEGER NOT NULL,
    voter_fingerprint TEXT NOT NULL,
    choice TEXT NOT NULL,
    value TEXT,
    offensive BOOLEAN NOT NULL DEFAULT FALSE,
    comment TEXT,
    created_at TIMESTAMPTZ NOT NULL,
    UNIQUE (item_id, round, voter_fingerprint)
);

CREATE TABLE IF NOT EXISTS vocab_events (
    seq BIGSERIAL PRIMARY KEY,
    id TEXT NOT NULL UNIQUE,
    item_id TEXT NOT NULL REFERENCES vocab_items(id),
    actor TEXT NOT NULL,
    action TEXT NOT NULL,
    before_state JSONB,
    after_state JSONB NOT NULL,
    detail JSONB NOT NULL DEFAULT '{}'::jsonb,
    reason TEXT,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_vocab_events_item ON vocab_events (item_id, seq);

-- Votes and history are append-only.
CREATE OR REPLACE FUNCTION vocab_refuse_change() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '% is append-only', TG_TABLE_NAME;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS vocab_votes_append_only ON vocab_votes;
CREATE TRIGGER vocab_votes_append_only
    BEFORE UPDATE OR DELETE ON vocab_votes
    FOR EACH ROW EXECUTE FUNCTION vocab_refuse_change();

DROP TRIGGER IF EXISTS vocab_events_append_only ON vocab_events;
CREATE TRIGGER vocab_events_append_only
    BEFORE UPDATE OR DELETE ON vocab_events
    FOR EACH ROW EXECUTE FUNCTION vocab_refuse_change();

-- "I do not know" on the existing contribution queue.
ALTER TABLE contribution_votes DROP CONSTRAINT IF EXISTS contribution_votes_vote_type_check;

ALTER TABLE contribution_votes
    ADD CONSTRAINT contribution_votes_vote_type_check CHECK (
        vote_type IN ('verify', 'reject', 'correction', 'unsure')
    );

INSERT INTO schema_migrations (version)
VALUES ('003_vocabulary_validation.sql')
ON CONFLICT (version) DO NOTHING;
