// Copyright (C) 2026 The Akshar Contributors
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

//! Frozen public subsystem traits separating the four parallel implementation parts:
//! - Part 2 (`dictionary`): [`NepaliLexiconStore`], [`EnglishLexiconStore`], [`LanguageModelStore`]
//! - Part 3 (`translit`): [`UnicodeProcessor`], [`TransliteratorEngine`]
//! - Part 4 (`intelligence`): [`OverlayView`], [`OverlayStore`], [`MorphologyAnalyzer`],
//!   [`AutocorrectEngineTrait`], [`WordPredictorTrait`], [`VoicePostProcessor`]
//! - Part 5 (`input`): [`GlideEngine`], [`SmartPhraseMatcher`]

use std::borrow::Cow;
use std::sync::Arc;

use crate::error::{CoreError, CoreResult};
use crate::types::{
    CancelCheck, Candidate, CandidateUse, ComposeAction, DeletionPlan, EligibilityConfig,
    GlideMode, GlideRequest, GlideResult, KeyGeometry, LexiconAlias, LexiconEligibility,
    LexiconEntry, LexiconFeature, LmPrediction, MisspellingMatch, OverlayMutation, PersonalWord,
    RomanMatch, RomanizedPreference, SmartPhrase, SmartPhraseMatch, SpellingCorrection,
    TransliterationMode, VoiceSegmentResult, WordRecognition, FLAG_EXTENDED_VOCABULARY,
};

// -----------------------------------------------------------------------------
// Part 2 (dictionary) traits
// -----------------------------------------------------------------------------

/// Read-only Nepali lexicon combining starter core words, `AKD1` binary lexicon,
/// recognition tail, aliases, Roman spelling table, bigrams, trigrams, and MWEs.
pub trait NepaliLexiconStore: Send + Sync {
    fn word_count(&self) -> usize;
    fn recognition_tail_count(&self) -> usize;
    fn contains(&self, word: &str) -> bool;
    fn has_record(&self, word: &str) -> bool;
    fn in_recognition_tail(&self, word: &str) -> bool;
    fn is_in_core(&self, word: &str) -> bool {
        self.starter_entries().iter().any(|e| e.word == word)
    }
    fn is_recognition_only(&self, word: &str) -> bool {
        !self.has_record(word) && self.in_recognition_tail(word)
    }
    fn may_be_root(&self, word: &str, flags: u8) -> bool {
        const RECOGNITION_TAIL_FLAGS: u8 = (7 << 4) | FLAG_EXTENDED_VOCABULARY;
        flags != RECOGNITION_TAIL_FLAGS
            || self.eligibility_config().recognition_tail_roots
            || self.recognition_tail_count() == 0
            || !self.is_recognition_only(word)
    }
    fn entry(&self, word: &str) -> Option<LexiconEntry>;
    fn flags_of(&self, word: &str) -> Option<u8>;
    fn frequency_of(&self, word: &str) -> u16;

    fn eligibility_config(&self) -> &EligibilityConfig;
    fn eligibility_of_flags(
        &self,
        flags: u8,
        feature: LexiconFeature,
        allow_offensive: bool,
        is_personal: bool,
    ) -> LexiconEligibility;
    fn is_recognized(&self, word: &str, overlay: Option<&dyn OverlayView>) -> bool;

    fn alias_of(&self, text: &str) -> Option<LexiconAlias>;
    fn preferred_form_of(&self, word: &str, overlay: Option<&dyn OverlayView>) -> Option<String>;
    fn listed_roman_spellings(&self, lower: &str) -> Vec<String>;

    fn words_with_prefix(&self, prefix: &str, limit: usize) -> Vec<LexiconEntry>;
    fn lookup_romanized(&self, input: &str) -> Vec<RomanMatch> {
        crate::dictionary::core_lexicon::lookup_romanized_via_store(self, input)
    }
    fn lookup_roman_loose(&self, loose_key: &str, limit: usize) -> Vec<LexiconEntry>;
    fn lookup_roman_skeleton(&self, skeleton: &str, limit: usize) -> Vec<LexiconEntry>;
    fn roman_prefix_entries(
        &self,
        loose_key_prefix: &str,
        limit: usize,
        strictly_longer: bool,
    ) -> Vec<LexiconEntry>;
    fn lookup_deva_skeleton(&self, skeleton: &str, limit: usize) -> Vec<LexiconEntry>;

