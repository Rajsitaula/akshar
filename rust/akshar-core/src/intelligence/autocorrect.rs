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

//! Conservative Devanagari spelling correction, Bakaman key adjacency, and typing LM helpers.
//!
//! Mirrors `BakamanKeyMapper.kt`, `NepaliAutocorrectEngine.kt`, and the typing-side helpers of
//! `lm/NepaliTypingLanguageModel.kt` and `lm/NepaliLmText.kt`.

use std::cmp::Ordering;
use std::collections::{HashMap, HashSet};
use std::sync::{OnceLock, RwLock};

use crate::error::CoreResult;
use crate::intelligence::edit_distance::{
    distance, distance_utf16_with_bufs, distance_with_scratch, EditDistanceScratch, EXCEEDED,
};
use crate::intelligence::helpers::{
    char_len, cmp_utf16, contains_devanagari, devanagari_skeleton, frequency_norm, is_consonant,
    is_independent_vowel, is_joiner, kotlin_trim, normalize_devanagari, softmax, utf16_len,
    OrderedMap, ANUSVARA, CANDRABINDU, OM, VIRAMA,
};
use crate::intelligence::morphology::{
    is_recognition_only, is_word_flags, NepaliMorphology, Spelling,
};
use crate::intelligence::number_helpers::is_protected_number;
use crate::traits::{
    AutocorrectEngineTrait, AutocorrectRequest, IntelligenceContext, LanguageModelStore,
    MorphologyAnalyzer, NepaliLexiconStore, OverlayView,
};
use crate::types::{
    CancelCheck, Candidate, CandidateKind, CandidateUse, EligibilityConfig, LexiconEntry,
    LexiconFeature, LexiconTier, SpellingCorrection, SpellingLevel, FLAG_EXTENDED_VOCABULARY,
};

// -----------------------------------------------------------------------------
// BakamanKeyMapper (mirrors BakamanKeyMapper.kt)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum BakamanVariant {
    MppTraditional,
    PreetiHalfConsonant,
}

const BAKAMAN_NORMAL: &[(char, &str)] = &[
    ('`', "\u{091E}"),
    ('1', "\u{0967}"),
    ('2', "\u{0968}"),
    ('3', "\u{0969}"),
    ('4', "\u{096A}"),
    ('5', "\u{096B}"),
    ('6', "\u{096C}"),
    ('7', "\u{096D}"),
    ('8', "\u{096E}"),
    ('9', "\u{096F}"),
    ('0', "\u{0966}"),
    ('-', "\u{0914}"),
    ('=', "\u{200D}"),
    ('q', "\u{0924}\u{094D}\u{0930}"),
    ('w', "\u{0927}"),
    ('e', "\u{092D}"),
    ('r', "\u{091A}"),
    ('t', "\u{0924}"),
    ('y', "\u{0925}"),
    ('u', "\u{0917}"),
    ('i', "\u{0937}"),
    ('o', "\u{092F}"),
    ('p', "\u{0909}"),
    ('[', "\u{0930}\u{094D}"),
    (']', "\u{0947}"),
    ('\\', "\u{094D}"),
    ('a', "\u{092C}"),
    ('s', "\u{0915}"),
    ('d', "\u{092E}"),
    ('f', "\u{093E}"),
    ('g', "\u{0928}"),
    ('h', "\u{091C}"),
    ('j', "\u{0935}"),
    ('k', "\u{092A}"),
    ('l', "\u{093F}"),
    (';', "\u{0938}"),
    ('\'', "\u{0941}"),
    ('z', "\u{0936}"),
    ('x', "\u{0939}"),
    ('c', "\u{0905}"),
    ('v', "\u{0916}"),
    ('b', "\u{0926}"),
    ('n', "\u{0932}"),
    ('m', "\u{0903}"),
    (',', "\u{093D}"),
    ('.', "\u{0964}"),
    ('/', "\u{0930}"),
];

const BAKAMAN_SHIFT: &[(char, &str)] = &[
    ('~', "\u{0965}"),
    ('!', "\u{091C}\u{094D}\u{091E}"),
    ('@', "\u{0908}"),
    ('#', "\u{0918}"),
    ('$', "\u{0926}\u{094D}\u{0927}"),
    ('%', "\u{091B}"),
    ('^', "\u{091F}"),
    ('&', "\u{0920}"),
    ('*', "\u{0921}"),
    ('(', "\u{0922}"),
    (')', "\u{0923}"),
    ('_', "\u{0913}"),
    ('+', "\u{200C}"),
    ('Q', "\u{0924}\u{094D}\u{0924}"),
    ('W', "\u{0921}\u{094D}\u{0922}"),
    ('E', "\u{0910}"),
    ('R', "\u{0926}\u{094D}\u{0935}"),
    ('T', "\u{091F}\u{094D}\u{091F}"),
    ('Y', "\u{0920}\u{094D}\u{0920}"),
    ('U', "\u{090A}"),
    ('I', "\u{0915}\u{094D}\u{0937}"),
    ('O', "\u{0907}"),
    ('P', "\u{090F}"),
    ('{', "\u{0943}"),
    ('}', "\u{0948}"),
    ('|', "\u{0902}"),
    ('A', "\u{0906}"),
    ('S', "\u{0919}\u{094D}\u{0915}"),
    ('D', "\u{0919}\u{094D}\u{0917}"),
    ('F', "\u{0901}"),
    ('G', "\u{0926}\u{094D}\u{0926}"),
    ('H', "\u{091D}"),
    ('J', "\u{094B}"),
    ('K', "\u{092B}"),
    ('L', "\u{0940}"),
    (':', "\u{091F}\u{094D}\u{0920}"),
    ('"', "\u{0942}"),
    ('Z', "\u{0915}\u{094D}\u{0915}"),
    ('X', "\u{0939}\u{094D}\u{092E}"),
    ('C', "\u{090B}"),
    ('V', "\u{0950}"),
    ('B', "\u{094C}"),
    ('N', "\u{0926}\u{094D}\u{092F}"),
    ('M', "\u{0921}\u{094D}\u{0921}"),
    ('<', "\u{0919}"),
    ('>', "\u{0936}\u{094D}\u{0930}"),
    ('?', "\u{0930}\u{0941}"),
];

const BAKAMAN_PREETI_OVERRIDES: &[(char, &str)] = &[
    ('W', "\u{0927}\u{094D}"),
    ('R', "\u{091A}\u{094D}"),
    ('T', "\u{0924}\u{094D}"),
    ('Y', "\u{0925}\u{094D}"),
    ('S', "\u{0915}\u{094D}"),
    ('D', "\u{092E}\u{094D}"),
    ('G', "\u{0928}\u{094D}"),
    (':', "\u{0938}\u{094D}"),
    ('Z', "\u{0936}\u{094D}"),
    ('X', "\u{0939}\u{094D}"),
    ('N', "\u{0932}\u{094D}"),
];

pub struct BakamanKeyMapper;

impl BakamanKeyMapper {
    pub const KEY_COUNT: usize = 47;

    pub fn map_ascii_key(key: char, variant: BakamanVariant) -> Option<&'static str> {
        if variant == BakamanVariant::PreetiHalfConsonant {
            if let Some(&(_, v)) = BAKAMAN_PREETI_OVERRIDES.iter().find(|&&(k, _)| k == key) {
                return Some(v);
            }
        }
        if let Some(&(_, v)) = BAKAMAN_NORMAL.iter().find(|&&(k, _)| k == key) {
            return Some(v);
        }
        BAKAMAN_SHIFT
            .iter()
            .find(|&&(k, _)| k == key)
            .map(|&(_, v)| v)
    }

    pub fn normal_keys() -> Vec<char> {
        BAKAMAN_NORMAL.iter().map(|&(k, _)| k).collect()
    }

    pub fn shift_keys() -> Vec<char> {
        BAKAMAN_SHIFT.iter().map(|&(k, _)| k).collect()
    }
}

// -----------------------------------------------------------------------------
// TypingLanguageModel helper (mirrors lm/NepaliTypingLanguageModel.kt)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ModelNextWordRule {
    LexiconWords,
    AnyModelWord,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct TypingLanguageModelConfig {
    pub fill_next_words: bool,
    pub next_word_rule: ModelNextWordRule,
    pub next_word_needs_seen_context: bool,
    pub next_word_scan: usize,
    pub roman_context_weight: f64,
    pub roman_context_cap: f64,
    pub roman_context_candidates: usize,
    pub replacement_margin: f64,
}

