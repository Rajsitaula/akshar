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

//! Dictionary subsystem (owned by Part 2: `dictionary`).
//!
//! Implementers add `akd.rs`, `aklm.rs`, `aliases.rs`, `core_lexicon.rs`,
//! `eligibility.rs`, `english.rs`, `names.rs`, and `starter_data.rs` in this folder
//! implementing [`NepaliLexiconStore`], [`EnglishLexiconStore`], and [`LanguageModelStore`].

use crate::error::{CoreError, CoreResult};
use crate::traits::{EnglishLexiconStore, LanguageModelStore, NepaliLexiconStore, OverlayView};
use crate::types::{
    Bytes, Candidate, CandidateUse, EligibilityConfig, LexiconAlias, LexiconEligibility,
    LexiconEntry, LexiconFeature, LmPrediction, MisspellingMatch,
};

/// Loader entrypoint stub for `AKD1` v1 + starter + alias/roman tables (Part 2 replaces body).
pub fn load_nepali_lexicon(
    _akd: Option<Bytes>,
    _aliases_tsv: Option<&str>,
    _roman_tsv: Option<&str>,
    _eligibility: EligibilityConfig,
) -> CoreResult<Box<dyn NepaliLexiconStore>> {
    Err(CoreError::unsupported("dictionary", "load_nepali_lexicon"))
}

/// Loader entrypoint stub for `akshar_en_v1.tsv` + `akshar_names_v1.txt` (Part 2 replaces body).
pub fn load_english_lexicon(
    _tsv: Option<&str>,
    _names_txt: Option<&str>,
) -> CoreResult<Box<dyn EnglishLexiconStore>> {
    Err(CoreError::unsupported("dictionary", "load_english_lexicon"))
}

/// Loader entrypoint stub for one or more `AKLM` v1 files (Part 2 replaces body).
pub fn load_language_model(_aklm_files: &[Bytes]) -> CoreResult<Box<dyn LanguageModelStore>> {
    Err(CoreError::unsupported("dictionary", "load_language_model"))
}

/// Skeleton stub implementing [`NepaliLexiconStore`].
#[derive(Debug, Default)]
pub struct StubNepaliLexicon {
    eligibility: EligibilityConfig,
}

impl NepaliLexiconStore for StubNepaliLexicon {
    fn word_count(&self) -> usize {
        0
    }

    fn recognition_tail_count(&self) -> usize {
        0
    }

    fn contains(&self, _word: &str) -> bool {
        false
    }

    fn has_record(&self, _word: &str) -> bool {
        false
    }

    fn in_recognition_tail(&self, _word: &str) -> bool {
        false
    }

    fn entry(&self, _word: &str) -> Option<LexiconEntry> {
        None
    }

    fn flags_of(&self, _word: &str) -> Option<u8> {
        None
    }

    fn frequency_of(&self, _word: &str) -> u16 {
        0
    }

    fn eligibility_config(&self) -> &EligibilityConfig {
        &self.eligibility
    }

    fn eligibility_of_flags(
        &self,
        _flags: u8,
        _feature: LexiconFeature,
        _allow_offensive: bool,
        _is_personal: bool,
    ) -> LexiconEligibility {
        LexiconEligibility {
            recognized: false,
            candidate_use: CandidateUse::Never,
            correctable: false,
        }
    }

    fn is_recognized(&self, _word: &str, _overlay: Option<&dyn OverlayView>) -> bool {
        false
    }

    fn alias_of(&self, _text: &str) -> Option<LexiconAlias> {
        None
    }

    fn preferred_form_of(&self, _word: &str, _overlay: Option<&dyn OverlayView>) -> Option<String> {
        None
    }

    fn listed_roman_spellings(&self, _lower: &str) -> Vec<String> {
        Vec::new()
    }

    fn words_with_prefix(&self, _prefix: &str, _limit: usize) -> Vec<LexiconEntry> {
        Vec::new()
    }

    fn lookup_roman_loose(&self, _loose_key: &str, _limit: usize) -> Vec<LexiconEntry> {
        Vec::new()
    }

    fn lookup_roman_skeleton(&self, _skeleton: &str, _limit: usize) -> Vec<LexiconEntry> {
        Vec::new()
    }

    fn roman_prefix_entries(
        &self,
        _loose_key_prefix: &str,
        _limit: usize,
        _strictly_longer: bool,
    ) -> Vec<LexiconEntry> {
        Vec::new()
    }

    fn lookup_deva_skeleton(&self, _skeleton: &str, _limit: usize) -> Vec<LexiconEntry> {
        Vec::new()
    }

