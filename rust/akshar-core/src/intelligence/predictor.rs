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

//! Conservative Devanagari word completion and next-word prediction.
//!
//! Mirrors `NepaliWordPredictor.kt`.

use std::collections::{HashMap, HashSet};

use crate::error::CoreResult;
use crate::intelligence::autocorrect::{TypingLanguageModel, TypingLanguageModelConfig};
use crate::intelligence::context::{PreviousWordKinds, RomanContextConfig};
use crate::intelligence::helpers::{
    cmp_utf16, contains_devanagari, frequency_norm, kotlin_trim, normalize_devanagari, softmax,
    OrderedMap,
};
use crate::intelligence::morphology::{is_word_flags, NepaliMorphologyEngine, Spelling};
use crate::intelligence::number_helpers::{is_number_follower, number_followers};
use crate::traits::{IntelligenceContext, WordPredictorTrait};
use crate::types::{CancelCheck, Candidate, CandidateKind, CandidateUse, LexiconFeature};

const POOL_MARGIN: usize = 32;
pub const NUMBER_FOLLOWER_WEIGHT: u32 = 12;
const FOLLOWER_ORDER_LIMIT: usize = 64;
const COMPLETION_FREQUENCY_WEIGHT: f64 = 2.0;

pub const EXPLICIT_PERSONAL_BOOST: f64 = 1.0;
pub const LEARNED_PERSONAL_BOOST: f64 = 0.50;
pub const MAX_USAGE_BOOST: f64 = 0.60;
pub const MAX_TOTAL_PERSONAL_BOOST: f64 = 1.15;

pub const PARTICIPLE_SUFFIXES: &[&str] = &["इरहेको", "इरहेका", "इरहेकी", "दै", "एको", "एका", "एकी"];
pub const PARTICIPLE_AUXILIARIES: &[(&str, u32)] =
    &[("छ", 55), ("थियो", 45), ("छैन", 40), ("छन्", 35), ("छु", 30)];

/// Conservative Devanagari word completion and next-word predictor (`NepaliWordPredictor.kt`).
#[derive(Debug, Default)]
pub struct NepaliWordPredictor {
    lm_config: TypingLanguageModelConfig,
}

impl NepaliWordPredictor {
    pub fn new() -> Self {
        Self {
            lm_config: TypingLanguageModelConfig::default(),
        }
    }

    pub fn with_lm_config(lm_config: TypingLanguageModelConfig) -> Self {
        Self { lm_config }
    }

    /// Scales counted phrase weights (`1..=255`) onto the `15..=80` pair scale (`scaledPhraseWeight`).
    pub fn scaled_phrase_weight(weight: u16) -> u32 {
        let clamped = u32::from(weight.clamp(1, 255));
        if clamped <= 100 {
            15 + (clamped * 50) / 100
        } else {
            65 + ((clamped - 100) * 15) / 155
        }
    }

