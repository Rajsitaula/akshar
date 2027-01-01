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
//! Implements [`NepaliLexiconStore`], [`EnglishLexiconStore`], and [`LanguageModelStore`]
//! mirroring Kotlin's `AksharBinaryLexicon`, `NepaliCoreLexicon`, `LexiconEligibility`,
//! `LexiconAliases`, `MixedCaseNames`, `SortedLines`, `MisspellingIndex`, `EnglishWordEngine`,
//! `AksharNgramLanguageModel`, `AksharMixtureLanguageModel`, `NepaliLmText`, and
//! `NepaliTypingLanguageModel`.

pub mod akd;
pub mod aklm;
pub mod aliases;
pub mod core_lexicon;
pub mod eligibility;
pub mod english;
pub mod misspelling;
pub mod names;
pub mod starter_data;

pub use crate::text::devanagari_skeleton;
pub use crate::types::RomanMatch;
pub use akd::{encode_akd, with_recognition_tail, AkdLexicon, DictionaryRow};
pub use aklm::{
    AklmModel, LmText, MixtureLanguageModel, ModelNextWordRule, TypingLanguageModel,
    TypingLanguageModelConfig,
};
pub use aliases::{alias_kind_of_label, LexiconAliasTable, SortedLines};
pub use core_lexicon::{
    lookup_romanized_via_store, parse_bigrams_tsv, parse_dictionary_tsv, Bigram, CoreLexicon,
    Trigram, SWIPE_MIN_FREQUENCY,
};
pub use eligibility::{
    eligibility_of, eligibility_of_personal, eligibility_of_tier, eligibility_without_tiers,
    merge_flags, merged_tier_bits, policy_rank_class, with_tier, without_tier_code,
    EligibilityTable,
};
pub use english::{is_word_token, EnglishCorrection, EnglishLexicon};
pub use names::MixedCaseNames;
pub use starter_data::ENGLISH_CODE_SWITCH_WORDS;

use crate::error::{CoreError, CoreResult};
use crate::traits::{EnglishLexiconStore, LanguageModelStore, NepaliLexiconStore, OverlayView};
use crate::types::{
    Bytes, Candidate, CandidateUse, EligibilityConfig, LexiconAlias, LexiconEligibility,
    LexiconEntry, LexiconFeature, LmPrediction, MisspellingMatch,
};

/// Loads the Nepali lexicon combining starter entries, optional `AKD1` binary lexicon,
/// optional correction aliases (`akshar_ne_aliases_v1.tsv`), optional Roman spellings
/// (`akshar_ne_roman_v1.tsv`), and eligibility configuration.
pub fn load_nepali_lexicon(
    akd: Option<Bytes>,
    aliases_tsv: Option<&str>,
    roman_tsv: Option<&str>,
    eligibility: EligibilityConfig,
) -> CoreResult<Box<dyn NepaliLexiconStore>> {
    let mut lexicon = CoreLexicon::starter();
    if let Some(bytes) = akd {
        let binary = AkdLexicon::from_bytes(bytes, true)?;
        lexicon = lexicon.with_binary_index(binary);
    }
    let mut table = match aliases_tsv {
        Some(text) if !text.is_empty() => LexiconAliasTable::parse(text),
        _ => LexiconAliasTable::empty(),
    };
    if let Some(roman) = roman_tsv {
        if !roman.is_empty() {
            table = table.with_roman_spellings(roman);
        }
    }
    if !table.is_empty() {
        lexicon = lexicon.with_aliases(table);
    }
    lexicon = lexicon.with_eligibility(eligibility);
    Ok(Box::new(lexicon))
}

/// Loads the English word engine from optional `akshar_en_v1.tsv` and optional `akshar_names_v1.txt`.
pub fn load_english_lexicon(
    tsv: Option<&str>,
    names_txt: Option<&str>,
) -> CoreResult<Box<dyn EnglishLexiconStore>> {
    let names_str = names_txt.unwrap_or("");
    let engine = match tsv {
        Some(content) => EnglishLexicon::from_tsv(content, "", names_str),
        None => {
            let names = if names_str.is_empty() {
                MixedCaseNames::empty()
            } else {
                MixedCaseNames::from_text(names_str)
            };
            EnglishLexicon::built_in(names)
        }
    };
    Ok(Box::new(engine))
}

/// Loads one `AKLM` v1 model or a probability mixture of multiple `AKLM` v1 models.
pub fn load_language_model(aklm_files: &[Bytes]) -> CoreResult<Box<dyn LanguageModelStore>> {
    match aklm_files {
        [] => Err(CoreError::InvalidArgument(
            "at least one AKLM file is required",
        )),
        [single] => Ok(Box::new(AklmModel::load(single.clone(), true)?)),
        many => {
            let mut models = Vec::with_capacity(many.len());
            for bytes in many {
                models.push(AklmModel::load(bytes.clone(), true)?);
            }
            Ok(Box::new(MixtureLanguageModel::of(models, None)?))
        }
    }
}

/// Skeleton stub implementing [`NepaliLexiconStore`] (retained for [`crate::EngineSubsystems::stub`]).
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

    fn lookup_romanized(&self, _input: &str) -> Vec<RomanMatch> {
        Vec::new()
    }

    fn misspelled_words(&self, _lower: &str) -> Vec<MisspellingMatch> {
        Vec::new()
    }
}

/// Skeleton stub implementing [`EnglishLexiconStore`] (retained for [`crate::EngineSubsystems::stub`]).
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

    fn log_prob_end(&self, _state: u64) -> f32 {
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
    fn loaders_work_on_starter_data_and_reject_empty_lm() {
        let ne = load_nepali_lexicon(None, None, None, EligibilityConfig::default())
            .expect("starter nepali lexicon loads");
        assert!(ne.word_count() > 1_000);
        assert!(ne.contains("नमस्ते"));
        assert!(ne.bigram_weight("मेरो", "नाम") > 0);

        let en = load_english_lexicon(None, None).expect("starter english lexicon loads");
        assert!(en.size() > 400);
        assert!(en.is_known_word("hello"));

        assert!(matches!(
            load_language_model(&[]),
            Err(CoreError::InvalidArgument(_))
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
