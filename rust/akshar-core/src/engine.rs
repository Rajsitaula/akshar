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

//! Top-level [`AksharEngine`] facade coordinating all subsystems and enforcing
//! Akshar's privacy, cancellation, provider parity, and session-cleanup invariants.

use std::sync::Arc;

use crate::date::build_date_suggestion_row;
use crate::dictionary::{
    load_english_lexicon, load_language_model, load_nepali_lexicon, StubEnglishLexicon,
    StubNepaliLexicon,
};
use crate::error::{CoreError, CoreResult};
use crate::input::{StubGlideEngine, StubSmartPhraseMatcher};
use crate::intelligence::overlay::MIN_LATIN_LETTERS;
use crate::intelligence::{
    NepaliAutocorrectEngine, NepaliMorphology, NepaliWordPredictor, SensitiveTokenFilter,
    StubAutocorrectEngine, StubMorphologyAnalyzer, StubOverlayStore, StubVoicePostProcessor,
    StubWordPredictor, UserLexiconOverlay,
};
use crate::text::{
    is_combining_mark, is_consonant, is_independent_vowel, is_kotlin_whitespace, kotlin_is_blank,
    kotlin_lowercase, kotlin_trim, utf16_len,
};
use crate::traits::{
    AutocorrectEngineTrait, EnglishLexiconStore, GlideContext, GlideEngine, IntelligenceContext,
    LanguageModelStore, MorphologyAnalyzer, NepaliLexiconStore, OverlayStore, OverlayView,
    SmartPhraseMatcher, TranslitContext, TransliteratorEngine, UnicodeProcessor,
    VoicePostProcessor, WordPredictorTrait,
};
use crate::translit::input_guard::previous_two_words;
use crate::translit::{
    DevanagariUnicodeProcessor, RomanizedTransliterator, StubTransliterator, StubUnicodeProcessor,
};
use crate::types::{
    Bytes, CancelCheck, Candidate, CandidateKind, ComposeAction, DeletionPlan, EngineAssets,
    GlideMode, GlideRequest, GlideResult, InputMode, KeyGeometry, OverlayMutation, PrivacyMode,
    SmartPhrase, SmartPhraseMatch, SuggestionRequest, SuggestionResponse, VoiceSegmentResult,
};
use crate::wire;

