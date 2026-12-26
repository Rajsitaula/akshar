-- 005_lab_tasks.sql: versioned tasks, one submission envelope, one typed table per mode.
-- The tables of 001-003 are not altered; their rows stay where they are.

CREATE DOMAIN lab_mode AS TEXT CHECK (VALUE IN (
    'transliteration', 'reverse_transliteration', 'translation', 'word_correction',
    'best_suggestion', 'sentence_improvement', 'vocabulary_verify', 'voice_prompt'
));

CREATE TABLE lab_sources (
    id TEXT PRIMARY KEY,
    title TEXT NOT NULL,
    licence TEXT NOT NULL,
    attribution TEXT,
    url TEXT,
    public_export_allowed BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
INSERT INTO lab_sources (id, title, licence, public_export_allowed)
VALUES
    ('community-cc0', 'Akshar Lab community contribution', 'CC0-1.0', TRUE),
    ('community-voice', 'Akshar Voice Lab recording', 'per-recording-consent', FALSE),
    ('akshar-starter', 'Akshar starter tasks, written for this project', 'CC0-1.0', TRUE);

CREATE TABLE lab_tasks (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    task_key TEXT NOT NULL,
    version INTEGER NOT NULL CHECK (version >= 1),
    mode lab_mode NOT NULL,
    payload JSONB NOT NULL,
    source_id TEXT NOT NULL REFERENCES lab_sources(id),
    engine_version TEXT,
    dataset_version TEXT,
    variety TEXT,
    status TEXT NOT NULL DEFAULT 'draft' CHECK (status IN ('draft', 'published', 'retired')),
    created_by UUID REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    published_at TIMESTAMPTZ,
    UNIQUE (task_key, version),
    UNIQUE (id, mode)
);
CREATE INDEX lab_tasks_open_idx ON lab_tasks (mode, published_at DESC) WHERE status = 'published';

-- A published task never changes under the answers given to it; a change is a new version.
CREATE FUNCTION lab_task_frozen() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF OLD.status <> 'draft' THEN
            RAISE EXCEPTION 'published lab_tasks cannot be deleted; retire them';
        END IF;
        RETURN OLD;
    END IF;
    IF OLD.status <> 'draft' AND (
        NEW.status <> 'retired' OR (to_jsonb(NEW) - 'status') <> (to_jsonb(OLD) - 'status')
    ) THEN
        RAISE EXCEPTION 'published lab_tasks are immutable; create a new version';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER lab_tasks_frozen BEFORE UPDATE OR DELETE ON lab_tasks
    FOR EACH ROW EXECUTE FUNCTION lab_task_frozen();

CREATE TABLE lab_submissions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    mode lab_mode NOT NULL,
    task_id UUID,                              -- NULL for free-form reports and contributions
    user_id UUID REFERENCES users(id),
    anon_fingerprint TEXT,
    status TEXT NOT NULL DEFAULT 'pending' CHECK (status IN (
        'pending', 'validated', 'moderated', 'accepted', 'rejected', 'appealed', 'withdrawn'
    )),
    revision INTEGER NOT NULL DEFAULT 1 CHECK (revision >= 1),
    content_hash TEXT NOT NULL,                -- SHA-256 of the canonical NFC form, per mode
    group_key TEXT NOT NULL,                   -- near-duplicate key; decides the dataset split
    source_id TEXT NOT NULL DEFAULT 'community-cc0' REFERENCES lab_sources(id),
    variety TEXT,
    engine_version TEXT,
    dataset_version TEXT,
    client_build TEXT,
    cc0_consent BOOLEAN NOT NULL,
    consent_text_version TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    decided_at TIMESTAMPTZ,
    CHECK (user_id IS NOT NULL OR anon_fingerprint IS NOT NULL),
    -- Text answers are CC0 dedications. A voice recording is covered by its own consent row
    -- (008), so it must not claim a dedication that was never asked for.
    CHECK (cc0_consent = (mode <> 'voice_prompt')),
    UNIQUE (id, mode),
    FOREIGN KEY (task_id, mode) REFERENCES lab_tasks (id, mode)
);
-- One live candidate per content. A second contributor's identical answer is recorded as an
-- agreeing review of that candidate, not as a second row.
CREATE UNIQUE INDEX lab_submissions_live_uq
    ON lab_submissions (mode, content_hash, COALESCE(task_id, '00000000-0000-0000-0000-000000000000'))
    WHERE status NOT IN ('rejected', 'withdrawn');
CREATE INDEX lab_submissions_queue_idx ON lab_submissions (status, mode, created_at);
CREATE INDEX lab_submissions_user_idx ON lab_submissions (user_id, created_at DESC);
CREATE INDEX lab_submissions_group_idx ON lab_submissions (group_key);