    fn mwe_next_words(&self, previous: &str, limit: usize) -> Vec<(String, u16)>;
    fn bigram_weight(&self, previous: &str, next: &str) -> u16;
    fn trigram_weight(&self, prev_prev: &str, previous: &str, next: &str) -> u16;
    fn next_word_weights(&self, prev_prev: Option<&str>, previous: &str) -> Vec<(String, u32)>;

    fn starter_entries(&self) -> &[LexiconEntry];
    fn swipe_entries(
        &self,
        limit: usize,
        min_frequency: u16,
        allow_offensive: bool,
    ) -> Vec<LexiconEntry>;
    fn romanization_of(&self, word: &str) -> Option<String>;
    fn misspelled_words(&self, lower: &str) -> Vec<MisspellingMatch>;
}

/// Read-only English word engine (`EnglishWordEngine.kt` + `MixedCaseNames.kt`).
pub trait EnglishLexiconStore: Send + Sync {
    fn size(&self) -> usize;
    fn is_known_word(&self, word: &str) -> bool;
    fn frequency_of(&self, word: &str) -> u16;
    fn is_possibly_offensive(&self, word: &str) -> bool;
    fn is_mixed_case_name(&self, token: &str) -> bool;
    fn bigram_weight(&self, previous: &str, next: &str) -> u16;
    fn top_words(&self, limit: usize, allow_offensive: bool) -> Vec<(String, f64)>;

    fn suggest(
        &self,
        composing: &str,
        previous: Option<&str>,
        max_candidates: usize,
        allow_offensive: bool,
        autocorrect_enabled: bool,
        overlay: Option<&dyn OverlayView>,
    ) -> CoreResult<Vec<Candidate>>;

    fn spell_check(
        &self,
        word: &str,
        previous: Option<&str>,
        max_suggestions: usize,
        allow_offensive: bool,
        overlay: Option<&dyn OverlayView>,
    ) -> CoreResult<Vec<String>>;
}

/// Read-only statistical word n-gram language model (`AksharNgramLanguageModel` / mixture).
pub trait LanguageModelStore: Send + Sync {
    fn order(&self) -> u8;
    fn vocabulary_size(&self) -> usize;
    fn start_state(&self) -> u64;
    fn size_bytes(&self) -> usize;
    fn word_id(&self, word: &str) -> u32;
    fn word_of(&self, id: u32) -> Option<String>;
    fn next_state(&self, state: u64, word_id: u32) -> u64;
    fn log_prob(&self, state: u64, word_id: u32) -> f32;
    fn log_prob_end(&self, state: u64) -> f32;
    fn unknown_word_log_prob(&self, state: u64, word: &str) -> f32;
    fn predict(&self, state: u64, limit: usize) -> Vec<LmPrediction>;
}

// -----------------------------------------------------------------------------
// Part 3 (translit) traits
// -----------------------------------------------------------------------------

/// Devanagari normalization, composition, and akshara-aware deletion.
pub trait UnicodeProcessor: Send + Sync {
    /// Canonicalizes Devanagari combining marks and nukta exclusions with a zero-alloc fast path.
    fn normalize_devanagari<'a>(&self, text: &'a str) -> Cow<'a, str>;

    /// Rewrites alternate eyelash-ra (`U+0931 U+094D`) to preferred Nepali `U+0930 U+094D U+200D`.
    fn to_preferred_eyelash_ra<'a>(&self, text: &'a str) -> Cow<'a, str>;

    /// Computes atomic editor replacement for a direct Devanagari / Preeti keystroke.
    fn compose(
        &self,
        preceding: &str,
        to_insert: &str,
        preeti_ikar_reorder: bool,
        preeti_full_mode: bool,
    ) -> CoreResult<ComposeAction>;

    /// Computes UTF-16 code units to delete on single-tap Backspace (`None` -> ICU grapheme delete).
    fn chars_to_delete_before_cursor(&self, text_before: &str) -> CoreResult<DeletionPlan>;

    fn previous_akshara_boundary(&self, text: &str, cursor_utf16: u32) -> CoreResult<u32>;
    fn next_akshara_boundary(&self, text: &str, cursor_utf16: u32) -> CoreResult<u32>;
}

