-- Expand-only migration 012: Large-Scale Roman-Nepali Transliteration Dataset & Community Verification
-- Reuses existing users, user_roles, points_ledger, badges, user_badges, user_activity_days,
-- audit_log, eval_exclusions, and voice_moderation_terms without altering existing rows.

-- 1. Pipeline configuration (singleton row id = 1, admin-editable live).
CREATE TABLE IF NOT EXISTS translit_pipeline_config (
    id SMALLINT PRIMARY KEY CHECK (id = 1),
    min_agreeing_reviews SMALLINT NOT NULL DEFAULT 2 CHECK (min_agreeing_reviews BETWEEN 2 AND 5),
    disagreement_reviews SMALLINT NOT NULL DEFAULT 3 CHECK (disagreement_reviews BETWEEN 2 AND 7),
    high_confidence_threshold REAL NOT NULL DEFAULT 0.85 CHECK (high_confidence_threshold > 0.5 AND high_confidence_threshold <= 1.0),
    audit_sample_rate REAL NOT NULL DEFAULT 0.05 CHECK (audit_sample_rate >= 0.0 AND audit_sample_rate <= 0.5),
    min_review_ms INTEGER NOT NULL DEFAULT 1000 CHECK (min_review_ms BETWEEN 0 AND 30000),
    max_vocab_share_pct REAL NOT NULL DEFAULT 5.0 CHECK (max_vocab_share_pct > 0 AND max_vocab_share_pct <= 50),
    updated_by UUID REFERENCES users(id),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

INSERT INTO translit_pipeline_config (id) VALUES (1) ON CONFLICT (id) DO NOTHING;

-- 2. Ingestion batches for traceable provenance across phases (10k -> 5M+).
CREATE TABLE IF NOT EXISTS translit_dataset_batches (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    batch_key TEXT NOT NULL UNIQUE,
    phase TEXT NOT NULL DEFAULT 'phase1_10k' CHECK (phase IN (
        'seed', 'phase1_10k', 'phase2_100k', 'phase3_500k', 'phase4_1m', 'phase5_5m', 'community'
    )),
    generation_method TEXT NOT NULL,
    generation_model TEXT NOT NULL DEFAULT '',
    validation_method TEXT NOT NULL DEFAULT '',
    validation_model TEXT NOT NULL DEFAULT '',
    license TEXT NOT NULL DEFAULT 'CC0-1.0',
    row_count INTEGER NOT NULL DEFAULT 0 CHECK (row_count >= 0),
    rejected_count INTEGER NOT NULL DEFAULT 0 CHECK (rejected_count >= 0),
    duplicate_count INTEGER NOT NULL DEFAULT 0 CHECK (duplicate_count >= 0),
    metrics JSONB NOT NULL DEFAULT '{}'::jsonb,
    imported_by UUID REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 3. Group-locked dataset splits (append-only so variants of the same sentence never leak across splits).
CREATE TABLE IF NOT EXISTS translit_group_splits (
    sentence_group_id UUID PRIMARY KEY,
    split TEXT NOT NULL CHECK (split IN ('train', 'validation', 'evaluation')),
    assigned_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'translit_group_splits_append_only') THEN
        CREATE TRIGGER translit_group_splits_append_only
            BEFORE UPDATE OR DELETE ON translit_group_splits
            FOR EACH ROW EXECUTE FUNCTION akshar_append_only();
    END IF;
END $$;

-- 4. Core parallel Roman-Nepali sentence dataset table (§11 & §13).
CREATE TABLE IF NOT EXISTS translit_sentences (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    sentence_group_id UUID NOT NULL DEFAULT gen_random_uuid(),
    batch_id UUID REFERENCES translit_dataset_batches(id),

    roman_text TEXT NOT NULL CHECK (char_length(roman_text) BETWEEN 1 AND 2000),
    roman_normalized TEXT NOT NULL CHECK (char_length(roman_normalized) >= 1),
    roman_sha256 TEXT NOT NULL,

    unicode_text TEXT NOT NULL CHECK (char_length(unicode_text) BETWEEN 1 AND 2000),
    unicode_normalized TEXT NOT NULL CHECK (char_length(unicode_normalized) >= 1),
    unicode_sha256 TEXT NOT NULL,

    -- Immutable originals preserved forever for auditability & error-rate analysis.
    original_roman_text TEXT NOT NULL,
    original_unicode_text TEXT NOT NULL,

    -- Multi-target Unicode alternatives, realistic Roman variants (with intentional-typo flags),
    -- separately stored grammatical correction (never substituted for transliteration target),
    -- and mixed Nepali-English language spans.
    alternative_unicode_targets JSONB NOT NULL DEFAULT '[]'::jsonb,
    alternative_roman_variants JSONB NOT NULL DEFAULT '[]'::jsonb,
    corrected_grammar_text TEXT,
    language_spans JSONB NOT NULL DEFAULT '[]'::jsonb,

    category TEXT NOT NULL CHECK (category IN (
        'everyday_conversation', 'family_relationships', 'social_media', 'messenger_chat',
        'education_exams', 'business_office', 'shopping_finance', 'technology_programming',
        'agriculture_rural', 'health_fitness', 'travel_transport', 'nepali_literature',
        'news_journalism', 'government_admin', 'festivals_culture', 'regional_expressions',
        'colloquial_nepali', 'formal_informal', 'questions_commands', 'humour_idioms',
        'numbers_dates_units', 'names_places', 'mixed_nepali_english'
    )),
    register TEXT NOT NULL DEFAULT 'conversational' CHECK (register IN (
        'conversational', 'informal', 'formal', 'literary', 'news', 'technical', 'educational'
    )),
    length_bucket TEXT NOT NULL DEFAULT 'medium' CHECK (length_bucket IN ('short', 'medium', 'paragraph')),
    difficulty TEXT NOT NULL DEFAULT 'medium' CHECK (difficulty IN ('easy', 'medium', 'hard', 'ambiguous')),

    has_code_mix BOOLEAN NOT NULL DEFAULT FALSE,
    has_intentional_typo BOOLEAN NOT NULL DEFAULT FALSE,
    is_ambiguous BOOLEAN NOT NULL DEFAULT FALSE,

    vocabulary_coverage JSONB NOT NULL DEFAULT '[]'::jsonb,
    roman_variant_tags JSONB NOT NULL DEFAULT '[]'::jsonb,

    generation_method TEXT NOT NULL,
    generation_model TEXT NOT NULL DEFAULT '',
    validation_method TEXT NOT NULL DEFAULT '',
    validation_model TEXT NOT NULL DEFAULT '',

    -- Akshar transliteration engine diagnostic output (never treated as ground truth).
    akshar_engine_output TEXT,
    akshar_engine_version TEXT,
    akshar_disagrees BOOLEAN NOT NULL DEFAULT FALSE,
    akshar_cer REAL CHECK (akshar_cer IS NULL OR (akshar_cer >= 0 AND akshar_cer <= 10)),

    confidence_score REAL NOT NULL DEFAULT 0.5 CHECK (confidence_score >= 0.0 AND confidence_score <= 1.0),
    validator_agreement REAL CHECK (validator_agreement IS NULL OR (validator_agreement >= 0.0 AND validator_agreement <= 1.0)),
    quality_flags JSONB NOT NULL DEFAULT '[]'::jsonb,
    moderation_flags JSONB NOT NULL DEFAULT '[]'::jsonb,
    moderation_flagged BOOLEAN NOT NULL DEFAULT FALSE,
    moderation_cleared_at TIMESTAMPTZ,
    moderation_cleared_by UUID REFERENCES users(id),

    verification_status TEXT NOT NULL DEFAULT 'SYNTHETIC_RAW' CHECK (verification_status IN (
        'SYNTHETIC_RAW',
        'SYNTHETIC_VALIDATED',
        'SYNTHETIC_HIGH_CONFIDENCE',
        'PENDING_HUMAN_VERIFICATION',
        'HUMAN_CORRECTED',
        'HUMAN_VERIFIED',
        'MULTIPLE_VALID_TARGETS',
        'QUARANTINED',
        'REJECTED',
        'TRAINING_APPROVED',
        'EVALUATION_RESERVED'
    )),

    priority_score REAL NOT NULL DEFAULT 0.5 CHECK (priority_score >= 0.0 AND priority_score <= 10.0),
    is_audit_sample BOOLEAN NOT NULL DEFAULT FALSE,
    required_reviews SMALLINT NOT NULL DEFAULT 2 CHECK (required_reviews BETWEEN 1 AND 7),
    human_review_count INTEGER NOT NULL DEFAULT 0 CHECK (human_review_count >= 0),
    escalated_to_moderator BOOLEAN NOT NULL DEFAULT FALSE,
    active_revision_no INTEGER NOT NULL DEFAULT 1 CHECK (active_revision_no >= 1),

    provenance JSONB NOT NULL DEFAULT '{}'::jsonb,
    license TEXT NOT NULL DEFAULT 'CC0-1.0',
    dataset_split TEXT NOT NULL DEFAULT 'unassigned' CHECK (dataset_split IN (
        'unassigned', 'train', 'validation', 'evaluation'
    )),

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    verified_at TIMESTAMPTZ,
    approved_at TIMESTAMPTZ,
    approved_by UUID REFERENCES users(id)
);

CREATE UNIQUE INDEX IF NOT EXISTS translit_sentences_pair_uq
    ON translit_sentences (roman_sha256, unicode_sha256);
CREATE INDEX IF NOT EXISTS translit_sentences_group_idx
    ON translit_sentences (sentence_group_id);
CREATE INDEX IF NOT EXISTS translit_sentences_status_priority_idx
    ON translit_sentences (verification_status, priority_score DESC, created_at, id);
CREATE INDEX IF NOT EXISTS translit_sentences_category_idx
    ON translit_sentences (category, verification_status);
CREATE INDEX IF NOT EXISTS translit_sentences_akshar_idx
    ON translit_sentences (akshar_disagrees, verification_status) WHERE akshar_disagrees;
CREATE INDEX IF NOT EXISTS translit_sentences_ambiguous_idx
    ON translit_sentences (is_ambiguous, verification_status) WHERE is_ambiguous;
CREATE INDEX IF NOT EXISTS translit_sentences_escalated_idx
    ON translit_sentences (escalated_to_moderator, verification_status) WHERE escalated_to_moderator;
CREATE INDEX IF NOT EXISTS translit_sentences_roman_sha_idx
    ON translit_sentences (roman_sha256);
CREATE INDEX IF NOT EXISTS translit_sentences_unicode_sha_idx
    ON translit_sentences (unicode_sha256);

-- 5. Append-only correction & revision history (§9 & §13).
CREATE TABLE IF NOT EXISTS translit_revisions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    sentence_id UUID NOT NULL REFERENCES translit_sentences(id) ON DELETE CASCADE,
    revision_no INTEGER NOT NULL CHECK (revision_no >= 1),
    source TEXT NOT NULL CHECK (source IN (
        'generator', 'validator', 'human_correction', 'human_blind', 'human_alternative', 'moderator'
    )),
    unicode_text TEXT NOT NULL CHECK (char_length(unicode_text) BETWEEN 1 AND 2000),
    alternative_unicode_targets JSONB NOT NULL DEFAULT '[]'::jsonb,
    corrected_grammar_text TEXT,
    author_user_id UUID REFERENCES users(id),
    notes TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (sentence_id, revision_no)
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'translit_revisions_append_only') THEN
        CREATE TRIGGER translit_revisions_append_only
            BEFORE UPDATE OR DELETE ON translit_revisions
            FOR EACH ROW EXECUTE FUNCTION akshar_append_only();
    END IF;
END $$;

-- 6. Community human verification reviews across Modes A, B, C, D (§8 & §9).
CREATE TABLE IF NOT EXISTS translit_reviews (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    sentence_id UUID NOT NULL REFERENCES translit_sentences(id) ON DELETE CASCADE,
    revision_no INTEGER NOT NULL CHECK (revision_no >= 1),
    reviewer_user_id UUID NOT NULL REFERENCES users(id),
    review_mode TEXT NOT NULL CHECK (review_mode IN (
        'verify_pair', 'blind_convert', 'unicode_to_roman', 'validate_alternatives'
    )),
    verdict TEXT NOT NULL CHECK (verdict IN (
        'completely_correct',
        'minor_error',
        'incorrect',
        'another_valid_form',
        'unnatural_sentence',
        'inappropriate',
        'skip',
        'blind_submitted',
        'roman_submitted',
        'alternatives_validated'
    )),
    proposed_unicode TEXT,
    proposed_roman TEXT,
    accepted_targets JSONB NOT NULL DEFAULT '[]'::jsonb,
    corrected_grammar TEXT,
    matches_ai BOOLEAN,
    review_duration_ms INTEGER CHECK (review_duration_ms IS NULL OR review_duration_ms >= 0),
    is_trusted_reviewer BOOLEAN NOT NULL DEFAULT FALSE,
    notes TEXT,
    invalidated_at TIMESTAMPTZ,
    invalidated_by UUID REFERENCES users(id),
    invalidation_reason TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (sentence_id, revision_no, reviewer_user_id, review_mode)
);

CREATE INDEX IF NOT EXISTS translit_reviews_sentence_rev_idx
    ON translit_reviews (sentence_id, revision_no) WHERE invalidated_at IS NULL;
CREATE INDEX IF NOT EXISTS translit_reviews_reviewer_idx
    ON translit_reviews (reviewer_user_id, created_at DESC);

-- Prevent contributors from validating their own proposed corrections (§9).
CREATE OR REPLACE FUNCTION translit_forbid_self_correction_review() RETURNS trigger AS $$
DECLARE
    rev_author UUID;
BEGIN
    SELECT author_user_id INTO rev_author
    FROM translit_revisions
    WHERE sentence_id = NEW.sentence_id AND revision_no = NEW.revision_no;
    IF rev_author IS NOT NULL AND rev_author = NEW.reviewer_user_id AND NEW.verdict <> 'skip' THEN
        RAISE EXCEPTION 'self_review_forbidden: contributor cannot verify their own correction'
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'translit_no_self_correction_review') THEN
        CREATE TRIGGER translit_no_self_correction_review
            BEFORE INSERT ON translit_reviews
            FOR EACH ROW EXECUTE FUNCTION translit_forbid_self_correction_review();
    END IF;