    fn shipped_next_words(
        &self,
        previous: &str,
        prev_prev: Option<&str>,
        max_candidates: usize,
        ctx: &IntelligenceContext<'_>,
        active_overlay: Option<&dyn crate::traits::OverlayView>,
    ) -> Vec<Candidate> {
        let mut combined: OrderedMap<u32> = OrderedMap::new();
        for (w, weight) in ctx.lexicon.next_word_weights(prev_prev, previous) {
            combined.insert(w, weight);
        }
        for (w, mw) in ctx.lexicon.mwe_next_words(previous, max_candidates * 2) {
            let add = Self::scaled_phrase_weight(mw);
            let next_val = combined.get(&w).copied().unwrap_or(0) + add;
            combined.insert(w, next_val);
        }
        if let Some(ov) = active_overlay {
            for (w, ubw) in ov.user_next_words(previous, max_candidates * 2) {
                let next_val = combined.get(&w).copied().unwrap_or(0) + u32::from(ubw);
                combined.insert(w, next_val);
            }
        }

        let followers = number_followers(previous, max_candidates);
        for (i, follower) in followers.into_iter().enumerate() {
            if !combined.contains_key(&follower) {
                let w = NUMBER_FOLLOWER_WEIGHT.saturating_sub(i as u32).max(1);
                combined.insert(follower, w);
            }
        }

        if combined.is_empty() {
            if !Self::is_participle_expecting_auxiliary(previous, ctx.lexicon) {
                return Vec::new();
            }
            for &(aux, weight) in PARTICIPLE_AUXILIARIES {
                let rec = ctx
                    .morphology
                    .recognise(aux, ctx.lexicon, None, false, false);
                let is_rec = if rec.is_personal {
                    true
                } else if rec.is_listed {
                    is_word_flags(rec.flags, ctx.lexicon)
                } else {
                    rec.spelling
                        .is_some_and(|s| Spelling::from_wire_level(s) <= Spelling::Variant)
                        && rec.weight > ctx.lexicon.eligibility_config().weak_form_max_weight
                };
                if is_rec {
                    combined.insert(aux.to_owned(), weight);
                }
            }
        }

        struct NextWord {
            word: String,
            weight: u32,
            frequency: u16,
        }
        let mut ranked: Vec<NextWord> = Vec::with_capacity(combined.len());
        for (word, &weight) in combined.iter() {
            if active_overlay.is_some_and(|ov| ov.is_blocked(word)) {
                continue;
            }
            let known = ctx
                .morphology
                .recognise(word, ctx.lexicon, active_overlay, false, false);
            let cand_use = ctx.morphology.candidate_use_of(
                &known,
                ctx.lexicon,
                LexiconFeature::NextWordPrediction,
                ctx.allow_possibly_offensive,
            );
            if cand_use.is_some_and(|u| u < CandidateUse::Penalized) {
                continue;
            }
            ranked.push(NextWord {
                word: word.to_owned(),
                weight,
                frequency: known.weight,
            });
        }

        ranked.sort_by(|a, b| {
            b.weight
                .cmp(&a.weight)
                .then_with(|| b.frequency.cmp(&a.frequency))
                .then_with(|| cmp_utf16(&a.word, &b.word))
        });

        // Keep number engine follower order within equal-weight runs after a number.
        if ranked.len() >= 2 && PreviousWordKinds::is_number(previous) {
            let mut order: Option<Vec<String>> = None;
            let mut start = 0usize;
            while start < ranked.len() {
                let mut end = start + 1;
                while end < ranked.len() && ranked[end].weight == ranked[start].weight {
                    end += 1;
                }
                if end - start > 1 {
                    let places: Vec<usize> = (start..end)
                        .filter(|&i| is_number_follower(&ranked[i].word))
                        .collect();
                    if places.len() > 1 {
                        let engine_order = order.get_or_insert_with(|| {
                            number_followers(previous, FOLLOWER_ORDER_LIMIT)
                        });
                        let mut picked: Vec<(usize, String, u32, u16)> = places
                            .iter()
                            .map(|&idx| {
                                let pos = engine_order
                                    .iter()
                                    .position(|w| w == &ranked[idx].word)
                                    .unwrap_or(usize::MAX);
                                (
                                    pos,
                                    ranked[idx].word.clone(),
                                    ranked[idx].weight,
                                    ranked[idx].frequency,
                                )
                            })
                            .collect();
                        picked.sort_by_key(|t| t.0);
                        for (k, (_, w, wt, freq)) in picked.into_iter().enumerate() {
                            ranked[places[k]] = NextWord {
                                word: w,
                                weight: wt,
                                frequency: freq,
                            };
                        }
                    }
                }
                start = end;
            }
        }

        ranked.truncate(max_candidates);
        let total: f64 = ranked.iter().map(|r| f64::from(r.weight)).sum();
        ranked
            .into_iter()
            .map(|r| Candidate {
                text: r.word,
                secondary_text: None,
                raw_typed_text: None,
                confidence: if total > 0.0 {
                    f64::from(r.weight) / total
                } else {
                    0.0
                },
                kind: CandidateKind::Word,
                is_auto_commit: false,
                is_verbatim: false,
                is_eligible_for_user_removal: false,
            })
            .collect()
    }

