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

//! Intelligence subsystem (owned by Part 4: `intelligence`).
//!
//! Implementers add `overlay.rs`, `morphology.rs`, `verb_forms.rs`, `autocorrect.rs`,
//! `predictor.rs`, `context.rs`, `edit_distance.rs`, and `voice.rs` implementing
//! [`OverlayStore`], [`MorphologyAnalyzer`], [`AutocorrectEngineTrait`],
//! [`WordPredictorTrait`], and [`VoicePostProcessor`].

pub mod autocorrect;
pub mod context;
pub mod edit_distance;
pub(crate) mod morph_tables;
pub mod morphology;
pub mod overlay;
pub mod predictor;
pub mod verb_forms;

pub use autocorrect::{
    BakamanKeyMapper, BakamanVariant, ModelNextWordRule, NepaliAutocorrectEngine,
    SpellingConfidence, TypingLanguageModel, TypingLanguageModelConfig,
};
pub use context::{
    ContextTableRows, PreviousWordKind, PreviousWordKinds, RomanContextClassTable,
    RomanContextConfig, RomanContextRule,
};
pub use morph_tables::FormCell;
pub use morphology::{
    GeneratedForm, GeneratorOptions, GeneratorRefusal, LemmaClass, Morph, MorphAnalysis, MorphTag,
    MorphWeights, NepaliFormGenerator, NepaliMorphology, NepaliMorphologyEngine, NominalMorphology,
    RecognitionCache, RichWordRecognition, RootClass, RootGuess, RuleLabels, Spelling,
    VerbFeatures, VerbMorphology, VerbReading, VerbTense,
};
pub use overlay::{
    OverlaySnapshot, PersonalizationNormalizer, Rejection, RomanizedChoice, SensitiveTokenFilter,
    Shortcut, StagedWord, UserBigram, UserLexiconOverlay, UserWordUsage,
};
pub use predictor::NepaliWordPredictor;
pub use verb_forms::{
    Finiteness, NepaliVerbForms, NepaliWordForms, Person, VerbAnalysis, WordInfo, WordSupport,
};

use std::sync::Arc;

use crate::error::{CoreError, CoreResult};
use crate::traits::{
    AutocorrectEngineTrait, AutocorrectRequest, CuratedStemsFn, IntelligenceContext,
    MorphologyAnalyzer, NepaliLexiconStore, OverlayStore, OverlayView, VoicePostProcessor,
    WordPredictorTrait,
};
use crate::types::{
    CancelCheck, Candidate, OverlayMutation, PersonalWord, RomanizedPreference, SpellingCorrection,
    VoiceSegmentResult, WordRecognition,
};

/// Empty read-only [`OverlayView`] stub.
#[derive(Debug, Default)]
pub struct EmptyOverlayView;

impl OverlayView for EmptyOverlayView {
    fn has_active_data(&self) -> bool {
        false
    }

    fn has_personal_words(&self) -> bool {
        false
    }

    fn version(&self) -> u64 {
        0
    }

    fn vocabulary_version(&self) -> u64 {
        0
    }

    fn is_blocked(&self, _word: &str) -> bool {
        false
    }

    fn is_personal_word(&self, _word: &str) -> bool {
        false
    }

    fn personal_word(&self, _word: &str) -> Option<PersonalWord> {
        None
    }

    fn expansion_for(&self, _token: &str) -> Option<String> {
        None
    }

    fn personal_words_with_prefix(&self, _prefix: &str, _limit: usize) -> Vec<PersonalWord> {
        Vec::new()
    }

    fn personal_words_matching_roman(&self, _lower_roman: &str) -> Vec<(PersonalWord, f64)> {
        Vec::new()
    }

    fn personal_words_with_roman_prefix(
        &self,
        _lower_roman: &str,
        _limit: usize,
    ) -> Vec<PersonalWord> {
        Vec::new()
    }

    fn word_usage_boost(&self, _word: &str) -> f64 {
        0.0
    }

    fn user_bigram_weight(&self, _previous: &str, _next: &str) -> u16 {
        0
    }

    fn user_next_words(&self, _previous: &str, _limit: usize) -> Vec<(String, u16)> {
        Vec::new()
    }

    fn romanized_preference_boost(&self, _lower_roman: &str, _target: &str) -> f64 {
        0.0
    }

    fn active_romanized_preferences(&self, _lower_roman: &str) -> Vec<RomanizedPreference> {
        Vec::new()
    }

    fn prefers_verbatim_roman(&self, _lower_roman: &str) -> bool {
        false
    }

    fn prefers_nepali_roman(&self, _lower_roman: &str) -> bool {
        false
    }

    fn apply_romanized_choice(&self, _lower_roman: &str, _scores: &mut [(String, f64)]) {}

    fn rejection_count(&self, _raw_typed: &str, _target: &str) -> u32 {
        0
    }

    fn is_correction_suppressed(&self, _raw_typed: &str, _target: &str) -> bool {
        false
    }

    fn all_personal_words(&self) -> Vec<PersonalWord> {
        Vec::new()
    }

    fn visit_personal_words(&self, _visit: &mut dyn FnMut(&PersonalWord)) {}

    fn all_shortcuts(&self) -> Vec<(String, String)> {
        Vec::new()
    }
}

/// Skeleton stub implementing [`OverlayStore`].
#[derive(Debug, Default)]
pub struct StubOverlayStore;

impl OverlayStore for StubOverlayStore {
    fn snapshot_view(&self) -> Arc<dyn OverlayView> {
        Arc::new(EmptyOverlayView)
    }