-- Typed payloads. The (submission_id, mode) key makes a row in the wrong table impossible.
CREATE TABLE sub_transliteration (
    submission_id UUID PRIMARY KEY,
    mode lab_mode NOT NULL DEFAULT 'transliteration' CHECK (mode = 'transliteration'),
    roman TEXT NOT NULL CHECK (char_length(roman) BETWEEN 1 AND 400),
    devanagari TEXT NOT NULL CHECK (char_length(devanagari) BETWEEN 1 AND 500),
    alternatives JSONB NOT NULL DEFAULT '[]'::jsonb,
    FOREIGN KEY (submission_id, mode) REFERENCES lab_submissions (id, mode) ON DELETE CASCADE
);
CREATE TABLE sub_reverse_transliteration (
    submission_id UUID PRIMARY KEY,
    mode lab_mode NOT NULL DEFAULT 'reverse_transliteration' CHECK (mode = 'reverse_transliteration'),
    devanagari TEXT NOT NULL CHECK (char_length(devanagari) BETWEEN 1 AND 500),
    roman TEXT NOT NULL CHECK (char_length(roman) BETWEEN 1 AND 400),
    alternatives JSONB NOT NULL DEFAULT '[]'::jsonb,
    FOREIGN KEY (submission_id, mode) REFERENCES lab_submissions (id, mode) ON DELETE CASCADE
);
CREATE TABLE sub_translation (
    submission_id UUID PRIMARY KEY,
    mode lab_mode NOT NULL DEFAULT 'translation' CHECK (mode = 'translation'),
    source_lang TEXT NOT NULL CHECK (source_lang IN ('en', 'ne')),
    source_text TEXT NOT NULL CHECK (char_length(source_text) BETWEEN 1 AND 500),
    target_lang TEXT NOT NULL CHECK (target_lang IN ('en', 'ne')),
    target_text TEXT NOT NULL CHECK (char_length(target_text) BETWEEN 1 AND 500),
    CHECK (source_lang <> target_lang),
    FOREIGN KEY (submission_id, mode) REFERENCES lab_submissions (id, mode) ON DELETE CASCADE
);
CREATE TABLE sub_word_correction (
    submission_id UUID PRIMARY KEY,
    mode lab_mode NOT NULL DEFAULT 'word_correction' CHECK (mode = 'word_correction'),
    observed TEXT NOT NULL CHECK (char_length(observed) BETWEEN 1 AND 120),
    corrected TEXT NOT NULL CHECK (char_length(corrected) BETWEEN 1 AND 120),
    roman TEXT CHECK (char_length(roman) <= 80),
    context TEXT CHECK (char_length(context) <= 240),
    CHECK (observed <> corrected),
    FOREIGN KEY (submission_id, mode) REFERENCES lab_submissions (id, mode) ON DELETE CASCADE
);
CREATE TABLE sub_best_suggestion (
    submission_id UUID PRIMARY KEY,
    mode lab_mode NOT NULL DEFAULT 'best_suggestion' CHECK (mode = 'best_suggestion'),
    input_text TEXT NOT NULL CHECK (char_length(input_text) BETWEEN 1 AND 120),
    offered JSONB NOT NULL,                    -- in the order shown
    chosen TEXT CHECK (char_length(chosen) <= 120),
    chosen_rank INTEGER CHECK (chosen_rank BETWEEN 1 AND 10),
    none_fit BOOLEAN NOT NULL DEFAULT FALSE,
    CHECK (none_fit <> (chosen IS NOT NULL)),
    FOREIGN KEY (submission_id, mode) REFERENCES lab_submissions (id, mode) ON DELETE CASCADE
);
CREATE TABLE sub_sentence_improvement (
    submission_id UUID PRIMARY KEY,
    mode lab_mode NOT NULL DEFAULT 'sentence_improvement' CHECK (mode = 'sentence_improvement'),
    original TEXT NOT NULL CHECK (char_length(original) BETWEEN 3 AND 500),
    improved TEXT NOT NULL CHECK (char_length(improved) BETWEEN 3 AND 500),
    categories TEXT[] NOT NULL DEFAULT '{}',
    CHECK (original <> improved),
    FOREIGN KEY (submission_id, mode) REFERENCES lab_submissions (id, mode) ON DELETE CASCADE
);
CREATE TABLE sub_vocabulary_verify (
    submission_id UUID PRIMARY KEY,
    mode lab_mode NOT NULL DEFAULT 'vocabulary_verify' CHECK (mode = 'vocabulary_verify'),
    word TEXT NOT NULL CHECK (char_length(word) BETWEEN 1 AND 80),
    verdict TEXT NOT NULL CHECK (verdict IN ('valid', 'misspelling', 'not_a_word', 'regional')),
    correction TEXT CHECK (char_length(correction) <= 80),
    region TEXT,
    CHECK (verdict <> 'misspelling' OR correction IS NOT NULL),
    CHECK (verdict <> 'regional' OR region IS NOT NULL),
    FOREIGN KEY (submission_id, mode) REFERENCES lab_submissions (id, mode) ON DELETE CASCADE
);
CREATE TABLE sub_voice_prompt (
    submission_id UUID PRIMARY KEY,
    mode lab_mode NOT NULL DEFAULT 'voice_prompt' CHECK (mode = 'voice_prompt'),
    prompt_text TEXT NOT NULL CHECK (char_length(prompt_text) BETWEEN 1 AND 500),
    recording_id UUID NOT NULL UNIQUE,         -- foreign key added in 008
    FOREIGN KEY (submission_id, mode) REFERENCES lab_submissions (id, mode) ON DELETE CASCADE
);