/// Bundled context passed to [`TransliteratorEngine::transliterate`].
pub struct TranslitContext<'a> {
    pub romanized_word: &'a str,
    pub previous_word: Option<&'a str>,
    pub previous_previous_word: Option<&'a str>,
    pub max_candidates: usize,
    pub allow_possibly_offensive: bool,
    pub mode: TransliterationMode,
    pub lexicon: &'a dyn NepaliLexiconStore,
    pub english: Option<&'a dyn EnglishLexiconStore>,
    pub morphology: &'a dyn MorphologyAnalyzer,
    pub language_model: Option<&'a dyn LanguageModelStore>,
    pub overlay: Option<&'a dyn OverlayView>,
}

/// Hybrid Architecture A Romanized-to-Devanagari transliterator and Nepali number helpers.
pub trait TransliteratorEngine: Send + Sync {
    fn is_bypassed_token(
        &self,
        token: &str,
        lexicon: &dyn NepaliLexiconStore,
        english: Option<&dyn EnglishLexiconStore>,
        morphology: Option<&dyn MorphologyAnalyzer>,
        overlay: Option<&dyn OverlayView>,
    ) -> bool;

    fn learning_input_of(
        &self,
        token: &str,
        lexicon: &dyn NepaliLexiconStore,
        morphology: Option<&dyn MorphologyAnalyzer>,
        overlay: Option<&dyn OverlayView>,
    ) -> String;

    fn romanize_devanagari(&self, word: &str) -> String;
    fn curated_romanized_aliases(&self) -> Vec<String>;
    fn direct_alias_candidates(&self, lower_roman: &str) -> Option<Vec<String>>;

    fn transliterate(
        &self,
        ctx: &TranslitContext<'_>,
        cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<Vec<Candidate>>;

    /// Converts an ASCII digit string to Devanagari digits (`123` -> `१२३`) when eligible.
    fn devanagari_digits(&self, raw: &str) -> Option<String>;

    /// Returns the digit form of a Nepali number word (`पचास` -> `५०`), if unambiguous.
    fn number_digit_form(&self, devanagari_word: &str) -> Option<String>;

    fn is_number_follower(&self, devanagari_word: &str) -> bool;
    fn number_followers(&self, previous_word: &str, limit: usize) -> Vec<String>;
    fn is_protected_number(&self, word: &str) -> bool;
}

// -----------------------------------------------------------------------------
// Part 4 (intelligence) traits
// -----------------------------------------------------------------------------

/// Immutable read-only snapshot view of [`OverlayStore`] safe for lock-free concurrent reads.
pub trait OverlayView: Send + Sync {
    fn has_active_data(&self) -> bool;
    fn has_personal_words(&self) -> bool {
        self.has_active_data()
    }
    fn version(&self) -> u64;
    fn vocabulary_version(&self) -> u64;

    fn is_blocked(&self, word: &str) -> bool;
    fn is_personal_word(&self, word: &str) -> bool;
    fn personal_word_ref(&self, word: &str) -> Option<Cow<'_, PersonalWord>> {
        self.personal_word(word).map(Cow::Owned)
    }
    fn personal_word(&self, word: &str) -> Option<PersonalWord> {
        self.personal_word_ref(word).map(Cow::into_owned)
    }
    fn expansion_for_ref(&self, token: &str) -> Option<Cow<'_, str>> {
        self.expansion_for(token).map(Cow::Owned)
    }
    fn expansion_for(&self, token: &str) -> Option<String> {
        self.expansion_for_ref(token).map(Cow::into_owned)
    }

    fn personal_words_with_prefix(&self, prefix: &str, limit: usize) -> Vec<PersonalWord>;
    fn personal_words_with_prefix_locale(
        &self,
        prefix: &str,
        _locale_filter: Option<&str>,
        limit: usize,
    ) -> Vec<PersonalWord> {
        self.personal_words_with_prefix(prefix, limit)
    }
    fn personal_words_matching_roman(&self, lower_roman: &str) -> Vec<(PersonalWord, f64)>;
    fn personal_words_with_roman_prefix(
        &self,
        lower_roman: &str,
        limit: usize,
    ) -> Vec<PersonalWord>;

    fn word_usage_boost(&self, word: &str) -> f64;
    fn user_bigram_weight(&self, previous: &str, next: &str) -> u16;
    fn user_next_words(&self, previous: &str, limit: usize) -> Vec<(String, u16)>;

    fn romanized_preference_boost(&self, lower_roman: &str, target: &str) -> f64;
    fn active_romanized_preferences(&self, lower_roman: &str) -> Vec<RomanizedPreference>;
    fn prefers_verbatim_roman(&self, lower_roman: &str) -> bool;
    fn prefers_nepali_roman(&self, lower_roman: &str) -> bool;
    fn apply_romanized_choice_scaled(
        &self,
        lower_roman: &str,
        scores: &mut [(String, f64)],
        _boost_scale: f64,
    ) {
        self.apply_romanized_choice(lower_roman, scores);
    }
    fn apply_romanized_choice(&self, lower_roman: &str, scores: &mut [(String, f64)]);

    fn rejection_count(&self, raw_typed: &str, target: &str) -> u32;
    fn is_correction_suppressed(&self, raw_typed: &str, target: &str) -> bool;

    fn visit_personal_words(&self, f: &mut dyn FnMut(&PersonalWord)) {
        for p in self.all_personal_words() {
            f(&p);
        }
    }
    fn all_personal_words(&self) -> Vec<PersonalWord>;
    fn all_shortcuts(&self) -> Vec<(String, String)>;
}

