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

//! Hybrid Romanized-Nepali to Devanagari transliterator and sentence transliterator.
//!
//! Mirrors `RomanizedNepaliTransliterator.kt`, `RomanizedSentenceTransliterator.kt`,
//! `NepaliCoreLexicon.lookupRomanized`, `NepaliTypingLanguageModel.addContextEvidence`, and
//! `RomanContextRule.DEFAULT`.

use std::cmp::Ordering;
use std::collections::{HashMap, HashSet};
use std::sync::OnceLock;

use crate::error::CoreResult;
use crate::traits::{
    EnglishLexiconStore, LanguageModelStore, MorphologyAnalyzer, NepaliLexiconStore, OverlayView,
    TranslitContext, TransliteratorEngine,
};
use crate::translit::input_guard::{
    capitalize_first, fold_case, is_bypassed_form, is_code_switch_word, nepali_evidence,
    previous_two_words, read_case, NepaliEvidence, RomanCaseReading,
};
use crate::translit::lattice;
use crate::translit::nikit::{
    canonicalize_orthography, chat_alt_roman, curated_romanized_aliases, decompose_compound,
    direct_candidates, normalize_elongation, TransliterationEnhancementConfig,
};
use crate::translit::numbers::{self, DigitSystem};
use crate::translit::phonetics::{
    chat_xh_as_chh, loose_key, loose_key_with_mode, loose_keys, phonetic_fidelity,
    precompute_fine_key, precompute_fine_key_v_bh, romanize, similarity_with_scratch,
    single_vowel_roman, skeleton, unrequested_aspiration_count, PhoneticScratch,
};
use crate::translit::unicode::{
    contains_devanagari, normalize_devanagari, ANUSVARA, CANDRABINDU, LETTER_RA, VIRAMA, ZWJ, ZWNJ,
};
use crate::types::{
    CancelCheck, Candidate, CandidateKind, CandidateUse, LexiconEntry, LexiconFeature, LexiconTier,
    TransliterationMode, FLAG_EXTENDED_VOCABULARY, FLAG_POSSIBLY_OFFENSIVE, FLAG_SECONDARY_VARIANT,
};

// -----------------------------------------------------------------------------
// Scoring and lookup constants (exact match to Kotlin)
// -----------------------------------------------------------------------------

const MIN_MATCH_QUALITY: f64 = 0.6;
const BINARY_ROMAN_LIMIT: usize = 64;
const BINARY_TYPO_LIMIT: usize = 16;
const TYPO_TRANSPOSITION_LONG_QUALITY: f64 = 0.78;
const TYPO_TRANSPOSITION_SHORT_QUALITY: f64 = 0.74;
const TYPO_DELETION_QUALITY: f64 = 0.74;
const OMITTED_NASAL_QUALITY: f64 = 0.96;
const GLIDE_ELIDED_QUALITY: f64 = 0.96;
const LISTED_SPELLING_QUALITY: f64 = 0.97;
const RIVAL_QUALITY: f64 = 0.99;
const RIVAL_FREQUENCY: u16 = 120;

const MIN_ROW_FOR_DIGITS: usize = 3;
const DIGIT_FORM_CONFIDENCE: f64 = 0.5;
const COPULA_CHA: &str = "\u{091B}";

const VERBATIM_SCORE: f64 = 0.5;
const EXPLICIT_PERSONAL_BOOST: f64 = 1.0;
const EXPLICIT_PREFIX_BOOST: f64 = 0.65;
const LEARNED_PERSONAL_BOOST: f64 = 0.45;
const MAX_PERSONALIZATION_BOOST: f64 = 1.15;
const MAX_PERSONALIZATION_BOOST_WITH_PREF: f64 = 1.60;
const EXPLICIT_WHOLE_MATCH_WEIGHT: f64 = 4.0;
const EXPLICIT_WHOLE_MATCH_FREQ_WEIGHT: f64 = 1.2;
const LEARNED_WHOLE_MATCH_WEIGHT: f64 = 3.6;
const LEARNED_WHOLE_MATCH_FREQ_WEIGHT: f64 = 1.1;
const PERSONAL_PREFIX_BASE: f64 = 1.40;
const PERSONAL_PREFIX_FREQ_WEIGHT: f64 = 0.90;
const PERSONAL_ROMAN_PREFIX_LIMIT: usize = 4;
const PREFIX_BELOW_EXACT_MARGIN: f64 = 0.05;
const PREFIX_BELOW_AUTO_MARGIN: f64 = 0.05;
const ROMAN_PREF_INJECT_BASE_SCORE: f64 = 4.6;
const REJECTION_PENALTY_PER_COUNT: f64 = 0.40;
const MAX_REJECTION_PENALTY: f64 = 2.0;
const SECONDARY_VARIANT_PENALTY: f64 = 0.25;
const AGREEMENT_MARGIN: f64 = 0.05;

const PLAUSIBLE_QUALITY: f64 = 0.88;
const PLAUSIBLE_LATTICE_SHARE: f64 = 0.45;
const MISSPELLING_BASE: f64 = 4.6;
const MISSPELLING_WEIGHT: f64 = 1.4;
const MISSPELLING_MARGIN: f64 = 0.05;
const BOUND_STEM_PENALTY: f64 = 1.4;
const PHONETIC_FIDELITY_WEIGHT: f64 = 2.0;
const UNREQUESTED_ASPIRATION_PENALTY: f64 = 2.5;
const PHONETIC_FIDELITY_PIVOT: f64 = 0.85;
const POSTPOSITION_MA_BOOST: f64 = 1.2;
const MWE_CONTEXT_LIMIT: usize = 16;
const MIN_ENGINE_ENGLISH_LENGTH: usize = 3;
const MAX_ORTHOGRAPHIC_SNAP_CANDIDATES: usize = 8;

const ROMAN_PREF_SINGLE_ACCEPT_TIEBREAK: f64 = 0.20;
const REJECTION_SUPPRESS_THRESHOLD: u32 = 1;
const MIN_ROMAN_PREFIX_LENGTH: usize = 3;

const LM_NO_HISTORY: u64 = 0;

/// Configuration for optional word language-model context evidence (`TypingLanguageModelConfig`).
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct TypingLanguageModelConfig {
    pub roman_context_weight: f64,
    pub roman_context_cap: f64,
    pub roman_context_candidates: usize,
}

impl Default for TypingLanguageModelConfig {
    fn default() -> Self {
        Self {
            roman_context_weight: 0.0,
            roman_context_cap: 4.0,
            roman_context_candidates: 16,
        }
    }
}

/// Configuration for `RomanContextRule` (shipped default: number follower boost only).
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct RomanContextConfig {
    pub number_follower_boost: f64,
}

impl Default for RomanContextConfig {
    fn default() -> Self {
        Self {
            number_follower_boost: 0.1,
        }
    }
}

/// One lexicon match returned by [`lookup_romanized`], mirroring `NepaliCoreLexicon.RomanMatch`.
#[derive(Debug, Clone)]
pub struct RomanMatch {
    pub entry: LexiconEntry,
    pub quality: f64,
    pub explicit_alias: bool,
    pub auto_exact: bool,
    pub romanization: String,
    pub in_core_lexicon: bool,
    pub listed_spelling: bool,
}

impl RomanMatch {
    #[inline]
    pub fn is_exact(&self) -> bool {
        self.explicit_alias || self.auto_exact || self.listed_spelling
    }
}

/// Production Romanized Nepali transliterator implementing [`TransliteratorEngine`].
#[derive(Debug, Clone)]
pub struct RomanizedTransliterator {
    pub config: TransliterationEnhancementConfig,
    pub lm_config: TypingLanguageModelConfig,
    pub context_config: RomanContextConfig,
}

impl Default for RomanizedTransliterator {
    fn default() -> Self {
        Self::new(TransliterationEnhancementConfig::ARCHITECTURE_A)
    }
}

impl RomanizedTransliterator {
    pub fn new(config: TransliterationEnhancementConfig) -> Self {
        Self {
            config,
            lm_config: TypingLanguageModelConfig::default(),
            context_config: RomanContextConfig::default(),
        }
    }

    pub fn with_configs(
        config: TransliterationEnhancementConfig,
        lm_config: TypingLanguageModelConfig,
        context_config: RomanContextConfig,
    ) -> Self {
        Self {
            config,
            lm_config,
            context_config,
        }
    }

    #[inline]
    fn reads_curated_aliases(&self) -> bool {
        self.config.enabled && self.config.enable_direct_nepali_aliases
    }