-- Starter tasks. Written by hand for this project: not taken from any corpus, dictionary dump,
-- benchmark set or held-out evaluation set. A change to one is a new version, never an edit.
INSERT INTO lab_tasks (task_key, version, mode, payload, source_id, status, published_at)
SELECT k, 1, m, p::jsonb, 'akshar-starter', 'published', NOW()
FROM (VALUES
    ('starter-transliteration-01', 'transliteration', '{"roman":"aaja bihanai dekhi ghaam lagirahechha"}'),
    ('starter-transliteration-02', 'transliteration', '{"roman":"timro pariwar lai mero samjhana sunaideu"}'),
    ('starter-transliteration-03', 'transliteration', '{"roman":"hami shanibaar mandir jaane bhaneka chhau"}'),
    ('starter-reverse-01', 'reverse_transliteration', '{"devanagari":"हाम्रो आँगनमा सुन्तलाको बोट छ।"}'),
    ('starter-reverse-02', 'reverse_transliteration', '{"devanagari":"उहाँ हरेक साँझ घुम्न निस्कनुहुन्छ।"}'),
    ('starter-reverse-03', 'reverse_transliteration', '{"devanagari":"खाजा खाएपछि मात्र खेल्न जाऊ।"}'),
    ('starter-translation-01', 'translation', '{"sourceLang":"en","sourceText":"Please close the window before it starts raining."}'),
    ('starter-translation-02', 'translation', '{"sourceLang":"en","sourceText":"My grandmother grows vegetables behind the house."}'),
    ('starter-translation-03', 'translation', '{"sourceLang":"ne","sourceText":"गाउँको बाटो अहिले मर्मत हुँदै छ।"}'),
    ('starter-correction-01', 'word_correction', '{"observed":"बिद्यालय"}'),
    ('starter-correction-02', 'word_correction', '{"observed":"उज्वल"}'),
    ('starter-correction-03', 'word_correction', '{"observed":"अनूरोध"}'),
    ('starter-suggestion-01', 'best_suggestion', '{"input":"sinka","offered":["सिन्का","सिँका","सीनका"]}'),
    ('starter-suggestion-02', 'best_suggestion', '{"input":"fachcha","offered":["फच्चा","फाच्चा","फचा"]}'),
    ('starter-suggestion-03', 'best_suggestion', '{"input":"doko","offered":["डोको","दोको","ढोको"]}'),
    ('starter-sentence-01', 'sentence_improvement', '{"original":"हामीहरु सबैजना मिलेर यो काम गर्नु पर्छ।"}'),
    ('starter-sentence-02', 'sentence_improvement', '{"original":"उहाँ हिजो बजार जानुभयो थियो।"}'),
    ('starter-sentence-03', 'sentence_improvement', '{"original":"मलाई तपाईको कुरा राम्रो सँग बुझियो।"}'),
    ('starter-vocabulary-01', 'vocabulary_verify', '{"word":"पँधेरो"}'),
    ('starter-vocabulary-02', 'vocabulary_verify', '{"word":"गुन्द्री"}'),
    ('starter-vocabulary-03', 'vocabulary_verify', '{"word":"झरी"}'),
    ('starter-voice-01', 'voice_prompt', '{"text":"आज दिउँसोदेखि आकाश धुम्म परेर सिमसिमे झर्दै छ।","minSeconds":1,"maxSeconds":15}'),
    ('starter-voice-02', 'voice_prompt', '{"text":"कृपया ढोका बिस्तारै बन्द गरिदिनुहोस्।","minSeconds":1,"maxSeconds":15}'),
    ('starter-voice-03', 'voice_prompt', '{"text":"अर्को हप्ता दाजुभाइ मिलेर गोठको छानो फेर्ने कुरा छ।","minSeconds":1,"maxSeconds":15}')
) AS seed(k, m, p)
ON CONFLICT (task_key, version) DO NOTHING;

INSERT INTO schema_migrations (version) VALUES ('005_lab_tasks.sql') ON CONFLICT (version) DO NOTHING;