END $$;

-- 7. Mode C natural mobile Romanized variants contributed by real Nepali speakers (§8C).
CREATE TABLE IF NOT EXISTS translit_roman_contributions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    sentence_id UUID NOT NULL REFERENCES translit_sentences(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id),
    roman_text TEXT NOT NULL CHECK (char_length(roman_text) BETWEEN 1 AND 2000),
    roman_normalized TEXT NOT NULL,
    roman_sha256 TEXT NOT NULL,
    matches_existing BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (sentence_id, user_id, roman_sha256)
);

CREATE INDEX IF NOT EXISTS translit_roman_contributions_sentence_idx
    ON translit_roman_contributions (sentence_id, created_at DESC);

-- 8. Append-only lifecycle audit trail (§9 & §11).
CREATE TABLE IF NOT EXISTS translit_lifecycle_events (
    seq BIGSERIAL PRIMARY KEY,
    sentence_id UUID NOT NULL REFERENCES translit_sentences(id) ON DELETE CASCADE,
    from_status TEXT,
    to_status TEXT NOT NULL,
    actor_kind TEXT NOT NULL CHECK (actor_kind IN ('system', 'validator', 'community', 'moderator', 'admin')),
    actor_user_id UUID REFERENCES users(id),
    reason TEXT NOT NULL DEFAULT '',
    detail JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS translit_lifecycle_events_sentence_idx
    ON translit_lifecycle_events (sentence_id, seq);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'translit_lifecycle_events_append_only') THEN
        CREATE TRIGGER translit_lifecycle_events_append_only
            BEFORE UPDATE OR DELETE ON translit_lifecycle_events
            FOR EACH ROW EXECUTE FUNCTION akshar_append_only();
    END IF;