impl Default for TypingLanguageModelConfig {
    fn default() -> Self {
        Self {
            fill_next_words: true,
            next_word_rule: ModelNextWordRule::LexiconWords,
            next_word_needs_seen_context: true,
            next_word_scan: 48,
            roman_context_weight: 0.0,
            roman_context_cap: 4.0,
            roman_context_candidates: 16,
            replacement_margin: 0.0,
        }
    }
}

pub struct TypingLanguageModel<'a> {
    pub model: &'a dyn LanguageModelStore,
    pub config: TypingLanguageModelConfig,
}

impl<'a> TypingLanguageModel<'a> {
    pub const NO_HISTORY: u64 = 0;
    pub const UNKNOWN_WORD_ID: u32 = 0;

    pub fn new(model: &'a dyn LanguageModelStore) -> Self {
        Self {
            model,
            config: TypingLanguageModelConfig::default(),
        }
    }

    pub fn with_config(
        model: &'a dyn LanguageModelStore,
        config: TypingLanguageModelConfig,
    ) -> Self {
        Self { model, config }
    }

    pub fn state_after(&self, previous_previous: Option<&str>, previous: Option<&str>) -> u64 {
        let mut state = Self::NO_HISTORY;
        let Some(prev) = previous else {
            return state;
        };
        if let Some(pp) = previous_previous {
            state = self.model.next_state(state, self.id_of(pp));
        }
        self.model.next_state(state, self.id_of(prev))
    }

    fn id_of(&self, word: &str) -> u32 {
        let norm = normalize_devanagari(kotlin_trim(word));
        self.model.word_id(&norm)
    }

    pub fn replacement_stands(
        &self,
        typed: &str,
        replacement: &str,
        previous: Option<&str>,
        previous_previous: Option<&str>,
    ) -> bool {
        let state = self.state_after(previous_previous, previous);
        let gain = self.log_prob_of(state, replacement) - self.log_prob_of(state, typed);
        f64::from(gain) >= self.config.replacement_margin
    }

    fn log_prob_of(&self, state: u64, word: &str) -> f32 {
        let id = self.model.word_id(word);
        if id == Self::UNKNOWN_WORD_ID {
            self.model.unknown_word_log_prob(state, word)
        } else {
            self.model.log_prob(state, id)
        }
    }

    #[allow(clippy::too_many_arguments)]
    pub fn fill_next_words(
        &self,
        offered: Vec<Candidate>,
        max_candidates: usize,
        previous: &str,
        previous_previous: Option<&str>,
        lexicon: &dyn NepaliLexiconStore,
        morphology: &dyn MorphologyAnalyzer,
        overlay: Option<&dyn OverlayView>,
        allow_possibly_offensive: bool,
    ) -> Vec<Candidate> {
        if !self.config.fill_next_words || offered.len() >= max_candidates {
            return offered;
        }
        let state = self.state_after(previous_previous, Some(previous));
        if self.config.next_word_needs_seen_context && state == Self::NO_HISTORY {
            return offered;
        }
        let mut out: Option<Vec<Candidate>> = None;
        let mut ceiling = offered.last().map_or(1.0, |c| c.confidence);
        for prediction in self.model.predict(state, self.config.next_word_scan) {
            let word = &prediction.word;
            if !is_lm_model_word(word) {
                continue;
            }
            if offered.iter().any(|c| c.text == *word)
                || out
                    .as_ref()
                    .is_some_and(|v| v.iter().any(|c| c.text == *word))
            {
                continue;
            }
            if overlay.is_some_and(|ov| ov.is_blocked(word)) {
                continue;
            }
            let rec = morphology.recognise(word, lexicon, overlay, false, false);
            let cand_use = morphology.candidate_use_of(
                &rec,
                lexicon,
                LexiconFeature::NextWordPrediction,
                allow_possibly_offensive,
            );
            match cand_use {
                None => {
                    if self.config.next_word_rule != ModelNextWordRule::AnyModelWord {
                        continue;
                    }
                }
                Some(u) if u < CandidateUse::Penalized => continue,
                Some(_) => {}
            }
            ceiling = ceiling.min(f64::from(prediction.log_prob).exp());
            let filled = out.get_or_insert_with(|| offered.clone());
            filled.push(Candidate {
                text: prediction.word,
                secondary_text: None,
                raw_typed_text: None,
                confidence: ceiling,
                kind: CandidateKind::Word,
                is_auto_commit: false,
                is_verbatim: false,
                is_eligible_for_user_removal: false,
            });
            if filled.len() >= max_candidates {
                break;
            }
        }
        out.unwrap_or(offered)
    }

    pub fn context_evidence(&self, state: u64, word: &str) -> f64 {
        if state == Self::NO_HISTORY {
            return 0.0;
        }
        let id = self.model.word_id(word);
        if id == Self::UNKNOWN_WORD_ID {
            return 0.0;
        }
        let lift = self.model.log_prob(state, id) - self.model.log_prob(Self::NO_HISTORY, id);
        if lift > 0.0 {
            f64::from(lift)
        } else {
            0.0
        }
    }

    pub fn add_context_evidence(
        &self,
        scores: &mut [(String, f64)],
        previous: Option<&str>,
        previous_previous: Option<&str>,
    ) {
        let weight = self.config.roman_context_weight;
        if weight <= 0.0 || previous.is_none() || scores.len() < 2 {
            return;
        }
        let state = self.state_after(previous_previous, previous);
        if state == Self::NO_HISTORY {
            return;
        }
        let cap = self.config.roman_context_cap;
        let mut order: Vec<usize> = (0..scores.len()).collect();
        order.sort_by(|&a, &b| {
            scores[b]
                .1
                .total_cmp(&scores[a].1)
                .then_with(|| cmp_utf16(&scores[a].0, &scores[b].0))
        });
        for idx in order.into_iter().take(self.config.roman_context_candidates) {
            if !contains_devanagari(&scores[idx].0) {
                continue;
            }
            let evidence = self.context_evidence(state, &scores[idx].0).min(cap);
            if evidence > 0.0 {
                scores[idx].1 += weight * evidence;
            }
        }
    }
}

/// Mirrors `NepaliLmText.isModelWord`.
pub fn is_lm_model_word(word: &str) -> bool {
    let len = utf16_len(word);
    if len == 0 || len > 32 {
        return false;
    }
    let mut has_base = false;
    for c in word.chars() {
        if is_joiner(c) {
            continue;
        }
        let is_word_letter =
            ('\u{0900}'..='\u{0963}').contains(&c) || ('\u{0971}'..='\u{097F}').contains(&c);
        if !is_word_letter {
            return false;
        }
        if is_consonant(c) || is_independent_vowel(c) || c == OM {
            has_base = true;
        }
    }
    has_base
}

// -----------------------------------------------------------------------------
// NepaliAutocorrectEngine (mirrors NepaliAutocorrectEngine.kt)
// -----------------------------------------------------------------------------

pub const PHONETIC_CONFUSION_COST: f64 = 0.35;
pub const VIRAMA_EDIT_COST: f64 = 0.45;
pub const CONJUNCT_CONFUSION_COST: f64 = 0.45;
pub const ADJACENT_KEY_COST: f64 = 0.5;
pub const NASAL_EDIT_COST: f64 = 0.55;
pub const GENERAL_EDIT_COST: f64 = 1.0;
pub const DEFAULT_AUTO_COMMIT_THRESHOLD: f64 = 0.85;
pub const MIN_AUTOCORRECT_LETTERS: usize = 2;
pub const MIN_AUTOCORRECT_CODE_UNITS: usize = 4;

const PERSONAL_BOOST: f64 = 0.6;
const ALIAS_CONFIDENCE: f64 = 0.97;
const USAGE_TIEBREAK_WEIGHT: f64 = 0.35;
const AMBIGUITY_MARGIN: f64 = 0.25;
const CORRECTION_POOL: usize = 8;
const PREFIX_POOL: usize = 6;
const BINARY_SKELETON_POOL: usize = 96;
const BINARY_VARIANT_SKELETON_POOL: usize = 48;
const STANDARD_SPELLING_SCORE: f64 = 4.0;

const SUB_GENERAL: u8 = 0;
const SUB_CONFUSABLE: u8 = 1;
const SUB_ADJACENT: u8 = 2;

