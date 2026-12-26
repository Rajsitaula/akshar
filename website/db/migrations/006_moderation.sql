-- 006_moderation.sql: review, moderation, appeals, audit trail, frozen dataset snapshots.
-- The new event table is lab_moderation_events; 001 already owns `moderation_events`.

CREATE TABLE lab_reviews (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    submission_id UUID NOT NULL REFERENCES lab_submissions(id),
    revision INTEGER NOT NULL,
    reviewer_key TEXT NOT NULL,                -- 'u:<user id>' or 'a:<fingerprint>'
    reviewer_user_id UUID REFERENCES users(id),
    verdict TEXT NOT NULL CHECK (verdict IN ('agree', 'disagree', 'unsure')),
    comment TEXT CHECK (char_length(comment) <= 300),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (submission_id, revision, reviewer_key)
);
CREATE TRIGGER lab_reviews_append_only BEFORE UPDATE OR DELETE ON lab_reviews
    FOR EACH ROW EXECUTE FUNCTION akshar_append_only();

CREATE TABLE lab_moderation_events (
    seq BIGSERIAL PRIMARY KEY,
    submission_id UUID NOT NULL REFERENCES lab_submissions(id),
    actor_kind TEXT NOT NULL CHECK (actor_kind IN ('system', 'community', 'moderator', 'user')),
    actor_user_id UUID REFERENCES users(id),
    from_status TEXT,
    to_status TEXT NOT NULL,
    reason TEXT,
    detail JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CHECK (actor_kind <> 'moderator' OR actor_user_id IS NOT NULL)
);
CREATE INDEX lab_moderation_events_sub_idx ON lab_moderation_events (submission_id, seq);
CREATE TRIGGER lab_moderation_events_append_only BEFORE UPDATE OR DELETE ON lab_moderation_events
    FOR EACH ROW EXECUTE FUNCTION akshar_append_only();

CREATE FUNCTION lab_no_self_moderation() RETURNS trigger AS $$
BEGIN
    IF NEW.actor_kind = 'moderator' AND EXISTS (
        SELECT 1 FROM lab_submissions s
        WHERE s.id = NEW.submission_id AND s.user_id = NEW.actor_user_id
    ) THEN
        RAISE EXCEPTION 'a moderator cannot decide their own submission';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER lab_moderation_events_no_self BEFORE INSERT ON lab_moderation_events
    FOR EACH ROW EXECUTE FUNCTION lab_no_self_moderation();

CREATE FUNCTION lab_status_transition() RETURNS trigger AS $$
BEGIN
    IF NEW.status = OLD.status THEN RETURN NEW; END IF;
    IF NOT (OLD.status || '>' || NEW.status = ANY (ARRAY[
        'pending>validated', 'pending>rejected', 'pending>withdrawn',
        'validated>moderated', 'validated>withdrawn',
        'moderated>accepted', 'moderated>rejected', 'moderated>validated', 'moderated>withdrawn',
        'accepted>moderated', 'accepted>withdrawn',
        'rejected>appealed', 'rejected>withdrawn',
        'appealed>moderated', 'appealed>withdrawn'
    ])) THEN
        RAISE EXCEPTION 'illegal submission transition % -> %', OLD.status, NEW.status;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER lab_submissions_transition BEFORE UPDATE OF status ON lab_submissions
    FOR EACH ROW EXECUTE FUNCTION lab_status_transition();

CREATE TABLE lab_appeals (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    submission_id UUID NOT NULL REFERENCES lab_submissions(id),
    revision INTEGER NOT NULL,
    user_id UUID NOT NULL REFERENCES users(id),
    statement TEXT CHECK (char_length(statement) <= 600),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    resolved_at TIMESTAMPTZ,
    outcome TEXT CHECK (outcome IN ('upheld', 'overturned')),
    UNIQUE (submission_id)                     -- one appeal per submission
);