/// Thread-safe owner of copy-on-write personal overlay snapshots (`UserLexiconOverlay.kt`).
/// Never reads or writes files directly; Kotlin `PersonalizationStore` owns disk persistence.
pub trait OverlayStore: Send + Sync {
    fn snapshot_view(&self) -> Arc<dyn OverlayView>;
    fn apply_mutation(&self, mutation: OverlayMutation) -> CoreResult<bool>;
    fn export_learned_tsv(&self, include_usage_history: bool) -> CoreResult<String>;
    fn export_full_tsv(&self) -> CoreResult<String> {
        Err(CoreError::unsupported("intelligence", "export_full_tsv"))
    }
}

/// Optional callback returning curated Romanized stem aliases for enhanced morphology.
pub type CuratedStemsFn<'a> = &'a dyn Fn(&str) -> Option<Vec<String>>;

/// Nepali morphological recognition and session-scoped cache (`NepaliMorphology.kt`).
pub trait MorphologyAnalyzer: Send + Sync {
    fn recognise(
        &self,
        word: &str,
        lexicon: &dyn NepaliLexiconStore,
        overlay: Option<&dyn OverlayView>,
        weak_roots: bool,
        analyse_listed: bool,
    ) -> WordRecognition;

    fn eligibility_of_recognition(
        &self,
        rec: &WordRecognition,
        lexicon: &dyn NepaliLexiconStore,
        feature: LexiconFeature,
        allow_offensive: bool,
    ) -> Option<LexiconEligibility> {
        if rec.is_personal {
            Some(lexicon.eligibility_of_flags(rec.flags, feature, allow_offensive, true))
        } else if rec.is_listed || rec.is_form {
            Some(lexicon.eligibility_of_flags(rec.flags, feature, allow_offensive, false))
        } else {
            None
        }
    }

    fn candidate_use_of(
        &self,
        rec: &WordRecognition,
        lexicon: &dyn NepaliLexiconStore,
        feature: LexiconFeature,
        allow_offensive: bool,
    ) -> Option<CandidateUse> {
        self.eligibility_of_recognition(rec, lexicon, feature, allow_offensive)
            .map(|e| e.candidate_use)
    }

    fn decompose_romanized_inflection(
        &self,
        lower: &str,
        enhanced: bool,
        lexicon: &dyn NepaliLexiconStore,
        overlay: Option<&dyn OverlayView>,
        curated_stems: Option<CuratedStemsFn<'_>>,
    ) -> Vec<(String, f64)>;

    fn decompose_devanagari(
        &self,
        word: &str,
        lexicon: &dyn NepaliLexiconStore,
    ) -> Option<(String, String)>;

    /// Unconditionally empties the session recognition cache (`onInputSessionEnded`).
    fn clear_session_cache(&self);
    fn session_cache_len(&self) -> usize;
}

/// Bundled parameters for Devanagari autocorrection and prediction calls.
pub struct IntelligenceContext<'a> {
    pub lexicon: &'a dyn NepaliLexiconStore,
    pub morphology: &'a dyn MorphologyAnalyzer,
    pub language_model: Option<&'a dyn LanguageModelStore>,
    pub overlay: Option<&'a dyn OverlayView>,
    pub allow_possibly_offensive: bool,
}