const CONFUSION_GROUPS: &[&str] = &[
    "\u{092C}\u{0935}",
    "\u{0938}\u{0936}\u{0937}",
    "\u{093F}\u{0940}",
    "\u{0941}\u{0942}",
    "\u{0947}\u{0948}",
    "\u{094B}\u{094C}",
    "\u{0907}\u{0908}",
    "\u{0909}\u{090A}",
    "\u{0923}\u{0928}",
    "\u{0924}\u{091F}",
    "\u{0925}\u{0920}",
    "\u{0926}\u{0921}",
    "\u{0927}\u{0922}",
    "\u{0902}\u{0901}",
];

const CONJUNCT_REWRITES: &[(&str, &str)] = &[
    ("\u{0927}\u{094D}\u{092F}", "\u{0926}\u{094D}\u{092F}"),
    ("\u{0927}", "\u{0926}\u{094D}\u{092F}"),
    ("\u{0926}\u{094D}\u{092F}", "\u{0927}"),
    ("\u{0926}", "\u{0926}\u{094D}\u{0935}"),
    ("\u{0926}\u{094D}\u{0935}", "\u{0926}"),
    ("\u{0926}", "\u{0926}\u{094D}\u{0926}"),
    ("\u{0926}\u{094D}\u{0926}", "\u{0926}"),
    ("\u{0924}", "\u{0924}\u{094D}\u{0924}"),
    ("\u{0924}\u{094D}\u{0924}", "\u{0924}"),
    ("\u{0915}", "\u{0915}\u{094D}\u{0915}"),
    ("\u{0915}\u{094D}\u{0915}", "\u{0915}"),
    ("\u{091B}", "\u{0915}\u{094D}\u{0937}"),
    ("\u{0915}\u{094D}\u{0937}", "\u{091B}"),
    ("\u{0917}\u{094D}\u{092F}", "\u{091C}\u{094D}\u{091E}"),
    ("\u{091C}\u{094D}\u{091E}", "\u{0917}\u{094D}\u{092F}"),
];

const KEY_ROWS: &[(&str, &str)] = &[
    ("`1234567890-=", "~!@#$%^&*()_+"),
    ("qwertyuiop[]\\", "QWERTYUIOP{}|"),
    ("asdfghjkl;'", "ASDFGHJKL:\""),
    ("zxcvbnm,./", "ZXCVBNM<>?"),
];

struct SubTables {
    deva_table: Vec<u8>,
    confusable: HashSet<u32>,
    adjacent: HashSet<u32>,
}

static SUB_TABLES: OnceLock<SubTables> = OnceLock::new();

#[inline]
const fn pair_u16(x: u16, y: u16) -> u32 {
    ((x as u32) << 16) | (y as u32)
}

fn sub_tables() -> &'static SubTables {
    SUB_TABLES.get_or_init(|| {
        let mut confusable = HashSet::new();
        for &g in CONFUSION_GROUPS {
            for x in g.chars() {
                for y in g.chars() {
                    if x != y {
                        confusable.insert(pair_u16(x as u16, y as u16));
                    }
                }
            }
        }

        let mut adjacent = HashSet::new();
        let single_out = |c: char| -> Option<u16> {
            let s = BakamanKeyMapper::map_ascii_key(c, BakamanVariant::MppTraditional)?;
            let mut it = s.encode_utf16();
            let first = it.next()?;
            if it.next().is_none() {
                Some(first)
            } else {
                None
            }
        };
        let mut link = |a: char, b: char| {
            let (Some(x), Some(y)) = (single_out(a), single_out(b)) else {
                return;
            };
            if x == y {
                return;
            }
            adjacent.insert(pair_u16(x, y));
            adjacent.insert(pair_u16(y, x));
        };
        for &(normal, shift) in KEY_ROWS {
            let n_chars: Vec<char> = normal.chars().collect();
            let s_chars: Vec<char> = shift.chars().collect();
            for i in 0..n_chars.len() {
                link(n_chars[i], s_chars[i]);
                if i + 1 < n_chars.len() {
                    link(n_chars[i], n_chars[i + 1]);
                    link(s_chars[i], s_chars[i + 1]);
                }
            }
        }

        let mut deva_table = vec![SUB_GENERAL; 128 * 128];
        for &pv in &adjacent {
            let x = (pv >> 16) as u16;
            let y = (pv & 0xFFFF) as u16;
            if (0x0900..=0x097F).contains(&x) && (0x0900..=0x097F).contains(&y) {
                deva_table[(x - 0x0900) as usize * 128 + (y - 0x0900) as usize] = SUB_ADJACENT;
            }
        }
        for &g in CONFUSION_GROUPS {
            for x in g.chars() {
                let xi = x as u32;
                if !(0x0900..=0x097F).contains(&xi) {
                    continue;
                }
                for y in g.chars() {
                    if x == y {
                        continue;
                    }
                    let yi = y as u32;
                    if (0x0900..=0x097F).contains(&yi) {
                        deva_table[(xi - 0x0900) as usize * 128 + (yi - 0x0900) as usize] =
                            SUB_CONFUSABLE;
                    }
                }
            }
        }

        SubTables {
            deva_table,
            confusable,
            adjacent,
        }
    })
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum SpellingConfidence {
    Unrecognised,
    Weak,
    Recognised,
}

/// Extra weak-word tuning knobs that exist on Kotlin `LexiconEligibilityConfig`
/// but are not yet on frozen `types::EligibilityConfig`.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct WeakWordPolicyExtras {
    pub weak_typed_word_min_neighbour_frequency: u16,
    pub weak_typed_word_max_edit_cost: f64,
    pub recognition_only_neighbour_max_edit_cost: f64,
    pub recognition_only_missing_conjunct_member: bool,
}

impl Default for WeakWordPolicyExtras {
    fn default() -> Self {
        Self {
            weak_typed_word_min_neighbour_frequency: 350,
            weak_typed_word_max_edit_cost: 0.60,
            recognition_only_neighbour_max_edit_cost: 0.0,
            recognition_only_missing_conjunct_member: false,
        }
    }
}

struct MaskedEntry {
    entry: LexiconEntry,
    lo_mask: u64,
    hi_mask: u64,
}

struct StarterBucketsCache {
    fingerprint: (usize, Option<String>, Option<String>),
    by_length: HashMap<usize, Vec<MaskedEntry>>,
}

struct TypedWordInfo {
    valid: bool,
    weak: bool,
    weight: u16,
}

/// Conservative Devanagari autocorrect engine (`NepaliAutocorrectEngine.kt`).
pub struct NepaliAutocorrectEngine {
    extras: WeakWordPolicyExtras,
    lm_config: TypingLanguageModelConfig,
    starter_cache: RwLock<Option<StarterBucketsCache>>,
}

impl Default for NepaliAutocorrectEngine {
    fn default() -> Self {
        Self::new()
    }
}

impl std::fmt::Debug for NepaliAutocorrectEngine {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("NepaliAutocorrectEngine")
            .field("extras", &self.extras)
            .finish()
    }
}

impl NepaliAutocorrectEngine {
    pub fn new() -> Self {
        Self {
            extras: WeakWordPolicyExtras::default(),
            lm_config: TypingLanguageModelConfig::default(),
            starter_cache: RwLock::new(None),
        }
    }

    pub fn with_extras(extras: WeakWordPolicyExtras, lm_config: TypingLanguageModelConfig) -> Self {
        Self {
            extras,
            lm_config,
            starter_cache: RwLock::new(None),
        }
    }

    pub fn is_phonetic_confusion(x: char, y: char) -> bool {
        sub_tables()
            .confusable
            .contains(&pair_u16(x as u16, y as u16))
    }

    pub fn is_bakaman_neighbour(x: char, y: char) -> bool {
        sub_tables()
            .adjacent
            .contains(&pair_u16(x as u16, y as u16))
    }

    pub fn substitution_cost(x: u16, y: u16) -> f64 {
        let tables = sub_tables();
        if (0x0900..=0x097F).contains(&x) && (0x0900..=0x097F).contains(&y) {
            return match tables.deva_table[(x - 0x0900) as usize * 128 + (y - 0x0900) as usize] {
                SUB_CONFUSABLE => PHONETIC_CONFUSION_COST,
                SUB_ADJACENT => ADJACENT_KEY_COST,
                _ => GENERAL_EDIT_COST,
            };
        }
        let p = pair_u16(x, y);
        if tables.confusable.contains(&p) {
            PHONETIC_CONFUSION_COST
        } else if tables.adjacent.contains(&p) {
            ADJACENT_KEY_COST
        } else {
            GENERAL_EDIT_COST
        }
    }