CREATE TABLE lab_reports (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    submission_id UUID NOT NULL REFERENCES lab_submissions(id),
    reporter_key TEXT NOT NULL,
    reason TEXT NOT NULL CHECK (reason IN ('spam', 'pii', 'abusive', 'wrong_language', 'copyright', 'other')),
    details TEXT CHECK (char_length(details) <= 400),
    resolved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (submission_id, reporter_key)
);

-- A near-duplicate group is put in one split once, for ever.
CREATE TABLE lab_split_assignments (
    group_key TEXT PRIMARY KEY,
    split TEXT NOT NULL CHECK (split IN ('train', 'dev', 'test')),
    assigned_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (group_key, split)
);
CREATE TRIGGER lab_split_append_only BEFORE UPDATE OR DELETE ON lab_split_assignments
    FOR EACH ROW EXECUTE FUNCTION akshar_append_only();

-- Held-out benchmark material: may never be exported for training.
CREATE TABLE eval_exclusions (
    group_key TEXT PRIMARY KEY,
    reason TEXT NOT NULL,
    added_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE dataset_snapshots (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name TEXT NOT NULL,
    version INTEGER NOT NULL CHECK (version >= 1),
    filters JSONB NOT NULL,
    status TEXT NOT NULL DEFAULT 'building' CHECK (status IN ('building', 'sealed')),
    item_count INTEGER,
    manifest_sha256 TEXT,
    created_by UUID NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    sealed_at TIMESTAMPTZ,
    UNIQUE (name, version),
    CHECK (status = 'building' OR (item_count IS NOT NULL AND manifest_sha256 IS NOT NULL))
);

CREATE TABLE dataset_snapshot_items (
    snapshot_id UUID NOT NULL REFERENCES dataset_snapshots(id),
    -- Legacy rows (001-003) can be snapshotted too, so one split rule covers all data.
    origin TEXT NOT NULL CHECK (origin IN ('lab', 'contributions', 'vocab_items')),
    origin_id TEXT NOT NULL,
    submission_id UUID REFERENCES lab_submissions(id),
    revision INTEGER NOT NULL,
    group_key TEXT NOT NULL,
    split TEXT NOT NULL,
    payload JSONB NOT NULL,                    -- frozen copy, no contributor identifiers
    content_sha256 TEXT NOT NULL,
    PRIMARY KEY (snapshot_id, origin, origin_id),
    CHECK ((origin = 'lab') = (submission_id IS NOT NULL)),
    FOREIGN KEY (group_key, split) REFERENCES lab_split_assignments (group_key, split)
);

CREATE FUNCTION snapshot_item_guard() RETURNS trigger AS $$
BEGIN
    IF current_setting('akshar.purge', true) = 'on' THEN
        IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
        RETURN NEW;
    END IF;
    IF TG_OP <> 'INSERT' THEN
        RAISE EXCEPTION 'dataset_snapshot_items is append-only';
    END IF;
    IF (SELECT status FROM dataset_snapshots WHERE id = NEW.snapshot_id) <> 'building' THEN
        RAISE EXCEPTION 'snapshot is sealed';
    END IF;
    IF NEW.split = 'train' AND EXISTS (SELECT 1 FROM eval_exclusions e WHERE e.group_key = NEW.group_key) THEN
        RAISE EXCEPTION 'held-out item cannot enter the training split';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER dataset_snapshot_items_guard BEFORE INSERT OR UPDATE OR DELETE ON dataset_snapshot_items
    FOR EACH ROW EXECUTE FUNCTION snapshot_item_guard();

-- A sealed snapshot's own row is as frozen as its items.
CREATE FUNCTION snapshot_sealed_guard() RETURNS trigger AS $$
BEGIN
    IF OLD.status = 'sealed' AND current_setting('akshar.purge', true) IS DISTINCT FROM 'on' THEN
        RAISE EXCEPTION 'snapshot is sealed';
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER dataset_snapshots_sealed BEFORE UPDATE OR DELETE ON dataset_snapshots
    FOR EACH ROW EXECUTE FUNCTION snapshot_sealed_guard();

INSERT INTO schema_migrations (version) VALUES ('006_moderation.sql') ON CONFLICT (version) DO NOTHING;