/// Parameters for [`AutocorrectEngineTrait::suggest`].
pub struct AutocorrectRequest<'a> {
    pub typed: &'a str,
    pub previous_word: Option<&'a str>,
    pub previous_previous_word: Option<&'a str>,
    pub max_candidates: usize,
    pub opt_in_autocorrect: bool,
    pub auto_commit_threshold: f64,
    pub is_likely_proper_noun: bool,
}

impl<'a> AutocorrectRequest<'a> {
    pub const DEFAULT_AUTO_COMMIT_THRESHOLD: f64 = 0.85;

    pub const fn new(typed: &'a str, max_candidates: usize) -> Self {
        Self {
            typed,
            previous_word: None,
            previous_previous_word: None,
            max_candidates,
            opt_in_autocorrect: false,
            auto_commit_threshold: Self::DEFAULT_AUTO_COMMIT_THRESHOLD,
            is_likely_proper_noun: false,
        }
    }
}

/// Conservative Devanagari spelling correction (`NepaliAutocorrectEngine.kt`).
pub trait AutocorrectEngineTrait: Send + Sync {
    fn is_valid_word(
        &self,
        word: &str,
        lexicon: &dyn NepaliLexiconStore,
        morphology: &dyn MorphologyAnalyzer,
        overlay: Option<&dyn OverlayView>,
    ) -> bool;

    fn corrections(
        &self,
        typed: &str,
        max_candidates: usize,
        ctx: &IntelligenceContext<'_>,
        cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<Vec<SpellingCorrection>>;

    fn suggest(
        &self,
        request: &AutocorrectRequest<'_>,
        ctx: &IntelligenceContext<'_>,
        cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<Vec<Candidate>>;
}

/// Devanagari word completion and next-word prediction (`NepaliWordPredictor.kt`).
pub trait WordPredictorTrait: Send + Sync {
    fn predict_completions(
        &self,
        prefix: &str,
        previous_word: Option<&str>,
        previous_previous_word: Option<&str>,
        max_candidates: usize,
        ctx: &IntelligenceContext<'_>,
        cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<Vec<Candidate>>;

    fn predict_next_words(
        &self,
        previous_word: &str,
        previous_previous_word: Option<&str>,
        max_candidates: usize,
        ctx: &IntelligenceContext<'_>,
        cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<Vec<Candidate>>;
}

/// Written-Nepali voice segment post-processor (`NepaliSpeechPostProcessor.kt`).
pub trait VoicePostProcessor: Send + Sync {
    fn process_segment(
        &self,
        raw_text: &str,
        context: &[String],
        normalize_numbers: bool,
        silence_before_ms: u32,
        ctx: &IntelligenceContext<'_>,
    ) -> CoreResult<VoiceSegmentResult>;
}

// -----------------------------------------------------------------------------
// Part 5 (input) traits
// -----------------------------------------------------------------------------

/// Bundled references passed to [`GlideEngine::evaluate_gesture`].
pub struct GlideContext<'a> {
    pub lexicon: &'a dyn NepaliLexiconStore,
    pub english: Option<&'a dyn EnglishLexiconStore>,
    pub transliterator: &'a dyn TransliteratorEngine,
    pub morphology: &'a dyn MorphologyAnalyzer,
    pub overlay: Option<&'a dyn OverlayView>,
}

/// Statistical swipe/glide geometry matcher and Romanized multi-hypothesis fusion.
pub trait GlideEngine: Send + Sync {
    fn set_layout(
        &self,
        mode: GlideMode,
        keys: &[KeyGeometry],
        lexicon: &dyn NepaliLexiconStore,
        english: Option<&dyn EnglishLexiconStore>,
        transliterator: &dyn TransliteratorEngine,
        overlay: Option<&dyn OverlayView>,
    ) -> CoreResult<()>;

    fn evaluate_gesture(
        &self,
        request: &GlideRequest,
        ctx: &GlideContext<'_>,
        cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<GlideResult>;
}

/// User-saved Smart Phrase shortcut matcher (`feat/smart-phrase` `SmartPhraseIndex`).
pub trait SmartPhraseMatcher: Send + Sync {
    fn replace_phrases(&self, phrases: Vec<SmartPhrase>) -> CoreResult<()>;

    fn match_before_cursor(
        &self,
        text_before: &str,
        text_after: &str,
        composing: &str,
    ) -> Option<SmartPhraseMatch>;

    fn search(&self, query: &str) -> Vec<SmartPhrase>;
}