    fn insert_delete_cost(c: u16) -> f64 {
        match c {
            0x094D => VIRAMA_EDIT_COST,
            0x0902 | 0x0901 => NASAL_EDIT_COST,
            _ => GENERAL_EDIT_COST,
        }
    }

    pub fn edit_cost(&self, typed: &str, candidate: &str, max_cost: f64) -> f64 {
        let a = normalize_devanagari(kotlin_trim(typed));
        let b = normalize_devanagari(kotlin_trim(candidate));
        let mut best = Self::raw_cost_stack(&a, &b, max_cost);
        if best > CONJUNCT_CONFUSION_COST && CONJUNCT_CONFUSION_COST <= max_cost {
            for variant in Self::conjunct_variants(&a) {
                if variant == b.as_ref() {
                    if CONJUNCT_CONFUSION_COST < best {
                        best = CONJUNCT_CONFUSION_COST;
                    }
                    continue;
                }
                let budget = max_cost.min(best) - CONJUNCT_CONFUSION_COST;
                if budget <= 0.0 {
                    continue;
                }
                let d = Self::raw_cost_stack(&variant, &b, budget);
                if d != EXCEEDED {
                    let total = CONJUNCT_CONFUSION_COST + d;
                    if total < best {
                        best = total;
                    }
                }
            }
        }
        best
    }

    fn raw_cost_stack(a: &str, b: &str, max_cost: f64) -> f64 {
        distance(
            a,
            b,
            max_cost,
            Self::substitution_cost,
            |c, _| Self::insert_delete_cost(c),
            |c, _| Self::insert_delete_cost(c),
            GENERAL_EDIT_COST,
        )
    }

    fn raw_cost(a: &str, b: &str, max_cost: f64, scratch: &mut EditDistanceScratch) -> f64 {
        distance_with_scratch(
            a,
            b,
            max_cost,
            scratch,
            Self::substitution_cost,
            |c, _| Self::insert_delete_cost(c),
            |c, _| Self::insert_delete_cost(c),
            GENERAL_EDIT_COST,
        )
    }

    fn raw_cost_preencoded_a(
        a_u16: &[u16],
        b: &str,
        max_cost: f64,
        scratch: &mut EditDistanceScratch,
    ) -> f64 {
        scratch.b_utf16.clear();
        scratch.b_utf16.extend(b.encode_utf16());
        let needed = scratch.b_utf16.len() + 1;
        scratch.ensure_row_len(needed);
        distance_utf16_with_bufs(
            a_u16,
            &scratch.b_utf16,
            max_cost,
            &mut scratch.buf0,
            &mut scratch.buf1,
            &mut scratch.buf2,
            Self::substitution_cost,
            |c, _| Self::insert_delete_cost(c),
            |c, _| Self::insert_delete_cost(c),
            GENERAL_EDIT_COST,
        )
    }

    pub fn lacks_one_conjunct_member(shorter: &str, longer: &str) -> bool {
        let s: Vec<char> = shorter.chars().collect();
        let l: Vec<char> = longer.chars().collect();
        if l.len() != s.len() + 2 {
            return false;
        }
        let mut prefix = 0usize;
        while prefix < s.len() && s[prefix] == l[prefix] {
            prefix += 1;
        }
        let mut suffix = 0usize;
        while suffix < s.len() - prefix && s[s.len() - 1 - suffix] == l[l.len() - 1 - suffix] {
            suffix += 1;
        }
        if prefix + suffix != s.len() {
            return false;
        }
        let first = l[prefix];
        let second = l[prefix + 1];
        let before = if prefix > 0 {
            Some(l[prefix - 1])
        } else {
            None
        };
        let after = if prefix + 2 < l.len() {
            Some(l[prefix + 2])
        } else {
            None
        };
        if first == VIRAMA && is_consonant(second) {
            before.is_some_and(is_consonant)
        } else if is_consonant(first) && second == VIRAMA {
            after.is_some_and(is_consonant)
        } else {
            false
        }
    }

    pub fn standard_spelling(
        &self,
        typed: &str,
        lexicon: &dyn NepaliLexiconStore,
        morphology: &dyn MorphologyAnalyzer,
        overlay: Option<&dyn OverlayView>,
    ) -> Option<String> {
        let active_overlay = overlay.filter(|ov| ov.has_active_data());
        let word = normalize_devanagari(kotlin_trim(typed));
        Self::standard_of(&word, lexicon, morphology, active_overlay)
    }

    fn standard_of(
        word: &str,
        lexicon: &dyn NepaliLexiconStore,
        morphology: &dyn MorphologyAnalyzer,
        active_overlay: Option<&dyn OverlayView>,
    ) -> Option<String> {
        let known = morphology.recognise(word, lexicon, active_overlay, true, false);
        if known.is_listed
            || known.is_personal
            || known.spelling != Some(SpellingLevel::Alternative)
        {
            return None;
        }
        NepaliMorphology::standard_form(word, lexicon, active_overlay)
            .filter(|std| active_overlay.is_none_or(|ov| !ov.is_blocked(std)))
    }

    pub fn spelling_confidence(
        &self,
        typed: &str,
        lexicon: &dyn NepaliLexiconStore,
        morphology: &dyn MorphologyAnalyzer,
        overlay: Option<&dyn OverlayView>,
    ) -> SpellingConfidence {
        let active_overlay = overlay.filter(|ov| ov.has_active_data());
        let word = normalize_devanagari(kotlin_trim(typed));
        let info = self.typed_word(&word, lexicon, morphology, active_overlay);
        if info.weak {
            SpellingConfidence::Weak
        } else if info.valid {
            SpellingConfidence::Recognised
        } else {
            SpellingConfidence::Unrecognised
        }
    }

    fn typed_word(
        &self,
        word: &str,
        lexicon: &dyn NepaliLexiconStore,
        morphology: &dyn MorphologyAnalyzer,
        active_overlay: Option<&dyn OverlayView>,
    ) -> TypedWordInfo {
        let policy = lexicon.eligibility_config();
        let exact_entry = lexicon.entry(word);
        let typed_eligibility = exact_entry.as_ref().map(|e| {
            let is_personal = active_overlay.is_some_and(|ov| ov.is_personal_word(&e.word));
            lexicon.eligibility_of_flags(e.flags, LexiconFeature::Autocorrection, true, is_personal)
        });
        let is_weak_typed_word = match (&exact_entry, &typed_eligibility) {
            (Some(e), Some(el)) => {
                el.recognized
                    && el.candidate_use < CandidateUse::Normal
                    && e.frequency <= policy.weak_typed_word_max_frequency
            }
            _ => false,
        };
        let recognised = if exact_entry.is_none() {
            Some(morphology.recognise(word, lexicon, active_overlay, true, false))
        } else {
            None
        };
        let typed_form_weight = recognised
            .as_ref()
            .filter(|r| policy.weak_form_max_weight > 0 && r.is_weak_form)
            .map(|r| r.weight);
        let valid = match &recognised {
            Some(r) => {
                is_protected_number(word) || Self::is_wire_rec_known_for_autocorrect(r, lexicon)
            }
            None => self.is_valid_word(word, lexicon, morphology, active_overlay),
        };
        TypedWordInfo {
            valid,
            weak: is_weak_typed_word || typed_form_weight.is_some(),
            weight: exact_entry
                .as_ref()
                .map(|e| e.frequency)
                .or(typed_form_weight)
                .unwrap_or(0),
        }
    }

    fn is_wire_rec_known_for_autocorrect(
        rec: &crate::types::WordRecognition,
        lexicon: &dyn NepaliLexiconStore,
    ) -> bool {
        if rec.is_personal {
            return true;
        }
        if rec.is_listed {
            return is_word_flags(rec.flags, lexicon);
        }
        rec.spelling
            .is_some_and(|s| Spelling::from_wire_level(s) <= Spelling::Alternative)
    }