    fn normalized_query(&self, folded: &str) -> String {
        let query = chat_xh_as_chh(folded);
        if self.config.enabled && self.config.enable_chat_normalization {
            normalize_elongation(&query)
        } else {
            query
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn case_reading(
        &self,
        token: &str,
        lexicon: &dyn NepaliLexiconStore,
        english: Option<&dyn EnglishLexiconStore>,
        morphology: Option<&dyn MorphologyAnalyzer>,
        overlay: Option<&dyn OverlayView>,
        scratch: &mut PhoneticScratch,
    ) -> RomanCaseReading {
        if let Some(en) = english {
            if en.is_mixed_case_name(token) {
                return RomanCaseReading::Name;
            }
        }
        if !crate::translit::input_guard::has_inner_capital(token) {
            return RomanCaseReading::Word;
        }
        let query = self.normalized_query(&fold_case(token));
        read_case(
            token,
            &query,
            lexicon,
            english,
            morphology,
            overlay,
            self.reads_curated_aliases(),
            scratch,
        )
    }

    /// Full `is_bypassed_token` accepting `morphology` (exact match to Kotlin `RomanWordCase.read`).
    pub fn is_bypassed_token_with_morph(
        &self,
        token: &str,
        lexicon: &dyn NepaliLexiconStore,
        english: Option<&dyn EnglishLexiconStore>,
        morphology: Option<&dyn MorphologyAnalyzer>,
        overlay: Option<&dyn OverlayView>,
    ) -> bool {
        let t = token.trim();
        if is_bypassed_form(t) {
            return true;
        }
        let mut scratch = PhoneticScratch::default();
        self.case_reading(t, lexicon, english, morphology, overlay, &mut scratch)
            == RomanCaseReading::Identifier
    }

    /// Full `learning_input_of` accepting `morphology` (exact match to Kotlin `learningInputOf`).
    pub fn learning_input_of_with_morph(
        &self,
        token: &str,
        lexicon: &dyn NepaliLexiconStore,
        morphology: Option<&dyn MorphologyAnalyzer>,
        overlay: Option<&dyn OverlayView>,
    ) -> String {
        let t = token.trim();
        let folded = chat_xh_as_chh(&fold_case(t));
        if folded == t || is_bypassed_form(t) {
            return t.to_owned();
        }
        let query = self.normalized_query(&folded);
        let mut scratch = PhoneticScratch::default();
        let known = nepali_evidence(
            &query,
            lexicon,
            morphology,
            overlay,
            self.reads_curated_aliases(),
            &mut scratch,
        );
        if known == NepaliEvidence::None {
            t.to_owned()
        } else {
            folded
        }
    }
}

impl TransliteratorEngine for RomanizedTransliterator {
    fn is_bypassed_token(
        &self,
        token: &str,
        lexicon: &dyn NepaliLexiconStore,
        english: Option<&dyn EnglishLexiconStore>,
        overlay: Option<&dyn OverlayView>,
    ) -> bool {
        self.is_bypassed_token_with_morph(token, lexicon, english, None, overlay)
    }

    fn learning_input_of(
        &self,
        token: &str,
        lexicon: &dyn NepaliLexiconStore,
        overlay: Option<&dyn OverlayView>,
    ) -> String {
        self.learning_input_of_with_morph(token, lexicon, None, overlay)
    }

    fn romanize_devanagari(&self, word: &str) -> String {
        romanize(word)
    }

    fn curated_romanized_aliases(&self) -> Vec<String> {
        curated_romanized_aliases()
    }

    fn direct_alias_candidates(&self, lower_roman: &str) -> Option<Vec<String>> {
        direct_candidates(lower_roman)
    }

    fn transliterate(
        &self,
        ctx: &TranslitContext<'_>,
        cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<Vec<Candidate>> {
        if let Some(c) = cancel {
            c.check()?;
        }
        let token = ctx.romanized_word.trim();
        if token.is_empty() || ctx.max_candidates == 0 {
            return Ok(Vec::new());
        }

        let active_overlay = ctx.overlay.filter(|ov| ov.has_active_data());
        let expansion = if ctx.max_candidates >= 2 {
            active_overlay.and_then(|ov| ov.expansion_for(token))
        } else {
            None
        };

        let mut scratch = PhoneticScratch::with_capacity(32);

        let case_reading = if is_bypassed_form(token) {
            None
        } else {
            Some(self.case_reading(
                token,
                ctx.lexicon,
                ctx.english,
                Some(ctx.morphology),
                active_overlay,
                &mut scratch,
            ))
        };

        if case_reading.is_none() || case_reading == Some(RomanCaseReading::Identifier) {
            let verbatim = make_candidate(token.to_owned(), 1.0, false, true, token);
            return Ok(match expansion {
                Some(exp_text) => {
                    vec![make_candidate(exp_text, 1.0, false, false, token), verbatim]
                }
                None => vec![verbatim],
            });
        }
        let case_reading = case_reading.unwrap_or(RomanCaseReading::Word);

        let mut enh = self.config;
        enh.mode = ctx.mode;

        let lower = self.normalized_query(&fold_case(token));
        let previous = ctx
            .previous_word
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(|s| normalize_devanagari(s).into_owned());
        let prev_prev = ctx
            .previous_previous_word
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(|s| normalize_devanagari(s).into_owned());

        let mut scores: HashMap<String, f64> = HashMap::new();
        let mut has_explicit_nepali_alias = false;
        let mut has_exact_nepali_reading = false;
        let mut has_listed_spelling = false;
        let mut has_strong_nepali_loose_match = false;
        let mut plausible_reading: Option<f64> = None;
        let mut typed_exactly: HashSet<String> = HashSet::new();
        let mut exact_static_words: Option<HashSet<String>> =
            active_overlay.map(|_| HashSet::new());
        let strict_aspiration = enh.enabled && enh.enable_aspiration_fidelity;
        let policy = ctx.lexicon.eligibility_config();

        #[inline]
        fn offer(scores: &mut HashMap<String, f64>, word: String, score: f64) {
            match scores.get_mut(&word) {
                Some(old) => {
                    if score > *old {
                        *old = score;
                    }
                }
                None => {
                    scores.insert(word, score);
                }
            }
        }

        #[inline]
        fn offer_reading(
            scores: &mut HashMap<String, f64>,
            plausible_reading: &mut Option<f64>,
            word: String,
            score: f64,
        ) {
            offer(scores, word, score);
            *plausible_reading = Some(match *plausible_reading {
                Some(cur) => cur.max(score),
                None => score,
            });
        }

        let use_of = |entry: &LexiconEntry| -> CandidateUse {
            let is_personal = active_overlay.is_some_and(|ov| ov.is_personal_word(&entry.word));
            ctx.lexicon
                .eligibility_of_flags(
                    entry.flags,
                    LexiconFeature::Transliteration,
                    true,
                    is_personal,
                )
                .candidate_use
        };

        // Helper closure-equivalent for scoring lexicon matches on `lower` or `alt_probe`.
        let score_lexicon_matches =
            |query: &str,
             penalty: f64,
             scores: &mut HashMap<String, f64>,
             plausible_reading: &mut Option<f64>,
             typed_exactly: &mut HashSet<String>,
             exact_static_words: &mut Option<HashSet<String>>,
             has_explicit_nepali_alias: &mut bool,
             has_exact_nepali_reading: &mut bool,
             has_listed_spelling: &mut bool,
             has_strong_nepali_loose_match: &mut bool,
             scratch: &mut PhoneticScratch| {
                let matches = lookup_romanized(query, ctx.lexicon, scratch);
                if matches.is_empty() {
                    return;
                }
                let query_len_utf16 = query.encode_utf16().count();
                let precomp_fine = if query_len_utf16 >= 3 {
                    Some(precompute_fine_key(query, false))
                } else {
                    None
                };
                let precomp_v_bh = if query_len_utf16 >= 3 {
                    precompute_fine_key_v_bh(query)
                } else {
                    None
                };
                for m in matches {
                    let use_level = use_of(&m.entry);
                    let exact_reading = penalty == 0.0 && m.is_exact();
                    if use_level == CandidateUse::Never {
                        if exact_reading {
                            if let Some(preferred) =
                                ctx.lexicon.preferred_form_of(&m.entry.word, active_overlay)
                            {
                                let weight = frequency_norm(ctx.lexicon.frequency_of(&preferred));
                                offer(
                                    scores,
                                    preferred,
                                    4.0 * m.quality * m.quality + 1.2 * weight,
                                );
                            }
                        }
                        continue;
                    }
                    if use_level == CandidateUse::ExactOnly && !exact_reading {
                        continue;
                    }
                    let penalized = use_level < CandidateUse::Normal && !m.listed_spelling;
                    let is_dangling = is_dangling_bound_verb_stem(&m.entry.word, m.in_core_lexicon);
                    let is_short_large =
                        is_short_form_of_large_dictionary(&m.entry, m.in_core_lexicon, penalized);
                    let suppress_exact_bonus = is_dangling || is_short_large;

                    let mut s = 4.0 * m.quality * m.quality
                        + 1.2 * frequency_norm(m.entry.frequency)
                        - penalty;
                    if penalized {
                        s -= policy.transliteration_margin;
                    }
                    if m.entry.is_secondary_variant() {
                        s -= SECONDARY_VARIANT_PENALTY;
                    }
                    if is_dangling {
                        s -= BOUND_STEM_PENALTY;
                    }
                    if is_short_large {
                        s -= policy.transliteration_short_form_margin;
                    }
                    if m.explicit_alias && penalty == 0.0 {
                        s += 1.5;
                        *has_explicit_nepali_alias = true;
                    } else if m.listed_spelling && penalty == 0.0 {
                        s += 1.5;
                        *has_listed_spelling = true;
                    }
                    if m.auto_exact && !suppress_exact_bonus && penalty == 0.0 {
                        s += 0.8;
                        *has_exact_nepali_reading = true;
                    }
                    if !m.explicit_alias && !m.listed_spelling && query_len_utf16 >= 3 {
                        let target_fine_no_ksha = if strict_aspiration {
                            Some(precompute_fine_key(&m.romanization, false))
                        } else {
                            None
                        };
                        let fidelity = phonetic_fidelity(
                            query,
                            &m.entry.word,
                            Some(&m.romanization),
                            strict_aspiration,
                            precomp_fine.as_deref(),
                            precomp_v_bh.as_deref(),
                            target_fine_no_ksha.as_deref(),
                            scratch,
                        );
                        s += PHONETIC_FIDELITY_WEIGHT * (fidelity - PHONETIC_FIDELITY_PIVOT);
                        if strict_aspiration {
                            let flips = unrequested_aspiration_count(
                                query,
                                &m.romanization,
                                precomp_fine.as_deref(),
                                target_fine_no_ksha.as_deref(),
                            );
                            if flips > 0 {
                                s -= UNREQUESTED_ASPIRATION_PENALTY * (flips as f64);
                            }
                        }
                    }
                    let strong_loose = !suppress_exact_bonus
                        && !penalized
                        && m.quality >= 0.99
                        && m.entry.frequency >= 120;
                    if penalty == 0.0 && strong_loose && !m.listed_spelling {
                        *has_strong_nepali_loose_match = true;
                    }
                    if penalty == 0.0
                        && (m.explicit_alias
                            || m.listed_spelling
                            || (m.auto_exact && !suppress_exact_bonus))
                    {
                        typed_exactly.insert(m.entry.word.clone());
                        if let Some(set) = exact_static_words.as_mut() {
                            set.insert(m.entry.word.clone());
                        }
                    }
                    if m.quality >= PLAUSIBLE_QUALITY && !penalized {
                        offer_reading(scores, plausible_reading, m.entry.word, s);
                    } else {
                        offer(scores, m.entry.word, s);
                    }
                }
            };

        score_lexicon_matches(
            &lower,
            0.0,
            &mut scores,
            &mut plausible_reading,
            &mut typed_exactly,
            &mut exact_static_words,
            &mut has_explicit_nepali_alias,
            &mut has_exact_nepali_reading,
            &mut has_listed_spelling,
            &mut has_strong_nepali_loose_match,
            &mut scratch,
        );

        if let Some(c) = cancel {
            c.check()?;
        }

        // Architecture A: curated non-English Nepali direct aliases & chat-style alternate probe.
        if enh.enabled && enh.enable_direct_nepali_aliases {
            if let Some(cands) = direct_candidates(&lower) {
                for (idx, cand) in cands.into_iter().enumerate() {
                    let base_score = 6.2 - 0.65 * (idx as f64);
                    if idx == 0 {
                        has_explicit_nepali_alias = true;
                        typed_exactly.insert(cand.clone());
                        if let Some(set) = exact_static_words.as_mut() {
                            set.insert(cand.clone());
                        }
                    }
                    offer(&mut scores, cand, base_score);
                }
            }
        }

        let alt_probe = if enh.enabled
            && enh.enable_chat_normalization
            && !has_explicit_nepali_alias
            && !has_listed_spelling
        {
            let probe = chat_alt_roman(&lower);
            if probe != lower {
                Some(probe)
            } else {
                None
            }
        } else {
            None
        };

        if let Some(ref probe) = alt_probe {
            score_lexicon_matches(
                probe,
                0.55,
                &mut scores,
                &mut plausible_reading,
                &mut typed_exactly,
                &mut exact_static_words,
                &mut has_explicit_nepali_alias,
                &mut has_exact_nepali_reading,
                &mut has_listed_spelling,
                &mut has_strong_nepali_loose_match,
                &mut scratch,
            );
            if enh.enable_direct_nepali_aliases {
                if let Some(cands) = direct_candidates(probe) {
                    for (idx, cand) in cands.into_iter().enumerate() {
                        offer(&mut scores, cand, 5.6 - 0.65 * (idx as f64));
                    }
                }
            }
        }

        // Personal Nepali words (whole-word phonetic match on their romanization).
        if let Some(ov) = active_overlay {
            for (p, q) in ov.personal_words_matching_roman(&lower) {
                let score = if p.is_explicit {
                    EXPLICIT_WHOLE_MATCH_WEIGHT * q * q
                        + EXPLICIT_WHOLE_MATCH_FREQ_WEIGHT * frequency_norm(p.frequency)
                } else {
                    LEARNED_WHOLE_MATCH_WEIGHT * q * q
                        + LEARNED_WHOLE_MATCH_FREQ_WEIGHT * frequency_norm(p.frequency)
                };
                if q >= 1.0 {
                    has_exact_nepali_reading = true;
                    typed_exactly.insert(p.word.clone());
                }
                offer(&mut scores, p.word, score);
            }
        }

        if let Some(c) = cancel {
            c.check()?;
        }

        // Morphological stem + vibhakti/verb-inflection decomposition.
        for (inflected, q) in ctx.morphology.decompose_romanized_inflection(
            &lower,
            false,
            ctx.lexicon,
            active_overlay,
        ) {
            offer_reading(
                &mut scores,
                &mut plausible_reading,
                inflected,
                3.4 + 1.5 * q,
            );
        }
        let has_full_reading =
            has_explicit_nepali_alias || has_exact_nepali_reading || has_listed_spelling;
        if enh.enabled && enh.enable_enhanced_morphology && !has_full_reading {
            for (inflected, q) in ctx.morphology.decompose_romanized_inflection(
                &lower,
                true,
                ctx.lexicon,
                active_overlay,
            ) {
                offer_reading(
                    &mut scores,
                    &mut plausible_reading,
                    inflected,
                    3.5 + 1.5 * q,
                );
            }
            if let Some(ref probe) = alt_probe {
                for (inflected, q) in ctx.morphology.decompose_romanized_inflection(
                    probe,
                    false,
                    ctx.lexicon,
                    active_overlay,
                ) {
                    offer(&mut scores, inflected, 3.3 + 1.4 * q);
                }
                for (inflected, q) in ctx.morphology.decompose_romanized_inflection(
                    probe,
                    true,
                    ctx.lexicon,
                    active_overlay,
                ) {
                    offer(&mut scores, inflected, 3.3 + 1.4 * q);
                }
            }
        }
        if enh.enabled && enh.enable_compound_split && !has_full_reading {
            for (compound, comp_score) in decompose_compound(&lower, ctx.lexicon, &mut scratch) {
                offer(&mut scores, compound, comp_score);
            }
        }

        if let Some(c) = cancel {
            c.check()?;
        }

        // Phonetic syllable lattice for unseen words (with dictionary validation for known words).
        let generated = lattice::generate(&lower, 8, enh.enabled && enh.enable_enhanced_lattice);
        if !generated.is_empty() {
            let best = generated[0].log_score;
            for g in generated {
                let rel = (g.log_score - best).exp().sqrt();
                let known =
                    ctx.morphology
                        .recognise(&g.text, ctx.lexicon, active_overlay, false, false);
                let listed_or_form = known.is_listed || known.is_form;
                let use_level = if listed_or_form {
                    ctx.morphology.candidate_use_of(
                        &known,
                        ctx.lexicon,
                        LexiconFeature::Transliteration,
                        true,
                    )
                } else {
                    None
                };
                let score = match use_level {
                    Some(u) if u != CandidateUse::Never => {
                        let mut verified = 2.8 * rel + 1.2 * frequency_norm(known.weight);
                        if u < CandidateUse::Normal {
                            verified -= policy.transliteration_lattice_margin;
                        }
                        if (known.flags & FLAG_SECONDARY_VARIANT) != 0 {
                            verified -= SECONDARY_VARIANT_PENALTY;
                        }
                        verified
                    }
                    _ => {
                        if known.is_listed {
                            if let Some(preferred) =
                                ctx.lexicon.preferred_form_of(&g.text, active_overlay)
                            {
                                let pf = ctx.lexicon.frequency_of(&preferred);
                                offer(&mut scores, preferred, 2.8 * rel + 1.2 * frequency_norm(pf));
                            }
                        }
                        2.4 * rel
                    }
                };
                let is_word =
                    use_level == Some(CandidateUse::Normal) && rel >= PLAUSIBLE_LATTICE_SHARE;
                if is_word {
                    offer_reading(&mut scores, &mut plausible_reading, g.text, score);
                } else {
                    offer(&mut scores, g.text, score);
                }
            }
        }

        // One consonant missing or wrong (`namte`, `maste` for नमस्ते).
        if enh.enabled && !has_full_reading {
            let typed_reading = scores.values().copied().reduce(f64::max);
            for (rank, m) in ctx.lexicon.misspelled_words(&lower).into_iter().enumerate() {
                if use_of(&m.entry) < CandidateUse::Normal {
                    continue;
                }
                let guess = MISSPELLING_BASE - MISSPELLING_WEIGHT * m.distance
                    + 1.2 * frequency_norm(m.entry.frequency);
                let limit = if m.is_confident {
                    plausible_reading
                } else {
                    typed_reading
                };
                let final_score = match limit {
                    None => guess,
                    Some(lim) => guess.min(lim - MISSPELLING_MARGIN * ((rank + 1) as f64)),
                };
                offer(&mut scores, m.entry.word, final_score);
            }
        }

        if let Some(c) = cancel {
            c.check()?;
        }

        // Architecture A: Nepal Academy orthographic canonicalization (`hdkey` snapping).
        if enh.enabled && enh.enable_orthographic_snap && !scores.is_empty() {
            let mut snap_pool: Vec<(String, f64)> = scores
                .iter()
                .filter(|(k, _)| !typed_exactly.contains(k.as_str()))
                .map(|(k, &v)| (k.clone(), v))
                .collect();
            snap_pool.sort_by(|a, b| b.1.total_cmp(&a.1).then_with(|| cmp_utf16(&a.0, &b.0)));
            let snap_count = MAX_ORTHOGRAPHIC_SNAP_CANDIDATES.min(snap_pool.len());
            for (cand, sc) in snap_pool.into_iter().take(snap_count) {
                let canonical =
                    canonicalize_orthography(&cand, &lower, ctx.lexicon, ctx.morphology);
                if canonical != cand {
                    offer(&mut scores, canonical, sc + 0.12);
                }
            }
        }

        let mut non_prefix_candidates: Option<HashSet<String>> =
            active_overlay.map(|_| scores.keys().cloned().collect());

        // Prefix completions of longer known words.
        for key in loose_keys(&lower) {
            if key.len() >= 3 {
                for e in ctx.lexicon.roman_prefix_entries(&key, 6, true) {
                    let is_personal = active_overlay.is_some_and(|ov| ov.is_personal_word(&e.word));
                    let use_level = ctx
                        .lexicon
                        .eligibility_of_flags(
                            e.flags,
                            LexiconFeature::WordCompletion,
                            ctx.allow_possibly_offensive,
                            is_personal,
                        )
                        .candidate_use;
                    if use_level < CandidateUse::Penalized {
                        continue;
                    }
                    let penalty = if use_level == CandidateUse::Penalized {
                        policy.transliteration_completion_margin
                    } else {
                        0.0
                    };
                    let sc = (1.0 + 0.8 * frequency_norm(e.frequency) - penalty).max(0.1);
                    offer(&mut scores, e.word, sc);
                }
            }
        }

        // First-person plural subject (`हामी`/`हामीले`) verb nasalization.
        if is_first_person_plural(previous.as_deref())
            || is_first_person_plural(prev_prev.as_deref())
        {
            let snapshot: Vec<(String, f64)> = scores
                .iter()
                .filter(|(w, _)| is_second_person_verb(w))
                .map(|(w, &s)| (w.clone(), s))
                .collect();
            for (word, score) in snapshot {
                offer(&mut scores, format!("{word}ँ"), score + AGREEMENT_MARGIN);
            }
        }

        // Contextual bigram, trigram, MWE, and local user bigram boost.
        if let Some(ref prev) = previous {
            let mwe_list = ctx.lexicon.mwe_next_words(prev, MWE_CONTEXT_LIMIT);
            let mwe_weights: HashMap<String, u16> = mwe_list.into_iter().collect();
            let keys: Vec<String> = scores.keys().cloned().collect();
            for w in keys {
                let mut boost = 0.0;
                let bw = ctx.lexicon.bigram_weight(prev, &w);
                if bw > 0 {
                    boost += 1.2 + 0.6 * f64::from(bw) / 100.0;
                }
                if let Some(ref pp) = prev_prev {
                    let tw = ctx.lexicon.trigram_weight(pp, prev, &w);
                    if tw > 0 {
                        boost += 1.5 + 0.8 * f64::from(tw) / 100.0;
                    }
                }
                let mw = mwe_weights.get(&w).copied().unwrap_or(0);
                if mw > 0 {
                    let mwe_norm = if mw <= 100 {
                        f64::from(mw) / 100.0
                    } else {
                        1.0 + (f64::from(mw.min(255) - 100) / 155.0) * 0.25
                    };
                    boost += 0.85 + 0.50 * mwe_norm;
                }
                if let Some(ov) = active_overlay {
                    let ubw = ov.user_bigram_weight(prev, &w);
                    if ubw > 0 {
                        boost += 0.9 + 0.7 * f64::from(ubw) / 100.0;
                    }
                }
                if boost > 0.0 {
                    if let Some(v) = scores.get_mut(&w) {
                        *v += boost;
                    }
                }
            }
        }

        // Context-aware Nepali postposition disambiguation for standalone `ma`.
        if lower == "ma" && should_prefer_postposition_ma(previous.as_deref()) {
            let base_ma = scores.get("\u{092E}\u{093E}").copied().unwrap_or(4.0);
            let base_pronoun = scores.get("\u{092E}").copied().unwrap_or(4.0);
            scores.insert(
                String::from("\u{092E}\u{093E}"),
                base_ma.max(base_pronoun) + POSTPOSITION_MA_BOOST,
            );
        }

        // Inject confirmed non-verbatim Romanized preferences missing from candidates.
        if let Some(ov) = active_overlay {
            for pref in ov.active_romanized_preferences(&lower) {
                if pref.is_verbatim {
                    continue;
                }
                let target = pref.target_word;
                if ov.is_blocked(&target) {
                    continue;
                }
                if !ctx.allow_possibly_offensive && is_lexicon_offensive(ctx.lexicon, &target) {
                    continue;
                }
                if let Some(set) = non_prefix_candidates.as_mut() {
                    set.insert(target.clone());
                }
                if !scores.contains_key(&target) {
                    offer(&mut scores, target, ROMAN_PREF_INJECT_BASE_SCORE);
                }
            }
        }

        // User overlay (blocked/personal/usage/preference/rejection) and offensive filtering.
        let mut no_auto_commit: HashSet<String> = HashSet::new();
        if let Some(ov) = active_overlay {
            let keys: Vec<String> = scores.keys().cloned().collect();
            for w in keys {
                if ov.is_blocked(&w) {
                    scores.remove(&w);
                    continue;
                }
                if !ctx.allow_possibly_offensive && is_lexicon_offensive(ctx.lexicon, &w) {
                    if typed_exactly.contains(&w) {
                        no_auto_commit.insert(w);
                    } else {
                        scores.remove(&w);
                    }
                    continue;
                }
                let is_whole = non_prefix_candidates
                    .as_ref()
                    .is_none_or(|set| set.contains(&w));
                let personal_entry = if is_whole { ov.personal_word(&w) } else { None };
                let personal_boost = match personal_entry {
                    None => 0.0,
                    Some(pe) if pe.is_explicit => EXPLICIT_PERSONAL_BOOST,
                    Some(_) => LEARNED_PERSONAL_BOOST,
                };
                let usage_boost = if is_whole {
                    ov.word_usage_boost(&w)
                } else {
                    0.0
                };
                let pref_boost = ov.romanized_preference_boost(&lower, &w);
                let is_confirmed_pref = pref_boost > ROMAN_PREF_SINGLE_ACCEPT_TIEBREAK;
                let boost_cap = if is_confirmed_pref {
                    MAX_PERSONALIZATION_BOOST_WITH_PREF
                } else {
                    MAX_PERSONALIZATION_BOOST
                };
                let total_pos = (personal_boost + usage_boost + pref_boost).min(boost_cap);
                if total_pos > 0.0 {
                    if let Some(v) = scores.get_mut(&w) {
                        *v += total_pos;
                    }
                }
                let rejections = ov.rejection_count(&lower, &w);
                if rejections > 0 {
                    let pen = MAX_REJECTION_PENALTY
                        .min(REJECTION_PENALTY_PER_COUNT * f64::from(rejections));
                    if let Some(v) = scores.get_mut(&w) {
                        *v -= pen;
                    }
                    if rejections >= REJECTION_SUPPRESS_THRESHOLD {
                        no_auto_commit.insert(w);
                    }
                }
            }
        } else if !ctx.allow_possibly_offensive {
            let keys: Vec<String> = scores.keys().cloned().collect();
            for w in keys {
                if is_lexicon_offensive(ctx.lexicon, &w) {
                    if typed_exactly.contains(&w) {
                        no_auto_commit.insert(w);
                    } else {
                        scores.remove(&w);
                    }
                }
            }
        }

        // Optional word language-model context evidence.
        if let Some(lm) = ctx.language_model {
            add_lm_context_evidence(
                lm,
                self.lm_config,
                &mut scores,
                previous.as_deref(),
                prev_prev.as_deref(),
            );
        }

        // Default RomanContextRule: number follower boost after a number or quantifier.
        apply_default_context_rule(self.context_config, &mut scores, previous.as_deref());

        // Last of the ranking: confirmed user Romanized choice.
        if let Some(ov) = active_overlay {
            if scores.len() >= 2 {
                let mut pairs: Vec<(String, f64)> =
                    scores.iter().map(|(k, &v)| (k.clone(), v)).collect();
                pairs.sort_by(|a, b| cmp_utf16(&a.0, &b.0));
                ov.apply_romanized_choice(&lower, &mut pairs);
                for (k, v) in pairs {
                    scores.insert(k, v);
                }
            }
        }

        let is_nepali_only_mode = enh.enabled && enh.mode == TransliterationMode::NepaliOnly;
        let confirmed_verbatim_pref = !is_nepali_only_mode
            && active_overlay.is_some_and(|ov| ov.prefers_verbatim_roman(&lower));
        let confirmed_nepali_pref =
            active_overlay.is_some_and(|ov| ov.prefers_nepali_roman(&lower));
        let curated_english = !is_nepali_only_mode && is_code_switch_word(&lower);
        let personal_english = !is_nepali_only_mode
            && active_overlay
                .and_then(|ov| ov.personal_word(token))
                .is_some_and(|pw| {
                    pw.is_explicit
                        && !contains_devanagari(&pw.word)
                        && !is_english_locale_tag(&pw.locale_tag)
                });
        let engine_english = !is_nepali_only_mode
            && !curated_english
            && !personal_english
            && lower.encode_utf16().count() >= MIN_ENGINE_ENGLISH_LENGTH
            && ctx.english.is_some_and(|en| {
                (en.is_known_word(token) || en.is_known_word(&capitalize_first(&lower)))
                    && (ctx.allow_possibly_offensive || !en.is_possibly_offensive(token))
            });
        let uncertain_case = !is_nepali_only_mode && case_reading == RomanCaseReading::Uncertain;
        let is_listed_name = !is_nepali_only_mode && case_reading == RomanCaseReading::Name;
        let is_english = curated_english
            || personal_english
            || engine_english
            || confirmed_verbatim_pref
            || is_listed_name;
        let english_first = if is_nepali_only_mode {
            false
        } else if is_listed_name || confirmed_verbatim_pref {
            true
        } else if confirmed_nepali_pref {
            false
        } else if uncertain_case {
            true
        } else if curated_english || personal_english {
            !has_explicit_nepali_alias
        } else if engine_english {
            !has_explicit_nepali_alias
                && !has_exact_nepali_reading
                && !(lower.encode_utf16().count() <= 3 && has_strong_nepali_loose_match)
        } else {
            false
        };

        // Personal Romanized prefix completions (limit 4, never auto-commit).
        if let Some(ov) = active_overlay {
            if lower.encode_utf16().count() >= MIN_ROMAN_PREFIX_LENGTH {
                let mut top_key: Option<String> = None;
                let mut top_val = f64::NEG_INFINITY;
                for (k, &v) in &scores {
                    let better = match top_key.as_deref() {
                        None => true,
                        Some(tk) => {
                            let cmp = v.total_cmp(&top_val);
                            cmp == Ordering::Greater
                                || (cmp == Ordering::Equal && cmp_utf16(k, tk) == Ordering::Less)
                        }
                    };
                    if better {
                        top_key = Some(k.clone());
                        top_val = v;
                    }
                }
                let protected_auto_commit: Option<(String, f64)> = if !english_first {
                    top_key
                        .filter(|tk| !no_auto_commit.contains(tk))
                        .map(|tk| (tk, top_val))
                } else {
                    None
                };
                let mut min_exact_static_score: Option<f64> = None;
                if let Some(ref set) = exact_static_words {
                    for w in set {
                        if let Some(&sc) = scores.get(w) {
                            min_exact_static_score = Some(match min_exact_static_score {
                                Some(cur) => cur.min(sc),
                                None => sc,
                            });
                        }
                    }
                }
                for p in ov.personal_words_with_roman_prefix(&lower, PERSONAL_ROMAN_PREFIX_LIMIT) {
                    let word = p.word;
                    if ov.is_blocked(&word) {
                        continue;
                    }
                    if !ctx.allow_possibly_offensive && is_lexicon_offensive(ctx.lexicon, &word) {
                        continue;
                    }
                    if non_prefix_candidates
                        .as_ref()
                        .is_some_and(|set| set.contains(&word))
                    {
                        continue;
                    }
                    if protected_auto_commit
                        .as_ref()
                        .is_some_and(|(pk, _)| pk == &word)
                    {
                        continue;
                    }
                    let base_score = PERSONAL_PREFIX_BASE
                        + PERSONAL_PREFIX_FREQ_WEIGHT * frequency_norm(p.frequency);
                    let personal_adj = if p.is_explicit {
                        EXPLICIT_PREFIX_BOOST
                    } else {
                        LEARNED_PERSONAL_BOOST
                    };
                    let usage_adj = ov.word_usage_boost(&word);
                    let bounded_adj = (personal_adj + usage_adj).min(MAX_PERSONALIZATION_BOOST);
                    let mut prefix_score = base_score + bounded_adj;
                    if let Some(min_exact) = min_exact_static_score {
                        prefix_score = prefix_score.min(min_exact - PREFIX_BELOW_EXACT_MARGIN);
                    }
                    if let Some((_, prot_score)) = protected_auto_commit {
                        prefix_score = prefix_score.min(prot_score - PREFIX_BELOW_AUTO_MARGIN);
                    }
                    let rejections = ov.rejection_count(&lower, &word);
                    if rejections > 0 {
                        prefix_score -= MAX_REJECTION_PENALTY
                            .min(REJECTION_PENALTY_PER_COUNT * f64::from(rejections));
                    }
                    no_auto_commit.insert(word.clone());
                    offer(&mut scores, word, prefix_score);
                }
            }
        }

        let mut ranked: Vec<(String, f64)> = scores.into_iter().collect();
        ranked.sort_by(|a, b| b.1.total_cmp(&a.1).then_with(|| cmp_utf16(&a.0, &b.0)));

        let body_max = if expansion.is_some() {
            ctx.max_candidates - 1
        } else {
            ctx.max_candidates
        };
        let devanagari_slots = if body_max == 1 { 1 } else { body_max - 1 };
        let top: Vec<(String, f64)> = ranked.into_iter().take(devanagari_slots).collect();
        let top_score = top.first().map_or(0.0, |(_, s)| *s);

        let mut ordered: Vec<(String, f64, bool)> = Vec::with_capacity(body_max + 1);
        if english_first {
            ordered.push((token.to_owned(), top_score + 1.0, true));
            for (w, s) in top {
                ordered.push((w, s, false));
            }
        } else {
            for (w, s) in top {
                ordered.push((w, s, false));
            }
            if is_english {
                let pos = 1.min(ordered.len());
                ordered.insert(pos, (token.to_owned(), top_score - 0.5, true));
            } else {
                ordered.push((token.to_owned(), VERBATIM_SCORE, true));
            }
        }
        ordered.truncate(body_max);

        let score_slice: Vec<f64> = ordered.iter().map(|(_, s, _)| *s).collect();
        let confidences = softmax(&score_slice);
        let mut auto_commit_assigned = english_first;
        let mut body: Vec<Candidate> = Vec::with_capacity(ordered.len());
        for (i, (text, _, verbatim)) in ordered.into_iter().enumerate() {
            let auto_commit =
                !auto_commit_assigned && !verbatim && i == 0 && !no_auto_commit.contains(&text);
            if auto_commit {
                auto_commit_assigned = true;
            }
            body.push(make_candidate(
                text,
                confidences[i],
                auto_commit,
                verbatim,
                token,
            ));
        }

        let mut row = with_digit_form(body, body_max, token);
        if let Some(exp_text) = expansion {
            row.insert(0, make_candidate(exp_text, 1.0, false, false, token));
        }
        Ok(row)
    }

    fn devanagari_digits(&self, raw: &str) -> Option<String> {
        numbers::devanagari_digits(raw)
    }

    fn number_digit_form(&self, devanagari_word: &str) -> Option<String> {
        numbers::digit_form(devanagari_word, DigitSystem::Devanagari)
    }

    fn is_number_follower(&self, devanagari_word: &str) -> bool {
        numbers::is_follower(devanagari_word)
    }

    fn number_followers(&self, previous_word: &str, limit: usize) -> Vec<String> {
        numbers::followers(previous_word, limit)
    }

    fn is_protected_number(&self, word: &str) -> bool {
        numbers::is_protected(word)
    }
}

#[inline]
fn make_candidate(
    text: String,
    confidence: f64,
    is_auto_commit: bool,
    is_verbatim: bool,
    raw_token: &str,
) -> Candidate {
    Candidate {
        text,
        secondary_text: None,
        raw_typed_text: if !is_verbatim && !raw_token.is_empty() {
            Some(raw_token.to_owned())
        } else {
            None
        },
        confidence: confidence.clamp(0.0, 1.0),
        kind: CandidateKind::Word,
        is_auto_commit,
        is_verbatim,
        is_eligible_for_user_removal: !is_verbatim,
    }
}

fn with_digit_form(mut body: Vec<Candidate>, limit: usize, raw_token: &str) -> Vec<Candidate> {
    let Some(first) = body.first() else {
        return body;
    };
    if first.is_verbatim || limit < MIN_ROW_FOR_DIGITS || first.text == COPULA_CHA {
        return body;
    }
    let Some(digits) = numbers::digit_form(&first.text, DigitSystem::Devanagari) else {
        return body;
    };
    if body.iter().any(|c| c.text == digits) {
        return body;
    }
    if body.len() >= limit {
        let mut weakest = body.len() - 1;
        while weakest > 0 && body[weakest].is_verbatim {
            weakest -= 1;
        }
        if weakest == 0 {
            return body;
        }
        body.remove(weakest);
    }
    let lowest = body
        .iter()
        .map(|c| c.confidence)
        .fold(f64::INFINITY, f64::min);
    let at = if body.last().is_some_and(|c| c.is_verbatim) && body.len() > 1 {
        body.len() - 1
    } else {
        body.len()
    };
    body.insert(
        at,
        make_candidate(
            digits,
            lowest * DIGIT_FORM_CONFIDENCE,
            false,
            false,
            raw_token,
        ),
    );
    body
}

// -----------------------------------------------------------------------------
// Lexicon Romanized lookup (mirrors NepaliCoreLexicon.lookupRomanized)
// -----------------------------------------------------------------------------

/// Phonetic lookup of a lowercase Latin token against `lexicon` (mirrors
/// `NepaliCoreLexicon.lookupRomanized`).
pub fn lookup_romanized(
    input: &str,
    lexicon: &dyn NepaliLexiconStore,
    scratch: &mut PhoneticScratch,
) -> Vec<RomanMatch> {
    let lower = input.to_lowercase();
    let query_keys = loose_keys(&lower);
    if query_keys.is_empty() {
        return Vec::new();
    }

    let listed = lexicon.listed_roman_spellings(&lower);
    let mut candidate_order: Vec<String> = Vec::new();
    let mut candidates: HashMap<String, LexiconEntry> = HashMap::new();
    let mut insert_cand = |e: LexiconEntry| {
        if !candidates.contains_key(&e.word) {
            candidate_order.push(e.word.clone());
            candidates.insert(e.word.clone(), e);
        }
    };

    for word in &listed {
        if let Some(e) = lexicon.entry(word) {
            insert_cand(e);
        }
    }

    let mut has_exact_loose_hit = false;
    let q_count = query_keys.len();
    let mut query_with_nasal: Vec<Option<String>> = vec![None; q_count];
    let mut query_elided: Vec<Option<String>> = vec![None; q_count];

    for q_idx in 0..q_count {
        let qk = &query_keys[q_idx];
        let loose_hits = lexicon.lookup_roman_loose(qk, BINARY_ROMAN_LIMIT);
        if !loose_hits.is_empty() {
            has_exact_loose_hit = true;
            for e in loose_hits {
                insert_cand(e);
            }
        }
        if qk.len() >= 3 && !qk.ends_with('n') {
            let mut with_nasal = String::with_capacity(qk.len() + 1);
            with_nasal.push_str(qk);
            with_nasal.push('n');
            for e in lexicon.lookup_roman_loose(&with_nasal, BINARY_TYPO_LIMIT) {
                insert_cand(e);
            }
            query_with_nasal[q_idx] = Some(with_nasal);
        }
        if let Some(glide_elided) = elide_intervocalic_y(qk) {
            for e in lexicon.lookup_roman_loose(&glide_elided, BINARY_TYPO_LIMIT) {
                insert_cand(e);
            }
            query_elided[q_idx] = Some(glide_elided);
        }
        let sk = skeleton(qk);
        for e in lexicon.lookup_roman_skeleton(&sk, BINARY_ROMAN_LIMIT) {
            insert_cand(e);
        }
    }

    // Romanized typo recovery when exact loose-key hits are empty on tokens >= 4 chars.
    let typo_quality_by_word: Option<HashMap<String, f64>> =
        if !has_exact_loose_hit && lower.encode_utf16().count() >= 4 {
            let mut map: HashMap<String, f64> = HashMap::new();
            let mut seen_variants: HashSet<String> = HashSet::new();
            let mut probe_typo = |variant_key: &str, typo_q: f64| {
                for e in lexicon.lookup_roman_loose(variant_key, BINARY_TYPO_LIMIT) {
                    let word = e.word.clone();
                    insert_cand(e);
                    let slot = map.entry(word).or_insert(0.0);
                    if typo_q > *slot {
                        *slot = typo_q;
                    }
                }
            };
            for qk in &query_keys {
                let bytes = qk.as_bytes();
                if bytes.len() >= 4 {
                    let trans_q = if bytes.len() >= 5 {
                        TYPO_TRANSPOSITION_LONG_QUALITY
                    } else {
                        TYPO_TRANSPOSITION_SHORT_QUALITY
                    };
                    let mut chars = bytes.to_vec();
                    for i in 0..(chars.len() - 1) {
                        if chars[i] == chars[i + 1] {
                            continue;
                        }
                        chars.swap(i, i + 1);
                        if let Ok(swapped) = std::str::from_utf8(&chars) {
                            if seen_variants.insert(swapped.to_owned()) {
                                probe_typo(swapped, trans_q);
                            }
                        }
                        chars.swap(i, i + 1);
                    }
                }
                if bytes.len() >= 6 {
                    for i in 0..bytes.len() {
                        let mut deleted = Vec::with_capacity(bytes.len() - 1);
                        deleted.extend_from_slice(&bytes[..i]);
                        deleted.extend_from_slice(&bytes[i + 1..]);
                        if deleted.len() >= 5 {
                            if let Ok(del_str) = std::str::from_utf8(&deleted) {
                                if seen_variants.insert(del_str.to_owned()) {
                                    probe_typo(del_str, TYPO_DELETION_QUALITY);
                                }
                            }
                        }
                    }
                }
            }
            Some(map)
        } else {
            None
        };

    let starter_entries = lexicon.starter_entries();
    let mut result: Vec<RomanMatch> = Vec::with_capacity(candidates.len());

    for word_key in candidate_order {
        let Some(e) = candidates.remove(&word_key) else {
            continue;
        };
        let r = lexicon
            .romanization_of(&e.word)
            .unwrap_or_else(|| romanize(&e.word));

        let mut word_keys: Vec<String> = Vec::with_capacity(1 + e.aliases.len());
        let rk = loose_key(&r);
        if !rk.is_empty() {
            word_keys.push(rk);
        }
        if !e.aliases.is_empty() {
            let has_ksha = e.word.contains("\u{0915}\u{094D}\u{0937}");
            for alias in &e.aliases {
                let ak = loose_key_with_mode(alias, has_ksha);
                if !ak.is_empty() && !word_keys.iter().any(|existing| existing == &ak) {
                    word_keys.push(ak);
                }
            }
        }

        let mut quality = 0.0_f64;
        let mut nasal_checked = false;
        let mut has_nasal_mark = false;
        for k in &word_keys {
            for q_idx in 0..q_count {
                let qk = &query_keys[q_idx];
                let q = similarity_with_scratch(qk, k, scratch);
                if q > quality {
                    quality = q;
                }
                if let Some(ref with_nasal) = query_with_nasal[q_idx] {
                    if k == with_nasal {
                        if !nasal_checked {
                            has_nasal_mark =
                                e.word.contains(CANDRABINDU) || e.word.contains(ANUSVARA);
                            nasal_checked = true;
                        }
                        if has_nasal_mark && OMITTED_NASAL_QUALITY > quality {
                            quality = OMITTED_NASAL_QUALITY;
                        }
                    }
                }
                if let Some(ref elided) = query_elided[q_idx] {
                    if k == elided && GLIDE_ELIDED_QUALITY > quality {
                        quality = GLIDE_ELIDED_QUALITY;
                    }
                }
            }
        }
        if let Some(ref typo_map) = typo_quality_by_word {
            if let Some(&tq) = typo_map.get(&e.word) {
                if tq > quality {
                    quality = tq;
                }
            }
        }
        if !listed.is_empty() && listed.iter().any(|lw| lw == &e.word) {
            quality = quality.max(LISTED_SPELLING_QUALITY);
        }
        if quality < MIN_MATCH_QUALITY {
            continue;
        }
        let has_trailing_schwa = r.ends_with('a') && !r.ends_with("aa");
        let auto_exact = if lower == r {
            true
        } else {
            let r_no_schwa = if has_trailing_schwa {
                &r[..r.len() - 1]
            } else {
                r.as_str()
            };
            lower == r_no_schwa
                || lower == single_vowel_roman(&r)
                || (has_trailing_schwa && lower == single_vowel_roman(r_no_schwa))
        };
        let explicit_alias = e.aliases.iter().any(|a| a == &lower);

        // Only pay for starter_entries check when needed by `isDanglingBoundVerbStem` or
        // `isShortFormOfLargeDictionary` (or when starter_entries is small).
        let may_need_core_flag = {
            let char_len = e.word.chars().count();
            (char_len <= 2) || ((2..=4).contains(&char_len) && e.word.ends_with(VIRAMA))
        };
        let in_core_lexicon = if may_need_core_flag {
            starter_entries.iter().any(|se| se.word == e.word)
        } else {
            false
        };

        result.push(RomanMatch {
            entry: e,
            quality,
            explicit_alias,
            auto_exact,
            romanization: r,
            in_core_lexicon,
            listed_spelling: false,
        });
    }

    if !listed.is_empty() {
        prefer_listed(&listed, &mut result);
    }
    result
}

fn prefer_listed(listed: &[String], matches: &mut [RomanMatch]) {
    let Some(at) = listed
        .iter()
        .find_map(|word| matches.iter().position(|m| m.entry.word == *word))
    else {
        return;
    };
    let m_freq = matches[at].entry.frequency;
    let has_rival = matches.iter().enumerate().any(|(idx, it)| {
        idx != at
            && (it.is_exact() || (it.quality >= RIVAL_QUALITY && it.entry.frequency >= m_freq))
            && !listed.iter().any(|lw| lw == &it.entry.word)
            && it.entry.frequency >= RIVAL_FREQUENCY
    });
    if has_rival {
        return;
    }
    matches[at].quality = 1.0;
    matches[at].listed_spelling = true;
}

fn elide_intervocalic_y(key: &str) -> Option<String> {
    let b = key.as_bytes();
    if b.len() < 4 || !b.contains(&b'y') {
        return None;
    }
    let mut out: Vec<u8> = Vec::with_capacity(b.len());
    let mut changed = false;
    for i in 0..b.len() {
        if b[i] == b'y'
            && i > 0
            && i + 1 < b.len()
            && matches!(b[i - 1], b'a' | b'e' | b'i' | b'o' | b'u')
            && b[i + 1] == b'e'
        {
            changed = true;
            continue;
        }
        out.push(b[i]);
    }
    if changed && out.len() >= 3 {
        String::from_utf8(out).ok()
    } else {
        None
    }
}

// -----------------------------------------------------------------------------
// Scoring & ordering helpers
// -----------------------------------------------------------------------------

#[inline]
pub fn frequency_norm(frequency: u16) -> f64 {
    (1.0 + f64::from(frequency)).ln() / 1001.0_f64.ln()
}

pub fn softmax(scores: &[f64]) -> Vec<f64> {
    let n = scores.len();
    if n == 0 {
        return Vec::new();
    }
    let mut max = scores[0];
    for &v in &scores[1..] {
        if v > max {
            max = v;
        }
    }
    let mut exps = Vec::with_capacity(n);
    let mut sum = 0.0;
    for &v in scores {
        let e = (v - max).exp();
        exps.push(e);
        sum += e;
    }
    for e in &mut exps {
        *e /= sum;
    }
    exps
}

/// Pool order of entries under eligibility config (`NepaliCoreLexicon.entryOrder`).
pub fn entry_order(a: &LexiconEntry, b: &LexiconEntry, tiers_enabled: bool) -> Ordering {
    let ra = rank_class(a.flags, tiers_enabled);
    let rb = rank_class(b.flags, tiers_enabled);
    ra.cmp(&rb)
        .then_with(|| b.frequency.cmp(&a.frequency))
        .then_with(|| cmp_utf16(&a.word, &b.word))
}

#[inline]
pub const fn rank_class(flags: u8, tiers_enabled: bool) -> u8 {
    if !tiers_enabled {
        return if (flags & FLAG_EXTENDED_VOCABULARY) != 0 {
            1
        } else {
            0
        };
    }
    match LexiconTier::of_flags(flags) {
        LexiconTier::Unclassified
        | LexiconTier::Common
        | LexiconTier::Inflected
        | LexiconTier::ProperNoun
        | LexiconTier::BoundMarker => 0,
        LexiconTier::Rare | LexiconTier::Regional => 1,
        LexiconTier::Unverified => 2,
        LexiconTier::Fragment | LexiconTier::Misspelling => 3,
    }
}

/// Lexicographical comparison in UTF-16 code-unit order, matching Kotlin/JVM `String.compareTo`.
#[inline]
pub fn cmp_utf16(a: &str, b: &str) -> Ordering {
    // Fast path: if both strings contain only BMP characters (or ASCII), UTF-8 byte order equals
    // Unicode scalar order equals UTF-16 code-unit order!
    if !a.bytes().any(|byte| byte >= 0xF0) && !b.bytes().any(|byte| byte >= 0xF0) {
        return a.cmp(b);
    }
    a.encode_utf16().cmp(b.encode_utf16())
}

#[inline]
fn is_lexicon_offensive(lexicon: &dyn NepaliLexiconStore, word: &str) -> bool {
    lexicon
        .flags_of(word)
        .is_some_and(|f| (f & FLAG_POSSIBLY_OFFENSIVE) != 0)
}

#[inline]
fn is_english_locale_tag(locale_tag: &str) -> bool {
    let trimmed = locale_tag.trim();
    let head = trimmed
        .split('_')
        .next()
        .unwrap_or(trimmed)
        .split('-')
        .next()
        .unwrap_or(trimmed);
    head.eq_ignore_ascii_case("en")
}

fn is_dangling_bound_verb_stem(word: &str, in_core_lexicon: bool) -> bool {
    if in_core_lexicon {
        return false;
    }
    let chars: Vec<char> = word.chars().collect();
    if chars.len() < 2 || chars.len() > 4 {
        return false;
    }
    if chars[chars.len() - 1] != VIRAMA {
        return false;
    }
    let before = chars[chars.len() - 2];
    !matches!(before, '\u{0928}' | '\u{0938}' | '\u{0924}' | '\u{0926}')
}

fn is_short_form_of_large_dictionary(
    entry: &LexiconEntry,
    in_core_lexicon: bool,
    penalized: bool,
) -> bool {
    !in_core_lexicon && penalized && entry.word.encode_utf16().count() <= 2
}

#[inline]
fn is_first_person_plural(word: Option<&str>) -> bool {
    matches!(word, Some("हामी" | "हामीले"))
}

#[inline]
fn is_second_person_verb(word: &str) -> bool {
    word.ends_with("छौ") || word.ends_with("यौ") || word.ends_with("ेनौ")
}

// -----------------------------------------------------------------------------
// Postposition `ma` disambiguation
// -----------------------------------------------------------------------------

fn clause_introducers_before_pronoun_ma() -> &'static HashSet<&'static str> {
    static SET: OnceLock<HashSet<&'static str>> = OnceLock::new();
    SET.get_or_init(|| {
        [
            "आज",
            "भोलि",
            "हिजो",
            "पर्सि",
            "अस्ति",
            "अहिले",
            "अब",
            "पहिले",
            "पहिला",
            "सधैं",
            "सधैँ",
            "अनि",
            "तर",
            "र",
            "वा",
            "कि",
            "यदि",
            "किनभने",
            "किनकि",
            "त्यसैले",
            "यसैले",
            "त्यसपछि",
            "यसपछि",
            "नत्र",
            "जब",
            "तब",
            "सायद",
            "पक्कै",
            "पक्का",
            "खासमा",
            "वास्तवमा",
            "साँच्चै",
            "हो",
            "होइन",
            "हैन",
            "छ",
            "छु",
            "छौ",
            "छौं",
            "छन्",
            "छैन",
            "थियो",
            "थिएँ",
            "भयो",
            "नमस्ते",
            "नमस्कार",
            "हजुर",
            "धन्यवाद",
            "ल",
            "अँ",
            "खै",
            "अरे",
            "हस्",
            "सञ्चै",
            "सन्चै",
            "ठीक",
            "ठिक",
            "ठिकै",
            "पनि",
            "त",
            "न",
            "नि",
            "नै",
            "के",
            "किन",
            "कहिले",
            "कस्तो",
            "कसरी",
            "कति",
            "कहाँ",
            "कता",
            "मेरो",
            "तिम्रो",
            "हाम्रो",
            "तपाईंको",
            "को",
            "का",
            "की",
            "ले",
            "लाई",
            "मा",
            "बाट",
            "सँग",
            "देखि",
            "सम्म",
            "तिर",
            "लागि",
            "पछि",
            "अघि",
            "भन्दा",
            "दाइ",
            "दिदी",
            "भाइ",
            "बहिनी",
            "साथी",
            "आमा",
            "बाबा",
            "बुवा",
            "सर",
            "म्याडम",
        ]
        .into_iter()
        .collect()
    })
}

fn latin_non_nominal_before_ma() -> &'static HashSet<&'static str> {
    static SET: OnceLock<HashSet<&'static str>> = OnceLock::new();
    SET.get_or_init(|| {
        [
            "and",
            "or",
            "but",
            "if",
            "so",
            "then",
            "now",
            "today",
            "tomorrow",
            "yes",
            "no",
            "ok",
            "okay",
            "hi",
            "hello",
            "hey",
            "bye",
            "bro",
            "sir",
            "madam",
            "sorry",
            "thanks",
            "please",
            "maybe",
            "sure",
            "actually",
            "basically",
            "anyway",
        ]
        .into_iter()
        .collect()
    })
}

fn should_prefer_postposition_ma(previous: Option<&str>) -> bool {
    let Some(prev) = previous else {
        return false;
    };
    if prev.is_empty() {
        return false;
    }
    let last = prev.chars().next_back().unwrap_or(' ');
    if matches!(last, '।' | '.' | '?' | '!' | ',' | ';') {
        return false;
    }
    if contains_devanagari(prev) {
        if clause_introducers_before_pronoun_ma().contains(prev) {
            return false;
        }
        if prev.ends_with("छु")
            || prev.ends_with("छौ")
            || prev.ends_with("छौं")
            || prev.ends_with("छन्")
            || prev.ends_with("यो")
            || prev.ends_with("एँ")
            || prev.ends_with("दै")
            || prev.ends_with("एर")
            || prev.ends_with("होस्")
            || prev.ends_with("नु")
            || (prev.ends_with("न") && prev.encode_utf16().count() <= 4)
        {
            return false;
        }
        return prev.encode_utf16().count() >= 2;
    }
    let lower_prev = prev.to_lowercase();
    lower_prev.len() >= 2
        && lower_prev.bytes().all(|b| b.is_ascii_lowercase())
        && !latin_non_nominal_before_ma().contains(lower_prev.as_str())
}

// -----------------------------------------------------------------------------
// Language-model context evidence (mirrors NepaliTypingLanguageModel.addContextEvidence)
// -----------------------------------------------------------------------------

fn add_lm_context_evidence(
    model: &dyn LanguageModelStore,
    config: TypingLanguageModelConfig,
    scores: &mut HashMap<String, f64>,
    previous: Option<&str>,
    prev_prev: Option<&str>,
) {
    let weight = config.roman_context_weight;
    if weight <= 0.0 || previous.is_none() || scores.len() < 2 {
        return;
    }
    let prev = previous.unwrap_or("");
    let mut state = LM_NO_HISTORY;
    if let Some(pp) = prev_prev {
        let pp_norm = normalize_devanagari(pp.trim());
        state = model.next_state(state, model.word_id(&pp_norm));
    }
    let prev_norm = normalize_devanagari(prev.trim());
    state = model.next_state(state, model.word_id(&prev_norm));
    if state == LM_NO_HISTORY {
        return;
    }

    let mut ranked: Vec<(String, f64)> = scores.iter().map(|(k, &v)| (k.clone(), v)).collect();
    ranked.sort_by(|a, b| b.1.total_cmp(&a.1).then_with(|| cmp_utf16(&a.0, &b.0)));
    let cap = config.roman_context_cap;
    for (word, _) in ranked.into_iter().take(config.roman_context_candidates) {
        if !contains_devanagari(&word) {
            continue;
        }
        let id = model.word_id(&word);
        if id == 0 {
            continue;
        }
        let lift = model.log_prob(state, id) - model.log_prob(LM_NO_HISTORY, id);
        if lift > 0.0 {
            let evidence = f64::from(lift).min(cap);
            if evidence > 0.0 {
                if let Some(v) = scores.get_mut(&word) {
                    *v += weight * evidence;
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// Default RomanContextRule (mirrors RomanContextRule.DEFAULT + PreviousWordKinds.isNumber)
// -----------------------------------------------------------------------------

fn apply_default_context_rule(
    config: RomanContextConfig,
    scores: &mut HashMap<String, f64>,
    previous: Option<&str>,
) {
    if config.number_follower_boost <= 0.0 || scores.len() < 2 {
        return;
    }
    let Some(prev) = previous else {
        return;
    };
    if !previous_word_is_number(prev) {
        return;
    }
    for (word, score) in scores.iter_mut() {
        if contains_devanagari(word) && numbers::is_follower(word) {
            *score += config.number_follower_boost;
        }
    }
}

/// Mirrors `PreviousWordKinds.isNumber`.
pub fn previous_word_is_number(previous: &str) -> bool {
    let text = match previous_word_letters_of(previous) {
        None => return true,
        Some("") => return false,
        Some(t) => t,
    };
    let normalized = normalize_devanagari(text);
    let word = strip_shaping_joiners(&normalized);
    if !contains_devanagari(&word) {
        return false;
    }
    !is_particle_or_copula(&word) && (is_numeral_root(&word) || numbers::value_of(&word).is_some())
}

fn previous_word_letters_of(previous: &str) -> Option<&str> {
    let text = previous.trim();
    if text.is_empty() {
        return Some("");
    }
    if text == "<num>" {
        return None;
    }
    let mut last_digit_end: Option<usize> = None;
    for (idx, c) in text.char_indices() {
        if numbers::is_digit(c) {
            last_digit_end = Some(idx + c.len_utf8());
        }
    }
    let Some(after_digit) = last_digit_end else {
        return Some(text);
    };
    let rest = &text[after_digit..];
    for (rel_idx, c) in rest.char_indices() {
        if ('\u{0900}'..='\u{097F}').contains(&c) && !numbers::is_digit(c) {
            return Some(&rest[rel_idx..]);
        }
    }
    None
}

/// Mirrors `NepaliWordForms.lookupKey`: removes ZWJ/ZWNJ except eyelash joiner after `र्`.
fn strip_shaping_joiners(word: &str) -> String {
    let chars: Vec<char> = word.chars().collect();
    let mut needs_copy = false;
    for i in 0..chars.len() {
        let c = chars[i];
        if (c == ZWJ || c == ZWNJ) && !is_eyelash_joiner(&chars, i) {
            needs_copy = true;
            break;
        }
    }
    if !needs_copy {
        return word.to_owned();
    }
    let mut out = String::with_capacity(word.len());
    for i in 0..chars.len() {
        let c = chars[i];
        if (c == ZWJ || c == ZWNJ) && !is_eyelash_joiner(&chars, i) {
            continue;
        }
        out.push(c);
    }
    out
}

#[inline]
fn is_eyelash_joiner(chars: &[char], idx: usize) -> bool {
    chars[idx] == ZWJ && idx >= 2 && chars[idx - 1] == VIRAMA && chars[idx - 2] == LETTER_RA
}

fn is_particle_or_copula(word: &str) -> bool {
    static SET: OnceLock<HashSet<&'static str>> = OnceLock::new();
    SET.get_or_init(|| {
        [
            "पनि",
            "अनि",
            "तर",
            "किन",
            "भने",
            "यदि",
            "कि",
            "वा",
            "र",
            "त",
            "न",
            "ल",
            "नि",
            "नै",
            "रे",
            "है",
            "क्यारे",
            "तथा",
            "एवं",
            "अथवा",
            "किनभने",
            "तापनि",
            "यद्यपि",
            "मात्र",
            "मात्रै",
            "लागि",
            "निम्ति",
            "चाहिँ",
            "भनेर",
            "को",
            "का",
            "की",
            "कै",
            "मा",
            "मै",
            "ले",
            "लाई",
            "बाट",
            "सँग",
            "सँगै",
            "हरू",
            "हरु",
            "द्वारा",
            "भन्दा",
            "मेरो",
            "मेरा",
            "मेरी",
            "मेरै",
            "तेरो",
            "तेरा",
            "तेरी",
            "हाम्रो",
            "हाम्रा",
            "हाम्री",
            "तिम्रो",
            "तिम्रा",
            "तिम्री",
            "मलाई",
            "तँलाई",
            "छ",
            "हो",
            "छन्",
            "हुन्",
            "छैन",
            "होइन",
            "थियो",
            "थिए",
            "माफ",
            "ज्यू",
            "जी",
        ]
        .into_iter()
        .collect()
    })
    .contains(word)
}

fn is_numeral_root(word: &str) -> bool {
    static SET: OnceLock<HashSet<&'static str>> = OnceLock::new();
    SET.get_or_init(|| {
        [
            "एक",
            "दुई",
            "तीन",
            "चार",
            "पाँच",
            "छ",
            "सात",
            "आठ",
            "नौ",
            "दस",
            "दश",
            "एघार",
            "बाह्र",
            "तेह्र",
            "चौध",
            "पन्ध्र",
            "सोह्र",
            "सत्र",
            "अठार",
            "उन्नाइस",
            "उन्नाईस",
            "बिस",
            "बीस",
            "तीस",
            "तिस",
            "चालीस",
            "चालिस",
            "पचास",
            "साठी",
            "सत्तरी",
            "असी",
            "नब्बे",
            "दर्जन",
            "सय",
            "हजार",
            "लाख",
            "करोड",
            "अर्ब",
            "पच्चीस",
            "पच्चिस",
            "कति",
            "यति",
            "त्यति",
            "उति",
            "जति",
            "केही",
            "धेरै",
            "थुप्रै",
            "अनेक",
            "प्रत्येक",
            "हरेक",
            "दोब्बर",
            "डेढ",
            "अढाई",
        ]
        .into_iter()
        .collect()
    })
    .contains(word)
}

// -----------------------------------------------------------------------------
// RomanizedSentenceTransliterator (mirrors RomanizedSentenceTransliterator.kt)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq)]
pub struct SentenceToken {
    pub raw: String,
    pub is_word: bool,
    pub selected: String,
    pub candidates: Vec<Candidate>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct SentenceResult {
    pub output: String,
    pub tokens: Vec<SentenceToken>,
}

/// Transliterates running Romanized text word by word, mirroring
/// `RomanizedSentenceTransliterator.transliterate`.
#[allow(clippy::too_many_arguments)]
pub fn transliterate_sentence(
    transliterator: &dyn TransliteratorEngine,
    input: &str,
    choices: &HashMap<usize, String>,
    max_candidates: usize,
    allow_possibly_offensive: bool,
    mode: TransliterationMode,
    lexicon: &dyn NepaliLexiconStore,
    english: Option<&dyn EnglishLexiconStore>,
    morphology: &dyn MorphologyAnalyzer,
    language_model: Option<&dyn LanguageModelStore>,
    overlay: Option<&dyn OverlayView>,
    cancel: Option<CancelCheck<'_>>,
) -> CoreResult<SentenceResult> {
    let raw_tokens = tokenize_sentence(input);
    let mut output = String::with_capacity(input.len());
    let mut tokens = Vec::with_capacity(raw_tokens.len());
    for (index, (raw, is_sep)) in raw_tokens.into_iter().enumerate() {
        if let Some(c) = cancel {
            c.check()?;
        }
        let token = if is_sep {
            SentenceToken {
                selected: raw.to_owned(),
                raw: raw.to_owned(),
                is_word: false,
                candidates: Vec::new(),
            }
        } else {
            let (previous, before_previous) = previous_two_words(&output, "");
            let ctx = TranslitContext {
                romanized_word: raw,
                previous_word: previous.as_deref(),
                previous_previous_word: before_previous.as_deref(),
                max_candidates,
                allow_possibly_offensive,
                mode,
                lexicon,
                english,
                morphology,
                language_model,
                overlay,
            };
            let candidates = transliterator.transliterate(&ctx, cancel)?;
            let selected = if let Some(ch) = choices.get(&index) {
                ch.clone()
            } else if let Some(auto) = candidates.iter().find(|c| c.is_auto_commit) {
                auto.text.clone()
            } else {
                raw.to_owned()
            };
            SentenceToken {
                raw: raw.to_owned(),
                is_word: true,
                selected,
                candidates,
            }
        };
        output.push_str(&token.selected);
        tokens.push(token);
    }
    Ok(SentenceResult { output, tokens })
}

#[inline]
fn is_js_space(c: char) -> bool {
    matches!(
        c,
        ' ' | '\t' | '\n' | '\r' | '\u{000B}' | '\u{000C}' | '\u{00A0}' | '\u{1680}' | '\u{2000}'
            ..='\u{200A}'
                | '\u{2028}'
                | '\u{2029}'
                | '\u{202F}'
                | '\u{205F}'
                | '\u{3000}'
                | '\u{FEFF}'
    )
}

#[inline]
fn is_sentence_mark(c: char) -> bool {
    matches!(
        c,
        '.' | ',' | '!' | '?' | ';' | ':' | '(' | ')' | '"' | '\'' | '\u{0964}'
    )
}

#[inline]
fn is_address_trail_punct(c: char) -> bool {
    matches!(
        c,
        '.' | ',' | '!' | '?' | ';' | ':' | ')' | ']' | '"' | '\''
    )
}

#[inline]
fn is_url_body_char(c: char) -> bool {
    !is_js_space(c) && !matches!(c, '"' | '\'' | '<' | '>')
}

/// Checks if `slice[end..]` satisfies `ADDRESS_END = (?=[.,!?;:)\]"']*(?:[SPACE]|$))`.
fn satisfies_address_end(s: &str, byte_pos: usize) -> bool {
    let mut rest = s[byte_pos..].chars();
    for c in rest.by_ref() {
        if is_address_trail_punct(c) {
            continue;
        }
        return is_js_space(c);
    }
    true
}

/// Hand-written scanner matching `RomanizedSentenceTransliterator.TOKEN` regex exactly.
pub fn tokenize_sentence(input: &str) -> Vec<(&str, bool)> {
    let mut out = Vec::new();
    let mut pos = 0usize;
    let n = input.len();
    while pos < n {
        let rest = &input[pos..];
        let first = rest.chars().next().unwrap_or(' ');

        // 1. [SPACE]+
        if is_js_space(first) {
            let mut end = pos;
            for (rel, c) in rest.char_indices() {
                if is_js_space(c) {
                    end = pos + rel + c.len_utf8();
                } else {
                    break;
                }
            }
            out.push((&input[pos..end], true));
            pos = end;
            continue;
        }

        // 2. https?://[^SPACE"'<>]+? ADDRESS_END
        if let Some(end) = match_prefixed_url(input, pos, "https://")
            .or_else(|| match_prefixed_url(input, pos, "http://"))
        {
            out.push((&input[pos..end], false));
            pos = end;
            continue;
        }

        // 3. www\.[^SPACE"'<>]+? ADDRESS_END
        if let Some(end) = match_prefixed_url(input, pos, "www.") {
            out.push((&input[pos..end], false));
            pos = end;
            continue;
        }

        // 4. [A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}
        if let Some(end) = match_email(input, pos) {
            out.push((&input[pos..end], false));
            pos = end;
            continue;
        }

        // 5. [@#][A-Za-z0-9_-]+(?:\.[A-Za-z0-9_-]+)*
        if let Some(end) = match_handle(input, pos) {
            out.push((&input[pos..end], false));
            pos = end;
            continue;
        }

        // 6. v?[0-9]+(?:\.[0-9]+)+(?:-[A-Za-z0-9.-]+)?
        if let Some(end) = match_version(input, pos) {
            out.push((&input[pos..end], false));
            pos = end;
            continue;
        }

        // 7. [0-9]+:[0-9]+
        if let Some(end) = match_colon_time(input, pos) {
            out.push((&input[pos..end], false));
            pos = end;
            continue;
        }

        // 8. [A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+(?:/[^SPACE"'<>]*?)? ADDRESS_END
        if let Some(end) = match_domain(input, pos) {
            out.push((&input[pos..end], false));
            pos = end;
            continue;
        }

        // 9. [^SPACE MARK]+
        if !is_sentence_mark(first) {
            let mut end = pos;
            for (rel, c) in rest.char_indices() {
                if !is_js_space(c) && !is_sentence_mark(c) {
                    end = pos + rel + c.len_utf8();
                } else {
                    break;
                }
            }
            out.push((&input[pos..end], false));
            pos = end;
            continue;
        }

        // 10. [MARK]+
        let mut end = pos;
        for (rel, c) in rest.char_indices() {
            if is_sentence_mark(c) {
                end = pos + rel + c.len_utf8();
            } else {
                break;
            }
        }
        out.push((&input[pos..end], true));
        pos = end;
    }
    out
}

fn match_prefixed_url(input: &str, pos: usize, prefix: &str) -> Option<usize> {
    let rest = &input[pos..];
    if !rest.starts_with(prefix) {
        return None;
    }
    let body_start = pos + prefix.len();
    let body_rest = &input[body_start..];
    // Lazy +?: find the shortest non-empty run of url_body_char ending at ADDRESS_END.
    for (rel, c) in body_rest.char_indices() {
        if !is_url_body_char(c) {
            return None;
        }
        let end = body_start + rel + c.len_utf8();
        if satisfies_address_end(input, end) {
            return Some(end);
        }
    }
    None
}

fn match_email(input: &str, pos: usize) -> Option<usize> {
    let b = input.as_bytes();
    let n = b.len();
    let mut i = pos;
    while i < n
        && (b[i].is_ascii_alphanumeric() || matches!(b[i], b'.' | b'_' | b'%' | b'+' | b'-'))
    {
        i += 1;
    }
    if i == pos || i >= n || b[i] != b'@' {
        return None;
    }
    i += 1;
    let domain_start = i;
    while i < n && (b[i].is_ascii_alphanumeric() || matches!(b[i], b'.' | b'-')) {
        i += 1;
    }
    // Backtrack from greedy end to find `\.[A-Za-z]{2,}` at the end of domain.
    let mut end = i;
    while end > domain_start {
        if let Some(dot) = b[domain_start..end].iter().rposition(|&c| c == b'.') {
            let dot_abs = domain_start + dot;
            if dot_abs > domain_start {
                let tld = &b[dot_abs + 1..end];
                if tld.len() >= 2 && tld.iter().all(u8::is_ascii_alphabetic) {
                    return Some(end);
                }
            }
        }
        end -= 1;
    }
    None
}

fn match_handle(input: &str, pos: usize) -> Option<usize> {
    let b = input.as_bytes();
    let n = b.len();
    if pos >= n || !matches!(b[pos], b'@' | b'#') {
        return None;
    }
    let mut i = pos + 1;
    let seg_start = i;
    while i < n && (b[i].is_ascii_alphanumeric() || matches!(b[i], b'_' | b'-')) {
        i += 1;
    }
    if i == seg_start {
        return None;
    }
    while i + 1 < n && b[i] == b'.' {
        let mut j = i + 1;
        while j < n && (b[j].is_ascii_alphanumeric() || matches!(b[j], b'_' | b'-')) {
            j += 1;
        }
        if j == i + 1 {
            break;
        }
        i = j;
    }
    Some(i)
}

fn match_version(input: &str, pos: usize) -> Option<usize> {
    let b = input.as_bytes();
    let n = b.len();
    let mut i = pos;
    if i < n && b[i] == b'v' {
        i += 1;
    }
    let d1 = i;
    while i < n && b[i].is_ascii_digit() {
        i += 1;
    }
    if i == d1 {
        return None;
    }
    let mut dot_groups = 0usize;
    while i + 1 < n && b[i] == b'.' && b[i + 1].is_ascii_digit() {
        i += 1;
        while i < n && b[i].is_ascii_digit() {
            i += 1;
        }
        dot_groups += 1;
    }
    if dot_groups == 0 {
        return None;
    }
    if i + 1 < n && b[i] == b'-' {
        let mut j = i + 1;
        while j < n && (b[j].is_ascii_alphanumeric() || matches!(b[j], b'.' | b'-')) {
            j += 1;
        }
        if j > i + 1 {
            i = j;
        }
    }
    Some(i)
}

fn match_colon_time(input: &str, pos: usize) -> Option<usize> {
    let b = input.as_bytes();
    let n = b.len();
    let mut i = pos;
    while i < n && b[i].is_ascii_digit() {
        i += 1;
    }
    if i == pos || i >= n || b[i] != b':' {
        return None;
    }
    i += 1;
    let m_start = i;
    while i < n && b[i].is_ascii_digit() {
        i += 1;
    }
    if i == m_start {
        None
    } else {
        Some(i)
    }
}

fn match_domain(input: &str, pos: usize) -> Option<usize> {
    let b = input.as_bytes();
    let n = b.len();
    let mut i = pos;
    let seg1_start = i;
    while i < n && (b[i].is_ascii_alphanumeric() || b[i] == b'-') {
        i += 1;
    }
    if i == seg1_start {
        return None;
    }
    let mut label_ends: Vec<usize> = Vec::new();
    while i + 1 < n && b[i] == b'.' && (b[i + 1].is_ascii_alphanumeric() || b[i + 1] == b'-') {
        i += 1;
        while i < n && (b[i].is_ascii_alphanumeric() || b[i] == b'-') {
            i += 1;
        }
        label_ends.push(i);
    }
    if label_ends.is_empty() {
        return None;
    }
    // Try longest label chain first (matching greedy `(?:\.[A-Za-z0-9-]+)+`).
    for &dom_end in label_ends.iter().rev() {
        if dom_end < n && b[dom_end] == b'/' {
            // Optional path `(?:/[^SPACE"'<>]*?)?` (lazy) + ADDRESS_END.
            let path_start = dom_end + 1;
            if satisfies_address_end(input, path_start) {
                return Some(path_start);
            }
            for (rel, c) in input[path_start..].char_indices() {
                if !is_url_body_char(c) {
                    break;
                }
                let end = path_start + rel + c.len_utf8();
                if satisfies_address_end(input, end) {
                    return Some(end);
                }
            }
        }
        if satisfies_address_end(input, dom_end) {
            return Some(dom_end);
        }
    }
    None
}