END $$;

-- 9. Reviewer metrics & trusted linguistic reviewer status (§9 & §17).
CREATE TABLE IF NOT EXISTS translit_user_metrics (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    is_trusted_reviewer BOOLEAN NOT NULL DEFAULT FALSE,
    reviews_total INTEGER NOT NULL DEFAULT 0,
    reviews_agreed INTEGER NOT NULL DEFAULT 0,
    reviews_disagreed INTEGER NOT NULL DEFAULT 0,
    corrections_proposed INTEGER NOT NULL DEFAULT 0,
    corrections_accepted INTEGER NOT NULL DEFAULT 0,
    blind_submissions INTEGER NOT NULL DEFAULT 0,
    blind_matches INTEGER NOT NULL DEFAULT 0,
    roman_variants_added INTEGER NOT NULL DEFAULT 0,
    rapid_review_flags INTEGER NOT NULL DEFAULT 0,
    reviewer_reliability REAL NOT NULL DEFAULT 1.0 CHECK (reviewer_reliability >= 0.0 AND reviewer_reliability <= 1.0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 10. Versioned split-safe dataset exports (§13 & §14).
CREATE TABLE IF NOT EXISTS translit_dataset_exports (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name TEXT NOT NULL,
    version INTEGER NOT NULL CHECK (version >= 1),
    dataset_version TEXT NOT NULL,
    bucket TEXT NOT NULL CHECK (bucket IN (
        'synthetic_train', 'synthetic_validated', 'human_verified',
        'human_corrected', 'validation', 'evaluation', 'all_separated'
    )),
    filters JSONB NOT NULL DEFAULT '{}'::jsonb,
    item_count INTEGER NOT NULL DEFAULT 0,
    group_count INTEGER NOT NULL DEFAULT 0,
    split_counts JSONB NOT NULL DEFAULT '{}'::jsonb,
    status_counts JSONB NOT NULL DEFAULT '{}'::jsonb,
    excluded_counts JSONB NOT NULL DEFAULT '{}'::jsonb,
    items_sha256 TEXT NOT NULL DEFAULT '',
    manifest_sha256 TEXT NOT NULL DEFAULT '',
    created_by UUID REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (name, version)
);

CREATE TABLE IF NOT EXISTS translit_dataset_export_items (
    export_id UUID NOT NULL REFERENCES translit_dataset_exports(id) ON DELETE CASCADE,
    sentence_id UUID NOT NULL REFERENCES translit_sentences(id) ON DELETE CASCADE,
    sentence_group_id UUID NOT NULL,
    split TEXT NOT NULL CHECK (split IN ('train', 'validation', 'evaluation')),
    verification_status TEXT NOT NULL,
    payload JSONB NOT NULL,
    content_sha256 TEXT NOT NULL,
    PRIMARY KEY (export_id, sentence_id)
);

CREATE INDEX IF NOT EXISTS translit_dataset_export_items_split_idx
    ON translit_dataset_export_items (export_id, split);

-- 11. Expand points_ledger allowed reasons cleanly & add Roman-Nepali verification badges (§17).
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
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'points_ledger_reason_v3_chk') THEN
        ALTER TABLE points_ledger ADD CONSTRAINT points_ledger_reason_v3_chk CHECK (reason IN (
            'submission_pending', 'pending_released', 'submission_accepted', 'review_confirmed',
            'daily_challenge', 'streak_milestone', 'moderator_reversal',
            'voice_verified', 'voice_review_confirmed', 'voice_correction_accepted', 'voice_diversity_bonus',
            'translit_review_confirmed', 'translit_correction_accepted',
            'translit_blind_verified', 'translit_roman_contributed'
        ));
    END IF;
END $$;

INSERT INTO badges (key, name_ne, name_en, rule) VALUES
    ('roman_verifier',       'रोमन परीक्षक',     'Roman–Nepali Verifier', '{"translit_reviews_agreed":20}'),
    ('blind_transliterator', 'स्वतन्त्र लिप्यान्तरक', 'Blind Transliterator', '{"translit_blind_submissions":10}'),
    ('roman_collector',      'रोमन संकलक',       'Roman Variant Collector', '{"translit_roman_variants":15}')
ON CONFLICT (key) DO NOTHING;

-- 12. Diverse starter seed batch across all 23 categories (explicitly PENDING_HUMAN_VERIFICATION,
-- NEVER HUMAN_VERIFIED) so Playground Mode J is immediately useful across Modes A, B, C, and D.
INSERT INTO translit_dataset_batches (
    batch_key, phase, generation_method, generation_model, validation_method, license, row_count
) VALUES (
    'akshar-translit-starter-v1', 'seed', 'curated_synthetic_seed', 'akshar-seed-v1', 'linguistic_checklist_v1', 'CC0-1.0', 30
) ON CONFLICT (batch_key) DO NOTHING;

WITH batch AS (
    SELECT id FROM translit_dataset_batches WHERE batch_key = 'akshar-translit-starter-v1'
),
seed_rows(
    roman_text, unicode_text, alt_targets, alt_romans, corrected_grammar, lang_spans,
    category, register, length_bucket, difficulty, has_code_mix, has_typo, is_ambiguous,
    vocab_cov, variant_tags, akshar_disagrees, confidence, priority, audit_sample
) AS (
    VALUES
    -- 1. everyday_conversation
    ('tapai aaja ghar kahile aaunuhunchha?', 'तपाईं आज घर कहिले आउनुहुन्छ?',
     '["तपाईं आज घर कहिले आउनुहुन्छ?"]'::jsonb,
     '[{"roman":"tapai aja ghar kaile aaunuhuncha?","variantType":"vowel_elision","isIntentionalTypo":false,"source":"seed"},{"roman":"tapai aaja ghar kaile aunuhunxa?","variantType":"x_for_chh","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'everyday_conversation', 'conversational', 'medium', 'medium', FALSE, FALSE, FALSE,
     '["तपाईं","कहिले","आउनुहुन्छ"]'::jsonb, '["chh_variation","long_vowel"]'::jsonb, FALSE, 0.90, 0.72, TRUE),

    -- 2. family_relationships
    ('aamale bihana chito khana pakaera rakhnubhaeko chha.', 'आमाले बिहान छिटो खाना पकाएर राख्नुभएको छ।',
     '[]'::jsonb,
     '[{"roman":"amale bihana chito khana pakayera rakhnubhako xa","variantType":"colloquial_contraction","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'family_relationships', 'conversational', 'medium', 'medium', FALSE, FALSE, FALSE,
     '["आमा","पकाएर","राख्नुभएको"]'::jsonb, '["aspirated_consonant","chh_variation"]'::jsonb, TRUE, 0.84, 0.85, FALSE),

    -- 3. social_media
    ('yo photo ekdam babbal aayexa yar, kata khicheko ho?', 'यो photo एकदम बबाल आएछ यार, कता खिचेको हो?',
     '["यो फोटो एकदम बबाल आएछ यार, कता खिचेको हो?"]'::jsonb,
     '[{"roman":"yo photo ekdam babal aayecha yar kata khicheko ho","variantType":"informal_mobile","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     'यो फोटो एकदम राम्रो आएछ साथी, कता खिचेको हो?',
     '[{"text":"photo","lang":"en","preserveLatin":true}]'::jsonb,
     'social_media', 'informal', 'medium', 'medium', TRUE, FALSE, TRUE,
     '["बबाल","आएछ","खिचेको"]'::jsonb, '["x_for_chh","code_mix"]'::jsonb, TRUE, 0.74, 0.92, FALSE),

    -- 4. messenger_chat
    ('ma 10 min ma pugxu hai, gate agadi kurdai gara', 'म १० min मा पुग्छु है, gate अगाडि कुर्दै गर।',
     '["म १० मिनेटमा पुग्छु है, गेट अगाडि कुर्दै गर।"]'::jsonb,
     '[{"roman":"ma 10 min ma pugchu hai gate agadi kurdai gara","variantType":"informal_abbreviation","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[{"text":"min","lang":"en","preserveLatin":true},{"text":"gate","lang":"en","preserveLatin":true}]'::jsonb,
     'messenger_chat', 'informal', 'short', 'medium', TRUE, FALSE, TRUE,
     '["पुग्छु","अगाडि","कुर्दै"]'::jsonb, '["x_for_chh","abbreviation","code_mix"]'::jsonb, TRUE, 0.72, 0.94, FALSE),

    -- 5. education_exams
    ('pariksha ko tayari ramro sanga gara, bholi ganit ko paper chha.', 'परीक्षाको तयारी राम्रोसँग गर, भोलि गणितको paper छ।',
     '["परीक्षाको तयारी राम्रोसँग गर, भोलि गणितको पेपर छ।"]'::jsonb,
     '[{"roman":"parikshako tayari ramrosanga gara bholi ganitko paper xa","variantType":"joined_words","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[{"text":"paper","lang":"en","preserveLatin":true}]'::jsonb,
     'education_exams', 'conversational', 'medium', 'hard', TRUE, FALSE, FALSE,
     '["परीक्षा","तयारी","गणित"]'::jsonb, '["separated_words","sh_s_variation"]'::jsonb, TRUE, 0.80, 0.88, FALSE),

    -- 6. business_office
    ('maile aaja office ma meeting attend gare ra report pathaye.', 'मैले आज office मा meeting attend गरेँ र report पठाएँ।',
     '["मैले आज अफिसमा मिटिङ अटेन्ड गरेँ र रिपोर्ट पठाएँ।"]'::jsonb,
     '[{"roman":"maile aja office ma meeting attend gare ani report pathaye","variantType":"short_vowel","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[{"text":"office","lang":"en","preserveLatin":true},{"text":"meeting","lang":"en","preserveLatin":true},{"text":"attend","lang":"en","preserveLatin":true},{"text":"report","lang":"en","preserveLatin":true}]'::jsonb,
     'business_office', 'conversational', 'medium', 'medium', TRUE, FALSE, TRUE,
     '["मैले","पठाएँ"]'::jsonb, '["nasalization","code_mix"]'::jsonb, TRUE, 0.83, 0.89, FALSE),

    -- 7. shopping_finance
    ('yo jacket ko dam kati ho? alikati milaera dinuhos na.', 'यो jacket को दाम कति हो? अलिकति मिलाएर दिनुहोस् न।',
     '["यो ज्याकेटको दाम कति हो? अलिकति मिलाएर दिनुहोस् न।"]'::jsonb,
     '[{"roman":"yo jacket ko daam kati ho alikati milayera dinus na","variantType":"colloquial_honorific","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[{"text":"jacket","lang":"en","preserveLatin":true}]'::jsonb,
     'shopping_finance', 'conversational', 'medium', 'medium', TRUE, FALSE, FALSE,
     '["दाम","अलिकति","मिलाएर"]'::jsonb, '["short_vowel","code_mix"]'::jsonb, FALSE, 0.87, 0.74, TRUE),

    -- 8. technology_programming
    ('mero laptop ko battery bigriyo, github ma code push garna baki chha.', 'मेरो laptop को battery बिग्रियो, GitHub मा code push गर्न बाँकी छ।',
     '["मेरो ल्यापटपको ब्याट्री बिग्रियो, गिटहबमा कोड पुश गर्न बाँकी छ।"]'::jsonb,
     '[{"roman":"mero laptop ko battry bigriyo github ma code push grna baki xa","variantType":"typo_missing_vowel","isIntentionalTypo":true,"source":"seed"}]'::jsonb,
     NULL, '[{"text":"laptop","lang":"en","preserveLatin":true},{"text":"battery","lang":"en","preserveLatin":true},{"text":"GitHub","lang":"en","preserveLatin":true},{"text":"code","lang":"en","preserveLatin":true},{"text":"push","lang":"en","preserveLatin":true}]'::jsonb,
     'technology_programming', 'technical', 'medium', 'hard', TRUE, FALSE, TRUE,
     '["बिग्रियो","बाँकी"]'::jsonb, '["code_mix","nasalization"]'::jsonb, TRUE, 0.79, 0.93, FALSE),

    -- 9. agriculture_rural
    ('barkha suru bhayepachhi khet ma dhan ropne chatto badhchha.', 'बर्खा सुरु भएपछि खेतमा धान रोप्ने चटारो बढ्छ।',
     '["वर्षा सुरु भएपछि खेतमा धान रोप्ने चटारो बढ्छ।"]'::jsonb,
     '[{"roman":"barkha suru vayepaxi khetma dhan ropne chataro badhxa","variantType":"v_for_bh_x_for_chh","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'agriculture_rural', 'conversational', 'medium', 'hard', FALSE, FALSE, FALSE,
     '["बर्खा","धान","चटारो","बढ्छ"]'::jsonb, '["aspirated_consonant","joined_separated"]'::jsonb, TRUE, 0.76, 0.91, FALSE),

    -- 10. health_fitness
    ('bihana adha ghanta hinda sharir furtilo hunchha ra nindra ramro lagchha.', 'बिहान आधा घण्टा हिँड्दा शरीर फुर्तिलो हुन्छ र निद्रा राम्रो लाग्छ।',
     '[]'::jsonb,
     '[{"roman":"bihana aadha ghanta hidda sarir furtilo hunxa ra nindra ramro lagxa","variantType":"sh_s_nasal_drop","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'health_fitness', 'conversational', 'medium', 'hard', FALSE, FALSE, FALSE,
     '["घण्टा","हिँड्दा","शरीर","फुर्तिलो"]'::jsonb, '["nasalization","conjunct"]'::jsonb, TRUE, 0.78, 0.90, FALSE),

    -- 11. travel_transport
    ('kathmandu bata pokhara jana microbus bihan chha baje chhutchha.', 'काठमाडौँबाट पोखरा जान microbus बिहान छ बजे छुट्छ।',
     '["काठमाडौँबाट पोखरा जान माइक्रोबस बिहान छ बजे छुट्छ।"]'::jsonb,
     '[{"roman":"ktm bata pokhara jana microbus bihan 6 baje chutxa","variantType":"abbreviation_city","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[{"text":"microbus","lang":"en","preserveLatin":true}]'::jsonb,
     'travel_transport', 'conversational', 'medium', 'medium', TRUE, FALSE, FALSE,
     '["काठमाडौँ","पोखरा","छुट्छ"]'::jsonb, '["names_places","aspirated_consonant"]'::jsonb, TRUE, 0.82, 0.86, FALSE),

    -- 12. nepali_literature
    ('himal ko kakhma baseko yo sundar deshko gaurav sadhai amar rahos.', 'हिमालको काखमा बसेको यो सुन्दर देशको गौरव सधैँ अमर रहोस्।',
     '[]'::jsonb,
     '[{"roman":"himalko kakhma baseko yo sundar deshko gaurab sadhai amar rahos","variantType":"b_v_variation","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'nepali_literature', 'literary', 'medium', 'hard', FALSE, FALSE, FALSE,
     '["काखमा","गौरव","सधैँ","रहोस्"]'::jsonb, '["nasalization","halant"]'::jsonb, TRUE, 0.81, 0.87, FALSE),

    -- 13. news_journalism
    ('aaja deshbharika mukhya saharharuma bhari barsha hune mausam bibhagle janayeko chha.', 'आज देशभरिका मुख्य सहरहरूमा भारी वर्षा हुने मौसम विभागले जनाएको छ।',
     '[]'::jsonb,
     '[{"roman":"aja deshvarika mukhya saharharuma vari barsha hune mausam bibhagle janako xa","variantType":"v_for_bh","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'news_journalism', 'news', 'medium', 'hard', FALSE, FALSE, FALSE,
     '["देशभरिका","वर्षा","विभाग"]'::jsonb, '["sh_s_variation","conjunct"]'::jsonb, TRUE, 0.83, 0.84, FALSE),

    -- 14. government_admin
    ('nagarikta pramanpatra banauna wada karyalaya ko sifaris aniwarya hunchha.', 'नागरिकता प्रमाणपत्र बनाउन वडा कार्यालयको सिफारिस अनिवार्य हुन्छ।',
     '[]'::jsonb,
     '[{"roman":"nagrikta pramanpatra banauna woda karyalayako sifaris anibarya hunxa","variantType":"vowel_elision","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'government_admin', 'formal', 'medium', 'hard', FALSE, FALSE, FALSE,
     '["नागरिकता","प्रमाणपत्र","कार्यालय","अनिवार्य"]'::jsonb, '["conjunct","b_v_variation"]'::jsonb, TRUE, 0.84, 0.86, FALSE),

    -- 15. festivals_culture
    ('dashain ma tika ra jamara lagayera thulabada bata ashirwad line parampara chha.', 'दशैँमा टीका र जमरा लगाएर ठूलाबडाबाट आशीर्वाद लिने परम्परा छ।',
     '["दसैँमा टीका र जमरा लगाएर ठूलाबडाबाट आशीर्वाद लिने परम्परा छ।"]'::jsonb,
     '[{"roman":"dasain ma tika ra jamara lagayera thulabadabata asirbad line parampara xa","variantType":"spelling_variant","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'festivals_culture', 'conversational', 'medium', 'hard', FALSE, FALSE, TRUE,
     '["दशैँ","आशीर्वाद","परम्परा"]'::jsonb, '["sh_s_variation","nasalization"]'::jsonb, TRUE, 0.80, 0.89, FALSE),

    -- 16. regional_expressions
    ('hamro gaun tira ta aaja ekdam chiso batas chalirakheko chha ni.', 'हाम्रो गाउँतिर त आज एकदम चिसो बतास चलिराखेको छ नि।',
     '[]'::jsonb,
     '[{"roman":"hamro gautira ta aja ekdam chiso batas chalirako xa ni","variantType":"regional_contraction","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'regional_expressions', 'conversational', 'medium', 'medium', FALSE, FALSE, FALSE,
     '["गाउँतिर","बतास","चलिराखेको"]'::jsonb, '["nasalization","joined_words"]'::jsonb, FALSE, 0.86, 0.77, TRUE),

    -- 17. colloquial_nepali
    ('k bhairako xa yar, ekchin bahira chiya khana jaum na.', 'के भइरहेको छ यार, एकछिन बाहिर चिया खान जाऔँ न।',
     '["के भइराको छ यार, एकछिन बाहिर चिया खान जाम् न।"]'::jsonb,
     '[{"roman":"k vairako xa yr ekxin bahira chiya khana jam na","variantType":"mobile_slang","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     'के भइरहेको छ साथी, एकछिन बाहिर चिया खान जाऔँ न।',
     '[]'::jsonb, 'colloquial_nepali', 'informal', 'short', 'hard', FALSE, FALSE, TRUE,
     '["भइरहेको","चिया","जाऔँ"]'::jsonb, '["abbreviation","x_for_chh"]'::jsonb, TRUE, 0.68, 0.96, FALSE),

    -- 18. formal_informal
    ('kripaya mero nibedan swikar gari aavashyak karbahi agadi badhaidinuhola.', 'कृपया मेरो निवेदन स्वीकार गरी आवश्यक कारबाही अगाडि बढाइदिनुहोला।',
     '[]'::jsonb,
     '[{"roman":"kripaya mero nibedan swikar gari awasyak karbahi agadi badhaidinuhola","variantType":"formal_spelling","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'formal_informal', 'formal', 'medium', 'hard', FALSE, FALSE, FALSE,
     '["कृपया","स्वीकार","आवश्यक","कारबाही"]'::jsonb, '["conjunct","long_vowel"]'::jsonb, TRUE, 0.85, 0.85, FALSE),

    -- 19. questions_commands
    ('dhoka ramro sanga banda garera batti nibhauna nabirsa hai!', 'ढोका राम्रोसँग बन्द गरेर बत्ती निभाउन नबिर्स है!',
     '[]'::jsonb,
     '[{"roman":"dhoka ramrosanga banda garera batti nibhauna nabirsa hai","variantType":"joined_words","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'questions_commands', 'conversational', 'short', 'easy', FALSE, FALSE, FALSE,
     '["ढोका","बत्ती","निभाउन","नबिर्स"]'::jsonb, '["aspirated_consonant"]'::jsonb, FALSE, 0.91, 0.68, TRUE),

    -- 20. humour_idioms
    ('nachna najanne aangan tedho bhaneko yahi ho ki k ho!', 'नाच्न नजान्ने आँगन टेढो भनेको यही हो कि के हो!',
     '[]'::jsonb,
     '[{"roman":"nachna najanne aagan tedo vaneko yahi ho ki k ho","variantType":"idiom_mobile","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'humour_idioms', 'informal', 'short', 'hard', FALSE, FALSE, FALSE,
     '["नाच्न","आँगन","टेढो"]'::jsonb, '["nasalization","retroflex"]'::jsonb, TRUE, 0.77, 0.91, FALSE),

    -- 21. numbers_dates_units
    ('baisakh 15 gate bihana 7:30 baje 5 kilo chamal ra 2 liter dudh lyaunu.', 'वैशाख १५ गते बिहान ७:३० बजे ५ किलो चामल र २ लिटर दूध ल्याउनु।',
     '["बैशाख १५ गते बिहान ७:३० बजे ५ किलो चामल र २ लिटर दुध ल्याउनु।"]'::jsonb,
     '[{"roman":"baishakh 15 gate bihan 7:30 baje 5 kg chamal ra 2 ltr dudh lyaunu","variantType":"units_dates","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'numbers_dates_units', 'conversational', 'medium', 'hard', FALSE, FALSE, TRUE,
     '["वैशाख","चामल","लिटर","दूध"]'::jsonb, '["numbers_dates","b_v_variation"]'::jsonb, TRUE, 0.79, 0.90, FALSE),

    -- 22. names_places
    ('sita ra ram bholi lumbini ra palpa ghumnalai biratnagar bata hindai chhan.', 'सीता र राम भोलि लुम्बिनी र पाल्पा घुम्नलाई विराटनगरबाट हिँड्दै छन्।',
     '["सीता र राम भोलि लुम्बिनी र पाल्पा घुम्नलाई बिराटनगरबाट हिँड्दै छन्।"]'::jsonb,
     '[{"roman":"sita ra ram voli lumbini ra palpa ghumnalai biratnagarbata hiddai xan","variantType":"v_for_bh","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'names_places', 'conversational', 'medium', 'medium', FALSE, FALSE, TRUE,
     '["लुम्बिनी","पाल्पा","विराटनगर"]'::jsonb, '["b_v_variation","nasalization"]'::jsonb, TRUE, 0.83, 0.86, FALSE),

    -- 23. mixed_nepali_english
    ('mero wifi slow chha, email ko attachment download huna dherai time lagyo.', 'मेरो WiFi slow छ, email को attachment download हुन धेरै time लाग्यो।',
     '["मेरो वाइफाइ स्लो छ, इमेलको अट्याचमेन्ट डाउनलोड हुन धेरै समय लाग्यो।"]'::jsonb,
     '[{"roman":"mero wifi slow xa email ko attachment download huna dherai time lagyo","variantType":"x_for_chh_code_mix","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[{"text":"WiFi","lang":"en","preserveLatin":true},{"text":"slow","lang":"en","preserveLatin":true},{"text":"email","lang":"en","preserveLatin":true},{"text":"attachment","lang":"en","preserveLatin":true},{"text":"download","lang":"en","preserveLatin":true},{"text":"time","lang":"en","preserveLatin":true}]'::jsonb,
     'mixed_nepali_english', 'conversational', 'medium', 'hard', TRUE, FALSE, TRUE,
     '["धेरै","लाग्यो"]'::jsonb, '["code_mix","x_for_chh"]'::jsonb, TRUE, 0.81, 0.93, FALSE),

    -- 24-27. Ambiguous sentences specifically supporting Mode D (Alternative Transliteration Validation)
    ('ma ghar ma baschhu ra khana khanchhu', 'म घरमा बस्छु र खाना खान्छु।',
     '["म घरमा बस्छु र खाना खान्छु।","म घर मा बस्छु र खाना खान्छु।"]'::jsonb,
     '[{"roman":"ma gharma basxu ra khana khanxu","variantType":"joined_words","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'everyday_conversation', 'conversational', 'short', 'ambiguous', FALSE, FALSE, TRUE,
     '["घरमा","बस्छु","खान्छु"]'::jsonb, '["word_boundary"]'::jsonb, FALSE, 0.85, 0.84, FALSE),

    ('usle malai phul diyo', 'उसले मलाई फूल दियो।',
     '["उसले मलाई फूल दियो।","उसले मलाई फुल दियो।"]'::jsonb,
     '[{"roman":"usle malai ful diyo","variantType":"f_for_ph","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'everyday_conversation', 'conversational', 'short', 'ambiguous', FALSE, FALSE, TRUE,
     '["फूल","फुल"]'::jsonb, '["long_short_vowel","homophone"]'::jsonb, TRUE, 0.65, 0.97, FALSE),

    ('tyo kam ajhai baki chha', 'त्यो काम अझै बाँकी छ।',
     '["त्यो काम अझै बाँकी छ।","त्यो कम अझै बाँकी छ।"]'::jsonb,
     '[{"roman":"tyo kaam ajhai baki xa","variantType":"short_vowel","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'business_office', 'conversational', 'short', 'ambiguous', FALSE, FALSE, TRUE,
     '["काम","कम","बाँकी"]'::jsonb, '["short_long_vowel"]'::jsonb, TRUE, 0.66, 0.95, FALSE),

    ('hami bholi bihanai tirma bhetau', 'हामी भोलि बिहानै तीरमा भेटौँ।',
     '["हामी भोलि बिहानै तीरमा भेटौँ।","हामी भोलि बिहानै तिरमा भेटौँ।"]'::jsonb,
     '[{"roman":"hami voli bihanai tirma vetaum","variantType":"v_for_bh","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[]'::jsonb, 'travel_transport', 'conversational', 'short', 'ambiguous', FALSE, FALSE, TRUE,
     '["बिहानै","तीरमा","भेटौँ"]'::jsonb, '["long_short_vowel","nasalization"]'::jsonb, TRUE, 0.63, 0.96, FALSE),

    -- 28. Intentional typo example (labeled separately per §2)
    ('maile tmro msg ahile matra dekhe, sry hai!', 'मैले तिम्रो msg अहिले मात्र देखेँ, sorry है!',
     '["मैले तिम्रो मेसेज अहिले मात्र देखेँ, सरी है!"]'::jsonb,
     '[{"roman":"maile timro message ahile matra dekhe sorry hai","variantType":"full_spelling","isIntentionalTypo":false,"source":"seed"},{"roman":"maile tmro msg ahile matra dekhe, sry hai!","variantType":"abbreviated_typo","isIntentionalTypo":true,"source":"seed"}]'::jsonb,
     NULL, '[{"text":"msg","lang":"en","preserveLatin":true},{"text":"sorry","lang":"en","preserveLatin":true}]'::jsonb,
     'messenger_chat', 'informal', 'short', 'hard', TRUE, TRUE, TRUE,
     '["तिम्रो","अहिले","देखेँ"]'::jsonb, '["missing_vowels","abbreviation","intentional_typo"]'::jsonb, TRUE, 0.69, 0.95, FALSE),

    -- 29. Paragraph-length everyday + tech communication (§3 longer multi-sentence paragraph)
    ('aaja bihana office pugna alikati dhilo bhayo kinabhane bato ma dherai traffic jam thiyo. pugne bittikai client ko email check gare ra team sanga standup meeting ma kura gare. beluka ghar farkida tarkari kinera lyauchhu.',
     'आज बिहान office पुग्न अलिकति ढिलो भयो किनभने बाटोमा धेरै traffic jam थियो। पुग्ने बित्तिकै client को email check गरेँ र team सँग standup meeting मा कुरा गरेँ। बेलुका घर फर्किँदा तरकारी किनेर ल्याउँछु।',
     '[]'::jsonb,
     '[{"roman":"aja bihana office pugna alikati dhilo vayo kinavane batoma dherai traffic jam thiyo","variantType":"v_for_bh","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[{"text":"office","lang":"en","preserveLatin":true},{"text":"traffic jam","lang":"en","preserveLatin":true},{"text":"client","lang":"en","preserveLatin":true},{"text":"email","lang":"en","preserveLatin":true},{"text":"check","lang":"en","preserveLatin":true},{"text":"team","lang":"en","preserveLatin":true},{"text":"standup meeting","lang":"en","preserveLatin":true}]'::jsonb,
     'mixed_nepali_english', 'conversational', 'paragraph', 'hard', TRUE, FALSE, FALSE,
     '["किनभने","बित्तिकै","फर्किँदा","तरकारी"]'::jsonb, '["code_mix","paragraph","nasalization"]'::jsonb, TRUE, 0.78, 0.92, FALSE),

    -- 30. URL / email preservation example (§4)
    ('akshar ko website https://projectakshar.org ma gayera playground try gara hai.',
     'अक्षरको website https://projectakshar.org मा गएर playground try गर है।',
     '[]'::jsonb,
     '[{"roman":"aksharko website https://projectakshar.org ma gayera playground try gara","variantType":"joined_words","isIntentionalTypo":false,"source":"seed"}]'::jsonb,
     NULL, '[{"text":"website","lang":"en","preserveLatin":true},{"text":"https://projectakshar.org","lang":"und","preserveLatin":true},{"text":"playground","lang":"en","preserveLatin":true},{"text":"try","lang":"en","preserveLatin":true}]'::jsonb,
     'technology_programming', 'conversational', 'medium', 'medium', TRUE, FALSE, FALSE,
     '["अक्षर","गएर"]'::jsonb, '["url_preservation","code_mix"]'::jsonb, TRUE, 0.88, 0.80, TRUE)
),
inserted AS (
    INSERT INTO translit_sentences (
        batch_id, roman_text, roman_normalized, roman_sha256,
        unicode_text, unicode_normalized, unicode_sha256,
        original_roman_text, original_unicode_text,
        alternative_unicode_targets, alternative_roman_variants,
        corrected_grammar_text, language_spans,
        category, register, length_bucket, difficulty,
        has_code_mix, has_intentional_typo, is_ambiguous,
        vocabulary_coverage, roman_variant_tags,
        generation_method, generation_model, validation_method,
        akshar_disagrees, confidence_score, verification_status,
        priority_score, is_audit_sample, provenance, license
    )
    SELECT
        b.id,
        s.roman_text,
        lower(regexp_replace(trim(s.roman_text), '\s+', ' ', 'g')),
        encode(sha256(convert_to(lower(regexp_replace(trim(s.roman_text), '\s+', ' ', 'g')), 'UTF8')), 'hex'),
        s.unicode_text,
        regexp_replace(trim(s.unicode_text), '\s+', ' ', 'g'),
        encode(sha256(convert_to(regexp_replace(trim(s.unicode_text), '\s+', ' ', 'g'), 'UTF8')), 'hex'),
        s.roman_text,
        s.unicode_text,
        s.alt_targets,
        s.alt_romans,
        s.corrected_grammar,
        s.lang_spans,
        s.category,
        s.register,
        s.length_bucket,
        s.difficulty,
        s.has_code_mix,
        s.has_typo,
        s.is_ambiguous,
        s.vocab_cov,
        s.variant_tags,
        'curated_synthetic_seed',
        'akshar-seed-v1',
        'linguistic_checklist_v1',
        s.akshar_disagrees,
        s.confidence,
        'PENDING_HUMAN_VERIFICATION',
        s.priority,
        s.audit_sample,
        jsonb_build_object('origin', 'akshar-translit-starter-v1', 'seed', true),
        'CC0-1.0'
    FROM seed_rows s
    CROSS JOIN batch b
    ON CONFLICT (roman_sha256, unicode_sha256) DO NOTHING
    RETURNING id, unicode_text, alternative_unicode_targets, corrected_grammar_text
)
INSERT INTO translit_revisions (
    sentence_id, revision_no, source, unicode_text, alternative_unicode_targets, corrected_grammar_text, notes
)
SELECT
    id, 1, 'generator', unicode_text, alternative_unicode_targets, corrected_grammar_text, 'Initial seed revision'
FROM inserted
ON CONFLICT (sentence_id, revision_no) DO NOTHING;

INSERT INTO schema_migrations (version)
VALUES ('012_roman_nepali_translit_dataset.sql')
ON CONFLICT (version) DO NOTHING;