    fn with_starter_buckets<R>(
        &self,
        lexicon: &dyn NepaliLexiconStore,
        f: impl FnOnce(&HashMap<usize, Vec<MaskedEntry>>) -> R,
    ) -> R {
        let starter = lexicon.starter_entries();
        let fp = (
            starter.len(),
            starter.first().map(|e| e.word.clone()),
            starter.last().map(|e| e.word.clone()),
        );
        {
            let guard = self.starter_cache.read().unwrap_or_else(|e| e.into_inner());
            if let Some(ref cached) = *guard {
                if cached.fingerprint == fp {
                    return f(&cached.by_length);
                }
            }
        }
        let mut by_length: HashMap<usize, Vec<MaskedEntry>> = HashMap::new();
        for e in starter {
            let len = utf16_len(&e.word);
            by_length.entry(len).or_default().push(MaskedEntry {
                lo_mask: deva_mask_lo(&e.word),
                hi_mask: deva_mask_hi(&e.word),
                entry: e.clone(),
            });
        }
        let mut guard = self
            .starter_cache
            .write()
            .unwrap_or_else(|e| e.into_inner());
        *guard = Some(StarterBucketsCache {
            fingerprint: fp,
            by_length,
        });
        f(&guard.as_ref().unwrap().by_length)
    }

    fn deva_skeleton_candidates(
        lexicon: &dyn NepaliLexiconStore,
        word: &str,
        limit: usize,
    ) -> Vec<LexiconEntry> {
        if limit == 0 || word.is_empty() {
            return Vec::new();
        }
        let sk = devanagari_skeleton(word);
        if sk.is_empty() {
            return Vec::new();
        }
        let mut merged: OrderedMap<LexiconEntry> = OrderedMap::new();
        let mut collect = |key: &str, cap: usize| {
            for e in lexicon.lookup_deva_skeleton(key, cap) {
                if !merged.contains_key(&e.word) {
                    merged.insert(e.word.clone(), e);
                }
            }
        };
        collect(&sk, limit);
        let sk_chars: Vec<char> = sk.chars().collect();
        if sk_chars.len() >= 4 {
            let per_variant_cap = (limit / 2).max(16);
            let mut seen = HashSet::with_capacity(sk_chars.len());
            for i in 0..sk_chars.len() {
                let mut variant = String::with_capacity(sk.len());
                for (j, &c) in sk_chars.iter().enumerate() {
                    if j != i {
                        variant.push(c);
                    }
                }
                if !variant.is_empty() && seen.insert(variant.clone()) {
                    collect(&variant, per_variant_cap);
                }
            }
        }
        if merged.is_empty() {
            return Vec::new();
        }
        let cfg = lexicon.eligibility_config();
        let mut list: Vec<LexiconEntry> = merged.values().cloned().collect();
        list.sort_by(|a, b| compare_pool_entry(a, b, cfg));
        if list.len() > limit {
            list.truncate(limit);
        }
        list
    }

    fn homorganic_nasal_variants(word: &str) -> Vec<String> {
        let chars: Vec<char> = word.chars().collect();
        if chars.len() < 3 {
            return Vec::new();
        }
        let mut out = OrderedMap::<()>::new();
        let mut byte_offsets: Vec<usize> = word.char_indices().map(|(idx, _)| idx).collect();
        byte_offsets.push(word.len());
        for i in 1..chars.len() {
            let prev = chars[i - 1];
            if prev == VIRAMA || prev == ANUSVARA || prev == CANDRABINDU {
                continue;
            }
            let half_nasal = match chars[i] {
                '\u{092A}' | '\u{092B}' | '\u{092C}' | '\u{092D}' => "\u{092E}\u{094D}",
                '\u{0924}' | '\u{0925}' | '\u{0926}' | '\u{0927}' => "\u{0928}\u{094D}",
                '\u{0915}' | '\u{0916}' | '\u{0917}' | '\u{0918}' => "\u{0919}\u{094D}",
                '\u{091A}' | '\u{091B}' | '\u{091C}' | '\u{091D}' => "\u{091E}\u{094D}",
                '\u{091F}' | '\u{0920}' | '\u{0921}' | '\u{0922}' => "\u{0923}\u{094D}",
                _ => continue,
            };
            let prefix = &word[..byte_offsets[i]];
            let suffix = &word[byte_offsets[i]..];
            let v1 = normalize_devanagari(&format!("{prefix}{half_nasal}{suffix}")).into_owned();
            out.insert(v1, ());
            let v2 = normalize_devanagari(&format!("{prefix}{ANUSVARA}{suffix}")).into_owned();
            out.insert(v2, ());
        }
        out.keys().map(str::to_owned).collect()
    }

    fn conjunct_variants(word: &str) -> Vec<String> {
        let mut out = OrderedMap::<()>::new();
        for &(from, to) in CONJUNCT_REWRITES {
            let from_chars = char_len(from);
            let to_chars = char_len(to);
            let mut search_from = 0usize;
            while let Some(rel) = word[search_from..].find(from) {
                let idx = search_from + rel;
                let rest = &word[idx..];
                let already_expanded = from_chars == 1 && to_chars > 1 && rest.starts_with(to);
                let is_dhya_match =
                    from == "\u{0927}" && rest.starts_with("\u{0927}\u{094D}\u{092F}");
                let is_ksha_match =
                    from == "\u{0915}" && rest.starts_with("\u{0915}\u{094D}\u{0937}");
                if !already_expanded && !is_dhya_match && !is_ksha_match {
                    let mut cand = String::with_capacity(word.len() + to.len());
                    cand.push_str(&word[..idx]);
                    cand.push_str(to);
                    cand.push_str(&word[idx + from.len()..]);
                    let normalized = normalize_devanagari(&cand).into_owned();
                    if normalized != word {
                        out.insert(normalized, ());
                    }
                }
                let next_char_len = rest.chars().next().map_or(1, char::len_utf8);
                search_from = idx + next_char_len;
            }
        }
        out.keys().map(str::to_owned).collect()
    }