    fn mwe_next_words(&self, _previous: &str, _limit: usize) -> Vec<(String, u16)> {
        Vec::new()
    }

    fn bigram_weight(&self, _previous: &str, _next: &str) -> u16 {
        0
    }

    fn trigram_weight(&self, _prev_prev: &str, _previous: &str, _next: &str) -> u16 {
        0
    }

    fn next_word_weights(&self, _prev_prev: Option<&str>, _previous: &str) -> Vec<(String, u32)> {
        Vec::new()
    }

    fn starter_entries(&self) -> &[LexiconEntry] {
        &[]
    }

    fn swipe_entries(
        &self,
        _limit: usize,
        _min_frequency: u16,
        _allow_offensive: bool,
    ) -> Vec<LexiconEntry> {
        Vec::new()
    }

    fn romanization_of(&self, _word: &str) -> Option<String> {
        None
    }

    fn misspelled_words(&self, _lower: &str) -> Vec<MisspellingMatch> {
        Vec::new()
    }
}

/// Skeleton stub implementing [`EnglishLexiconStore`].
#[derive(Debug, Default)]
pub struct StubEnglishLexicon;

impl EnglishLexiconStore for StubEnglishLexicon {
    fn size(&self) -> usize {
        0
    }

    fn is_known_word(&self, _word: &str) -> bool {
        false
    }

    fn frequency_of(&self, _word: &str) -> u16 {
        0
    }

    fn is_possibly_offensive(&self, _word: &str) -> bool {
        false
    }

    fn is_mixed_case_name(&self, _token: &str) -> bool {
        false
    }

    fn bigram_weight(&self, _previous: &str, _next: &str) -> u16 {
        0
    }

    fn top_words(&self, _limit: usize, _allow_offensive: bool) -> Vec<(String, f64)> {
        Vec::new()
    }

    fn suggest(
        &self,
        _composing: &str,
        _previous: Option<&str>,
        _max_candidates: usize,
        _allow_offensive: bool,
        _autocorrect_enabled: bool,
        _overlay: Option<&dyn OverlayView>,
    ) -> CoreResult<Vec<Candidate>> {
        Err(CoreError::unsupported("dictionary", "english::suggest"))
    }

    fn spell_check(
        &self,
        _word: &str,
        _previous: Option<&str>,
        _max_suggestions: usize,
        _allow_offensive: bool,
        _overlay: Option<&dyn OverlayView>,
    ) -> CoreResult<Vec<String>> {
        Err(CoreError::unsupported("dictionary", "english::spell_check"))
    }
}

/// Skeleton stub implementing [`LanguageModelStore`].
#[derive(Debug, Default)]
pub struct StubLanguageModel;

impl LanguageModelStore for StubLanguageModel {
    fn order(&self) -> u8 {
        0
    }

    fn vocabulary_size(&self) -> usize {
        0
    }

    fn start_state(&self) -> u64 {
        0
    }

    fn size_bytes(&self) -> usize {
        0
    }

    fn word_id(&self, _word: &str) -> u32 {
        0
    }

    fn word_of(&self, _id: u32) -> Option<String> {
        None
    }

    fn next_state(&self, _state: u64, _word_id: u32) -> u64 {
        0
    }

    fn log_prob(&self, _state: u64, _word_id: u32) -> f32 {
        0.0
    }

    fn unknown_word_log_prob(&self, _state: u64, _word: &str) -> f32 {
        0.0
    }

    fn predict(&self, _state: u64, _limit: usize) -> Vec<LmPrediction> {
        Vec::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn loaders_return_unsupported_without_panicking() {
        assert!(matches!(
            load_nepali_lexicon(None, None, None, EligibilityConfig::default()),
            Err(CoreError::Unsupported {
                component: "dictionary",
                operation: "load_nepali_lexicon"
            })
        ));
        assert!(matches!(
            load_english_lexicon(None, None),
            Err(CoreError::Unsupported {
                component: "dictionary",
                operation: "load_english_lexicon"
            })
        ));
        assert!(matches!(
            load_language_model(&[]),
            Err(CoreError::Unsupported {
                component: "dictionary",
                operation: "load_language_model"
            })
        ));
    }

    #[test]
    fn stub_english_suggest_returns_unsupported() {
        let eng = StubEnglishLexicon;
        assert!(matches!(
            eng.suggest("hello", None, 5, false, false, None),
            Err(CoreError::Unsupported {
                component: "dictionary",
                ..
            })
        ));
    }
}