    fn is_participle_expecting_auxiliary(
        word: &str,
        lexicon: &dyn crate::traits::NepaliLexiconStore,
    ) -> bool {
        let Some((_, suffix)) = NepaliMorphologyEngine::decompose_devanagari(word, lexicon) else {
            return false;
        };
        PARTICIPLE_SUFFIXES.contains(&suffix.as_str())
    }
}

impl WordPredictorTrait for NepaliWordPredictor {
    fn predict_completions(
        &self,
        prefix: &str,
        previous_word: Option<&str>,
        previous_previous_word: Option<&str>,
        max_candidates: usize,
        ctx: &IntelligenceContext<'_>,
        cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<Vec<Candidate>> {
        if max_candidates == 0 {
            return Ok(Vec::new());
        }
        if let Some(c) = cancel {
            c.check()?;
        }
        let active_overlay = ctx.overlay.filter(|ov| ov.has_active_data());
        let norm_prefix = normalize_devanagari(kotlin_trim(prefix));
        let previous = previous_word
            .map(kotlin_trim)
            .filter(|s| !s.is_empty())
            .map(|s| normalize_devanagari(s).into_owned());
        let prev_prev = previous_previous_word
            .map(kotlin_trim)
            .filter(|s| !s.is_empty())
            .map(|s| normalize_devanagari(s).into_owned());
        if norm_prefix.is_empty() {
            return match previous.as_deref() {
                Some(prev) => {
                    self.predict_next_words(prev, prev_prev.as_deref(), max_candidates, ctx, cancel)
                }
                None => Ok(Vec::new()),
            };
        }

        let expansion = if max_candidates >= 2 {
            active_overlay.and_then(|ov| ov.expansion_for(&norm_prefix))
        } else {
            None
        };
        if !contains_devanagari(&norm_prefix) {
            return Ok(expansion
                .map(|exp| {
                    vec![Candidate {
                        text: exp,
                        secondary_text: None,
                        raw_typed_text: None,
                        confidence: 1.0,
                        kind: CandidateKind::Word,
                        is_auto_commit: false,
                        is_verbatim: false,
                        is_eligible_for_user_removal: false,
                    }]
                })
                .unwrap_or_default());
        }

        let mut pool: OrderedMap<u16> = OrderedMap::new();
        let mut penalized_words: HashSet<String> = HashSet::new();
        let mut judged: HashSet<String> = HashSet::new();
        let mut rejected: HashSet<String> = HashSet::new();

        for e in ctx
            .lexicon
            .words_with_prefix(&norm_prefix, max_candidates + POOL_MARGIN)
        {
            judged.insert(e.word.clone());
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
                rejected.insert(e.word);
                continue;
            }
            if use_level == CandidateUse::Penalized {
                penalized_words.insert(e.word.clone());
            }
            pool.insert(e.word, e.frequency);
        }

        let mut mwe_weights: HashMap<String, u16> = HashMap::new();
        if let Some(ref prev) = previous {
            for (w, _) in ctx.lexicon.next_word_weights(prev_prev.as_deref(), prev) {
                if w.starts_with(norm_prefix.as_ref()) {
                    let freq = pool
                        .get(&w)
                        .copied()
                        .unwrap_or(0)
                        .max(ctx.lexicon.frequency_of(&w));
                    pool.insert(w, freq);
                }
            }
            let mwe_next = ctx.lexicon.mwe_next_words(prev, POOL_MARGIN);
            for (w, mw) in mwe_next {
                mwe_weights.insert(w.clone(), mw);
                if w.starts_with(norm_prefix.as_ref()) && contains_devanagari(&w) {
                    let freq = pool
                        .get(&w)
                        .copied()
                        .unwrap_or(0)
                        .max(ctx.lexicon.frequency_of(&w));
                    pool.insert(w, freq);
                }
            }
            if let Some(ov) = active_overlay {
                for (w, _) in ov.user_next_words(prev, POOL_MARGIN) {
                    if w.starts_with(norm_prefix.as_ref()) && contains_devanagari(&w) {
                        let freq = pool
                            .get(&w)
                            .copied()
                            .unwrap_or(0)
                            .max(ctx.lexicon.frequency_of(&w));
                        pool.insert(w, freq);
                    }
                }
            }
        }

        if let Some(ov) = active_overlay {
            for p in ov.personal_words_with_prefix(&norm_prefix, usize::MAX) {
                if contains_devanagari(&p.word) {
                    let freq = pool.get(&p.word).copied().unwrap_or(0).max(p.frequency);
                    penalized_words.remove(&p.word);
                    pool.insert(p.word, freq);
                }
            }
        }

        if let Some(c) = cancel {
            c.check()?;
        }

        let completion_margin = ctx.lexicon.eligibility_config().completion_margin;
        let after_number = previous
            .as_deref()
            .is_some_and(PreviousWordKinds::is_number);
        let completion_follower_boost =
            RomanContextConfig::number_follower_boost_for(COMPLETION_FREQUENCY_WEIGHT);

        let mut scored: Vec<(String, f64)> = Vec::with_capacity(pool.len());
        for (w, &freq) in pool.iter() {
            let allowed = if judged.contains(w) {
                true
            } else {
                match ctx.lexicon.entry(w) {
                    Some(entry) => {
                        let is_personal =
                            active_overlay.is_some_and(|ov| ov.is_personal_word(&entry.word));
                        ctx.lexicon
                            .eligibility_of_flags(
                                entry.flags,
                                LexiconFeature::WordCompletion,
                                ctx.allow_possibly_offensive,
                                is_personal,
                            )
                            .candidate_use
                            >= CandidateUse::Penalized
                    }
                    None => true,
                }
            };
            if !allowed || rejected.contains(w) || active_overlay.is_some_and(|ov| ov.is_blocked(w))
            {
                continue;
            }
            let mut s = COMPLETION_FREQUENCY_WEIGHT * frequency_norm(freq);
            if after_number && is_number_follower(w) {
                s += completion_follower_boost;
            }
            if penalized_words.contains(w) {
                s -= completion_margin;
            }
            if w == norm_prefix.as_ref() {
                s -= 0.5;
            }
            if let Some(ref prev) = previous {
                let bw = ctx.lexicon.bigram_weight(prev, w);
                if bw > 0 {
                    s += 1.5 + f64::from(bw) / 100.0;
                }
                if let Some(ref pp) = prev_prev {
                    let tw = ctx.lexicon.trigram_weight(pp, prev, w);
                    if tw > 0 {
                        s += 2.0 + 1.2 * f64::from(tw) / 100.0;
                    }
                }
                if let Some(&mw) = mwe_weights.get(w) {
                    if mw > 0 {
                        let mwe_norm = if mw <= 100 {
                            f64::from(mw) / 100.0
                        } else {
                            1.0 + (f64::from(mw.min(255) - 100) / 155.0) * 0.25
                        };
                        s += 1.0 + 0.65 * mwe_norm;
                    }
                }
                if let Some(ov) = active_overlay {
                    let ubw = ov.user_bigram_weight(prev, w);
                    if ubw > 0 {
                        s += 1.2 + f64::from(ubw) / 100.0;
                    }
                }
            }
            if let Some(ov) = active_overlay {
                let personal_boost = match ov.personal_word(w) {
                    None => 0.0,
                    Some(pe) if pe.is_explicit => EXPLICIT_PERSONAL_BOOST,
                    Some(_) => LEARNED_PERSONAL_BOOST,
                };
                let usage_boost = ov.word_usage_boost(w).min(MAX_USAGE_BOOST);
                let total_personal = (personal_boost + usage_boost).min(MAX_TOTAL_PERSONAL_BOOST);
                if total_personal > 0.0 {
                    s += total_personal;
                }
            }
            scored.push((w.to_owned(), s));
        }

        scored.sort_by(|a, b| b.1.total_cmp(&a.1).then_with(|| cmp_utf16(&a.0, &b.0)));
        let take_n = if expansion.is_some() {
            max_candidates - 1
        } else {
            max_candidates
        };
        scored.truncate(take_n);

        let raw_scores: Vec<f64> = scored.iter().map(|s| s.1).collect();
        let conf = softmax(&raw_scores);
        let mut out = Vec::with_capacity(scored.len() + usize::from(expansion.is_some()));
        if let Some(exp) = expansion {
            out.push(Candidate {
                text: exp,
                secondary_text: None,
                raw_typed_text: None,
                confidence: 1.0,
                kind: CandidateKind::Word,
                is_auto_commit: false,
                is_verbatim: false,
                is_eligible_for_user_removal: false,
            });
        }
        for (i, (w, _)) in scored.into_iter().enumerate() {
            out.push(Candidate {
                text: w,
                secondary_text: None,
                raw_typed_text: None,
                confidence: conf[i],
                kind: CandidateKind::Word,
                is_auto_commit: false,
                is_verbatim: false,
                is_eligible_for_user_removal: false,
            });
        }
        Ok(out)
    }