    #[allow(clippy::too_many_arguments)]
    pub fn suggest_detailed(
        &self,
        typed: &str,
        previous_word: Option<&str>,
        previous_previous_word: Option<&str>,
        max_candidates: usize,
        conservative_autocorrect_opt_in: bool,
        auto_commit_threshold: f64,
        is_likely_proper_noun: bool,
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
        let word = normalize_devanagari(kotlin_trim(typed));
        if word.is_empty() {
            return Ok(Vec::new());
        }
        let previous = previous_word
            .map(kotlin_trim)
            .filter(|s| !s.is_empty())
            .map(|s| normalize_devanagari(s).into_owned());
        let prev_prev = previous_previous_word
            .map(kotlin_trim)
            .filter(|s| !s.is_empty())
            .map(|s| normalize_devanagari(s).into_owned());

        let mut head: Vec<Candidate> = Vec::new();
        if let Some(exp) = active_overlay.and_then(|ov| ov.expansion_for(&word)) {
            head.push(Candidate {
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
        if !contains_devanagari(&word) {
            head.push(Candidate {
                text: word.into_owned(),
                secondary_text: None,
                raw_typed_text: None,
                confidence: 1.0,
                kind: CandidateKind::Word,
                is_auto_commit: false,
                is_verbatim: true,
                is_eligible_for_user_removal: false,
            });
            head.truncate(max_candidates);
            return Ok(head);
        }

        let policy = ctx.lexicon.eligibility_config();
        let typed_info = self.typed_word(&word, ctx.lexicon, ctx.morphology, active_overlay);
        let typed_weight = typed_info.weight;
        let is_weak_typed = typed_info.weak;
        let valid = typed_info.valid;

        let standard = if valid && !is_weak_typed {
            Self::standard_of(&word, ctx.lexicon, ctx.morphology, active_overlay)
        } else {
            None
        };
        let raw_corrections = if valid && !is_weak_typed {
            Vec::new()
        } else {
            self.corrections(&word, CORRECTION_POOL, ctx, cancel)?
        };

        let corrections: Vec<SpellingCorrection> = if is_weak_typed {
            let min_neighbour_freq = self
                .extras
                .weak_typed_word_min_neighbour_frequency
                .max(typed_weight.saturating_mul(10));
            let wider_cost = self.extras.recognition_only_neighbour_max_edit_cost;
            let conjunct_class = self.extras.recognition_only_missing_conjunct_member;
            let recognition_only =
                (wider_cost > 0.0 || conjunct_class) && is_recognition_only(&word, ctx.lexicon);
            raw_corrections
                .into_iter()
                .filter(|c| {
                    let near = c.cost <= self.extras.weak_typed_word_max_edit_cost
                        || (recognition_only
                            && (c.cost <= wider_cost
                                || (conjunct_class
                                    && Self::lacks_one_conjunct_member(&word, &c.word))));
                    if !near {
                        return false;
                    }
                    let Some(ce) = ctx.lexicon.entry(&c.word) else {
                        return false;
                    };
                    let el = ctx.lexicon.eligibility_of_flags(
                        ce.flags,
                        LexiconFeature::Autocorrection,
                        ctx.allow_possibly_offensive,
                        false,
                    );
                    el.candidate_use == CandidateUse::Normal && ce.frequency >= min_neighbour_freq
                })
                .collect()
        } else {
            raw_corrections
        };

        let context_boost = |w: &str| -> f64 {
            let Some(ref prev) = previous else {
                return 0.0;
            };
            let mut boost = 0.0f64;
            let bw = ctx.lexicon.bigram_weight(prev, w);
            if bw > 0 {
                boost += 1.0 + f64::from(bw) / 100.0;
            }
            if let Some(ref pp) = prev_prev {
                let tw = ctx.lexicon.trigram_weight(pp, prev, w);
                if tw > 0 {
                    boost += 1.5 + f64::from(tw) / 100.0;
                }
            }
            if let Some(ov) = active_overlay {
                let ubw = ov.user_bigram_weight(prev, w);
                if ubw > 0 {
                    boost += 0.9 + f64::from(ubw) / 100.0;
                }
            }
            boost
        };

        let mut scores: OrderedMap<f64> = OrderedMap::new();
        let mut offer = |w: &str, s: f64| {
            if w == word.as_ref() {
                return;
            }
            if scores.get(w).is_none_or(|&old| s > old) {
                scores.insert(w.to_owned(), s);
            }
        };

        for c in &corrections {
            let mut s = 3.0 - 2.0 * c.cost + frequency_norm(c.frequency) + context_boost(&c.word);
            if c.is_personal {
                s += PERSONAL_BOOST;
            }
            if let Some(ov) = active_overlay {
                s += ov.word_usage_boost(&c.word) * USAGE_TIEBREAK_WEIGHT;
                if ov.is_correction_suppressed(&word, &c.word) {
                    s -= 1.0;
                }
            }
            offer(&c.word, s);
        }

        for e in ctx.lexicon.words_with_prefix(&word, PREFIX_POOL + 8) {
            let personal = active_overlay.is_some_and(|ov| ov.is_personal_word(&e.word));
            let use_level = ctx
                .lexicon
                .eligibility_of_flags(
                    e.flags,
                    LexiconFeature::WordCompletion,
                    ctx.allow_possibly_offensive,
                    personal,
                )
                .candidate_use;
            if use_level < CandidateUse::Penalized {
                continue;
            }
            if active_overlay.is_some_and(|ov| ov.is_blocked(&e.word)) {
                continue;
            }
            let usage_boost = active_overlay.map_or(0.0, |ov| {
                ov.word_usage_boost(&e.word) * USAGE_TIEBREAK_WEIGHT
            });
            let margin = if use_level == CandidateUse::Penalized {
                policy.correction_margin
            } else {
                0.0
            };
            let s = 1.0 + 1.5 * frequency_norm(e.frequency) + context_boost(&e.word) + usage_boost
                - margin
                + if personal { PERSONAL_BOOST } else { 0.0 };
            offer(&e.word, s);
        }

        if let Some(ov) = active_overlay {
            for p in ov.personal_words_with_prefix(&word, PREFIX_POOL) {
                if contains_devanagari(&p.word) {
                    let usage_boost = ov.word_usage_boost(&p.word) * USAGE_TIEBREAK_WEIGHT;
                    offer(
                        &p.word,
                        1.0 + 1.5 * frequency_norm(p.frequency)
                            + context_boost(&p.word)
                            + usage_boost
                            + PERSONAL_BOOST,
                    );
                }
            }
        }

        let best = corrections.first();
        let auto_target = best.and_then(|b| {
            let ok = conservative_autocorrect_opt_in
                && b.confidence >= auto_commit_threshold
                && !valid
                && !is_likely_proper_noun
                && letter_count(&word) >= MIN_AUTOCORRECT_LETTERS
                && utf16_len(&word) >= MIN_AUTOCORRECT_CODE_UNITS
                && active_overlay.is_none_or(|ov| !ov.is_correction_suppressed(&word, &b.word));
            ok.then_some(b.word.as_str())
        });
        let withheld = match (auto_target, best, ctx.language_model) {
            (Some(target), Some(b), Some(lm)) if !b.is_recorded_alias => {
                let tlm = TypingLanguageModel::with_config(lm, self.lm_config);
                !tlm.replacement_stands(&word, target, previous.as_deref(), prev_prev.as_deref())
            }
            _ => false,
        };

        let mut ranked: Vec<(String, f64)> =
            scores.iter().map(|(k, &v)| (k.to_owned(), v)).collect();
        ranked.sort_by(|a, b| b.1.total_cmp(&a.1).then_with(|| cmp_utf16(&a.0, &b.0)));

        let verbatim_score = if valid { 5.0 } else { 2.0 };
        let mut ordered: Vec<(String, f64, u8)> = Vec::with_capacity(ranked.len() + 2);
        if let Some(target) = auto_target {
            let top_score = ranked.first().map_or(3.0, |r| r.1) + 1.0;
            ordered.push((target.to_owned(), top_score, if withheld { 0 } else { 2 }));
            ordered.push((word.into_owned(), verbatim_score, 1));
            for (w, s) in ranked {
                if w != target {
                    ordered.push((w, s, 0));
                }
            }
        } else if valid && corrections.is_empty() {
            ordered.push((word.into_owned(), verbatim_score, 1));
            if let Some(ref std) = standard {
                ordered.push((std.clone(), STANDARD_SPELLING_SCORE, 0));
            }
            for (w, s) in ranked {
                if standard.as_deref() != Some(w.as_str()) {
                    ordered.push((w, s, 0));
                }
            }
        } else {
            let mut iter = ranked.into_iter();
            if let Some((w, s)) = iter.next() {
                ordered.push((w, s, 0));
            }
            ordered.push((word.into_owned(), verbatim_score, 1));
            for (w, s) in iter {
                ordered.push((w, s, 0));
            }
        }

        let slots = max_candidates
            .saturating_sub(head.len())
            .max(usize::from(head.is_empty()));
        ordered.truncate(slots);
        let raw_scores: Vec<f64> = ordered.iter().map(|t| t.1).collect();
        let conf = softmax(&raw_scores);
        for (i, (text, _, kind_flag)) in ordered.into_iter().enumerate() {
            head.push(Candidate {
                text,
                secondary_text: None,
                raw_typed_text: None,
                confidence: conf[i],
                kind: CandidateKind::Word,
                is_auto_commit: kind_flag == 2,
                is_verbatim: kind_flag == 1,
                is_eligible_for_user_removal: false,
            });
        }
        head.truncate(max_candidates);
        Ok(head)
    }
}

impl AutocorrectEngineTrait for NepaliAutocorrectEngine {
    fn is_valid_word(
        &self,
        word: &str,
        lexicon: &dyn NepaliLexiconStore,
        morphology: &dyn MorphologyAnalyzer,
        overlay: Option<&dyn OverlayView>,
    ) -> bool {
        let active_overlay = overlay.filter(|ov| ov.has_active_data());
        let w = normalize_devanagari(kotlin_trim(word));
        if is_protected_number(&w) {
            return true;
        }
        let rec = morphology.recognise(&w, lexicon, active_overlay, true, false);
        Self::is_wire_rec_known_for_autocorrect(&rec, lexicon)
    }

    fn corrections(
        &self,
        typed: &str,
        max_candidates: usize,
        ctx: &IntelligenceContext<'_>,
        cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<Vec<SpellingCorrection>> {
        if let Some(c) = cancel {
            c.check()?;
        }
        let active_overlay = ctx.overlay.filter(|ov| ov.has_active_data());
        let word = normalize_devanagari(kotlin_trim(typed));
        let word_len = utf16_len(&word);
        if max_candidates == 0 || word_len == 0 || !contains_devanagari(&word) {
            return Ok(Vec::new());
        }
        if is_protected_number(&word) {
            return Ok(Vec::new());
        }
        let max_cost = if word_len >= 6 { 1.5 } else { 1.0 };

        struct Hit {
            word: String,
            cost: f64,
            freq: u16,
            personal: bool,
            penalized: bool,
            alias: bool,
        }
        let mut hits: HashMap<String, Hit> = HashMap::new();
        let mut scratch = EditDistanceScratch::with_capacity(word_len + 8);
        let word_lo = deva_mask_lo(&word);
        let word_hi = deva_mask_hi(&word);
        let main_max_distinct = ((max_cost / PHONETIC_CONFUSION_COST) + 1e-9) as u32;

        let penalized_or_none = |entry: &LexiconEntry| -> Option<bool> {
            let personal = active_overlay.is_some_and(|ov| ov.is_personal_word(&entry.word));
            let use_level = ctx
                .lexicon
                .eligibility_of_flags(
                    entry.flags,
                    LexiconFeature::Autocorrection,
                    ctx.allow_possibly_offensive,
                    personal,
                )
                .candidate_use;
            if use_level < CandidateUse::Penalized {
                None
            } else {
                Some(use_level == CandidateUse::Penalized)
            }
        };

        // Alias table recorded correction
        if let Some(alias_target) = ctx
            .lexicon
            .preferred_form_of(&word, active_overlay)
            .filter(|t| t != word.as_ref())
        {
            let target_entry = ctx.lexicon.entry(&alias_target);
            let personal = active_overlay.is_some_and(|ov| ov.is_personal_word(&alias_target));
            let allowed = target_entry.is_none()
                || personal
                || target_entry.as_ref().and_then(penalized_or_none).is_some();
            if allowed {
                let freq = target_entry
                    .as_ref()
                    .map(|e| e.frequency)
                    .or_else(|| {
                        active_overlay
                            .and_then(|ov| ov.personal_word(&alias_target))
                            .map(|p| p.frequency)
                    })
                    .unwrap_or(1);
                hits.insert(
                    alias_target.clone(),
                    Hit {
                        word: alias_target,
                        cost: 0.0,
                        freq,
                        personal,
                        penalized: false,
                        alias: true,
                    },
                );
            }
        }

        let mut record_hit =
            |candidate: &str, cost: f64, freq: u16, personal: bool, penalized: bool| {
                if let Some(old) = hits.get_mut(candidate) {
                    if old.alias {
                        return;
                    }
                    if cost < old.cost || (cost == old.cost && personal && !old.personal) {
                        old.cost = cost;
                        old.freq = old.freq.max(freq);
                        old.personal = personal || old.personal;
                        old.penalized = penalized && old.penalized;
                    }
                } else {
                    hits.insert(
                        candidate.to_owned(),
                        Hit {
                            word: candidate.to_owned(),
                            cost,
                            freq,
                            personal,
                            penalized,
                            alias: false,
                        },
                    );
                }
            };

        // Binary lexicon Devanagari skeleton candidates
        if let Some(c) = cancel {
            c.check()?;
        }
        for e in Self::deva_skeleton_candidates(ctx.lexicon, &word, BINARY_SKELETON_POOL) {
            if e.word == word.as_ref() {
                continue;
            }
            let Some(penalized) = penalized_or_none(&e) else {
                continue;
            };
            if active_overlay.is_some_and(|ov| ov.is_blocked(&e.word)) {
                continue;
            }
            let d = Self::raw_cost(&word, &e.word, max_cost, &mut scratch);
            if d == EXCEEDED {
                continue;
            }
            let personal = active_overlay.is_some_and(|ov| ov.is_personal_word(&e.word));
            record_hit(&e.word, d, e.frequency, personal, penalized);
        }

        // Core starter entries bucketed by UTF-16 length with 128-bit mask prefilter
        if let Some(c) = cancel {
            c.check()?;
        }
        let max_len_delta = ((max_cost / VIRAMA_EDIT_COST) as usize).min(2);
        let min_len = word_len.saturating_sub(max_len_delta);
        let max_len = word_len + max_len_delta;
        let word_u16: Vec<u16> = word.encode_utf16().collect();
        self.with_starter_buckets(ctx.lexicon, |buckets| {
            for len in min_len..=max_len {
                let Some(list) = buckets.get(&len) else {
                    continue;
                };
                for me in list {
                    if !deva_mask_compatible(
                        word_lo,
                        word_hi,
                        me.lo_mask,
                        me.hi_mask,
                        main_max_distinct,
                    ) {
                        continue;
                    }
                    let e = &me.entry;
                    if e.word == word.as_ref() {
                        continue;
                    }
                    if active_overlay.is_some_and(|ov| ov.is_blocked(&e.word)) {
                        continue;
                    }
                    let d = Self::raw_cost_preencoded_a(&word_u16, &e.word, max_cost, &mut scratch);
                    if d == EXCEEDED {
                        continue;
                    }
                    let classified = ctx.lexicon.entry(&e.word).unwrap_or_else(|| e.clone());
                    let Some(penalized) = penalized_or_none(&classified) else {
                        continue;
                    };
                    let personal = active_overlay.is_some_and(|ov| ov.is_personal_word(&e.word));
                    record_hit(&e.word, d, e.frequency, personal, penalized);
                }
            }
        });

        // Homorganic half-nasal recovery
        for nasal_variant in Self::homorganic_nasal_variants(&word) {
            if active_overlay.is_some_and(|ov| ov.is_blocked(&nasal_variant)) {
                continue;
            }
            if let Some(exact_entry) = ctx.lexicon.entry(&nasal_variant) {
                if let Some(exact_penalized) = penalized_or_none(&exact_entry) {
                    let personal =
                        active_overlay.is_some_and(|ov| ov.is_personal_word(&nasal_variant));
                    record_hit(
                        &nasal_variant,
                        CONJUNCT_CONFUSION_COST,
                        exact_entry.frequency,
                        personal,
                        exact_penalized,
                    );
                }
            }
            if let Some(exact_personal) =
                active_overlay.and_then(|ov| ov.personal_word(&nasal_variant))
            {
                if contains_devanagari(&exact_personal.word) {
                    record_hit(
                        &exact_personal.word,
                        CONJUNCT_CONFUSION_COST,
                        exact_personal.frequency,
                        true,
                        false,
                    );
                }
            }
        }

        // Single-step conjunct variants
        if let Some(c) = cancel {
            c.check()?;
        }
        let variant_budget = max_cost - CONJUNCT_CONFUSION_COST;
        for variant in Self::conjunct_variants(&word) {
            if variant != word.as_ref() && active_overlay.is_none_or(|ov| !ov.is_blocked(&variant))
            {
                if let Some(exact_entry) = ctx.lexicon.entry(&variant) {
                    if let Some(exact_penalized) = penalized_or_none(&exact_entry) {
                        let personal =
                            active_overlay.is_some_and(|ov| ov.is_personal_word(&variant));
                        record_hit(
                            &variant,
                            CONJUNCT_CONFUSION_COST,
                            exact_entry.frequency,
                            personal,
                            exact_penalized,
                        );
                    }
                }
                if let Some(exact_personal) =
                    active_overlay.and_then(|ov| ov.personal_word(&variant))
                {
                    if contains_devanagari(&exact_personal.word) {
                        record_hit(
                            &exact_personal.word,
                            CONJUNCT_CONFUSION_COST,
                            exact_personal.frequency,
                            true,
                            false,
                        );
                    }
                }
            }
            if variant_budget > 0.0 {
                let var_lo = deva_mask_lo(&variant);
                let var_hi = deva_mask_hi(&variant);
                let var_max_distinct = ((variant_budget / PHONETIC_CONFUSION_COST) + 1e-9) as u32;
                for e in Self::deva_skeleton_candidates(
                    ctx.lexicon,
                    &variant,
                    BINARY_VARIANT_SKELETON_POOL,
                ) {
                    if e.word == word.as_ref() || e.word == variant {
                        continue;
                    }
                    let Some(penalized) = penalized_or_none(&e) else {
                        continue;
                    };
                    if active_overlay.is_some_and(|ov| ov.is_blocked(&e.word)) {
                        continue;
                    }
                    let d = Self::raw_cost(&variant, &e.word, variant_budget, &mut scratch);
                    if d == EXCEEDED {
                        continue;
                    }
                    let personal = active_overlay.is_some_and(|ov| ov.is_personal_word(&e.word));
                    record_hit(
                        &e.word,
                        CONJUNCT_CONFUSION_COST + d,
                        e.frequency,
                        personal,
                        penalized,
                    );
                }
                let v_delta = ((variant_budget / VIRAMA_EDIT_COST) as usize).min(1);
                let var_len = utf16_len(&variant);
                let v_min = var_len.saturating_sub(v_delta);
                let v_max = var_len + v_delta;
                self.with_starter_buckets(ctx.lexicon, |buckets| {
                    for len in v_min..=v_max {
                        let Some(list) = buckets.get(&len) else {
                            continue;
                        };
                        for me in list {
                            if !deva_mask_compatible(
                                var_lo,
                                var_hi,
                                me.lo_mask,
                                me.hi_mask,
                                var_max_distinct,
                            ) {
                                continue;
                            }
                            let e = &me.entry;
                            if e.word == word.as_ref() || e.word == variant {
                                continue;
                            }
                            if active_overlay.is_some_and(|ov| ov.is_blocked(&e.word)) {
                                continue;
                            }
                            let d = Self::raw_cost(&variant, &e.word, variant_budget, &mut scratch);
                            if d == EXCEEDED {
                                continue;
                            }
                            let classified =
                                ctx.lexicon.entry(&e.word).unwrap_or_else(|| e.clone());
                            let Some(penalized) = penalized_or_none(&classified) else {
                                continue;
                            };
                            let personal =
                                active_overlay.is_some_and(|ov| ov.is_personal_word(&e.word));
                            record_hit(
                                &e.word,
                                CONJUNCT_CONFUSION_COST + d,
                                e.frequency,
                                personal,
                                penalized,
                            );
                        }
                    }
                });
            }
        }

        // Personal words
        if let Some(ov) = active_overlay {
            for p in ov.all_personal_words() {
                if p.word == word.as_ref()
                    || !contains_devanagari(&p.word)
                    || ov.is_blocked(&p.word)
                {
                    continue;
                }
                let d = Self::raw_cost(&word, &p.word, max_cost, &mut scratch);
                if d == EXCEEDED {
                    continue;
                }
                record_hit(&p.word, d, p.frequency, true, false);
            }
        }

        if hits.is_empty() {
            return Ok(Vec::new());
        }

        let penalized_margin = ctx.lexicon.eligibility_config().correction_margin;
        let mut ranked: Vec<(Hit, f64)> = Vec::with_capacity(hits.len());
        for (_, h) in hits {
            let mut s = -2.0 * h.cost + frequency_norm(h.freq);
            if h.personal {
                s += PERSONAL_BOOST;
            }
            if h.penalized {
                s -= penalized_margin;
            }
            if let Some(ov) = active_overlay {
                s += ov.word_usage_boost(&h.word) * USAGE_TIEBREAK_WEIGHT;
            }
            ranked.push((h, s));
        }
        ranked.sort_by(|a, b| {
            if a.0.alias != b.0.alias {
                return if a.0.alias {
                    Ordering::Less
                } else {
                    Ordering::Greater
                };
            }
            b.1.total_cmp(&a.1)
                .then_with(|| cmp_utf16(&a.0.word, &b.0.word))
        });

        let best_score = ranked[0].1;
        let second_score = ranked.get(1).map(|r| r.1);
        let mut out = Vec::with_capacity(max_candidates.min(ranked.len()));
        for (i, (h, _)) in ranked.into_iter().take(max_candidates).enumerate() {
            if h.alias {
                out.push(SpellingCorrection {
                    word: h.word,
                    cost: h.cost,
                    confidence: ALIAS_CONFIDENCE,
                    frequency: h.freq,
                    is_personal: h.personal,
                    is_recorded_alias: true,
                });
                continue;
            }
            let mut conf = (-0.3 * h.cost).exp() * (0.85 + 0.15 * frequency_norm(h.freq));
            if h.personal {
                conf = (conf + 0.05).min(1.0);
            }
            if i == 0 && second_score.is_some_and(|s2| best_score - s2 < AMBIGUITY_MARGIN) {
                conf *= 0.8;
            }
            if i > 0 {
                conf *= 0.8;
            }
            out.push(SpellingCorrection {
                word: h.word,
                cost: h.cost,
                confidence: conf,
                frequency: h.freq,
                is_personal: h.personal,
                is_recorded_alias: false,
            });
        }
        Ok(out)
    }

    fn suggest(
        &self,
        request: &AutocorrectRequest<'_>,
        ctx: &IntelligenceContext<'_>,
        cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<Vec<Candidate>> {
        self.suggest_detailed(
            request.typed,
            request.previous_word,
            request.previous_previous_word,
            request.max_candidates,
            request.opt_in_autocorrect,
            DEFAULT_AUTO_COMMIT_THRESHOLD,
            false,
            ctx,
            cancel,
        )
    }
}

fn deva_mask_lo(word: &str) -> u64 {
    let mut mask = 0u64;
    for u in word.encode_utf16() {
        if (0x0900..=0x093F).contains(&u) {
            mask |= 1u64 << (u - 0x0900);
        }
    }
    mask
}

fn deva_mask_hi(word: &str) -> u64 {
    let mut mask = 0u64;
    for u in word.encode_utf16() {
        if (0x0940..=0x097F).contains(&u) {
            mask |= 1u64 << (u - 0x0940);
        }
    }
    mask
}

#[inline]
fn deva_mask_compatible(
    a_lo: u64,
    a_hi: u64,
    b_lo: u64,
    b_hi: u64,
    max_distinct_diff: u32,
) -> bool {
    let only_a = (a_lo & !b_lo).count_ones() + (a_hi & !b_hi).count_ones();
    if only_a > max_distinct_diff {
        return false;
    }
    let only_b = (b_lo & !a_lo).count_ones() + (b_hi & !a_hi).count_ones();
    only_b <= max_distinct_diff
}

fn letter_count(word: &str) -> usize {
    word.chars()
        .filter(|&c| is_consonant(c) || is_independent_vowel(c))
        .count()
}

fn rank_class_of(flags: u8, config: &EligibilityConfig) -> u8 {
    if !config.tiers_enabled {
        return u8::from((flags & FLAG_EXTENDED_VOCABULARY) != 0);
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

fn compare_pool_entry(a: &LexiconEntry, b: &LexiconEntry, config: &EligibilityConfig) -> Ordering {
    rank_class_of(a.flags, config)
        .cmp(&rank_class_of(b.flags, config))
        .then_with(|| b.frequency.cmp(&a.frequency))
        .then_with(|| cmp_utf16(&a.word, &b.word))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bakaman_key_mapper_maps_known_keys() {
        assert_eq!(
            BakamanKeyMapper::map_ascii_key('a', BakamanVariant::MppTraditional),
            Some("\u{092C}")
        );
        assert_eq!(
            BakamanKeyMapper::map_ascii_key('S', BakamanVariant::PreetiHalfConsonant),
            Some("\u{0915}\u{094D}")
        );
        assert_eq!(
            BakamanKeyMapper::map_ascii_key(' ', BakamanVariant::MppTraditional),
            None
        );
    }

    #[test]
    fn edit_cost_phonetic_and_virama() {
        let engine = NepaliAutocorrectEngine::new();
        assert!((engine.edit_cost("नमस्ते", "नमस्ते", 2.0) - 0.0).abs() < 1e-12);
        // स vs श phonetic confusion = 0.25
        let cost = engine.edit_cost("शब", "सब", 2.0);
        assert!((cost - PHONETIC_CONFUSION_COST).abs() < 1e-12);
        // Virama insertion/deletion = 0.5
        let vcost = engine.edit_cost("नमसते", "नमस्ते", 2.0);
        assert!((vcost - VIRAMA_EDIT_COST).abs() < 1e-12);
    }

    #[test]
    fn conjunct_member_check_detects_missing_half() {
        assert!(!NepaliAutocorrectEngine::lacks_one_conjunct_member(
            "बजेट",
            "बजेट"
        ));
        assert!(NepaliAutocorrectEngine::lacks_one_conjunct_member(
            "नमते",
            "नमस्ते"
        ));
        assert!(!NepaliAutocorrectEngine::lacks_one_conjunct_member(
            "नमस्ते",
            "नमते"
        ));
    }
}