    fn apply_mutation(&self, _mutation: OverlayMutation) -> CoreResult<bool> {
        Err(CoreError::unsupported("intelligence", "apply_mutation"))
    }

    fn export_learned_tsv(&self, _include_usage_history: bool) -> CoreResult<String> {
        Err(CoreError::unsupported("intelligence", "export_learned_tsv"))
    }
}

/// Skeleton stub implementing [`MorphologyAnalyzer`].
#[derive(Debug, Default)]
pub struct StubMorphologyAnalyzer;

impl MorphologyAnalyzer for StubMorphologyAnalyzer {
    fn recognise(
        &self,
        word: &str,
        _lexicon: &dyn NepaliLexiconStore,
        _overlay: Option<&dyn OverlayView>,
        _weak_roots: bool,
        _analyse_listed: bool,
    ) -> WordRecognition {
        WordRecognition {
            word: Arc::from(word),
            is_listed: false,
            is_personal: false,
            is_form: false,
            is_weak_form: false,
            flags: 0,
            weight: 0,
            root: None,
            spelling: None,
            analysis_spelling: None,
            weak_spelling: None,
        }
    }

    fn decompose_romanized_inflection(
        &self,
        _lower: &str,
        _enhanced: bool,
        _lexicon: &dyn NepaliLexiconStore,
        _overlay: Option<&dyn OverlayView>,
        _curated_stems: Option<CuratedStemsFn<'_>>,
    ) -> Vec<(String, f64)> {
        Vec::new()
    }

    fn decompose_devanagari(
        &self,
        _word: &str,
        _lexicon: &dyn NepaliLexiconStore,
    ) -> Option<(String, String)> {
        None
    }

    fn clear_session_cache(&self) {}

    fn session_cache_len(&self) -> usize {
        0
    }
}

/// Skeleton stub implementing [`AutocorrectEngineTrait`].
#[derive(Debug, Default)]
pub struct StubAutocorrectEngine;

impl AutocorrectEngineTrait for StubAutocorrectEngine {
    fn is_valid_word(
        &self,
        _word: &str,
        _lexicon: &dyn NepaliLexiconStore,
        _morphology: &dyn MorphologyAnalyzer,
        _overlay: Option<&dyn OverlayView>,
    ) -> bool {
        false
    }

    fn corrections(
        &self,
        _typed: &str,
        _max_candidates: usize,
        _ctx: &IntelligenceContext<'_>,
        _cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<Vec<SpellingCorrection>> {
        Err(CoreError::unsupported(
            "intelligence",
            "autocorrect::corrections",
        ))
    }

    fn suggest(
        &self,
        _request: &AutocorrectRequest<'_>,
        _ctx: &IntelligenceContext<'_>,
        _cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<Vec<Candidate>> {
        Err(CoreError::unsupported(
            "intelligence",
            "autocorrect::suggest",
        ))
    }
}

/// Skeleton stub implementing [`WordPredictorTrait`].
#[derive(Debug, Default)]
pub struct StubWordPredictor;

impl WordPredictorTrait for StubWordPredictor {
    fn predict_completions(
        &self,
        _prefix: &str,
        _previous_word: Option<&str>,
        _previous_previous_word: Option<&str>,
        _max_candidates: usize,
        _ctx: &IntelligenceContext<'_>,
        _cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<Vec<Candidate>> {
        Err(CoreError::unsupported(
            "intelligence",
            "predictor::predict_completions",
        ))
    }

    fn predict_next_words(
        &self,
        _previous_word: &str,
        _previous_previous_word: Option<&str>,
        _max_candidates: usize,
        _ctx: &IntelligenceContext<'_>,
        _cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<Vec<Candidate>> {
        Err(CoreError::unsupported(
            "intelligence",
            "predictor::predict_next_words",
        ))
    }
}

/// Skeleton stub implementing [`VoicePostProcessor`].
#[derive(Debug, Default)]
pub struct StubVoicePostProcessor;

impl VoicePostProcessor for StubVoicePostProcessor {
    fn process_segment(
        &self,
        _raw_text: &str,
        _context: &[String],
        _normalize_numbers: bool,
        _silence_before_ms: u32,
        _ctx: &IntelligenceContext<'_>,
    ) -> CoreResult<VoiceSegmentResult> {
        Err(CoreError::unsupported(
            "intelligence",
            "voice::process_segment",
        ))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::dictionary::StubNepaliLexicon;

    #[test]
    fn intelligence_stubs_return_unsupported() {
        let lex = StubNepaliLexicon::default();
        let morph = StubMorphologyAnalyzer;
        let ctx = IntelligenceContext {
            lexicon: &lex,
            morphology: &morph,
            language_model: None,
            overlay: None,
            allow_possibly_offensive: false,
        };
        assert!(matches!(
            StubAutocorrectEngine.corrections("नमसते", 5, &ctx, None),
            Err(CoreError::Unsupported {
                component: "intelligence",
                ..
            })
        ));
        assert!(matches!(
            StubWordPredictor.predict_next_words("मेरो", None, 5, &ctx, None),
            Err(CoreError::Unsupported {
                component: "intelligence",
                ..
            })
        ));
        assert!(matches!(
            StubOverlayStore.export_learned_tsv(false),
            Err(CoreError::Unsupported {
                component: "intelligence",
                ..
            })
        ));
        assert!(matches!(
            StubVoicePostProcessor.process_segment("नमस्ते", &[], false, 500, &ctx),
            Err(CoreError::Unsupported {
                component: "intelligence",
                ..
            })
        ));
    }
}