    fn predict_next_words(
        &self,
        previous_word: &str,
        previous_previous_word: Option<&str>,
        max_candidates: usize,
        ctx: &IntelligenceContext<'_>,
        cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<Vec<Candidate>> {
        if max_candidates == 0 {
            return Ok(Vec::new());
        }
        if let Some(c) = cancel {
            c.check()?;
        }
        let active_overlay = ctx.overlay.filter(|ov| ov.has_active_data());
        let previous = normalize_devanagari(kotlin_trim(previous_word));
        if previous.is_empty() {
            return Ok(Vec::new());
        }
        let prev_prev = previous_previous_word
            .map(kotlin_trim)
            .filter(|s| !s.is_empty())
            .map(|s| normalize_devanagari(s).into_owned());
        let shipped = self.shipped_next_words(
            &previous,
            prev_prev.as_deref(),
            max_candidates,
            ctx,
            active_overlay,
        );
        let Some(lm) = ctx.language_model else {
            return Ok(shipped);
        };
        let tlm = TypingLanguageModel::with_config(lm, self.lm_config);
        Ok(tlm.fill_next_words(
            shipped,
            max_candidates,
            &previous,
            prev_prev.as_deref(),
            ctx.lexicon,
            ctx.morphology,
            active_overlay,
            ctx.allow_possibly_offensive,
        ))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::intelligence::context::PreviousWordKinds;

    #[test]
    fn previous_word_kind_detects_number_and_pronoun() {
        assert!(PreviousWordKinds::is_number("१२३"));
        assert!(PreviousWordKinds::is_number("पचास"));
        assert_eq!(
            PreviousWordKinds::context_token("१२३").as_deref(),
            Some("<num>")
        );
        assert_eq!(PreviousWordKinds::context_token("म").as_deref(), Some("म"));
    }

    #[test]
    fn cancel_token_aborts_predictor() {
        use crate::dictionary::StubNepaliLexicon;
        use crate::intelligence::StubMorphologyAnalyzer;
        use crate::CancelToken;

        let lex = StubNepaliLexicon::default();
        let morph = StubMorphologyAnalyzer;
        let ctx = IntelligenceContext {
            lexicon: &lex,
            language_model: None,
            morphology: &morph,
            overlay: None,
            allow_possibly_offensive: false,
        };
        let pred = NepaliWordPredictor::new();
        let token = CancelToken::new();
        let gen0 = token.current();
        token.cancel_and_bump();
        let err = pred.predict_completions("न", None, None, 5, &ctx, Some(token.check_for(gen0)));
        assert!(err.is_err());
        let err2 = pred.predict_next_words("म", None, 5, &ctx, Some(token.check_for(gen0)));
        assert!(err2.is_err());
    }
}
