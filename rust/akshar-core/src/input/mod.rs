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

//! Input subsystem for Glide typing and Smart Phrase matching (owned by Part 5: `input`).
//!
//! Implementers add `glide.rs`, `glide_policy.rs`, `smart_phrase.rs`, and `snippets.rs`
//! implementing [`GlideEngine`] and [`SmartPhraseMatcher`].

use crate::error::{CoreError, CoreResult};
use crate::traits::{
    EnglishLexiconStore, GlideContext, GlideEngine, NepaliLexiconStore, OverlayView,
    SmartPhraseMatcher, TransliteratorEngine,
};
use crate::types::{
    CancelCheck, GlideMode, GlideRequest, GlideResult, KeyGeometry, SmartPhrase, SmartPhraseMatch,
};

/// Skeleton stub implementing [`GlideEngine`].
#[derive(Debug, Default)]
pub struct StubGlideEngine;

impl GlideEngine for StubGlideEngine {
    fn set_layout(
        &self,
        _mode: GlideMode,
        _keys: &[KeyGeometry],
        _lexicon: &dyn NepaliLexiconStore,
        _english: Option<&dyn EnglishLexiconStore>,
        _transliterator: &dyn TransliteratorEngine,
        _overlay: Option<&dyn OverlayView>,
    ) -> CoreResult<()> {
        Err(CoreError::unsupported("input", "glide::set_layout"))
    }

    fn evaluate_gesture(
        &self,
        _request: &GlideRequest,
        _ctx: &GlideContext<'_>,
        _cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<GlideResult> {
        Err(CoreError::unsupported("input", "glide::evaluate_gesture"))
    }
}

/// Skeleton stub implementing [`SmartPhraseMatcher`].
#[derive(Debug, Default)]
pub struct StubSmartPhraseMatcher;

impl SmartPhraseMatcher for StubSmartPhraseMatcher {
    fn replace_phrases(&self, _phrases: Vec<SmartPhrase>) -> CoreResult<()> {
        Err(CoreError::unsupported(
            "input",
            "smart_phrase::replace_phrases",
        ))
    }

    fn match_before_cursor(
        &self,
        _text_before: &str,
        _text_after: &str,
        _composing: &str,
    ) -> Option<SmartPhraseMatch> {
        None
    }

    fn search(&self, _query: &str) -> Vec<SmartPhrase> {
        Vec::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::dictionary::StubNepaliLexicon;
    use crate::intelligence::StubMorphologyAnalyzer;
    use crate::translit::StubTransliterator;
    use crate::types::PrivacyMode;

    #[test]
    fn input_stubs_return_unsupported() {
        let lex = StubNepaliLexicon::default();
        let translit = StubTransliterator;
        let morph = StubMorphologyAnalyzer;
        assert!(matches!(
            StubGlideEngine.set_layout(
                GlideMode::RomanizedNepali,
                &[],
                &lex,
                None,
                &translit,
                None
            ),
            Err(CoreError::Unsupported {
                component: "input",
                operation: "glide::set_layout"
            })
        ));
        let req = GlideRequest {
            mode: GlideMode::RomanizedNepali,
            points: Vec::new(),
            previous_word: None,
            previous_previous_word: None,
            max_candidates: 8,
            privacy: PrivacyMode::Normal,
            can_use_personal_data: false,
            allow_possibly_offensive: false,
            generation: 0,
        };
        let ctx = GlideContext {
            lexicon: &lex,
            english: None,
            transliterator: &translit,
            morphology: &morph,
            overlay: None,
        };
        assert!(matches!(
            StubGlideEngine.evaluate_gesture(&req, &ctx, None),
            Err(CoreError::Unsupported {
                component: "input",
                operation: "glide::evaluate_gesture"
            })
        ));
        assert!(matches!(
            StubSmartPhraseMatcher.replace_phrases(Vec::new()),
            Err(CoreError::Unsupported {
                component: "input",
                operation: "smart_phrase::replace_phrases"
            })
        ));
    }
}
