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

//! Top-level [`AksharEngine`] facade coordinating all four subsystems and enforcing
//! Akshar's privacy, cancellation, and session-cleanup invariants.

use std::sync::Arc;

use crate::dictionary::{StubEnglishLexicon, StubNepaliLexicon};
use crate::error::{CoreError, CoreResult};
use crate::input::{StubGlideEngine, StubSmartPhraseMatcher};
use crate::intelligence::{
    StubAutocorrectEngine, StubMorphologyAnalyzer, StubOverlayStore, StubVoicePostProcessor,
    StubWordPredictor,
};
use crate::traits::{
    AutocorrectEngineTrait, EnglishLexiconStore, GlideContext, GlideEngine, IntelligenceContext,
    LanguageModelStore, MorphologyAnalyzer, NepaliLexiconStore, OverlayStore, OverlayView,
    SmartPhraseMatcher, TranslitContext, TransliteratorEngine, UnicodeProcessor,
    VoicePostProcessor, WordPredictorTrait,
};
use crate::translit::{StubTransliterator, StubUnicodeProcessor};
use crate::types::{
    CancelCheck, Candidate, CandidateKind, ComposeAction, DeletionPlan, EngineAssets, GlideMode,
    GlideRequest, GlideResult, InputMode, KeyGeometry, OverlayMutation, PrivacyMode, SmartPhrase,
    SmartPhraseMatch, SuggestionRequest, SuggestionResponse, VoiceSegmentResult,
};
use crate::wire;

/// Dependency container assembling concrete implementations from Parts 2, 3, 4, and 5.
pub struct EngineSubsystems {
    pub nepali_lexicon: Arc<dyn NepaliLexiconStore>,
    pub english_lexicon: Option<Arc<dyn EnglishLexiconStore>>,
    pub language_model: Option<Arc<dyn LanguageModelStore>>,
    pub unicode: Arc<dyn UnicodeProcessor>,
    pub transliterator: Arc<dyn TransliteratorEngine>,
    pub morphology: Arc<dyn MorphologyAnalyzer>,
    pub autocorrect: Arc<dyn AutocorrectEngineTrait>,
    pub predictor: Arc<dyn WordPredictorTrait>,
    pub overlay: Arc<dyn OverlayStore>,
    pub voice: Arc<dyn VoicePostProcessor>,
    pub glide: Arc<dyn GlideEngine>,
    pub smart_phrases: Arc<dyn SmartPhraseMatcher>,
}

impl EngineSubsystems {
    /// Constructs a skeleton bundle backed entirely by `Unsupported`-returning stubs.
    pub fn stub() -> Self {
        Self {
            nepali_lexicon: Arc::new(StubNepaliLexicon::default()),
            english_lexicon: Some(Arc::new(StubEnglishLexicon)),
            language_model: None,
            unicode: Arc::new(StubUnicodeProcessor),
            transliterator: Arc::new(StubTransliterator),
            morphology: Arc::new(StubMorphologyAnalyzer),
            autocorrect: Arc::new(StubAutocorrectEngine),
            predictor: Arc::new(StubWordPredictor),
            overlay: Arc::new(StubOverlayStore),
            voice: Arc::new(StubVoicePostProcessor),
            glide: Arc::new(StubGlideEngine),
            smart_phrases: Arc::new(StubSmartPhraseMatcher),
        }
    }
}

/// Thread-safe, zero-global-state linguistic engine facade owned by JNI, iOS C-FFI, WASM,
/// desktop hosts, or `akshar-bench`.
///
/// Cancellation is per-call via [`CancelCheck`]; the engine holds no shared cancellation token,
/// so concurrent contexts sharing one `Arc<AksharEngine>` never cancel each other.
pub struct AksharEngine {
    sub: EngineSubsystems,
}

impl AksharEngine {
    /// Builds an engine from concrete subsystem implementations.
    pub fn with_subsystems(sub: EngineSubsystems) -> Self {
        Self { sub }
    }

    /// Builds an engine backed by skeleton stubs (for architecture/wiring tests).
    pub fn stub() -> Self {
        Self::with_subsystems(EngineSubsystems::stub())
    }

