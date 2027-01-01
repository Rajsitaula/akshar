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

//! Transliteration and Devanagari Unicode subsystem (owned by Part 3: `translit`).
//!
//! Implementers add `unicode.rs`, `composer.rs`, `deletion.rs`, `phonetics.rs`,
//! `lattice.rs`, `input_guard.rs`, `nikit.rs`, `transliterator.rs`, and `numbers.rs`
//! implementing [`UnicodeProcessor`] and [`TransliteratorEngine`].

pub mod composer;
pub mod deletion;
pub mod input_guard;
pub mod lattice;
pub mod nikit;
pub mod numbers;
pub mod phonetics;
pub mod transliterator;
pub mod unicode;

pub use nikit::TransliterationEnhancementConfig;
pub use transliterator::{
    RomanContextConfig, RomanizedTransliterator, SentenceResult, SentenceToken,
    TypingLanguageModelConfig,
};

use std::borrow::Cow;

use crate::error::{CoreError, CoreResult};
use crate::traits::{
    EnglishLexiconStore, MorphologyAnalyzer, NepaliLexiconStore, OverlayView, TranslitContext,
    TransliteratorEngine, UnicodeProcessor,
};
use crate::types::{CancelCheck, Candidate, ComposeAction, DeletionPlan};

/// Production [`UnicodeProcessor`] mirroring `DevanagariScript`, `DevanagariUnicodeComposer`,
/// `DevanagariTextNormalizer`, and `DevanagariDeletionEngine`.
#[derive(Debug, Default, Clone, Copy)]
pub struct DevanagariUnicodeProcessor;

impl UnicodeProcessor for DevanagariUnicodeProcessor {
    fn normalize_devanagari<'a>(&self, text: &'a str) -> Cow<'a, str> {
        unicode::normalize_devanagari(text)
    }

    fn to_preferred_eyelash_ra<'a>(&self, text: &'a str) -> Cow<'a, str> {
        unicode::to_preferred_eyelash_ra(text)
    }

    fn compose(
        &self,
        preceding: &str,
        to_insert: &str,
        preeti_ikar_reorder: bool,
        preeti_full_mode: bool,
    ) -> CoreResult<ComposeAction> {
        Ok(composer::compose(
            preceding,
            to_insert,
            preeti_ikar_reorder,
            preeti_full_mode,
        ))
    }

    fn chars_to_delete_before_cursor(&self, text_before: &str) -> CoreResult<DeletionPlan> {
        Ok(deletion::chars_to_delete_before_cursor(text_before))
    }

    fn previous_akshara_boundary(&self, text: &str, cursor_utf16: u32) -> CoreResult<u32> {
        Ok(deletion::previous_akshara_boundary(text, cursor_utf16))
    }

    fn next_akshara_boundary(&self, text: &str, cursor_utf16: u32) -> CoreResult<u32> {
        Ok(deletion::next_akshara_boundary(text, cursor_utf16))
    }
}

/// Skeleton stub implementing [`UnicodeProcessor`].
#[derive(Debug, Default)]
pub struct StubUnicodeProcessor;

impl UnicodeProcessor for StubUnicodeProcessor {
    fn normalize_devanagari<'a>(&self, text: &'a str) -> Cow<'a, str> {
        Cow::Borrowed(text)
    }

    fn to_preferred_eyelash_ra<'a>(&self, text: &'a str) -> Cow<'a, str> {
        Cow::Borrowed(text)
    }

    fn compose(
        &self,
        _preceding: &str,
        _to_insert: &str,
        _preeti_ikar_reorder: bool,
        _preeti_full_mode: bool,
    ) -> CoreResult<ComposeAction> {
        Err(CoreError::unsupported("translit", "compose"))
    }

    fn chars_to_delete_before_cursor(&self, _text_before: &str) -> CoreResult<DeletionPlan> {
        Err(CoreError::unsupported(
            "translit",
            "chars_to_delete_before_cursor",
        ))
    }

    fn previous_akshara_boundary(&self, _text: &str, _cursor_utf16: u32) -> CoreResult<u32> {
        Err(CoreError::unsupported(
            "translit",
            "previous_akshara_boundary",
        ))
    }

    fn next_akshara_boundary(&self, _text: &str, _cursor_utf16: u32) -> CoreResult<u32> {
        Err(CoreError::unsupported("translit", "next_akshara_boundary"))
    }
}

/// Skeleton stub implementing [`TransliteratorEngine`].
#[derive(Debug, Default)]
pub struct StubTransliterator;

impl TransliteratorEngine for StubTransliterator {
    fn is_bypassed_token(
        &self,
        _token: &str,
        _lexicon: &dyn NepaliLexiconStore,
        _english: Option<&dyn EnglishLexiconStore>,
        _morphology: Option<&dyn MorphologyAnalyzer>,
        _overlay: Option<&dyn OverlayView>,
    ) -> bool {
        false
    }

    fn learning_input_of(
        &self,
        token: &str,
        _lexicon: &dyn NepaliLexiconStore,
        _morphology: Option<&dyn MorphologyAnalyzer>,
        _overlay: Option<&dyn OverlayView>,
    ) -> String {
        token.trim().to_owned()
    }

    fn romanize_devanagari(&self, _word: &str) -> String {
        String::new()
    }

    fn curated_romanized_aliases(&self) -> Vec<String> {
        Vec::new()
    }

    fn direct_alias_candidates(&self, _lower_roman: &str) -> Option<Vec<String>> {
        None
    }

    fn transliterate(
        &self,
        _ctx: &TranslitContext<'_>,
        _cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<Vec<Candidate>> {
        Err(CoreError::unsupported("translit", "transliterate"))
    }

    fn devanagari_digits(&self, _raw: &str) -> Option<String> {
        None
    }

    fn number_digit_form(&self, _devanagari_word: &str) -> Option<String> {
        None
    }

    fn is_number_follower(&self, _devanagari_word: &str) -> bool {
        false
    }

    fn number_followers(&self, _previous_word: &str, _limit: usize) -> Vec<String> {
        Vec::new()
    }

    fn is_protected_number(&self, _word: &str) -> bool {
        false
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::dictionary::StubNepaliLexicon;
    use crate::intelligence::StubMorphologyAnalyzer;
    use crate::types::TransliterationMode;

    #[test]
    fn stub_unicode_and_transliterator_return_unsupported() {
        let u = StubUnicodeProcessor;
        assert!(matches!(
            u.compose("क", "ि", false, false),
            Err(CoreError::Unsupported {
                component: "translit",
                operation: "compose"
            })
        ));
        assert!(matches!(
            u.chars_to_delete_before_cursor("नमस्ते"),
            Err(CoreError::Unsupported {
                component: "translit",
                operation: "chars_to_delete_before_cursor"
            })
        ));

        let lex = StubNepaliLexicon::default();
        let morph = StubMorphologyAnalyzer;
        let t = StubTransliterator;
        let ctx = TranslitContext {
            romanized_word: "namaste",
            previous_word: None,
            previous_previous_word: None,
            max_candidates: 8,
            allow_possibly_offensive: false,
            mode: TransliterationMode::BilingualMixed,
            lexicon: &lex,
            english: None,
            morphology: &morph,
            language_model: None,
            overlay: None,
        };
        assert!(matches!(
            t.transliterate(&ctx, None),
            Err(CoreError::Unsupported {
                component: "translit",
                operation: "transliterate"
            })
        ));
    }
}