/// Dependency container assembling concrete implementations of Akshar's subsystems.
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

    /// Builds a real engine wired to all shipped dictionary, transliteration, morphology,
    /// autocorrect, prediction, date, and personal-overlay subsystems.
    ///
    /// Binary `AKD1` and `AKLM` assets are read zero-copy from their [`Bytes`] backing
    /// (typically read-only `mmap` pages) and lazy phonetic indexes are built on first use
    /// rather than blocking startup.
    pub fn from_assets(assets: &EngineAssets) -> CoreResult<Self> {
        let aliases_tsv = decode_optional_utf8(&assets.nepali_aliases_tsv, "ALIASES_TSV")?;
        let roman_tsv = decode_optional_utf8(&assets.nepali_roman_tsv, "ROMAN_TSV")?;
        let english_tsv = decode_optional_utf8(&assets.english_tsv, "ENGLISH_TSV")?;
        let names_txt = decode_optional_utf8(&assets.mixed_case_names, "NAMES_TXT")?;

        let nepali_lexicon: Arc<dyn NepaliLexiconStore> = Arc::from(load_nepali_lexicon(
            assets.nepali_akd.clone(),
            aliases_tsv,
            roman_tsv,
            assets.eligibility.clone(),
        )?);
        let english_lexicon: Option<Arc<dyn EnglishLexiconStore>> =
            Some(Arc::from(load_english_lexicon(english_tsv, names_txt)?));
        let language_model: Option<Arc<dyn LanguageModelStore>> =
            if assets.language_model_aklm.is_empty() {
                None
            } else {
                Some(Arc::from(load_language_model(&assets.language_model_aklm)?))
            };

        Ok(Self::with_subsystems(EngineSubsystems {
            nepali_lexicon,
            english_lexicon,
            language_model,
            unicode: Arc::new(DevanagariUnicodeProcessor),
            transliterator: Arc::new(RomanizedTransliterator::default()),
            morphology: Arc::new(NepaliMorphology::new()),
            autocorrect: Arc::new(NepaliAutocorrectEngine::new()),
            predictor: Arc::new(NepaliWordPredictor::new()),
            overlay: Arc::new(UserLexiconOverlay::new()),
            voice: Arc::new(StubVoicePostProcessor),
            glide: Arc::new(StubGlideEngine),
            smart_phrases: Arc::new(StubSmartPhraseMatcher),
        }))
    }

    /// Returns a lock-free read-only snapshot of the current personal overlay.
    pub fn overlay_snapshot(&self) -> Arc<dyn OverlayView> {
        self.sub.overlay.snapshot_view()
    }

    /// Clears all session-scoped caches (`RecognitionCache`) when leaving an input field.
    pub fn end_input_session(&self) {
        self.sub.morphology.clear_session_cache();
    }

    /// Coarse per-keystroke suggestion entrypoint mirroring Android's `NlpManager.suggest`
    /// and the three providers (`NepaliRomanizedProvider`, `NepaliDevanagariProvider`,
    /// `LatinLanguageProvider`), including `DateSuggestionRow` and Smart Phrase placement.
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
        let overlay_arc: Option<Arc<dyn OverlayView>> = if req.can_use_personal_data {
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

        let smart_match = if req.can_use_personal_data {
            self.sub.smart_phrases.match_before_cursor(
                &req.text_before_cursor,
                &req.text_after_cursor,
                &req.composing,
            )
        } else {
            None
        };

        let composing_blank = kotlin_is_blank(&req.composing);
        let (prev_word, prev_prev_word) = self.resolve_previous_words(req, composing_blank);

        let mut candidates = match req.mode {
            InputMode::RomanizedNepali => {
                if composing_blank {
                    if req.text_before_cursor.ends_with(' ') {
                        if let Some(prev) = prev_word.as_deref() {
                            let ctx = IntelligenceContext {
                                lexicon: self.sub.nepali_lexicon.as_ref(),
                                morphology: self.sub.morphology.as_ref(),
                                language_model: lm,
                                overlay,
                                allow_possibly_offensive: req.field.allow_possibly_offensive,
                            };
                            let next_words = self.sub.predictor.predict_next_words(
                                prev,
                                prev_prev_word.as_deref(),
                                limit,
                                &ctx,
                                cancel,
                            )?;
                            next_words
                                .into_iter()
                                .map(|c| Candidate {
                                    text: c.text,
                                    secondary_text: None,
                                    raw_typed_text: None,
                                    confidence: c.confidence.clamp(0.0, 1.0),
                                    kind: c.kind,
                                    is_auto_commit: false,
                                    is_verbatim: c.is_verbatim,
                                    is_eligible_for_user_removal: !c.is_verbatim,
                                })
                                .collect()
                        } else {
                            Vec::new()
                        }
                    } else {
                        Vec::new()
                    }
                } else {
                    let ctx = TranslitContext {
                        romanized_word: &req.composing,
                        previous_word: prev_word.as_deref(),
                        previous_previous_word: prev_prev_word.as_deref(),
                        max_candidates: limit,
                        allow_possibly_offensive: req.field.allow_possibly_offensive,
                        mode: req.field.transliteration_mode,
                        lexicon: self.sub.nepali_lexicon.as_ref(),
                        english: self.sub.english_lexicon.as_deref(),
                        morphology: self.sub.morphology.as_ref(),
                        language_model: lm,
                        overlay,
                    };
                    let raw_candidates = self.sub.transliterator.transliterate(&ctx, cancel)?;
                    let mut row: Vec<Candidate> = raw_candidates
                        .into_iter()
                        .map(|c| {
                            let secondary_text =
                                romanized_secondary_text(&c.text, &req.composing, c.is_verbatim);
                            let raw_typed_text = if !c.is_verbatim {
                                Some(req.composing.clone())
                            } else {
                                None
                            };
                            Candidate {
                                text: c.text,
                                secondary_text,
                                raw_typed_text,
                                confidence: c.confidence.clamp(0.0, 1.0),
                                kind: c.kind,
                                is_auto_commit: req.field.allow_auto_commit && c.is_auto_commit,
                                is_verbatim: c.is_verbatim,
                                is_eligible_for_user_removal: !c.is_verbatim,
                            }
                        })
                        .collect();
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
                if !composing_blank {
                    // Android NepaliDevanagariProvider does not pass the LM to completions/corrections.
                    let ctx_no_lm = IntelligenceContext {
                        lexicon: self.sub.nepali_lexicon.as_ref(),
                        morphology: self.sub.morphology.as_ref(),
                        language_model: None,
                        overlay,
                        allow_possibly_offensive: req.field.allow_possibly_offensive,
                    };
                    let mut row = self.sub.predictor.predict_completions(
                        &req.composing,
                        prev_word.as_deref(),
                        prev_prev_word.as_deref(),
                        limit,
                        &ctx_no_lm,
                        cancel,
                    )?;
                    if utf16_len(&req.composing) >= 2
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
                            &ctx_no_lm,
                            cancel,
                        )?;
                        for c in corrs {
                            if c.word != req.composing && !row.iter().any(|r| r.text == c.word) {
                                row.push(Candidate {
                                    text: c.word,
                                    secondary_text: None,
                                    raw_typed_text: None,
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
                    row.into_iter()
                        .map(|c| {
                            let raw_typed_text = if c.text != req.composing {
                                Some(req.composing.clone())
                            } else {
                                None
                            };
                            Candidate {
                                text: c.text,
                                secondary_text: None,
                                raw_typed_text,
                                confidence: c.confidence.clamp(0.0, 1.0),
                                kind: c.kind,
                                is_auto_commit: false,
                                is_verbatim: c.is_verbatim,
                                is_eligible_for_user_removal: !c.is_verbatim,
                            }
                        })
                        .collect()
                } else if req.text_before_cursor.ends_with(' ') {
                    if let Some(prev) = prev_word.as_deref() {
                        let ctx_with_lm = IntelligenceContext {
                            lexicon: self.sub.nepali_lexicon.as_ref(),
                            morphology: self.sub.morphology.as_ref(),
                            language_model: lm,
                            overlay,
                            allow_possibly_offensive: req.field.allow_possibly_offensive,
                        };
                        let next_words = self.sub.predictor.predict_next_words(
                            prev,
                            prev_prev_word.as_deref(),
                            limit,
                            &ctx_with_lm,
                            cancel,
                        )?;
                        next_words
                            .into_iter()
                            .map(|c| Candidate {
                                text: c.text,
                                secondary_text: None,
                                raw_typed_text: None,
                                confidence: c.confidence.clamp(0.0, 1.0),
                                kind: c.kind,
                                is_auto_commit: false,
                                is_verbatim: c.is_verbatim,
                                is_eligible_for_user_removal: !c.is_verbatim,
                            })
                            .collect()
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
                if composing_blank && !req.text_before_cursor.ends_with(' ') {
                    Vec::new()
                } else {
                    let raw_candidates = english.suggest(
                        &req.composing,
                        prev_word.as_deref(),
                        limit,
                        req.field.allow_possibly_offensive,
                        req.field.allow_auto_commit && req.field.autocorrect_opt_in,
                        overlay,
                    )?;
                    raw_candidates
                        .into_iter()
                        .map(|c| {
                            let raw_typed_text = if !composing_blank
                                && !c.is_verbatim
                                && !equals_ignore_case_kotlin(&c.text, &req.composing)
                            {
                                Some(req.composing.clone())
                            } else {
                                None
                            };
                            Candidate {
                                text: c.text,
                                secondary_text: None,
                                raw_typed_text,
                                confidence: c.confidence.clamp(0.0, 1.0),
                                kind: c.kind,
                                is_auto_commit: req.field.allow_auto_commit && c.is_auto_commit,
                                is_verbatim: c.is_verbatim,
                                is_eligible_for_user_removal: !c.is_verbatim,
                            }
                        })
                        .collect()
                }
            }
        };

        // Date suggestion row mirrors NlpManager + DateSuggestionRow (today, date, आज, मिति, गते,
        // and any Romanized spelling read as one of them).
        if !composing_blank {
            let is_transliterated = req.mode == InputMode::RomanizedNepali;
            let english_only = req.mode == InputMode::EnglishLatin;
            candidates = build_date_suggestion_row(
                &req.composing,
                candidates,
                req.epoch_day,
                english_only,
                is_transliterated,
            );
        }

        // Smart Phrase placement mirrors SmartPhraseSuggestionsRow.buildRow.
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

    fn resolve_previous_words(
        &self,
        req: &SuggestionRequest,
        composing_blank: bool,
    ) -> (Option<String>, Option<String>) {
        if req.previous_word.is_some() {
            return (
                req.previous_word.clone(),
                req.previous_previous_word.clone(),
            );
        }
        if req.text_before_cursor.is_empty() {
            return (None, None);
        }
        let composing_for_ctx = if composing_blank { "" } else { &req.composing };
        match req.mode {
            InputMode::RomanizedNepali => {
                romanized_previous_two_words(&req.text_before_cursor, composing_for_ctx)
            }
            InputMode::DevanagariDirect => {
                previous_two_words(&req.text_before_cursor, composing_for_ctx)
            }
            InputMode::EnglishLatin => (
                latin_previous_word(&req.text_before_cursor, composing_for_ctx),
                None,
            ),
        }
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

    /// Applies an overlay mutation while enforcing Akshar's privacy, recordability,
    /// bypassed-token, shortcut, and case-normalization invariants (mirroring
    /// `PersonalizationPrivacyGate`, `AksharLinguisticsStore`, and `NepaliRomanizedProvider`).
    pub fn mutate_overlay(&self, mutation: OverlayMutation) -> CoreResult<bool> {
        match mutation {
            OverlayMutation::RecordCommit {
                word,
                previous_word,
                privacy,
            } => {
                if privacy != PrivacyMode::Normal {
                    return Ok(false);
                }
                let accepted = kotlin_trim(&word);
                if accepted.is_empty() || !is_recordable_text(accepted) {
                    return Ok(false);
                }
                let prev = previous_word
                    .as_deref()
                    .map(kotlin_trim)
                    .filter(|p| !p.is_empty() && *p != accepted && is_recordable_text(p))
                    .map(str::to_owned);
                self.sub
                    .overlay
                    .apply_mutation(OverlayMutation::RecordCommit {
                        word: accepted.to_owned(),
                        previous_word: prev,
                        privacy,
                    })
            }
            OverlayMutation::RecordRomanizedPreference {
                roman_input,
                target_word,
                is_verbatim,
                is_auto_committed,
                epoch_day,
                privacy,
            } => {
                if privacy != PrivacyMode::Normal {
                    return Ok(false);
                }
                let raw = kotlin_trim(&roman_input);
                let target = kotlin_trim(&target_word);
                if raw.is_empty() || target.is_empty() {
                    return Ok(false);
                }
                let ov_snap = self.sub.overlay.snapshot_view();
                let ov_ref = Some(ov_snap.as_ref());
                if self.sub.transliterator.is_bypassed_token(
                    raw,
                    self.sub.nepali_lexicon.as_ref(),
                    self.sub.english_lexicon.as_deref(),
                    Some(self.sub.morphology.as_ref()),
                    ov_ref,
                ) {
                    return Ok(false);
                }
                if !is_verbatim && ov_snap.expansion_for_ref(raw).as_deref() == Some(target) {
                    return Ok(false);
                }
                let normalized_input = self.sub.transliterator.learning_input_of(
                    raw,
                    self.sub.nepali_lexicon.as_ref(),
                    Some(self.sub.morphology.as_ref()),
                    ov_ref,
                );
                self.sub
                    .overlay
                    .apply_mutation(OverlayMutation::RecordRomanizedPreference {
                        roman_input: normalized_input,
                        target_word: target.to_owned(),
                        is_verbatim,
                        is_auto_committed,
                        epoch_day,
                        privacy,
                    })
            }
            OverlayMutation::RecordRejection {
                raw_typed,
                rejected_text,
                epoch_day,
                privacy,
            } => {
                if privacy != PrivacyMode::Normal {
                    return Ok(false);
                }
                let raw = kotlin_trim(&raw_typed);
                let rejected = kotlin_trim(&rejected_text);
                if raw.is_empty() || rejected.is_empty() {
                    return Ok(false);
                }
                let ov_snap = self.sub.overlay.snapshot_view();
                let normalized_raw = self.sub.transliterator.learning_input_of(
                    raw,
                    self.sub.nepali_lexicon.as_ref(),
                    Some(self.sub.morphology.as_ref()),
                    Some(ov_snap.as_ref()),
                );
                if !is_recordable_text(&normalized_raw) || !is_recordable_text(rejected) {
                    return Ok(false);
                }
                self.sub
                    .overlay
                    .apply_mutation(OverlayMutation::RecordRejection {
                        raw_typed: normalized_raw,
                        rejected_text: rejected.to_owned(),
                        epoch_day,
                        privacy,
                    })
            }
            OverlayMutation::RecordConfirmedWord { privacy, .. }
            | OverlayMutation::RollbackWordConfirmation { privacy, .. }
            | OverlayMutation::BlockWord { privacy, .. }
            | OverlayMutation::UnblockWord { privacy, .. }
                if privacy != PrivacyMode::Normal =>
            {
                Ok(false)
            }
            other => self.sub.overlay.apply_mutation(other),
        }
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
        let overlay_arc = if req.can_use_personal_data {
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

// -----------------------------------------------------------------------------
// Provider-parity helpers (AksharCandidatePresentation, RomanizedWordBoundary,
// LatinLanguageProvider, PersonalizationPrivacyGate)
// -----------------------------------------------------------------------------

fn decode_optional_utf8<'a>(
    opt: &'a Option<Bytes>,
    format: &'static str,
) -> CoreResult<Option<&'a str>> {
    match opt {
        Some(bytes) => std::str::from_utf8(bytes.as_slice())
            .map(Some)
            .map_err(|e| CoreError::InvalidFormat {
                format,
                detail: format!("invalid UTF-8: {e}"),
            }),
        None => Ok(None),
    }
}

#[inline]
fn equals_ignore_case_kotlin(a: &str, b: &str) -> bool {
    if a.is_ascii() && b.is_ascii() {
        a.eq_ignore_ascii_case(b)
    } else {
        kotlin_lowercase(a) == kotlin_lowercase(b)
    }
}

#[inline]
fn starts_with_ignore_case_kotlin(haystack: &str, prefix: &str) -> bool {
    if haystack.is_ascii() && prefix.is_ascii() {
        haystack.len() >= prefix.len() && haystack[..prefix.len()].eq_ignore_ascii_case(prefix)
    } else {
        kotlin_lowercase(haystack).starts_with(&kotlin_lowercase(prefix))
    }
}

/// Optional secondary label for Romanized Nepali candidates
/// (`AksharCandidatePresentation.romanizedSecondaryText`).
pub fn romanized_secondary_text(
    candidate_text: &str,
    raw_typed: &str,
    is_verbatim: bool,
) -> Option<String> {
    if is_verbatim {
        return None;
    }
    let primary = kotlin_trim(candidate_text);
    let secondary = kotlin_trim(raw_typed);
    if secondary.is_empty() {
        return None;
    }
    if equals_ignore_case_kotlin(secondary, primary) {
        return None;
    }
    if starts_with_ignore_case_kotlin(primary, secondary) {
        return None;
    }
    Some(secondary.to_owned())
}

#[inline]
const fn is_devanagari_word_char(c: char) -> bool {
    let code = c as u32;
    (code >= 0x0900 && code <= 0x0963)
        || (code >= 0x0970 && code <= 0x097F)
        || (code >= 0xA8E0 && code <= 0xA8FF)
        || code == 0x200C
        || code == 0x200D
}

/// Previous two words before a Romanized composing token (`RomanizedWordBoundary.previousTwoWords`).
pub fn romanized_previous_two_words(
    text_before_cursor: &str,
    composing: &str,
) -> (Option<String>, Option<String>) {
    let before = text_before_cursor
        .strip_suffix(composing)
        .unwrap_or(text_before_cursor);
    if composing.is_empty()
        || before.is_empty()
        || !before
            .chars()
            .next_back()
            .is_some_and(is_devanagari_word_char)
    {
        return previous_two_words(text_before_cursor, composing);
    }
    let trimmed = before.trim_end_matches(is_devanagari_word_char);
    previous_two_words(trimmed, "")
}

/// Previous word before an English composing token (`LatinLanguageProvider.extractPreviousWord`).
pub fn latin_previous_word(text_before_cursor: &str, composing: &str) -> Option<String> {
    let stripped = text_before_cursor
        .strip_suffix(composing)
        .unwrap_or(text_before_cursor);
    let prefix = stripped.trim_end_matches(is_kotlin_whitespace);
    if prefix.is_empty() {
        return None;
    }
    let last_break = prefix
        .char_indices()
        .rev()
        .find(|&(_, c)| matches!(c, ' ' | '\n' | '\t' | '.' | ',' | '?' | '!' | '\u{0964}'));
    let token = match last_break {
        Some((idx, ch)) => &prefix[idx + ch.len_utf8()..],
        None => prefix,
    };
    if kotlin_is_blank(token) {
        None
    } else {
        Some(token.to_owned())
    }
}

/// Returns `true` when `text` may be kept in usage, bigram, and rejection records
/// (`PersonalizationPrivacyGate.isRecordableText`).
pub fn is_recordable_text(text: &str) -> bool {
    const MAX_RECORDABLE_WORDS: usize = 4;
    let trimmed = kotlin_trim(text);
    if trimmed.is_empty() {
        return false;
    }
    let mut count = 0usize;
    for word in trimmed.split(' ').filter(|w| !w.is_empty()) {
        count += 1;
        if count > MAX_RECORDABLE_WORDS || !is_recordable_word(word) {
            return false;
        }
    }
    count > 0
}

fn is_recordable_word(word: &str) -> bool {
    const MAX_SHORT_WORD_LENGTH: usize = 4;
    if SensitiveTokenFilter::is_learnable(word) {
        return true;
    }
    if utf16_len(word) > MAX_SHORT_WORD_LENGTH {
        return false;
    }
    if word.bytes().all(|b| b.is_ascii_alphabetic()) {
        return word.len() < MIN_LATIN_LETTERS;
    }
    let mut chars = word.chars();
    let Some(first) = chars.next() else {
        return false;
    };
    (is_consonant(first) || is_independent_vowel(first)) && chars.all(is_combining_mark)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::types::{CancelToken, FieldPolicy, TransliterationMode};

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

    #[test]
    fn from_assets_starter_types_nepali_english_and_dates() {
        let engine = AksharEngine::from_assets(&EngineAssets::default()).expect("starter engine");
        let req = SuggestionRequest {
            mode: InputMode::RomanizedNepali,
            composing: String::from("namaste"),
            text_before_cursor: String::from("namaste"),
            text_after_cursor: String::new(),
            previous_word: None,
            previous_previous_word: None,
            max_candidates: 8,
            privacy: PrivacyMode::Normal,
            can_use_personal_data: true,
            field: FieldPolicy::default(),
            epoch_day: 20_817,
            generation: 42,
        };
        let resp = engine.suggest(&req, None).expect("suggest namaste");
        assert_eq!(resp.generation, 42);
        assert_eq!(resp.candidates[0].text, "नमस्ते");
        assert_eq!(
            resp.candidates[0].secondary_text.as_deref(),
            Some("namaste")
        );

        // Nepali-only mode transliterates English names like `einstein` to Devanagari.
        let mut np_only = req.clone();
        np_only.composing = String::from("einstein");
        np_only.text_before_cursor = String::from("einstein");
        np_only.field.transliteration_mode = TransliterationMode::NepaliOnly;
        let np_resp = engine
            .suggest(&np_only, None)
            .expect("nepali only einstein");
        assert!(
            crate::text::contains_devanagari(&np_resp.candidates[0].text),
            "expected Devanagari for einstein in NepaliOnly mode, got {:?}",
            np_resp.candidates[0].text
        );

        // Date suggestion for `aaja` places BS dates directly after `आज`.
        let mut date_req = req;
        date_req.composing = String::from("aaja");
        date_req.text_before_cursor = String::from("aaja");
        let date_resp = engine.suggest(&date_req, None).expect("date aaja");
        assert_eq!(date_resp.candidates[0].text, "आज");
        assert_eq!(date_resp.candidates[1].kind, CandidateKind::Date);
        assert_eq!(date_resp.candidates[1].text, "२०८३ पुस १५");
    }

    #[test]
    fn recordable_text_filters_otps_emails_and_keeps_short_words() {
        assert!(is_recordable_text("म"));
        assert!(is_recordable_text("छ"));
        assert!(is_recordable_text("ok"));
        assert!(is_recordable_text("नमस्ते"));
        assert!(!is_recordable_text("123456"));
        assert!(!is_recordable_text("user@example.com"));
        assert!(!is_recordable_text("https://akshar.org"));
    }
}
