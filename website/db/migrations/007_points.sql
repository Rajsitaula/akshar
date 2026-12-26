-- 007_points.sql: server-side append-only points, badges, activity days, daily challenges.

CREATE TABLE points_ledger (
    seq BIGSERIAL PRIMARY KEY,
    id UUID NOT NULL UNIQUE DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id),
    bucket TEXT NOT NULL CHECK (bucket IN ('pending', 'verified')),
    delta INTEGER NOT NULL CHECK (delta <> 0),
    reason TEXT NOT NULL CHECK (reason IN (
        'submission_pending', 'pending_released', 'submission_accepted', 'review_confirmed',
        'daily_challenge', 'streak_milestone', 'moderator_reversal'
    )),
    source_type TEXT NOT NULL,
    source_id TEXT NOT NULL,
    idempotency_key TEXT NOT NULL UNIQUE,
    reverses_id UUID UNIQUE REFERENCES points_ledger(id),
    rule_version TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CHECK ((reason = 'moderator_reversal') = (reverses_id IS NOT NULL))
);
CREATE INDEX points_ledger_user_idx ON points_ledger (user_id, seq);
CREATE TRIGGER points_ledger_append_only BEFORE UPDATE OR DELETE ON points_ledger
    FOR EACH ROW EXECUTE FUNCTION akshar_append_only();

CREATE VIEW points_balances AS
SELECT user_id,
       COALESCE(SUM(delta) FILTER (WHERE bucket = 'pending'), 0)::BIGINT AS pending,
       COALESCE(SUM(delta) FILTER (WHERE bucket = 'verified'), 0)::BIGINT AS verified
FROM points_ledger GROUP BY user_id;

CREATE TABLE badges (
    key TEXT PRIMARY KEY,
    name_ne TEXT NOT NULL,
    name_en TEXT NOT NULL,
    rule JSONB NOT NULL
);
INSERT INTO badges (key, name_ne, name_en, rule) VALUES
    ('first_letter',     'पहिलो अक्षर',    'First Letter',     '{"accepted":1}'),
    ('word_friend',      'शब्द साथी',      'Word Friend',      '{"accepted":25,"modes":["word_correction","vocabulary_verify","best_suggestion"]}'),
    ('language_helper',  'भाषा सहयोगी',    'Language Helper',  '{"accepted":50,"distinct_modes":3}'),
    ('voice_friend',     'स्वर साथी',      'Voice Friend',     '{"accepted":10,"modes":["voice_prompt"]}'),
    ('sentence_adept',   'वाक्य साधक',     'Sentence Adept',   '{"accepted":25,"modes":["sentence_improvement","translation"]}'),
    ('akshar_guardian',  'अक्षर संरक्षक',  'Akshar Guardian',  '{"accepted":200,"distinct_modes":4,"account_age_days":90}');

CREATE TABLE user_badges (
    user_id UUID NOT NULL REFERENCES users(id),
    badge_key TEXT NOT NULL REFERENCES badges(key),
    awarded_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    revoked_at TIMESTAMPTZ,
    PRIMARY KEY (user_id, badge_key)
);

-- Days (Asia/Kathmandu) on which a user made a contribution; streaks are computed from these.
CREATE TABLE user_activity_days (
    user_id UUID NOT NULL REFERENCES users(id),
    day DATE NOT NULL,
    PRIMARY KEY (user_id, day)
);

CREATE TABLE daily_challenges (
    day DATE NOT NULL,
    key TEXT NOT NULL,
    mode lab_mode NOT NULL,
    target INTEGER NOT NULL CHECK (target BETWEEN 1 AND 50),
    points INTEGER NOT NULL CHECK (points BETWEEN 1 AND 100),
    PRIMARY KEY (day, key)
);

INSERT INTO schema_migrations (version) VALUES ('007_points.sql') ON CONFLICT (version) DO NOTHING;