    /// Asset-driven constructor implemented once Parts 2-5 wire their concrete builders.
    pub fn from_assets(_assets: &EngineAssets) -> CoreResult<Self> {
        Err(CoreError::unsupported("engine", "from_assets"))
    }

    /// Clears all session-scoped caches (`RecognitionCache`) when leaving an input field.
    pub fn end_input_session(&self) {
        self.sub.morphology.clear_session_cache();
    }

    /// Coarse per-keystroke suggestion entrypoint mirroring `NlpManager.suggest` and the
    /// three language providers, including Smart Phrase matching and privacy enforcement.
    ///
    /// `req.generation` is an opaque caller request id echoed unchanged in
    /// [`SuggestionResponse::generation`]; cooperative cancellation is controlled solely by
    /// `cancel`.
    pub fn suggest(
        &self,
        req: &SuggestionRequest,
        cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<SuggestionResponse> {
        if req.privacy == PrivacyMode::SensitiveField || !req.field.allow_suggestions {
            return Ok(SuggestionResponse {
                candidates: Vec::new(),
                auto_commit_index: None,
                smart_phrase_replace_utf16: 0,
                generation: req.generation,
            });
        }

        if let Some(check) = cancel {
            check.check()?;
        }

        let limit = usize::from(req.max_candidates.clamp(1, 16));
        let overlay_arc: Option<Arc<dyn OverlayView>> =
            if req.privacy == PrivacyMode::Normal && req.can_use_personal_data {
                Some(self.sub.overlay.snapshot_view())
            } else {
                None
            };
        let overlay = overlay_arc.as_deref();
        let lm = if req.field.allow_language_model {
            self.sub.language_model.as_deref()
        } else {
            None
        };

        let smart_match = if req.privacy != PrivacyMode::SensitiveField && req.can_use_personal_data
        {
            self.sub.smart_phrases.match_before_cursor(
                &req.text_before_cursor,
                &req.text_after_cursor,
                &req.composing,
            )
        } else {
            None
        };

        let mut candidates = match req.mode {
            InputMode::RomanizedNepali => {
                if req.composing.trim().is_empty() {
                    if req.text_before_cursor.ends_with(' ') {
                        if let Some(prev) = req.previous_word.as_deref() {
                            let ctx = IntelligenceContext {
                                lexicon: self.sub.nepali_lexicon.as_ref(),
                                morphology: self.sub.morphology.as_ref(),
                                language_model: lm,
                                overlay,
                                allow_possibly_offensive: req.field.allow_possibly_offensive,
                            };
                            self.sub.predictor.predict_next_words(
                                prev,
                                req.previous_previous_word.as_deref(),
                                limit,
                                &ctx,
                                cancel,
                            )?
                        } else {
                            Vec::new()
                        }
                    } else {
                        Vec::new()
                    }
                } else {
                    let ctx = TranslitContext {
                        romanized_word: &req.composing,
                        previous_word: req.previous_word.as_deref(),
                        previous_previous_word: req.previous_previous_word.as_deref(),
                        max_candidates: limit,
                        allow_possibly_offensive: req.field.allow_possibly_offensive,
                        mode: req.field.transliteration_mode,
                        lexicon: self.sub.nepali_lexicon.as_ref(),
                        english: self.sub.english_lexicon.as_deref(),
                        morphology: self.sub.morphology.as_ref(),
                        language_model: lm,
                        overlay,
                    };
                    let mut row = self.sub.transliterator.transliterate(&ctx, cancel)?;
                    if req.field.devanagari_digit_candidate && !row.is_empty() && row.len() < limit
                    {
                        if let Some(digits) =
                            self.sub.transliterator.devanagari_digits(&req.composing)
                        {
                            row.push(Candidate {
                                text: digits,
                                secondary_text: None,
                                raw_typed_text: None,
                                confidence: 0.0,
                                kind: CandidateKind::DevanagariDigit,
                                is_auto_commit: false,
                                is_verbatim: false,
                                is_eligible_for_user_removal: false,
                            });
                        }
                    }
                    row
                }
            }
            InputMode::DevanagariDirect => {
                let ctx = IntelligenceContext {
                    lexicon: self.sub.nepali_lexicon.as_ref(),
                    morphology: self.sub.morphology.as_ref(),
                    language_model: lm,
                    overlay,
                    allow_possibly_offensive: req.field.allow_possibly_offensive,
                };
                if !req.composing.trim().is_empty() {
                    let mut row = self.sub.predictor.predict_completions(
                        &req.composing,
                        req.previous_word.as_deref(),
                        req.previous_previous_word.as_deref(),
                        limit,
                        &ctx,
                        cancel,
                    )?;
                    if req.composing.chars().count() >= 2
                        && !self.sub.autocorrect.is_valid_word(
                            &req.composing,
                            self.sub.nepali_lexicon.as_ref(),
                            self.sub.morphology.as_ref(),
                            overlay,
                        )
                    {
                        let corrs = self.sub.autocorrect.corrections(
                            &req.composing,
                            limit,
                            &ctx,
                            cancel,
                        )?;
                        for c in corrs {
                            if c.word != req.composing && !row.iter().any(|r| r.text == c.word) {
                                row.push(Candidate {
                                    text: c.word,
                                    secondary_text: None,
                                    raw_typed_text: Some(req.composing.clone()),
                                    confidence: c.confidence.clamp(0.0, 1.0),
                                    kind: CandidateKind::Word,
                                    is_auto_commit: false,
                                    is_verbatim: false,
                                    is_eligible_for_user_removal: true,
                                });
                            }
                        }
                    }
                    row.truncate(limit);
                    row
                } else if req.text_before_cursor.ends_with(' ') {
                    if let Some(prev) = req.previous_word.as_deref() {
                        self.sub.predictor.predict_next_words(
                            prev,
                            req.previous_previous_word.as_deref(),
                            limit,
                            &ctx,
                            cancel,
                        )?
                    } else {
                        Vec::new()
                    }
                } else {
                    Vec::new()
                }
            }
            InputMode::EnglishLatin => {
                let english = self
                    .sub
                    .english_lexicon
                    .as_deref()
                    .ok_or_else(|| CoreError::unsupported("dictionary", "english_lexicon"))?;
                if req.composing.trim().is_empty() && !req.text_before_cursor.ends_with(' ') {
                    Vec::new()
                } else {
                    english.suggest(
                        &req.composing,
                        req.previous_word.as_deref(),
                        limit,
                        req.field.allow_possibly_offensive,
                        req.field.allow_auto_commit && req.field.autocorrect_opt_in,
                        overlay,
                    )?
                }
            }
        };

        // Enforce field auto-commit policy and prepend Smart Phrase match if present.
        for c in &mut candidates {
            if !req.field.allow_auto_commit || req.mode == InputMode::DevanagariDirect {
                c.is_auto_commit = false;
            }
        }
        let mut smart_phrase_replace_utf16 = 0u32;
        if let Some(sm) = smart_match {
            smart_phrase_replace_utf16 = sm.replace_utf16;
            candidates.insert(
                0,
                Candidate {
                    text: sm.phrase.text,
                    secondary_text: Some(sm.typed),
                    raw_typed_text: None,
                    confidence: 1.0,
                    kind: CandidateKind::SmartPhrase,
                    is_auto_commit: false,
                    is_verbatim: false,
                    is_eligible_for_user_removal: false,
                },
            );
            candidates.truncate(limit);
        }

        let auto_commit_index = candidates
            .iter()
            .position(|c| c.is_auto_commit)
            .and_then(|idx| u8::try_from(idx).ok());

        Ok(SuggestionResponse {
            candidates,
            auto_commit_index,
            smart_phrase_replace_utf16,
            generation: req.generation,
        })
    }

    /// Packed binary wire entrypoint for [`Self::suggest`].
    pub fn handle_wire_suggest(
        &self,
        request_bytes: &[u8],
        cancel: Option<CancelCheck<'_>>,
    ) -> Vec<u8> {
        let result =
            wire::decode_suggestion_request(request_bytes).and_then(|r| self.suggest(&r, cancel));
        wire::encode_suggestion_response(&result)
    }

    /// Direct Devanagari composition helper.
    pub fn compose(
        &self,
        preceding: &str,
        to_insert: &str,
        preeti_ikar_reorder: bool,
        preeti_full_mode: bool,
    ) -> CoreResult<ComposeAction> {
        self.sub
            .unicode
            .compose(preceding, to_insert, preeti_ikar_reorder, preeti_full_mode)
    }

    /// Script-aware Backspace deletion helper.
    pub fn delete_before_cursor(&self, text_before: &str) -> CoreResult<DeletionPlan> {
        self.sub.unicode.chars_to_delete_before_cursor(text_before)
    }

    /// Applies an overlay mutation while enforcing Akshar's privacy invariants.
    pub fn mutate_overlay(&self, mutation: OverlayMutation) -> CoreResult<bool> {
        let blocked_by_privacy = matches!(
            &mutation,
            OverlayMutation::RecordCommit { privacy, .. }
                | OverlayMutation::RecordConfirmedWord { privacy, .. }
                | OverlayMutation::RollbackWordConfirmation { privacy, .. }
                | OverlayMutation::RecordRomanizedPreference { privacy, .. }
                | OverlayMutation::RecordRejection { privacy, .. }
                | OverlayMutation::BlockWord { privacy, .. }
                | OverlayMutation::UnblockWord { privacy, .. }
                if *privacy != PrivacyMode::Normal
        );
        if blocked_by_privacy {
            return Ok(false);
        }
        self.sub.overlay.apply_mutation(mutation)
    }

    /// Exports learned overlay state as UTF-8 TSV for `PersonalizationStore` atomic persistence.
    pub fn export_learned_tsv(&self, include_usage_history: bool) -> CoreResult<String> {
        self.sub.overlay.export_learned_tsv(include_usage_history)
    }

    /// Exports the full overlay state (manual + learned) as UTF-8 TSV.
    pub fn export_full_tsv(&self) -> CoreResult<String> {
        self.sub.overlay.export_full_tsv()
    }

    /// Updates glide key geometry and rebuilds the matcher vocabulary.
    pub fn set_glide_layout(
        &self,
        mode: GlideMode,
        keys: &[KeyGeometry],
        include_personal: bool,
    ) -> CoreResult<()> {
        let overlay_arc = if include_personal {
            Some(self.sub.overlay.snapshot_view())
        } else {
            None
        };
        self.sub.glide.set_layout(
            mode,
            keys,
            self.sub.nepali_lexicon.as_ref(),
            self.sub.english_lexicon.as_deref(),
            self.sub.transliterator.as_ref(),
            overlay_arc.as_deref(),
        )
    }

    /// Evaluates one glide gesture end-to-end (geometry matching + Romanized multi-hyp fusion).
    pub fn evaluate_glide(
        &self,
        req: &GlideRequest,
        cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<GlideResult> {
        if req.mode == GlideMode::Disabled || req.privacy == PrivacyMode::SensitiveField {
            return Ok(GlideResult {
                primary_commit_text: None,
                raw_source_text: None,
                captured_key_path: None,
                candidates: Vec::new(),
            });
        }
        if let Some(check) = cancel {
            check.check()?;
        }
        let overlay_arc = if req.privacy == PrivacyMode::Normal && req.can_use_personal_data {
            Some(self.sub.overlay.snapshot_view())
        } else {
            None
        };
        let ctx = GlideContext {
            lexicon: self.sub.nepali_lexicon.as_ref(),
            english: self.sub.english_lexicon.as_deref(),
            transliterator: self.sub.transliterator.as_ref(),
            morphology: self.sub.morphology.as_ref(),
            overlay: overlay_arc.as_deref(),
        };
        self.sub.glide.evaluate_gesture(req, &ctx, cancel)
    }

    /// Packed binary wire entrypoint for [`Self::evaluate_glide`].
    pub fn handle_wire_glide(
        &self,
        request_bytes: &[u8],
        cancel: Option<CancelCheck<'_>>,
    ) -> Vec<u8> {
        let result =
            wire::decode_glide_request(request_bytes).and_then(|r| self.evaluate_glide(&r, cancel));
        wire::encode_glide_response(&result)
    }

    /// Replaces the in-memory Smart Phrase index.
    pub fn set_smart_phrases(&self, phrases: Vec<SmartPhrase>) -> CoreResult<()> {
        self.sub.smart_phrases.replace_phrases(phrases)
    }

    /// Directly queries Smart Phrase matching before the cursor.
    pub fn match_smart_phrase(
        &self,
        text_before: &str,
        text_after: &str,
        composing: &str,
    ) -> Option<SmartPhraseMatch> {
        self.sub
            .smart_phrases
            .match_before_cursor(text_before, text_after, composing)
    }

    /// Runs written-Nepali post-processing on one speech segment.
    pub fn process_voice_segment(
        &self,
        raw_text: &str,
        context: &[String],
        normalize_numbers: bool,
        silence_before_ms: u32,
        allow_possibly_offensive: bool,
        can_use_personal_data: bool,
    ) -> CoreResult<VoiceSegmentResult> {
        let overlay_arc = if can_use_personal_data {
            Some(self.sub.overlay.snapshot_view())
        } else {
            None
        };
        let ctx = IntelligenceContext {
            lexicon: self.sub.nepali_lexicon.as_ref(),
            morphology: self.sub.morphology.as_ref(),
            language_model: self.sub.language_model.as_deref(),
            overlay: overlay_arc.as_deref(),
            allow_possibly_offensive,
        };
        self.sub.voice.process_segment(
            raw_text,
            context,
            normalize_numbers,
            silence_before_ms,
            &ctx,
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::types::FieldPolicy;

    #[test]
    fn sensitive_field_returns_empty_without_hitting_subsystems() {
        let engine = AksharEngine::stub();
        let req = SuggestionRequest {
            mode: InputMode::RomanizedNepali,
            composing: String::from("secret123"),
            text_before_cursor: String::from("secret123"),
            text_after_cursor: String::new(),
            previous_word: None,
            previous_previous_word: None,
            max_candidates: 8,
            privacy: PrivacyMode::SensitiveField,
            can_use_personal_data: false,
            field: FieldPolicy::default(),
            epoch_day: 20_818,
            generation: 0,
        };
        let resp = engine
            .suggest(&req, None)
            .expect("sensitive field returns empty");
        assert!(resp.candidates.is_empty());
        assert_eq!(resp.auto_commit_index, None);
    }

    #[test]
    fn private_session_blocks_learning_mutations() {
        let engine = AksharEngine::stub();
        let recorded = engine
            .mutate_overlay(OverlayMutation::RecordCommit {
                word: String::from("नेपाल"),
                previous_word: None,
                privacy: PrivacyMode::PrivateSession,
            })
            .expect("private mutation is a safe no-op");
        assert!(!recorded);
    }

    #[test]
    fn stub_engine_returns_unsupported_for_active_transliteration() {
        let engine = AksharEngine::stub();
        let req = SuggestionRequest {
            mode: InputMode::RomanizedNepali,
            composing: String::from("namaste"),
            text_before_cursor: String::from("namaste"),
            text_after_cursor: String::new(),
            previous_word: None,
            previous_previous_word: None,
            max_candidates: 8,
            privacy: PrivacyMode::Normal,
            can_use_personal_data: false,
            field: FieldPolicy::default(),
            epoch_day: 20_818,
            generation: 0,
        };
        let err = engine
            .suggest(&req, None)
            .expect_err("stub returns Unsupported");
        assert!(matches!(err, CoreError::Unsupported { .. }));
    }

    #[test]
    fn stale_cancel_check_returns_cancelled_before_subsystem_call() {
        use crate::types::CancelToken;

        let engine = AksharEngine::stub();
        let token = CancelToken::new();
        let gen1 = token.cancel_and_bump();
        let _gen2 = token.cancel_and_bump();
        let req = SuggestionRequest {
            mode: InputMode::RomanizedNepali,
            composing: String::from("namaste"),
            text_before_cursor: String::from("namaste"),
            text_after_cursor: String::new(),
            previous_word: None,
            previous_previous_word: None,
            max_candidates: 8,
            privacy: PrivacyMode::Normal,
            can_use_personal_data: false,
            field: FieldPolicy::default(),
            epoch_day: 20_818,
            generation: gen1,
        };
        assert_eq!(
            engine.suggest(&req, Some(token.check_for(gen1))),
            Err(CoreError::Cancelled)
        );
    }
}
