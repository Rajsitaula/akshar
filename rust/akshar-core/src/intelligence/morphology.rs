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

//! Nepali morphological analysis, form generation, session recognition cache, and
//! Devanagari/Romanized inflection decomposition.
//!
//! Mirrors `NepaliMorphologyEngine.kt` and `morph/*.kt` (`MorphModel`, `MorphWeights`,
//! `RuleLabels`, `RootLexicon`, `RootGuess`, `VerbMorphology`, `NominalMorphology`,
//! `NepaliFormGenerator`, `NepaliMorphology`, `WordRecognition`).

use std::collections::{HashMap, HashSet};
use std::fmt;
use std::sync::{OnceLock, RwLock};

use crate::intelligence::helpers::{
    char_len, cmp_utf16, contains_devanagari, drop_last_chars, frequency_norm, is_consonant,
    is_dependent_vowel, is_independent_vowel, is_nepali_digit, java_string_hash_code,
    kotlin_lowercase, kotlin_trim, last_n_chars, loose_key, loose_key_mode, loose_keys,
    normalize_devanagari, normalize_word_text, phonetic_fidelity, romanize_devanagari, similarity,
    single_vowel_roman, skeleton, utf16_len, OrderedMap, ANUSVARA, CANDRABINDU, LETTER_RA, VIRAMA,
    VOWEL_SIGN_AU as MATRA_AU_CHAR, VOWEL_SIGN_E as MATRA_E_CHAR, VOWEL_SIGN_I as MATRA_I_CHAR,
    ZWJ,
};
use crate::intelligence::morph_tables::{
    form_cells, rule_prior_tables, verb_paradigm, Ending, FormCell, Host, Irregular, ParadigmMatch,
    StemClass, UnsureRule, DEFAULT_PRIOR_STEPS, IRREGULARS,
};
use crate::intelligence::verb_forms::{Finiteness, NepaliWordForms, Person};
use crate::traits::{MorphologyAnalyzer, NepaliLexiconStore, OverlayView};
use crate::types::{
    EligibilityConfig, LexiconEligibility, LexiconEntry, LexiconFeature, LexiconTier,
    SpellingLevel, WordRecognition, FLAG_EXTENDED_VOCABULARY, FLAG_POSSIBLY_OFFENSIVE,
};

/// Recognition-tail entry flags (`AksharBinaryLexicon.RECOGNITION_TAIL_FLAGS`).
pub const RECOGNITION_TAIL_FLAGS: u8 = (7 << 4) | FLAG_EXTENDED_VOCABULARY;

// -----------------------------------------------------------------------------
// MorphModel (mirrors morph/MorphModel.kt)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum RootClass {
    Nominal,
    NominalO,
    Pronoun,
    Marker,
    Numeral,
    VerbConsonant,
    VerbCluster,
    VerbI,
    VerbU,
    VerbIrregular,
}

impl RootClass {
    pub const fn is_verb(self) -> bool {
        matches!(
            self,
            Self::VerbConsonant
                | Self::VerbCluster
                | Self::VerbI
                | Self::VerbU
                | Self::VerbIrregular
        )
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum MorphTag {
    Negative,
    Passive,
    Causative,
    VectorVerb,
    Honorific,
    Obligation,
    VerbEnding,
    Auxiliary,
    Classifier,
    Plural,
    Postposition,
    Case,
    Emphatic,
    Agreement,
    Oblique,
    Ordinal,
    DerivationPrefix,
    DerivationSuffix,
}

impl MorphTag {
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Negative => "NEGATIVE",
            Self::Passive => "PASSIVE",
            Self::Causative => "CAUSATIVE",
            Self::VectorVerb => "VECTOR_VERB",
            Self::Honorific => "HONORIFIC",
            Self::Obligation => "OBLIGATION",
            Self::VerbEnding => "VERB_ENDING",
            Self::Auxiliary => "AUXILIARY",
            Self::Classifier => "CLASSIFIER",
            Self::Plural => "PLURAL",
            Self::Postposition => "POSTPOSITION",
            Self::Case => "CASE",
            Self::Emphatic => "EMPHATIC",
            Self::Agreement => "AGREEMENT",
            Self::Oblique => "OBLIQUE",
            Self::Ordinal => "ORDINAL",
            Self::DerivationPrefix => "DERIVATION_PREFIX",
            Self::DerivationSuffix => "DERIVATION_SUFFIX",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum VerbTense {
    Present,
    HabitualPast,
    Future,
    Probable,
    SimplePast,
    UnknownPast,
    Imperative,
    Optative,
    Infinitive,
    PerfectParticiple,
    ProspectiveParticiple,
    ImperfectiveParticiple,
    Converb,
    Copula,
}

impl VerbTense {
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Present => "PRESENT",
            Self::HabitualPast => "HABITUAL_PAST",
            Self::Future => "FUTURE",
            Self::Probable => "PROBABLE",
            Self::SimplePast => "SIMPLE_PAST",
            Self::UnknownPast => "UNKNOWN_PAST",
            Self::Imperative => "IMPERATIVE",
            Self::Optative => "OPTATIVE",
            Self::Infinitive => "INFINITIVE",
            Self::PerfectParticiple => "PERFECT_PARTICIPLE",
            Self::ProspectiveParticiple => "PROSPECTIVE_PARTICIPLE",
            Self::ImperfectiveParticiple => "IMPERFECTIVE_PARTICIPLE",
            Self::Converb => "CONVERB",
            Self::Copula => "COPULA",
        }
    }
}

/// Spelling quality in exact Kotlin `morph.Spelling` order:
/// `Standard (0) < Variant (1) < Joined (2) < Alternative (3) < Misspelt (4)`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
#[repr(u8)]
pub enum Spelling {
    Standard = 0,
    Variant = 1,
    Joined = 2,
    Alternative = 3,
    Misspelt = 4,
}

impl Spelling {
    pub const fn to_wire_level(self) -> SpellingLevel {
        match self {
            Self::Standard => SpellingLevel::Standard,
            Self::Variant => SpellingLevel::Variant,
            Self::Joined => SpellingLevel::Joined,
            Self::Alternative => SpellingLevel::Alternative,
            Self::Misspelt => SpellingLevel::Misspelt,
        }
    }

    pub const fn from_wire_level(level: SpellingLevel) -> Self {
        match level {
            SpellingLevel::Standard => Self::Standard,
            SpellingLevel::Variant => Self::Variant,
            SpellingLevel::Joined => Self::Joined,
            SpellingLevel::Alternative => Self::Alternative,
            SpellingLevel::Misspelt => Self::Misspelt,
        }
    }

    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Standard => "STANDARD",
            Self::Variant => "VARIANT",
            Self::Joined => "JOINED",
            Self::Alternative => "ALTERNATIVE",
            Self::Misspelt => "MISSPELT",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct VerbFeatures {
    pub tense: VerbTense,
    pub person: Person,
    pub finiteness: Finiteness,
    pub is_negative: bool,
    pub is_imperative: bool,
    pub is_feminine: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Morph {
    pub surface: String,
    pub tag: MorphTag,
}

impl Morph {
    pub fn new(surface: impl Into<String>, tag: MorphTag) -> Self {
        Self {
            surface: surface.into(),
            tag,
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct MorphAnalysis {
    pub root: String,
    pub root_class: RootClass,
    pub morphs: Vec<Morph>,
    pub confidence: f64,
    pub spelling: Spelling,
    pub verb: Option<VerbFeatures>,
    pub participle: Option<VerbFeatures>,
}

impl MorphAnalysis {
    pub fn is_derived(&self) -> bool {
        self.morphs.iter().any(|m| {
            matches!(
                m.tag,
                MorphTag::DerivationPrefix | MorphTag::DerivationSuffix
            )
        })
    }

    pub fn label(&self) -> String {
        let cat = RuleLabels::category(self);
        let mut out = String::with_capacity(cat.len() + 16);
        out.push_str(&cat);
        out.push(':');
        for (i, m) in self.morphs.iter().enumerate() {
            if i > 0 {
                out.push('+');
            }
            out.push_str(&m.surface);
        }
        out
    }
}

impl fmt::Display for MorphAnalysis {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{}", self.root)?;
        for m in &self.morphs {
            write!(f, " +{}:{}", m.tag.as_str(), m.surface)?;
        }
        write!(f, " ({})", self.spelling.as_str())
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct GeneratedForm {
    pub surface: String,
    pub morphs: Vec<Morph>,
    pub rarity: u8,
}

// -----------------------------------------------------------------------------
// RuleLabels & MorphWeights (mirrors RuleLabels.kt, MorphWeights.kt)
// -----------------------------------------------------------------------------

pub struct RuleLabels;

impl RuleLabels {
    pub fn vector_name(surface: &str) -> &'static str {
        match surface {
            "रह" => "CONTINUOUS",
            "सक" => "COMPLETIVE",
            "हाल" => "SUDDEN",
            "दि" => "BENEFACTIVE",
            _ => "OTHER",
        }
    }

    pub fn verb_features_category(f: &VerbFeatures, is_negative: bool) -> String {
        let mut out = String::from(f.tense.as_str());
        if f.person != Person::Unknown {
            out.push('.');
            out.push_str(f.person.as_str());
        }
        if is_negative {
            out.push_str(".NEGATIVE");
        }
        if f.is_feminine {
            out.push_str(".FEMININE");
        }
        out
    }

    pub fn category(a: &MorphAnalysis) -> String {
        if let Some(own) = a.verb.or(a.participle) {
            return Self::verb_category(a, &own);
        }
        let first = a.morphs[0].tag;
        let join_tags = |morphs: &[Morph]| -> String {
            let mut s = String::new();
            for (i, m) in morphs.iter().enumerate() {
                if i > 0 {
                    s.push('+');
                }
                s.push_str(m.tag.as_str());
            }
            s
        };
        if a.root_class == RootClass::Marker {
            return format!("MARKER.{}", first.as_str());
        }
        if a.is_derived() {
            return Self::derived_category(a);
        }
        match a.root_class {
            RootClass::Pronoun => format!("PRONOUN.{}", join_tags(&a.morphs)),
            RootClass::Numeral => format!("NUMERAL.{}", join_tags(&a.morphs)),
            RootClass::NominalO => Self::o_word_category(&a.morphs),
            _ => format!("NOUN.{}", join_tags(&a.morphs)),
        }
    }

    fn o_word_category(morphs: &[Morph]) -> String {
        let first = &morphs[0];
        let mut rest = String::new();
        for m in &morphs[1..] {
            rest.push('+');
            rest.push_str(m.tag.as_str());
        }
        if first.tag == MorphTag::Emphatic {
            format!("ADJECTIVE.EMPHATIC{rest}")
        } else if first.tag != MorphTag::Agreement {
            let mut s = String::from("NOUN_DIRECT.");
            for (i, m) in morphs.iter().enumerate() {
                if i > 0 {
                    s.push('+');
                }
                s.push_str(m.tag.as_str());
            }
            s
        } else if first.surface == "ी" {
            format!("ADJECTIVE.FEMININE{rest}")
        } else if morphs.len() == 1 {
            String::from("ADJECTIVE.PLURAL")
        } else {
            format!("NOUN.OBLIQUE{rest}")
        }
    }

    fn derived_category(a: &MorphAnalysis) -> String {
        let step = a
            .morphs
            .iter()
            .find(|m| {
                matches!(
                    m.tag,
                    MorphTag::DerivationPrefix | MorphTag::DerivationSuffix
                )
            })
            .expect("derived analysis has derivation step");
        let name = if step.tag == MorphTag::DerivationPrefix {
            "DERIVED.PREFIX"
        } else if NominalMorphology::SANDHI_FORMATIVES.contains(&step.surface.as_str()) {
            "DERIVED.SANDHI"
        } else if step.surface == "ाइ" {
            "DERIVED.VERBAL_NOUN"
        } else {
            "DERIVED.SUFFIX"
        };
        let mut out = String::from(name);
        for m in &a.morphs {
            if !matches!(
                m.tag,
                MorphTag::DerivationPrefix | MorphTag::DerivationSuffix
            ) {
                out.push('+');
                out.push_str(m.tag.as_str());
            }
        }
        out
    }

    fn verb_category(a: &MorphAnalysis, f: &VerbFeatures) -> String {
        let prefixed = a.morphs[0].tag == MorphTag::Negative;
        let mut honorific = false;
        let mut obligation = false;
        let mut out = String::from("VERB.");
        for m in &a.morphs {
            match m.tag {
                MorphTag::Causative => out.push_str("CAUSATIVE."),
                MorphTag::Passive => out.push_str("PASSIVE."),
                MorphTag::VectorVerb => {
                    out.push_str("COMPOUND_");
                    out.push_str(Self::vector_name(&m.surface));
                    out.push('.');
                }
                MorphTag::Honorific => honorific = true,
                MorphTag::Obligation => obligation = true,
                _ => {}
            }
        }
        if obligation {
            out.push_str("OBLIGATION");
        } else if honorific {
            out.push_str("HONORIFIC");
        } else {
            out.push_str(&Self::verb_features_category(f, f.is_negative && !prefixed));
        }
        if prefixed {
            out.push_str(".NEGATIVE_PREFIX");
        }
        if a.verb.is_none() {
            if let Some(end) = a.morphs.iter().rposition(|m| m.tag == MorphTag::VerbEnding) {
                for m in &a.morphs[end + 1..] {
                    out.push('+');
                    out.push_str(m.tag.as_str());
                }
            }
        }
        if a.morphs.iter().any(|m| m.tag == MorphTag::Auxiliary) {
            out.push_str("+AUXILIARY");
        }
        out
    }
}

pub struct MorphWeights;

impl MorphWeights {
    pub const MAX_DERIVED: u16 = 700;
    pub const FLOOR: u16 = 4;
    pub const STEP: i32 = 20;
    const UNLISTED_ROOT_WEIGHT: i32 = 400;

    pub fn derive(root_weight: u16, analysis: &MorphAnalysis) -> u16 {
        let root = if root_weight > 0 {
            i32::from(root_weight)
        } else {
            Self::UNLISTED_ROOT_WEIGHT
        };
        let steps = Self::steps_of(analysis);
        (root - steps * Self::STEP).clamp(i32::from(Self::FLOOR), i32::from(Self::MAX_DERIVED))
            as u16
    }

    pub fn steps_of(analysis: &MorphAnalysis) -> i32 {
        let tables = rule_prior_tables();
        let category = RuleLabels::category(analysis);
        let mut rule = String::with_capacity(category.len() + 16);
        rule.push_str(&category);
        rule.push(':');
        for (i, m) in analysis.morphs.iter().enumerate() {
            if i > 0 {
                rule.push('+');
            }
            rule.push_str(&m.surface);
        }
        if let Some(&s) = tables.by_rule.get(rule.as_str()) {
            return s;
        }
        if let Some(&s) = tables.by_category.get(category.as_str()) {
            return s;
        }
        DEFAULT_PRIOR_STEPS
    }
}

// -----------------------------------------------------------------------------
// RootLexicon (mirrors morph/RootLexicon.kt)
// -----------------------------------------------------------------------------

pub fn is_recognition_only(word: &str, lexicon: &dyn NepaliLexiconStore) -> bool {
    !lexicon.has_record(word) && lexicon.in_recognition_tail(word)
}

pub fn may_be_root(word: &str, flags: u8, lexicon: &dyn NepaliLexiconStore) -> bool {
    flags != RECOGNITION_TAIL_FLAGS
        || lexicon.eligibility_config().recognition_tail_roots
        || lexicon.recognition_tail_count() == 0
        || !is_recognition_only(word, lexicon)
}

pub fn is_word_flags(flags: u8, lexicon: &dyn NepaliLexiconStore) -> bool {
    lexicon
        .eligibility_of_flags(flags, LexiconFeature::DictionaryLookup, true, false)
        .recognized
}

pub const fn with_tier(flags: u8, tier: LexiconTier) -> u8 {
    (flags & 0x0F) | ((tier as u8) << 4)
}

pub fn tier_of_config(flags: u8, config: &EligibilityConfig) -> LexiconTier {
    if config.tiers_enabled {
        LexiconTier::of_flags(flags)
    } else {
        LexiconTier::of_flags(flags & 0x0F)
    }
}

pub trait RootLexiconView {
    fn weak_roots(&self) -> bool;
    fn contains(&self, word: &str) -> bool;
    fn entry(&self, word: &str) -> Option<LexiconEntry>;
}

pub struct StoreRootLexicon<'a> {
    lexicon: &'a dyn NepaliLexiconStore,
    weak_roots: bool,
}

impl<'a> StoreRootLexicon<'a> {
    pub fn new(lexicon: &'a dyn NepaliLexiconStore, weak_roots: bool) -> Self {
        Self {
            lexicon,
            weak_roots,
        }
    }
}

impl RootLexiconView for StoreRootLexicon<'_> {
    fn weak_roots(&self) -> bool {
        self.weak_roots
    }

    fn contains(&self, word: &str) -> bool {
        match self.lexicon.flags_of(word) {
            Some(flags) => {
                is_word_flags(flags, self.lexicon) && may_be_root(word, flags, self.lexicon)
            }
            None => false,
        }
    }

    fn entry(&self, word: &str) -> Option<LexiconEntry> {
        let found = self.lexicon.entry(word)?;
        if is_word_flags(found.flags, self.lexicon) && may_be_root(word, found.flags, self.lexicon)
        {
            Some(found)
        } else {
            None
        }
    }
}

// -----------------------------------------------------------------------------
// VerbMorphology (mirrors morph/VerbMorphology.kt)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone)]
pub struct VerbReading {
    pub verb_infinitive: String,
    pub root_class: RootClass,
    pub ranked: bool,
    pub ending: Option<Ending>,
    pub features: VerbFeatures,
    pub host: Host,
    pub spelling: Spelling,
    pub morphs: Vec<Morph>,
}

impl VerbReading {
    pub fn to_analysis(self) -> MorphAnalysis {
        let confidence = if self.ranked {
            0.95
        } else if NominalMorphology::base_letters(&self.verb_infinitive) > 4 {
            0.6
        } else {
            0.4
        };
        MorphAnalysis {
            root: self.verb_infinitive,
            root_class: self.root_class,
            morphs: self.morphs,
            confidence,
            spelling: self.spelling,
            verb: Some(self.features),
            participle: None,
        }
    }
}

struct VerbStem {
    infinitive: String,
    root_class: RootClass,
    ranked: bool,
    steps: Vec<Morph>,
    honorific: bool,
}

const VERB_MAX_WORD_LENGTH: usize = 40;
const VERB_MAX_TAIL: usize = 24;
const VERB_MAX_DEPTH: usize = 3;
const VERB_MIN_UNRANKED_LETTERS: usize = 4;
const VERB_MAX_AUXILIARY: usize = 7;

const CONSONANT_VECTORS: &[&str] = &[
    "सक",
    "हाल",
    "राख",
    "छाड",
    "छोड",
    "बस",
    "हेर",
    "पुग",
    "माग",
    "बक्स",
    "टोपल",
    "लाग",
    "पर",
];
const CLUSTER_VECTORS: &[&str] = &["रह", "निस्क"];
const U_VECTORS: &[&str] = &["पठा", "ल्या", "आ"];

pub struct VerbMorphology;

impl VerbMorphology {
    pub fn read(word: &str, lexicon: &dyn RootLexiconView) -> Option<VerbReading> {
        let u16_len = utf16_len(word);
        if u16_len == 0 || u16_len > VERB_MAX_WORD_LENGTH {
            return None;
        }
        let paradigm = verb_paradigm();
        if let Some(&copula) = paradigm.copulas.get(word) {
            return Some(VerbReading {
                verb_infinitive: String::from("हुनु"),
                root_class: RootClass::VerbIrregular,
                ranked: true,
                ending: None,
                features: copula,
                host: Host::None,
                spelling: Spelling::Standard,
                morphs: vec![Morph::new(word, MorphTag::VerbEnding)],
            });
        }
        Self::read_positive(word, lexicon, 0, false)
            .or_else(|| Self::read_joined_auxiliary(word, lexicon))
            .or_else(|| Self::bare_imperative(word, lexicon))
            .or_else(|| Self::read_negative(word, lexicon))
    }

    fn read_negative(word: &str, lexicon: &dyn RootLexiconView) -> Option<VerbReading> {
        let mut chars = word.chars();
        if chars.next() != Some('न') {
            return None;
        }
        let c = chars.next()?;
        let _third = chars.next()?;
        if !is_consonant(c) && !is_independent_vowel(c) {
            return None;
        }
        let rest = &word['न'.len_utf8()..];
        let positive = Self::read_positive(rest, lexicon, 0, true)
            .or_else(|| Self::bare_imperative(rest, lexicon))?;
        let f = positive.features;
        let mut morphs = Vec::with_capacity(positive.morphs.len() + 1);
        morphs.push(Morph::new("न", MorphTag::Negative));
        morphs.extend(positive.morphs);
        Some(VerbReading {
            verb_infinitive: positive.verb_infinitive,
            root_class: positive.root_class,
            ranked: positive.ranked,
            ending: positive.ending,
            features: VerbFeatures {
                tense: f.tense,
                person: f.person,
                finiteness: f.finiteness,
                is_negative: true,
                is_imperative: f.is_imperative,
                is_feminine: f.is_feminine,
            },
            host: positive.host,
            spelling: positive.spelling,
            morphs,
        })
    }

    fn read_positive(
        word: &str,
        lexicon: &dyn RootLexiconView,
        depth: usize,
        negatable: bool,
    ) -> Option<VerbReading> {
        let paradigm = verb_paradigm();
        let char_offsets: Vec<(usize, char)> = word.char_indices().collect();
        let n_chars = char_offsets.len();
        let stop = n_chars.saturating_sub(VERB_MAX_TAIL);
        let mut best: Option<VerbReading> = None;
        let mut node = 0usize;
        let mut at = n_chars;

        while at > stop {
            at -= 1;
            let (byte_at, ch) = char_offsets[at];
            let Some(next_node) = paradigm.step(node, ch) else {
                break;
            };
            node = next_node;
            let match_indices = paradigm.matches_at(node);
            if match_indices.is_empty() {
                continue;
            }
            let prev_char = if at > 0 {
                Some(char_offsets[at - 1].1)
            } else {
                None
            };
            for &m_idx in match_indices {
                let m = &paradigm.matches[m_idx];
                if negatable && !m.ending.takes_negative_prefix {
                    continue;
                }
                let Some(reading) =
                    Self::read_match(word, at, byte_at, prev_char, m, lexicon, depth)
                else {
                    continue;
                };
                let replace = match &best {
                    None => true,
                    Some(old) => {
                        let old_tail_chars = old
                            .morphs
                            .last()
                            .map_or(0, |morph| char_len(&morph.surface));
                        at < n_chars.saturating_sub(old_tail_chars)
                            || (reading.ranked && !old.ranked)
                            || reading.spelling < old.spelling
                    }
                };
                if replace {
                    best = Some(reading);
                }
            }
        }
        best
    }

    #[allow(clippy::too_many_arguments)]
    fn read_match(
        word: &str,
        at_chars: usize,
        at_bytes: usize,
        prev_char: Option<char>,
        m: &ParadigmMatch,
        lexicon: &dyn RootLexiconView,
        depth: usize,
    ) -> Option<VerbReading> {
        if !Self::base_fits(at_chars, prev_char, m) {
            return None;
        }
        let base = &word[..at_bytes];
        let bare_imp =
            m.irregular.is_some() && m.tail_chars <= 2 && m.ending.features.is_imperative;
        if at_chars > 0 && bare_imp && base != "लै" {
            return None;
        }
        let past = m.irregular.is_some_and(|ir| {
            !ir.past.is_empty() && !m.tail.starts_with(ir.probable) && m.tail.starts_with(ir.past)
        });
        let stem = Self::resolve(base, m.cls, m.irregular, lexicon, depth, past)?;
        let rare = m.ending.spelling != Spelling::Standard || m.ending.rarity > 1;
        if !stem.ranked && !lexicon.weak_roots() && rare {
            return None;
        }
        if stem.honorific && m.tail == "हुन्" {
            return None;
        }
        let e = m.ending;
        let mut f = e.features;
        if stem.honorific {
            let imperative = m.tail == "होस्" || m.tail == "होला" || m.tail == "होऊ";
            f = VerbFeatures {
                tense: f.tense,
                person: Person::Honorific,
                finiteness: f.finiteness,
                is_negative: f.is_negative,
                is_imperative: imperative && m.tail != "होला",
                is_feminine: f.is_feminine,
            };
        }
        let mut spelling = e.spelling;
        if m.cls == StemClass::Consonant
            && prev_char == Some('र')
            && m.tail_first == VIRAMA
            && m.tail_second == Some('य')
        {
            spelling = Spelling::Misspelt;
        }
        let mut morphs = stem.steps;
        morphs.push(Morph::new(m.tail.clone(), MorphTag::VerbEnding));
        Some(VerbReading {
            verb_infinitive: stem.infinitive,
            root_class: stem.root_class,
            ranked: stem.ranked,
            ending: Some(e),
            features: f,
            host: e.host,
            spelling,
            morphs,
        })
    }

    fn base_fits(at_chars: usize, prev_char: Option<char>, m: &ParadigmMatch) -> bool {
        if m.cls == StemClass::Irregular {
            return true;
        }
        let Some(last) = prev_char else {
            return false;
        };
        match m.cls {
            StemClass::Consonant => {
                is_consonant(last) && (m.tail_second != Some(ZWJ) || last == 'र')
            }
            StemClass::Cluster => at_chars >= 2 && is_consonant(last),
            StemClass::IStem => last == 'ि' || last == 'इ',
            StemClass::UStem => last == 'ा' || last == 'आ' || last == 'ि',
            StemClass::Irregular => true,
        }
    }

    fn resolve(
        base: &str,
        cls: StemClass,
        irregular: Option<Irregular>,
        lexicon: &dyn RootLexiconView,
        depth: usize,
        past: bool,
    ) -> Option<VerbStem> {
        if cls == StemClass::Irregular {
            return Self::resolve_irregular(base, irregular?, past, lexicon, depth);
        }
        let mut infinitive = String::with_capacity(base.len() + cls.infinitive_tail().len());
        infinitive.push_str(base);
        infinitive.push_str(cls.infinitive_tail());
        if let Some(entry) = Self::verb_entry(&infinitive, cls, base, lexicon) {
            return Some(VerbStem {
                infinitive,
                root_class: cls.root_class(),
                ranked: !entry.is_extended_vocabulary(),
                steps: Vec::new(),
                honorific: false,
            });
        }
        if depth >= VERB_MAX_DEPTH || char_len(base) < 3 {
            return None;
        }
        match cls {
            StemClass::Consonant => Self::obligation(base, lexicon, depth)
                .or_else(|| Self::vector(base, CONSONANT_VECTORS, lexicon, depth)),
            StemClass::Cluster => Self::vector(base, CLUSTER_VECTORS, lexicon, depth),
            StemClass::UStem => Self::vector(base, U_VECTORS, lexicon, depth)
                .or_else(|| Self::causative(base, lexicon)),
            StemClass::IStem => Self::passive(base, lexicon, depth),
            StemClass::Irregular => None,
        }
    }

    fn resolve_irregular(
        base: &str,
        verb: Irregular,
        past: bool,
        lexicon: &dyn RootLexiconView,
        depth: usize,
    ) -> Option<VerbStem> {
        if base.is_empty() {
            let entry = lexicon.entry(verb.infinitive)?;
            let cls = if verb.infinitive == "आउनु" {
                RootClass::VerbU
            } else {
                RootClass::VerbIrregular
            };
            return Some(VerbStem {
                infinitive: verb.infinitive.to_owned(),
                root_class: cls,
                ranked: !entry.is_extended_vocabulary(),
                steps: Vec::new(),
                honorific: false,
            });
        }
        if depth >= VERB_MAX_DEPTH || char_len(base) < 2 {
            return None;
        }
        match verb.infinitive {
            "हुनु" => {
                if !base.ends_with("नु") {
                    return None;
                }
                let main = Self::read_infinitive(base, lexicon, depth)?;
                let mut steps = main.morphs;
                let last_surf = steps.pop()?.surface;
                steps.push(Morph::new(last_surf, MorphTag::Honorific));
                Some(VerbStem {
                    infinitive: main.verb_infinitive,
                    root_class: main.root_class,
                    ranked: main.ranked,
                    steps,
                    honorific: true,
                })
            }
            "दिनु" | "लिनु" | "जानु" => {
                if base == "लै" && verb.infinitive == "जानु" && !past {
                    let entry = lexicon.entry("लैजानु")?;
                    return Some(VerbStem {
                        infinitive: String::from("लैजानु"),
                        root_class: RootClass::VerbIrregular,
                        ranked: !entry.is_extended_vocabulary(),
                        steps: Vec::new(),
                        honorific: false,
                    });
                }
                let main = Self::participle(base, lexicon, depth + 1)?;
                let p_step = Self::participle_step(base, &main, MorphTag::VerbEnding);
                let mut steps = main.steps;
                steps.extend(p_step);
                steps.push(Morph::new(
                    verb.infinitive.strip_suffix("नु").unwrap_or(verb.infinitive),
                    MorphTag::VectorVerb,
                ));
                Some(VerbStem {
                    infinitive: main.infinitive,
                    root_class: main.root_class,
                    ranked: main.ranked,
                    steps,
                    honorific: false,
                })
            }
            _ => None,
        }
    }

    fn read_infinitive(
        word: &str,
        lexicon: &dyn RootLexiconView,
        depth: usize,
    ) -> Option<VerbReading> {
        Self::read_positive(word, lexicon, depth + 1, false)
            .filter(|r| r.ending.is_some_and(|e| e.is_infinitive))
    }

    fn obligation(base: &str, lexicon: &dyn RootLexiconView, depth: usize) -> Option<VerbStem> {
        if char_len(base) < 5 || !base.ends_with("नुपर") {
            return None;
        }
        let inf_part = drop_last_chars(base, 2);
        let main = Self::read_infinitive(inf_part, lexicon, depth)?;
        let mut steps = main.morphs;
        steps.push(Morph::new("पर्", MorphTag::Obligation));
        Some(VerbStem {
            infinitive: main.verb_infinitive,
            root_class: main.root_class,
            ranked: main.ranked,
            steps,
            honorific: false,
        })
    }

    fn vector(
        base: &str,
        vectors: &[&str],
        lexicon: &dyn RootLexiconView,
        depth: usize,
    ) -> Option<VerbStem> {
        let base_chars = char_len(base);
        for &v in vectors {
            let v_chars = char_len(v);
            if base_chars < v_chars + 2 || !base.ends_with(v) {
                continue;
            }
            let mut left = &base[..base.len() - v.len()];
            let negated = v == "सक" && char_len(left) > 2 && left.ends_with('न');
            if negated {
                left = drop_last_chars(left, 1);
            }
            if (v == "पर" || v == "लाग") && !left.ends_with('इ') {
                continue;
            }
            let Some(main) = Self::participle(left, lexicon, depth + 1) else {
                continue;
            };
            let p_step = Self::participle_step(left, &main, MorphTag::VerbEnding);
            let mut steps = main.steps;
            steps.extend(p_step);
            if negated {
                steps.push(Morph::new("न", MorphTag::Negative));
            }
            steps.push(Morph::new(v, MorphTag::VectorVerb));
            return Some(VerbStem {
                infinitive: main.infinitive,
                root_class: main.root_class,
                ranked: main.ranked,
                steps,
                honorific: false,
            });
        }
        None
    }

    fn participle_step(participle: &str, verb: &VerbStem, tag: MorphTag) -> Vec<Morph> {
        if char_len(&verb.infinitive) == char_len(participle) + 2
            && verb.infinitive.starts_with(participle)
        {
            Vec::new()
        } else if IRREGULARS.iter().any(|ir| ir.participle == participle) {
            vec![Morph::new(participle, tag)]
        } else {
            vec![Morph::new(last_n_chars(participle, 1), tag)]
        }
    }

    fn participle(word: &str, lexicon: &dyn RootLexiconView, depth: usize) -> Option<VerbStem> {
        if char_len(word) < 2 {
            return None;
        }
        let last = word.chars().next_back()?;
        if last != 'ि' && last != 'इ' {
            return None;
        }
        let own = format!("{word}नु");
        let entry = Self::verb_entry(&own, StemClass::IStem, word, lexicon);
        let active = Self::active_of(word, lexicon, depth);
        if let Some(act) = active {
            if act.ranked || entry.as_ref().is_none_or(|e| e.is_extended_vocabulary()) {
                return Some(act);
            }
        }
        entry.map(|e| VerbStem {
            infinitive: own,
            root_class: RootClass::VerbI,
            ranked: !e.is_extended_vocabulary(),
            steps: Vec::new(),
            honorific: false,
        })
    }

    fn passive(base: &str, lexicon: &dyn RootLexiconView, depth: usize) -> Option<VerbStem> {
        let active = Self::active_of(base, lexicon, depth + 1)?;
        let p_step = Self::participle_step(base, &active, MorphTag::Passive);
        let mut steps = active.steps;
        steps.extend(p_step);
        Some(VerbStem {
            infinitive: active.infinitive,
            root_class: active.root_class,
            ranked: active.ranked,
            steps,
            honorific: false,
        })
    }

    fn active_of(word: &str, lexicon: &dyn RootLexiconView, depth: usize) -> Option<VerbStem> {
        let base = drop_last_chars(word, 1);
        if base.is_empty() {
            return None;
        }
        if word.ends_with('ि') {
            let last_b = base.chars().next_back()?;
            if !is_consonant(last_b) || char_len(base) < 2 {
                return None;
            }
            if let Some(consonant) =
                Self::resolve(base, StemClass::Consonant, None, lexicon, depth, false)
            {
                return Some(consonant);
            }
            return Self::resolve(base, StemClass::Cluster, None, lexicon, depth, false);
        }
        for v in IRREGULARS {
            if v.participle != word {
                continue;
            }
            let entry = lexicon.entry(v.infinitive)?;
            return Some(VerbStem {
                infinitive: v.infinitive.to_owned(),
                root_class: RootClass::VerbIrregular,
                ranked: !entry.is_extended_vocabulary(),
                steps: Vec::new(),
                honorific: false,
            });
        }
        if base.ends_with("दि") || base.ends_with("लि") {
            let tail = last_n_chars(base, 2);
            let prefix = drop_last_chars(base, 2);
            let verb = *IRREGULARS.iter().find(|v| v.present == tail)?;
            return Self::resolve_irregular(prefix, verb, false, lexicon, depth);
        }
        let last_b = base.chars().next_back()?;
        if last_b != 'ा' && last_b != 'आ' && last_b != 'ि' {
            return None;
        }
        Self::resolve(base, StemClass::UStem, None, lexicon, depth, false)
    }

    fn causative(base: &str, lexicon: &dyn RootLexiconView) -> Option<VerbStem> {
        if !base.ends_with('ा') || char_len(base) < 3 {
            return None;
        }
        let root = drop_last_chars(base, 1);
        let mut r_chars = root.chars().rev();
        let last = r_chars.next()?;
        if !is_consonant(last) {
            return None;
        }
        if r_chars.next() == Some('ा') {
            return None;
        }
        let cls = if Self::keeps_inherent_vowel(root) {
            StemClass::Cluster
        } else {
            StemClass::Consonant
        };
        let infinitive = format!("{root}{}", cls.infinitive_tail());
        let entry = Self::verb_entry(&infinitive, cls, root, lexicon)?;
        if entry.is_extended_vocabulary() {
            return None;
        }
        Some(VerbStem {
            infinitive,
            root_class: cls.root_class(),
            ranked: true,
            steps: vec![Morph::new("ाउ", MorphTag::Causative)],
            honorific: false,
        })
    }

    fn verb_entry(
        infinitive: &str,
        cls: StemClass,
        base: &str,
        lexicon: &dyn RootLexiconView,
    ) -> Option<LexiconEntry> {
        let letters = NominalMorphology::base_letters(base);
        if cls == StemClass::IStem && letters < 2 {
            return None;
        }
        let has_inner_zwj = infinitive.find(ZWJ).is_some_and(|idx| idx > 0);
        let entry = lexicon.entry(infinitive).or_else(|| {
            if has_inner_zwj {
                let plain = infinitive.replace(ZWJ, "");
                lexicon.entry(&plain)
            } else {
                None
            }
        });
        let Some(entry) = entry else {
            return if cls == StemClass::UStem && letters >= 3 {
                Self::purposive(base, lexicon)
            } else {
                None
            };
        };
        if cls == StemClass::Cluster
            && !Self::keeps_inherent_vowel(base)
            && !lexicon.contains(&format!("{base}न्छ"))
        {
            return None;
        }
        if infinitive.starts_with('न') && char_len(infinitive) > 4 {
            let pos = &infinitive['न'.len_utf8()..];
            if let Some(positive) = lexicon.entry(pos) {
                if entry.is_extended_vocabulary() || !positive.is_extended_vocabulary() {
                    return None;
                }
            }
        }
        if !entry.is_extended_vocabulary() {
            return Some(entry);
        }
        if letters >= VERB_MIN_UNRANKED_LETTERS || lexicon.weak_roots() {
            return Some(entry);
        }
        if Self::has_listed_form(base, cls, lexicon) {
            Some(entry)
        } else {
            None
        }
    }

    fn purposive(base: &str, lexicon: &dyn RootLexiconView) -> Option<LexiconEntry> {
        lexicon
            .entry(&format!("{base}उन"))
            .filter(|e| !e.is_extended_vocabulary())
    }

    fn has_listed_form(base: &str, cls: StemClass, lexicon: &dyn RootLexiconView) -> bool {
        match cls {
            StemClass::Consonant => {
                lexicon.contains(&format!("{base}्ने"))
                    || lexicon.contains(&format!("{base}ेको"))
                    || lexicon.contains(&format!("{base}्न"))
                    || lexicon.contains(&format!("{base}्छ"))
            }
            StemClass::Cluster => {
                lexicon.contains(&format!("{base}ने"))
                    || lexicon.contains(&format!("{base}ेको"))
                    || lexicon.contains(&format!("{base}न्छ"))
            }
            StemClass::UStem => {
                lexicon.contains(&format!("{base}उने"))
                    || lexicon.contains(&format!("{base}एको"))
                    || lexicon.contains(&format!("{base}उन"))
                    || lexicon.contains(&format!("{base}उँछ"))
            }
            StemClass::IStem => {
                lexicon.contains(&format!("{base}ने"))
                    || lexicon.contains(&format!("{base}एको"))
                    || lexicon.contains(&format!("{base}न्छ"))
            }
            StemClass::Irregular => true,
        }
    }

    fn keeps_inherent_vowel(base: &str) -> bool {
        let mut rev = base.chars().rev();
        let Some(last) = rev.next() else {
            return false;
        };
        if last == 'ह' {
            return true;
        }
        let Some(prev) = rev.next() else {
            return false;
        };
        prev == VIRAMA && rev.next().is_some()
    }

    fn bare_imperative(word: &str, lexicon: &dyn RootLexiconView) -> Option<VerbReading> {
        if char_len(word) < 2 {
            return None;
        }
        let ended_with_virama = word.ends_with(VIRAMA);
        let base = if ended_with_virama {
            drop_last_chars(word, 1)
        } else {
            word
        };
        let last_b = base.chars().next_back()?;
        if !is_consonant(last_b) {
            return None;
        }
        for cls in [StemClass::Consonant, StemClass::Cluster] {
            if cls == StemClass::Cluster && ended_with_virama {
                continue;
            }
            let infinitive = format!("{base}{}", cls.infinitive_tail());
            let Some(entry) = Self::verb_entry(&infinitive, cls, base, lexicon) else {
                continue;
            };
            if entry.is_extended_vocabulary() {
                continue;
            }
            let f = VerbFeatures {
                tense: VerbTense::Imperative,
                person: Person::Second,
                finiteness: Finiteness::Weak,
                is_negative: false,
                is_imperative: true,
                is_feminine: false,
            };
            return Some(VerbReading {
                verb_infinitive: infinitive,
                root_class: cls.root_class(),
                ranked: true,
                ending: None,
                features: f,
                host: Host::None,
                spelling: Spelling::Standard,
                morphs: vec![Morph::new(&word[base.len()..], MorphTag::VerbEnding)],
            });
        }
        None
    }

    fn read_joined_auxiliary(word: &str, lexicon: &dyn RootLexiconView) -> Option<VerbReading> {
        let paradigm = verb_paradigm();
        let offsets: Vec<(usize, char)> = word.char_indices().collect();
        let n = offsets.len();
        let min_i = 3usize.max(n.saturating_sub(VERB_MAX_AUXILIARY));
        if n <= min_i {
            return None;
        }
        for i in (min_i..n).rev() {
            let (byte_i, first) = offsets[i];
            if first != 'छ' && first != 'थ' && first != 'ह' {
                continue;
            }
            if i + 1 < n && offsets[i - 1].1 == VIRAMA {
                continue;
            }
            let aux_str = &word[byte_i..];
            let Some(&aux) = paradigm.copulas.get(aux_str) else {
                continue;
            };
            let Some(main) = Self::read_positive(&word[..byte_i], lexicon, 0, false) else {
                continue;
            };
            let tense = main.features.tense;
            let ends_dai = main.morphs.last().is_some_and(|m| m.surface.ends_with("दै"));
            if tense != VerbTense::PerfectParticiple && !ends_dai {
                continue;
            }
            let f = VerbFeatures {
                tense: main.features.tense,
                person: aux.person,
                finiteness: aux.finiteness,
                is_negative: aux.is_negative,
                is_imperative: false,
                is_feminine: false,
            };
            let mut morphs = main.morphs;
            morphs.push(Morph::new(aux_str, MorphTag::Auxiliary));
            return Some(VerbReading {
                verb_infinitive: main.verb_infinitive,
                root_class: main.root_class,
                ranked: main.ranked,
                ending: None,
                features: f,
                host: Host::None,
                spelling: Spelling::Joined,
                morphs,
            });
        }
        None
    }
}

// -----------------------------------------------------------------------------
// NominalMorphology (mirrors morph/NominalMorphology.kt)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
enum NomSlot {
    Classifier = 0,
    Plural = 1,
    Postposition = 2,
    Case = 3,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum NomAfter {
    Nothing,
    Genitive,
    Place,
}

#[derive(Debug, Clone, Copy)]
struct NomSuffix {
    text: &'static str,
    text_chars: usize,
    slot: NomSlot,
    after: NomAfter,
    spelling: Spelling,
    tag: MorphTag,
}

struct NomBase {
    root: String,
    root_class: RootClass,
    morphs: Vec<Morph>,
    confidence: f64,
    spelling: Spelling,
    participle: Option<VerbFeatures>,
}

struct NominalTables {
    suffixes: Vec<NomSuffix>,
    by_last: HashMap<char, Vec<NomSuffix>>,
    formatives_by_last: HashMap<char, Vec<&'static str>>,
    bound_markers: HashMap<&'static str, MorphTag>,
    not_a_base: HashSet<&'static str>,
    direct_pronouns: HashSet<&'static str>,
    oblique_pronouns: HashSet<&'static str>,
    numerals: HashSet<&'static str>,
    numeral_classifiers: HashSet<&'static str>,
    genitive: HashSet<&'static str>,
    place: HashSet<&'static str>,
    when_suffixes: HashSet<&'static str>,
    after_suffixes: HashSet<&'static str>,
    purpose_suffixes: HashSet<&'static str>,
    perfect_o_suffixes: HashSet<&'static str>,
    perfect_i_suffixes: HashSet<&'static str>,
}

static NOMINAL_TABLES: OnceLock<NominalTables> = OnceLock::new();

fn nominal_tables() -> &'static NominalTables {
    NOMINAL_TABLES.get_or_init(|| {
        let mut suffixes = Vec::new();
        let make_suf = |text: &'static str,
                        slot: NomSlot,
                        after: NomAfter,
                        spelling: Spelling,
                        tag: MorphTag| NomSuffix {
            text,
            text_chars: char_len(text),
            slot,
            after,
            spelling,
            tag,
        };
        for &t in &["ले", "लाई", "को", "का", "की", "कै", "मा", "मै", "बाट", "बाटै"]
        {
            suffixes.push(make_suf(
                t,
                NomSlot::Case,
                NomAfter::Nothing,
                Spelling::Standard,
                MorphTag::Case,
            ));
        }
        for &t in &[
            "भित्र",
            "बाहिर",
            "माथि",
            "मुनि",
            "तल",
            "अघि",
            "अगाडि",
            "पछि",
            "पछाडि",
            "नजिक",
            "वरिपरि",
            "बीच",
            "बिच",
            "भर",
            "भरि",
            "तिर",
            "तर्फ",
            "पट्टि",
            "सम्म",
            "मध्ये",
            "लगायत",
            "विरुद्ध",
            "कहाँ",
            "अन्तर्गत",
        ] {
            suffixes.push(make_suf(
                t,
                NomSlot::Postposition,
                NomAfter::Place,
                Spelling::Standard,
                MorphTag::Postposition,
            ));
        }
        for &t in &[
            "सँग",
            "सित",
            "देखि",
            "प्रति",
            "सहित",
            "बाहेक",
            "अनुसार",
            "बमोजिम",
            "मार्फत",
            "द्वारा",
            "बारे",
            "उपर",
            "भन्दा",
            "बिना",
            "विना",
        ] {
            suffixes.push(make_suf(
                t,
                NomSlot::Postposition,
                NomAfter::Genitive,
                Spelling::Standard,
                MorphTag::Postposition,
            ));
        }
        for &t in &[
            "सँगै",
            "सम्मै",
            "तिरै",
            "भित्रै",
            "भरै",
            "जस्तो",
            "जस्ता",
            "जस्ती",
            "जस्तै",
            "झैँ",
            "निम्ति",
            "सम्बन्धी",
            "सरह",
            "समेत",
            "मुताबिक",
            "बापत",
            "वापत",
            "जति",
            "पिच्छे",
        ] {
            suffixes.push(make_suf(
                t,
                NomSlot::Postposition,
                NomAfter::Nothing,
                Spelling::Standard,
                MorphTag::Postposition,
            ));
        }
        suffixes.push(make_suf(
            "झैं",
            NomSlot::Postposition,
            NomAfter::Nothing,
            Spelling::Variant,
            MorphTag::Postposition,
        ));
        suffixes.push(make_suf(
            "नै",
            NomSlot::Case,
            NomAfter::Nothing,
            Spelling::Joined,
            MorphTag::Emphatic,
        ));
        suffixes.push(make_suf(
            "हरू",
            NomSlot::Plural,
            NomAfter::Nothing,
            Spelling::Standard,
            MorphTag::Plural,
        ));
        suffixes.push(make_suf(
            "हरु",
            NomSlot::Plural,
            NomAfter::Nothing,
            Spelling::Alternative,
            MorphTag::Plural,
        ));
        for &t in &[
            "जी",
            "ज्यू",
            "वटा",
            "वटी",
            "वटै",
            "ओटा",
            "जना",
            "जनै",
            "पटक",
            "चोटि",
            "थरी",
            "गुना",
            "गुणा",
        ] {
            suffixes.push(make_suf(
                t,
                NomSlot::Classifier,
                NomAfter::Nothing,
                Spelling::Standard,
                MorphTag::Classifier,
            ));
        }

        let mut by_last: HashMap<char, Vec<NomSuffix>> = HashMap::new();
        for &s in &suffixes {
            let last = s.text.chars().next_back().unwrap();
            by_last.entry(last).or_default().push(s);
        }
        for list in by_last.values_mut() {
            list.sort_by_key(|a| std::cmp::Reverse(a.text_chars));
        }

        let mut sorted_formatives: Vec<&'static str> = NominalMorphology::FORMATIVE_LIST.to_vec();
        sorted_formatives.sort_by_key(|a| std::cmp::Reverse(char_len(a)));
        let mut formatives_by_last: HashMap<char, Vec<&'static str>> = HashMap::new();
        for f in sorted_formatives {
            let last = f.chars().next_back().unwrap();
            formatives_by_last.entry(last).or_default().push(f);
        }

        let mut bound_markers = HashMap::new();
        for &m in &["को", "का", "की", "कै", "मा", "मै", "ले", "लाई", "बाट", "बाटै"]
        {
            bound_markers.insert(m, MorphTag::Case);
        }
        for &m in &["सँग", "सँगै", "सित", "द्वारा"] {
            bound_markers.insert(m, MorphTag::Postposition);
        }
        for &m in &["हरू", "हरु"] {
            bound_markers.insert(m, MorphTag::Plural);
        }

        let not_a_base: HashSet<&'static str> = [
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
        .collect();

        let direct_pronouns: HashSet<&'static str> =
            ["यो", "त्यो", "ऊ", "जो", "को", "म", "तँ", "मैले", "तैँले"]
                .into_iter()
                .collect();

        let oblique_pronouns: HashSet<&'static str> = [
            "यस",
            "उस",
            "त्यस",
            "जस",
            "कस",
            "यिन",
            "उन",
            "तिन",
            "जुन",
            "कुन",
            "यिनी",
            "उनी",
            "तिनी",
            "यी",
            "ती",
            "के",
            "जे",
            "कसै",
            "हामी",
            "तिमी",
            "आफू",
            "उहाँ",
            "यहाँ",
            "तपाईँ",
            "तपाईं",
        ]
        .into_iter()
        .collect();

        let numerals: HashSet<&'static str> = [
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
        .collect();

        let numeral_classifiers: HashSet<&'static str> = [
            "वटा",
            "वटी",
            "वटै",
            "ओटा",
            "जना",
            "जनै",
            "पटक",
            "चोटि",
            "थरी",
            "गुना",
            "गुणा",
        ]
        .into_iter()
        .collect();

        let genitive: HashSet<&'static str> = ["को", "का", "की", "कै"].into_iter().collect();
        let place: HashSet<&'static str> =
            ["को", "का", "की", "कै", "मा", "मै", "बाट", "बाटै", "ले", "लाई"]
                .into_iter()
                .collect();

        let when_suffixes: HashSet<&'static str> = ["को", "का", "सम्म", "देखि", "भन्दा", "मा"]
            .into_iter()
            .collect();
        let after_suffixes: HashSet<&'static str> = [
            "पछि",
            "सम्म",
            "देखि",
            "मा",
            "झैँ",
            "झैं",
            "जस्तो",
            "जस्तै",
            "जति",
            "बापत",
            "वापत",
            "सँगै",
            "बमोजिम",
            "अनुसार",
            "भर",
            "भरि",
        ]
        .into_iter()
        .collect();
        let purpose_suffixes: HashSet<&'static str> =
            ["को", "का", "लाई", "बाट", "मा"].into_iter().collect();
        let perfect_o_suffixes: HashSet<&'static str> = [
            "ले",
            "मा",
            "मै",
            "लाई",
            "भन्दा",
            "जस्तो",
            "जस्तै",
            "झैँ",
            "अनुसार",
            "प्रति",
            "बारे",
            "हरू",
            "देखि",
            "सम्म",
        ]
        .into_iter()
        .collect();
        let perfect_i_suffixes: HashSet<&'static str> =
            ["ले", "लाई", "को", "का", "सँग", "मा"].into_iter().collect();

        NominalTables {
            suffixes,
            by_last,
            formatives_by_last,
            bound_markers,
            not_a_base,
            direct_pronouns,
            oblique_pronouns,
            numerals,
            numeral_classifiers,
            genitive,
            place,
            when_suffixes,
            after_suffixes,
            purpose_suffixes,
            perfect_o_suffixes,
            perfect_i_suffixes,
        }
    })
}

const HOST_PROBES: &[&str] = &["हरू", "को", "मा", "ले", "लाई"];
const MIN_PART_LETTERS: usize = 3;
const MIN_UNRANKED_LETTERS: usize = 3;

pub struct NominalMorphology;

impl NominalMorphology {
    pub const FORMATIVE_LIST: &'static [&'static str] = &[
        "स्थित",
        "युक्त",
        "पूर्ण",
        "वाद",
        "वादी",
        "कर्ता",
        "गत",
        "जन्य",
        "मूलक",
        "विहीन",
        "रहित",
        "पूर्व",
        "योग्य",
        "कालीन",
        "केन्द्रित",
        "मुखी",
        "बद्ध",
        "शील",
        "प्रेमी",
        "मय",
        "पूर्वक",
        "सम्मत",
        "व्यापी",
        "बहादुर",
        "प्रसाद",
        "कुमार",
        "कुमारी",
        "नारायण",
        "चन्द्र",
        "नाथ",
        "देवी",
        "पुर",
        "नगर",
        "गञ्ज",
        "गाउँ",
        "खोला",
    ];

    pub const PREFIXES: &'static [&'static str] = &[
        "उप",
        "गैर",
        "बहु",
        "अन्तर",
        "सह",
        "नव",
        "पूर्व",
        "महा",
        "पुनः",
        "अर्ध",
        "अति",
    ];

    pub const SANDHI_FORMATIVES: &'static [&'static str] = &["ालय", "ात्मक", "ीकरण"];

    pub const ALTERNATIVE_MARKERS: &'static [(&'static str, &'static str)] = &[("हरु", "हरू")];

    pub fn bound_marker(word: &str) -> Option<MorphTag> {
        nominal_tables().bound_markers.get(word).copied()
    }

    pub fn alternative_marker_standard(word: &str) -> Option<&'static str> {
        Self::ALTERNATIVE_MARKERS
            .iter()
            .find(|&&(alt, _)| alt == word)
            .map(|&(_, std)| std)
    }

    pub fn is_never_a_base(word: &str) -> bool {
        let t = nominal_tables();
        (t.not_a_base.contains(word) && !t.numerals.contains(word))
            || t.direct_pronouns.contains(word)
            || t.bound_markers.contains_key(word)
    }

    pub fn is_numeral_root(word: &str) -> bool {
        nominal_tables().numerals.contains(word)
    }

    pub fn is_particle_or_copula(word: &str) -> bool {
        nominal_tables().not_a_base.contains(word)
    }

    pub fn is_bound_postposition(word: &str) -> bool {
        let t = nominal_tables();
        let bound_with_place = matches!(word, "सम्म" | "लगायत" | "मध्ये" | "भर" | "भरि");
        t.suffixes.iter().any(|s| {
            s.text == word
                && s.slot == NomSlot::Postposition
                && (s.after != NomAfter::Place || bound_with_place)
        })
    }

    pub fn can_end_in_halanta(noun: &str) -> bool {
        let mut rev = noun.chars().rev();
        let _last = match rev.next() {
            Some(c) => c,
            None => return false,
        };
        let Some(prev) = rev.next() else {
            return false;
        };
        rev.next().is_some() && matches!(prev, 'त' | 'द' | 'न' | 'म' | 'क')
    }

    pub fn base_letters(text: &str) -> usize {
        text.chars()
            .filter(|&c| is_consonant(c) || is_independent_vowel(c))
            .count()
    }

    pub fn read(
        word: &str,
        lexicon: &dyn RootLexiconView,
        overlay: Option<&dyn OverlayView>,
    ) -> Option<MorphAnalysis> {
        let stripped = Self::strip(word, None, None, None, lexicon, overlay);
        if let Some(ref a) = stripped {
            if a.spelling <= Spelling::Variant {
                return stripped;
            }
        }
        match Self::derived(word, lexicon) {
            Some(own) => Some(Self::build_analysis(own, &[], Spelling::Standard)),
            None => stripped,
        }
    }

    fn build_analysis(base: NomBase, suffixes: &[NomSuffix], spelling: Spelling) -> MorphAnalysis {
        let mut morphs = base.morphs;
        for s in suffixes {
            morphs.push(Morph::new(s.text, s.tag));
        }
        MorphAnalysis {
            root: base.root,
            root_class: base.root_class,
            morphs,
            confidence: base.confidence,
            spelling: spelling.max(base.spelling),
            verb: None,
            participle: base.participle,
        }
    }

    fn strip(
        word: &str,
        inner: Option<NomSuffix>,
        middle: Option<NomSuffix>,
        outer: Option<NomSuffix>,
        lexicon: &dyn RootLexiconView,
        overlay: Option<&dyn OverlayView>,
    ) -> Option<MorphAnalysis> {
        if word.is_empty() {
            return None;
        }
        if let Some(inn) = inner {
            if let Some(base) = Self::base(word, inn, lexicon, overlay) {
                let mut chain = Vec::with_capacity(3);
                chain.push(inn);
                if let Some(m) = middle {
                    chain.push(m);
                }
                if let Some(o) = outer {
                    chain.push(o);
                }
                let max_spell = chain
                    .iter()
                    .map(|s| s.spelling)
                    .max()
                    .unwrap_or(Spelling::Standard);
                return Some(Self::build_analysis(base, &chain, max_spell));
            }
            if outer.is_some() {
                return None;
            }
        }
        let last = word.chars().next_back()?;
        let candidates = nominal_tables().by_last.get(&last)?;
        let word_chars = char_len(word);
        for &s in candidates {
            if word_chars <= s.text_chars || !word.ends_with(s.text) {
                continue;
            }
            if let Some(inn) = inner {
                if !Self::fits(s, inn) {
                    continue;
                }
            }
            let rest = &word[..word.len() - s.text.len()];
            if rest.ends_with(VIRAMA) && s.slot != NomSlot::Case && s.slot != NomSlot::Plural {
                continue;
            }
            if let Some(found) = Self::strip(rest, Some(s), inner, middle, lexicon, overlay) {
                return Some(found);
            }
        }
        None
    }

    fn fits(left: NomSuffix, right: NomSuffix) -> bool {
        let t = nominal_tables();
        if right.tag == MorphTag::Emphatic {
            return left.slot != NomSlot::Case || !left.text.ends_with('ै');
        }
        if left.slot >= right.slot {
            return false;
        }
        if left.slot != NomSlot::Postposition {
            return true;
        }
        match left.after {
            NomAfter::Nothing => false,
            NomAfter::Genitive => t.genitive.contains(right.text),
            NomAfter::Place => t.place.contains(right.text),
        }
    }

    fn base(
        word: &str,
        next: NomSuffix,
        lexicon: &dyn RootLexiconView,
        overlay: Option<&dyn OverlayView>,
    ) -> Option<NomBase> {
        let t = nominal_tables();
        if t.not_a_base.contains(word) && !t.numerals.contains(word) {
            return None;
        }
        if let Some(num) = Self::number(word, next) {
            return Some(num);
        }
        if word == "म" || word == "तँ" {
            if next.slot == NomSlot::Plural || next.slot == NomSlot::Classifier {
                return None;
            }
            if next.text == "ले" || t.genitive.contains(next.text) {
                return None;
            }
            return Some(NomBase {
                root: word.to_owned(),
                root_class: RootClass::Pronoun,
                morphs: Vec::new(),
                confidence: 0.95,
                spelling: Spelling::Standard,
                participle: None,
            });
        }
        if word == "ऊ" && next.text == "सँग" {
            return Some(NomBase {
                root: word.to_owned(),
                root_class: RootClass::Pronoun,
                morphs: Vec::new(),
                confidence: 0.95,
                spelling: Spelling::Standard,
                participle: None,
            });
        }
        if t.direct_pronouns.contains(word) {
            return None;
        }
        if (word == "ती" || word == "यी") && next.slot != NomSlot::Postposition {
            return None;
        }
        if matches!(word, "उनी" | "यिनी" | "तिनी") {
            if next.slot == NomSlot::Classifier {
                return None;
            }
            let spelling = if t.genitive.contains(next.text) {
                Spelling::Misspelt
            } else if matches!(next.text, "ले" | "लाई") {
                Spelling::Variant
            } else {
                Spelling::Standard
            };
            return Some(NomBase {
                root: word.to_owned(),
                root_class: RootClass::Pronoun,
                morphs: Vec::new(),
                confidence: 0.95,
                spelling,
                participle: None,
            });
        }
        if t.oblique_pronouns.contains(word) {
            let own_genitive = matches!(word, "हामी" | "तिमी" | "आफू");
            if own_genitive && t.genitive.contains(next.text) {
                return Some(NomBase {
                    root: word.to_owned(),
                    root_class: RootClass::Pronoun,
                    morphs: Vec::new(),
                    confidence: 0.95,
                    spelling: Spelling::Misspelt,
                    participle: None,
                });
            }
            let singular = matches!(word, "के" | "जे" | "कसै");
            if next.slot == NomSlot::Classifier || (singular && next.slot == NomSlot::Plural) {
                return None;
            }
            return Some(NomBase {
                root: word.to_owned(),
                root_class: RootClass::Pronoun,
                morphs: Vec::new(),
                confidence: 0.95,
                spelling: Spelling::Standard,
                participle: None,
            });
        }
        if t.numeral_classifiers.contains(next.text) {
            return None;
        }
        let letters = Self::base_letters(word);
        if letters < 2 {
            return None;
        }
        if overlay.is_some_and(|ov| ov.is_personal_word(word)) {
            return Some(NomBase {
                root: word.to_owned(),
                root_class: RootClass::Nominal,
                morphs: Vec::new(),
                confidence: 0.9,
                spelling: Spelling::Standard,
                participle: None,
            });
        }
        let verb = VerbMorphology::read(word, lexicon);
        if let Some(ref v) = verb {
            if v.host != Host::None {
                if let Some(vb) = Self::verb_base(v, next) {
                    return Some(vb);
                }
                if matches!(v.host, Host::PerfectO | Host::PerfectA | Host::PerfectI) {
                    return None;
                }
            }
        }
        if let Some(entry) = lexicon.entry(word) {
            let own = Self::listed(word, &entry, verb.as_ref(), letters, lexicon);
            if own.is_some() || !entry.is_extended_vocabulary() || char_len(word) < 3 {
                return own;
            }
            return Self::agreement(word, lexicon);
        }
        Self::derived(word, lexicon).filter(|b| {
            b.morphs.last().is_none_or(|m| m.tag != MorphTag::Emphatic) || next.text == "देखि"
        })
    }

    fn number(word: &str, next: NomSuffix) -> Option<NomBase> {
        let t = nominal_tables();
        let first = word.chars().next()?;
        if first.is_ascii_digit() || is_nepali_digit(first) {
            let mut digits = 0usize;
            for c in word.chars() {
                if c.is_ascii_digit() || is_nepali_digit(c) {
                    digits += 1;
                } else if !matches!(c, '.' | ',' | ':' | '/' | '-') {
                    return None;
                }
            }
            if digits == 0 || next.slot == NomSlot::Plural {
                return None;
            }
            return Some(NomBase {
                root: word.to_owned(),
                root_class: RootClass::Numeral,
                morphs: Vec::new(),
                confidence: 0.9,
                spelling: Spelling::Standard,
                participle: None,
            });
        }
        if t.numeral_classifiers.contains(next.text) && t.numerals.contains(word) {
            return Some(NomBase {
                root: word.to_owned(),
                root_class: RootClass::Numeral,
                morphs: Vec::new(),
                confidence: 0.95,
                spelling: Spelling::Standard,
                participle: None,
            });
        }
        None
    }

    fn listed(
        word: &str,
        entry: &LexiconEntry,
        verb: Option<&VerbReading>,
        letters: usize,
        lexicon: &dyn RootLexiconView,
    ) -> Option<NomBase> {
        if letters > 2 && (word.ends_with("हरू") || word.ends_with("हरु")) {
            return None;
        }
        let ranked = !entry.is_extended_vocabulary();
        let weak = !ranked && letters < MIN_UNRANKED_LETTERS && !Self::is_host(word, lexicon);
        if weak && !lexicon.weak_roots() {
            return None;
        }
        if word.ends_with(VIRAMA) && (!Self::can_end_in_halanta(word) || verb.is_some()) {
            return None;
        }
        let suspicious = Self::looks_inflected(word, lexicon)
            || verb.is_some_and(|v| v.ranked && Self::is_verb_only(v));
        if suspicious && !Self::is_host(word, lexicon) {
            return None;
        }
        let cls = if nominal_tables().numerals.contains(word) {
            RootClass::Numeral
        } else if word.ends_with('ो') {
            RootClass::NominalO
        } else {
            RootClass::Nominal
        };
        Some(NomBase {
            root: word.to_owned(),
            root_class: cls,
            morphs: Vec::new(),
            confidence: if ranked {
                0.9
            } else if weak {
                0.3
            } else {
                0.6
            },
            spelling: Spelling::Standard,
            participle: None,
        })
    }

    fn is_verb_only(verb: &VerbReading) -> bool {
        verb.features.finiteness != Finiteness::Weak && verb.features.tense != VerbTense::Probable
    }

    fn is_host(word: &str, lexicon: &dyn RootLexiconView) -> bool {
        for &probe in HOST_PROBES {
            if lexicon.contains(&format!("{word}{probe}")) {
                return true;
            }
        }
        false
    }

    fn looks_inflected(word: &str, lexicon: &dyn RootLexiconView) -> bool {
        let t = nominal_tables();
        let Some(last) = word.chars().next_back() else {
            return false;
        };
        let Some(candidates) = t.by_last.get(&last) else {
            return false;
        };
        let word_chars = char_len(word);
        for &s in candidates {
            if s.slot == NomSlot::Classifier
                || word_chars <= s.text_chars + 1
                || !word.ends_with(s.text)
            {
                continue;
            }
            let rest = &word[..word.len() - s.text.len()];
            if Self::base_letters(rest) < 2 {
                if rest == "म" || rest == "तँ" || t.oblique_pronouns.contains(rest) {
                    return true;
                }
                continue;
            }
            if t.oblique_pronouns.contains(rest) {
                return true;
            }
            if let Some(entry) = lexicon.entry(rest) {
                if !entry.is_extended_vocabulary() || s.slot == NomSlot::Plural {
                    return true;
                }
            }
        }
        false
    }

    fn verb_base(v: &VerbReading, next: NomSuffix) -> Option<NomBase> {
        if !Self::hosts(v.host, next) {
            return None;
        }
        Some(NomBase {
            root: v.verb_infinitive.clone(),
            root_class: v.root_class,
            morphs: v.morphs.clone(),
            confidence: if v.ranked { 0.9 } else { 0.6 },
            spelling: v.spelling,
            participle: Some(v.features),
        })
    }

    fn hosts(host: Host, next: NomSuffix) -> bool {
        let t = nominal_tables();
        match host {
            Host::None => false,
            Host::PerfectO => {
                t.perfect_o_suffixes.contains(next.text) && next.slot != NomSlot::Plural
            }
            Host::PerfectA | Host::Agent => next.slot != NomSlot::Classifier,
            Host::PerfectI => t.perfect_i_suffixes.contains(next.text),
            Host::Infinitive => matches!(next.slot, NomSlot::Case | NomSlot::Postposition),
            Host::Purpose => t.purpose_suffixes.contains(next.text),
            Host::When => t.when_suffixes.contains(next.text),
            Host::After => t.after_suffixes.contains(next.text),
        }
    }

    fn derived(word: &str, lexicon: &dyn RootLexiconView) -> Option<NomBase> {
        if char_len(word) < 3 {
            return None;
        }
        Self::agreement(word, lexicon)
            .or_else(|| Self::ordinal(word, lexicon))
            .or_else(|| Self::compound(word, lexicon))
            .or_else(|| Self::sandhi(word, lexicon))
            .or_else(|| Self::abstract_noun(word, lexicon))
            .or_else(|| Self::verbal_noun(word, lexicon))
    }

    fn verbal_noun(word: &str, lexicon: &dyn RootLexiconView) -> Option<NomBase> {
        if !word.ends_with("ाइ") || Self::base_letters(word) < 3 {
            return None;
        }
        let stem = drop_last_chars(word, 2);
        for (infinitive, cls) in [
            (format!("{stem}्नु"), RootClass::VerbConsonant),
            (format!("{stem}ाउनु"), RootClass::VerbU),
        ] {
            if Self::ranked(&infinitive, lexicon) {
                return Some(NomBase {
                    root: infinitive,
                    root_class: cls,
                    morphs: vec![Morph::new("ाइ", MorphTag::DerivationSuffix)],
                    confidence: 0.6,
                    spelling: Spelling::Standard,
                    participle: None,
                });
            }
        }
        None
    }

    fn sandhi(word: &str, lexicon: &dyn RootLexiconView) -> Option<NomBase> {
        let word_chars = char_len(word);
        for &f in Self::SANDHI_FORMATIVES {
            let f_chars = char_len(f);
            if word_chars <= f_chars + 2 || !word.ends_with(f) {
                continue;
            }
            let stem = &word[..word.len() - f.len()];
            let last_s = stem.chars().next_back()?;
            if !is_consonant(last_s) {
                return None;
            }
            for root in [stem.to_owned(), format!("{stem}ा")] {
                if !Self::is_compound_part(&root, lexicon) {
                    continue;
                }
                return Some(NomBase {
                    root,
                    root_class: RootClass::Nominal,
                    morphs: vec![Morph::new(f, MorphTag::DerivationSuffix)],
                    confidence: 0.5,
                    spelling: Spelling::Standard,
                    participle: None,
                });
            }
        }
        None
    }

    fn ranked(word: &str, lexicon: &dyn RootLexiconView) -> bool {
        lexicon
            .entry(word)
            .is_some_and(|e| !e.is_extended_vocabulary())
    }

    fn agreement(word: &str, lexicon: &dyn RootLexiconView) -> Option<NomBase> {
        let last = word.chars().next_back()?;
        if !matches!(last, 'ै' | 'ा' | 'ी') {
            return None;
        }
        let stem = drop_last_chars(word, 1);
        let stem_last = stem.chars().next_back()?;
        if Self::base_letters(stem) < 2 || !is_consonant(stem_last) {
            return None;
        }
        let base = format!("{stem}ो");
        if let Some(entry) = lexicon.entry(&base) {
            if (!entry.is_extended_vocabulary() || Self::base_letters(stem) >= MIN_UNRANKED_LETTERS)
                && !Self::looks_inflected(&base, lexicon)
                && VerbMorphology::read(&base, lexicon).is_none()
            {
                let listed_a = last != 'ा' && lexicon.contains(&format!("{stem}ा"));
                let fits = match last {
                    'ा' => true,
                    'ी' => listed_a && !entry.is_extended_vocabulary(),
                    _ => listed_a,
                };
                if fits {
                    let tag = if last == 'ै' {
                        MorphTag::Emphatic
                    } else {
                        MorphTag::Agreement
                    };
                    let confidence = if entry.is_extended_vocabulary() {
                        0.5
                    } else {
                        0.85
                    };
                    return Some(NomBase {
                        root: base,
                        root_class: RootClass::NominalO,
                        morphs: vec![Morph::new(last.to_string(), tag)],
                        confidence,
                        spelling: Spelling::Standard,
                        participle: None,
                    });
                }
            }
        }
        if last == 'ै' && Self::ranked(stem, lexicon) && !Self::looks_inflected(stem, lexicon) {
            return Some(NomBase {
                root: stem.to_owned(),
                root_class: RootClass::Nominal,
                morphs: vec![Morph::new("ै", MorphTag::Emphatic)],
                confidence: 0.7,
                spelling: Spelling::Standard,
                participle: None,
            });
        }
        None
    }

    fn ordinal(word: &str, lexicon: &dyn RootLexiconView) -> Option<NomBase> {
        let spelling = if word.ends_with("ौँ") || word.ends_with("औँ") {
            Spelling::Standard
        } else if word.ends_with("ौं") || word.ends_with("औं") {
            Spelling::Variant
        } else {
            return None;
        };
        let stem = drop_last_chars(word, 2);
        let tail = last_n_chars(word, 2);
        let digits = !stem.is_empty()
            && stem
                .chars()
                .all(|c| c.is_ascii_digit() || is_nepali_digit(c));
        if tail.starts_with('औ') != digits {
            return None;
        }
        if !digits && (!nominal_tables().numerals.contains(stem) || !lexicon.contains(stem)) {
            return None;
        }
        Some(NomBase {
            root: stem.to_owned(),
            root_class: RootClass::Numeral,
            morphs: vec![Morph::new(tail, MorphTag::Ordinal)],
            confidence: 0.9,
            spelling,
            participle: None,
        })
    }

    fn compound(word: &str, lexicon: &dyn RootLexiconView) -> Option<NomBase> {
        let word_chars = char_len(word);
        let last = word.chars().next_back()?;
        if let Some(formatives) = nominal_tables().formatives_by_last.get(&last) {
            for &f in formatives {
                if word_chars <= char_len(f) + 2 || !word.ends_with(f) {
                    continue;
                }
                let root = &word[..word.len() - f.len()];
                if !Self::is_compound_part(root, lexicon) {
                    continue;
                }
                return Some(NomBase {
                    root: root.to_owned(),
                    root_class: RootClass::Nominal,
                    morphs: vec![Morph::new(f, MorphTag::DerivationSuffix)],
                    confidence: 0.6,
                    spelling: Spelling::Standard,
                    participle: None,
                });
            }
        }
        for &p in Self::PREFIXES {
            if word_chars <= char_len(p) + 3 || !word.starts_with(p) {
                continue;
            }
            let root = &word[p.len()..];
            let first = root.chars().next()?;
            if !is_consonant(first) && !is_independent_vowel(first) {
                continue;
            }
            if !Self::is_compound_part(root, lexicon) {
                continue;
            }
            return Some(NomBase {
                root: root.to_owned(),
                root_class: RootClass::Nominal,
                morphs: vec![Morph::new(p, MorphTag::DerivationPrefix)],
                confidence: 0.6,
                spelling: Spelling::Standard,
                participle: None,
            });
        }
        None
    }

    fn is_compound_part(root: &str, lexicon: &dyn RootLexiconView) -> bool {
        Self::base_letters(root) >= MIN_PART_LETTERS
            && !root.ends_with(VIRAMA)
            && Self::ranked(root, lexicon)
            && !Self::looks_inflected(root, lexicon)
            && VerbMorphology::read(root, lexicon).is_none_or(|v| v.ending.is_none())
    }

    fn abstract_noun(word: &str, lexicon: &dyn RootLexiconView) -> Option<NomBase> {
        let suffix = if word.ends_with("पन") {
            "पन"
        } else if word.ends_with("ता") {
            "ता"
        } else {
            return None;
        };
        let mut root = drop_last_chars(word, 2).to_owned();
        if Self::base_letters(&root) < MIN_PART_LETTERS {
            return None;
        }
        let last = root.chars().next_back()?;
        if suffix == "ता" {
            if last == 'ि' {
                let lengthened = format!("{}ी", drop_last_chars(&root, 1));
                if Self::ranked(&lengthened, lexicon) {
                    root = lengthened;
                } else {
                    return None;
                }
            } else if !is_consonant(last) || root.ends_with("र्य") || root.ends_with("त्व")
            {
                return None;
            }
        }
        if !Self::ranked(&root, lexicon) || Self::looks_inflected(&root, lexicon) {
            return None;
        }
        if VerbMorphology::read(&root, lexicon).is_some() {
            return None;
        }
        Some(NomBase {
            root,
            root_class: RootClass::Nominal,
            morphs: vec![Morph::new(suffix, MorphTag::DerivationSuffix)],
            confidence: 0.5,
            spelling: Spelling::Standard,
            participle: None,
        })
    }
}

// -----------------------------------------------------------------------------
// RootGuess (mirrors morph/RootGuess.kt)
// -----------------------------------------------------------------------------

struct WithNounRootLexicon<'a> {
    base: &'a dyn NepaliLexiconStore,
    noun: String,
}

impl RootLexiconView for WithNounRootLexicon<'_> {
    fn weak_roots(&self) -> bool {
        false
    }

    fn contains(&self, word: &str) -> bool {
        word == self.noun || self.base.contains(word)
    }

    fn entry(&self, word: &str) -> Option<LexiconEntry> {
        if word == self.noun {
            Some(LexiconEntry {
                word: word.to_owned(),
                frequency: 500,
                aliases: Vec::new(),
                flags: 0,
            })
        } else {
            self.base.entry(word)
        }
    }
}

struct WithVerbsRootLexicon<'a> {
    base: &'a dyn NepaliLexiconStore,
}

impl WithVerbsRootLexicon<'_> {
    fn is_compound(infinitive: &str) -> bool {
        ["रहनु", "रह्नु", "सक्नु", "हाल्नु", "दिनु"].iter().any(|c| {
            infinitive.ends_with(&format!("ि{c}")) || infinitive.ends_with(&format!("इ{c}"))
        })
    }
}

impl RootLexiconView for WithVerbsRootLexicon<'_> {
    fn weak_roots(&self) -> bool {
        false
    }

    fn contains(&self, word: &str) -> bool {
        match self.base.flags_of(word) {
            Some(flags) => is_word_flags(flags, self.base) && may_be_root(word, flags, self.base),
            None => false,
        }
    }

    fn entry(&self, word: &str) -> Option<LexiconEntry> {
        if let Some(e) = self.base.entry(word) {
            return Some(e);
        }
        if char_len(word) > 4 && word.ends_with("नु") && !Self::is_compound(word) {
            Some(LexiconEntry {
                word: word.to_owned(),
                frequency: 500,
                aliases: Vec::new(),
                flags: 0,
            })
        } else {
            None
        }
    }
}

pub struct RootGuess;

impl RootGuess {
    const TELLING_SUFFIXES: &'static [&'static str] = &["हरू", "को", "लाई", "बाट", "सँग", "सँगै"];
    const TELLING_ENDINGS: &'static [&'static str] = &[
        "्नु",
        "उनु",
        "नु",
        "्न",
        "्ने",
        "उने",
        "ने",
        "्छ",
        "्छु",
        "्छन्",
        "्छौँ",
        "्दै",
        "्दैन",
        "्थ्यो",
        "्थे",
        "्यो",
        "ेर",
        "ेको",
        "ेका",
        "ेकी",
        "एको",
        "एका",
        "एकी",
    ];

    pub fn read(word: &str, lexicon: &dyn NepaliLexiconStore, all: bool) -> Option<MorphAnalysis> {
        Self::verb(word, lexicon, false)
            .or_else(|| Self::nominal(word, lexicon, all))
            .or_else(|| {
                if all {
                    Self::verb(word, lexicon, true)
                } else {
                    None
                }
            })
    }

    fn nominal(word: &str, lexicon: &dyn NepaliLexiconStore, all: bool) -> Option<MorphAnalysis> {
        let offsets: Vec<(usize, char)> = word.char_indices().collect();
        let n = offsets.len();
        if n <= 3 {
            return None;
        }
        let mut roots = WithNounRootLexicon {
            base: lexicon,
            noun: String::new(),
        };
        for at in 2..(n - 1) {
            let root = &word[..offsets[at].0];
            if NominalMorphology::base_letters(root) < 2 || NominalMorphology::is_never_a_base(root)
            {
                continue;
            }
            roots.noun.clear();
            roots.noun.push_str(root);
            let Some(a) = NominalMorphology::read(word, &roots, None) else {
                continue;
            };
            if a.root != root || a.is_derived() || a.spelling > Spelling::Variant {
                continue;
            }
            if !matches!(
                a.morphs[0].tag,
                MorphTag::Plural | MorphTag::Case | MorphTag::Postposition
            ) {
                continue;
            }
            if all
                || a.morphs
                    .iter()
                    .any(|m| Self::TELLING_SUFFIXES.contains(&m.surface.as_str()))
            {
                return Some(a);
            }
        }
        None
    }

    fn verb(word: &str, lexicon: &dyn NepaliLexiconStore, all: bool) -> Option<MorphAnalysis> {
        let roots = WithVerbsRootLexicon { base: lexicon };
        let v = VerbMorphology::read(word, &roots)?;
        if v.spelling > Spelling::Variant || lexicon.contains(&v.verb_infinitive) {
            return None;
        }
        if !all
            && !v
                .morphs
                .last()
                .is_some_and(|m| Self::TELLING_ENDINGS.contains(&m.surface.as_str()))
        {
            return None;
        }
        Some(MorphAnalysis {
            root: v.verb_infinitive,
            root_class: v.root_class,
            morphs: v.morphs,
            confidence: 0.2,
            spelling: v.spelling,
            verb: Some(v.features),
            participle: None,
        })
    }
}

// -----------------------------------------------------------------------------
// NepaliFormGenerator (mirrors morph/NepaliFormGenerator.kt)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum LemmaClass {
    Verb,
    VerbKeepsVowel,
    Noun,
    ProperNoun,
    Adjective,
    Pronoun,
    Numeral,
    Indeclinable,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum GeneratorRefusal {
    Malformed,
    Marker,
    Inflected,
    FinalHalanta,
    NotAnInfinitive,
    AmbiguousStem,
    UnknownPronoun,
}

pub type FormSink<'a> = &'a mut dyn FnMut(&str, &FormCell);
pub type CuratedStemsFn<'a> = &'a dyn Fn(&str) -> Option<Vec<String>>;

pub struct GeneratorOptions<'a> {
    pub max_rarity: u8,
    pub variants: bool,
    pub attested: Option<&'a dyn Fn(&str) -> bool>,
    pub withheld: Option<FormSink<'a>>,
}

impl Default for GeneratorOptions<'_> {
    fn default() -> Self {
        Self {
            max_rarity: 2,
            variants: false,
            attested: None,
            withheld: None,
        }
    }
}

struct PronounForms {
    oblique: &'static str,
    without: &'static [&'static str],
    own: &'static [&'static str],
    plural: Option<&'static str>,
    short: Option<&'static str>,
}

static PRONOUN_TABLE: OnceLock<HashMap<&'static str, PronounForms>> = OnceLock::new();

fn pronoun_table() -> &'static HashMap<&'static str, PronounForms> {
    PRONOUN_TABLE.get_or_init(|| {
        const GENITIVE: &[&str] = &["को", "का", "की", "कै"];
        const GENITIVE_LE: &[&str] = &["को", "का", "की", "कै", "ले"];
        const SHORT_STEM: &[&str] = &["को", "का", "की", "कै", "ले", "लाई"];

        let mut m = HashMap::new();
        m.insert(
            "म",
            PronounForms {
                oblique: "म",
                without: GENITIVE_LE,
                own: &["मैले", "मेरो", "मेरा", "मेरी", "मेरै"],
                plural: None,
                short: None,
            },
        );
        m.insert(
            "तँ",
            PronounForms {
                oblique: "तँ",
                without: GENITIVE_LE,
                own: &["तैँले", "तेरो", "तेरा", "तेरी", "तेरै"],
                plural: None,
                short: None,
            },
        );
        m.insert(
            "हामी",
            PronounForms {
                oblique: "हामी",
                without: GENITIVE,
                own: &["हाम्रो", "हाम्रा", "हाम्री", "हाम्रै"],
                plural: Some("हामी"),
                short: None,
            },
        );
        m.insert(
            "तिमी",
            PronounForms {
                oblique: "तिमी",
                without: GENITIVE,
                own: &["तिम्रो", "तिम्रा", "तिम्री", "तिम्रै"],
                plural: Some("तिमी"),
                short: None,
            },
        );
        m.insert(
            "आफू",
            PronounForms {
                oblique: "आफू",
                without: GENITIVE,
                own: &["आफ्नो", "आफ्ना", "आफ्नी", "आफ्नै"],
                plural: Some("आफू"),
                short: None,
            },
        );
        for word in ["तपाईं", "तपाईँ", "उहाँ", "अरू"] {
            m.insert(
                word,
                PronounForms {
                    oblique: word,
                    without: &[],
                    own: &[],
                    plural: Some(word),
                    short: None,
                },
            );
        }
        m.insert(
            "ऊ",
            PronounForms {
                oblique: "उस",
                without: &[],
                own: &["ऊसँग"],
                plural: None,
                short: None,
            },
        );
        for (w, obl) in [
            ("यो", "यस"),
            ("त्यो", "त्यस"),
            ("को", "कस"),
            ("जो", "जस"),
            ("कोही", "कसै"),
        ] {
            m.insert(
                w,
                PronounForms {
                    oblique: obl,
                    without: &[],
                    own: &[],
                    plural: None,
                    short: None,
                },
            );
        }
        for (word, stem) in [("उनी", "उन"), ("यिनी", "यिन"), ("तिनी", "तिन")]
        {
            m.insert(
                word,
                PronounForms {
                    oblique: word,
                    without: SHORT_STEM,
                    own: &[],
                    plural: Some(word),
                    short: Some(stem),
                },
            );
        }
        for word in ["के", "जे", "केही", "सबै"] {
            m.insert(
                word,
                PronounForms {
                    oblique: word,
                    without: &[],
                    own: &[],
                    plural: None,
                    short: None,
                },
            );
        }
        m
    })
}

pub struct NepaliFormGenerator;

impl NepaliFormGenerator {
    pub fn is_pronoun(word: &str) -> bool {
        pronoun_table().contains_key(word)
    }

    pub fn forms(
        lemma: &str,
        lemma_class: LemmaClass,
        options: &mut GeneratorOptions<'_>,
        sink: &mut dyn FnMut(&str, &FormCell),
    ) -> Option<GeneratorRefusal> {
        if !Self::is_well_formed(lemma) {
            return Some(GeneratorRefusal::Malformed);
        }
        if NominalMorphology::bound_marker(lemma).is_some() && lemma_class != LemmaClass::Pronoun {
            return Some(GeneratorRefusal::Marker);
        }
        let cells = form_cells();
        match lemma_class {
            LemmaClass::Verb => return Self::verb(lemma, false, options, sink),
            LemmaClass::VerbKeepsVowel => return Self::verb(lemma, true, options, sink),
            LemmaClass::Pronoun => return Self::pronoun(lemma, options, sink),
            LemmaClass::Indeclinable => sink(lemma, &cells.lemma),
            LemmaClass::Adjective => {
                sink(lemma, &cells.lemma);
                Self::adjective(lemma, options, sink);
                Self::derived(lemma, options, sink);
            }
            LemmaClass::Noun | LemmaClass::ProperNoun | LemmaClass::Numeral => {
                if NominalMorphology::is_never_a_base(lemma) && lemma_class != LemmaClass::Numeral {
                    return Some(GeneratorRefusal::Marker);
                }
                if lemma.ends_with("हरू") || lemma.ends_with("हरु") {
                    return Some(GeneratorRefusal::Inflected);
                }
                if lemma_class == LemmaClass::Noun
                    && lemma.ends_with(VIRAMA)
                    && !NominalMorphology::can_end_in_halanta(lemma)
                {
                    return Some(GeneratorRefusal::FinalHalanta);
                }
                sink(lemma, &cells.lemma);
                match lemma_class {
                    LemmaClass::Numeral => Self::numeral(lemma, options, sink),
                    LemmaClass::ProperNoun => Self::name(lemma, options, sink),
                    _ => Self::noun(lemma, options, sink),
                }
            }
        }
        None
    }

    fn emit(
        stem: &str,
        cells: &[FormCell],
        options: &mut GeneratorOptions<'_>,
        sink: &mut dyn FnMut(&str, &FormCell),
    ) {
        let shown = if options.withheld.is_none() {
            None
        } else {
            Some(Self::rules_in_use(stem, cells, options.attested))
        };
        for c in cells {
            if c.rarity > options.max_rarity || !c.fits(stem) {
                continue;
            }
            if c.spelling != Spelling::Standard
                && !(options.variants && c.spelling == Spelling::Variant)
            {
                continue;
            }
            let mut surface = String::with_capacity(c.prefix.len() + stem.len() + c.tail.len());
            surface.push_str(&c.prefix);
            surface.push_str(stem);
            surface.push_str(&c.tail);
            let allowed = match (&shown, c.unsure) {
                (None, _) | (_, None) => true,
                (Some(set), Some(rule)) => set.contains(&rule),
            };
            if allowed {
                sink(&surface, c);
            } else if let Some(ref mut wh) = options.withheld {
                wh(&surface, c);
            }
        }
    }

    fn rules_in_use(
        stem: &str,
        cells: &[FormCell],
        attested: Option<&dyn Fn(&str) -> bool>,
    ) -> HashSet<UnsureRule> {
        let Some(att) = attested else {
            return HashSet::new();
        };
        let mut found = HashSet::new();
        for c in cells {
            let Some(rule) = c.unsure else {
                continue;
            };
            if !found.contains(&rule) && c.fits(stem) {
                let surface = format!("{}{stem}{}", c.prefix, c.tail);
                if att(&surface) {
                    found.insert(rule);
                }
            }
        }
        found
    }

    fn verb(
        raw: &str,
        keeps_vowel: bool,
        options: &mut GeneratorOptions<'_>,
        sink: &mut dyn FnMut(&str, &FormCell),
    ) -> Option<GeneratorRefusal> {
        if !raw.ends_with("नु") || char_len(raw) < 4 {
            return Some(GeneratorRefusal::NotAnInfinitive);
        }
        let lemma = Self::with_eyelash(raw);
        let fc = form_cells();
        if lemma == "लैजानु" {
            let present: Vec<FormCell> = fc
                .of_irregular("जानु")
                .unwrap_or(&[])
                .iter()
                .filter(|c| c.prefix.is_empty() && c.tail.starts_with("जा"))
                .cloned()
                .collect();
            Self::emit("लै", &present, options, sink);
            return None;
        }
        if let Some(infinitive) = Self::irregular_end(&lemma) {
            let before = &lemma[..lemma.len() - infinitive.len()];
            if !before.is_empty() && infinitive != "जानु" {
                let shared = Self::shared_with_compound(infinitive);
                Self::emit(drop_last_chars(&lemma, 2), &shared, options, sink);
                return None;
            }
            let own = Self::vector_of(infinitive);
            let cells: Vec<FormCell> = fc
                .of_irregular(infinitive)
                .unwrap_or(&[])
                .iter()
                .filter(|c| c.vector.is_none() || (before.is_empty() && c.vector != own))
                .cloned()
                .collect();
            Self::emit(before, &cells, options, sink);
            return None;
        }
        let Some(cls) = Self::stem_class(&lemma, keeps_vowel) else {
            return if Self::is_ambiguous(&lemma) {
                Some(GeneratorRefusal::AmbiguousStem)
            } else {
                Some(GeneratorRefusal::NotAnInfinitive)
            };
        };
        let stem = &lemma[..lemma.len() - cls.infinitive_tail().len()];
        let vector = Self::vector_of(&lemma);
        let all_cells = fc.of_class(cls);
        if let Some(v) = vector {
            let filtered: Vec<FormCell> = all_cells
                .iter()
                .filter(|c| c.vector != Some(v))
                .cloned()
                .collect();
            Self::emit(stem, &filtered, options, sink);
        } else {
            Self::emit(stem, all_cells, options, sink);
        }
        Self::causative(stem, cls, options, sink);
        None
    }

    fn shared_with_compound(infinitive: &str) -> Vec<FormCell> {
        let fc = form_cells();
        let stem = drop_last_chars(infinitive, 2);
        let compound: HashSet<(&str, &str)> = fc
            .of_irregular(infinitive)
            .unwrap_or(&[])
            .iter()
            .filter(|c| c.vector.is_none())
            .map(|c| (c.prefix.as_str(), c.tail.as_str()))
            .collect();
        fc.of_class(StemClass::IStem)
            .iter()
            .filter(|c| {
                c.vector.is_none()
                    && compound.contains(&(c.prefix.as_str(), &format!("{stem}{}", c.tail)))
            })
            .cloned()
            .collect()
    }

    fn vector_of(lemma: &str) -> Option<&'static str> {
        match lemma {
            "रहनु" => Some("रह"),
            "सक्नु" => Some("सक"),
            "हाल्नु" => Some("हाल"),
            "दिनु" => Some("दि"),
            _ => None,
        }
    }

    pub fn with_eyelash(lemma: &str) -> String {
        let Some(at) = lemma.find("र्य") else {
            return lemma.to_owned();
        };
        if at > 0 && lemma[..at].ends_with(VIRAMA) {
            return lemma.to_owned();
        }
        let split = at + "र्".len();
        let mut out = String::with_capacity(lemma.len() + ZWJ.len_utf8());
        out.push_str(&lemma[..split]);
        out.push(ZWJ);
        out.push_str(&lemma[split..]);
        out
    }

    fn irregular_end(lemma: &str) -> Option<&'static str> {
        let fc = form_cells();
        if let Some(ir) = IRREGULARS.iter().find(|v| v.infinitive == lemma) {
            if fc.of_irregular(ir.infinitive).is_some() {
                return Some(ir.infinitive);
            }
        }
        for v in ["दिनु", "लिनु", "जानु"] {
            if !lemma.ends_with(v) {
                continue;
            }
            let prefix = &lemma[..lemma.len() - v.len()];
            let Some(before) = prefix.chars().next_back() else {
                continue;
            };
            if (before == 'ि' || before == 'इ') && NominalMorphology::base_letters(lemma) >= 4 {
                return Some(v);
            }
        }
        None
    }

    pub fn stem_class(lemma: &str, keeps_vowel: bool) -> Option<StemClass> {
        let chars: Vec<char> = lemma.chars().collect();
        if chars.len() < 3 {
            return None;
        }
        let n = chars.len() - 2;
        let last = chars[n - 1];
        if last == VIRAMA {
            if n < 3 || !is_consonant(chars[n - 2]) || chars[n - 2] == 'ह' {
                return None;
            }
            return if chars[n - 3] == VIRAMA {
                None
            } else {
                Some(StemClass::Consonant)
            };
        }
        if last == 'उ' {
            if n < 2 {
                return None;
            }
            let vowel = chars[n - 2];
            return if matches!(vowel, 'ा' | 'आ' | 'ि') {
                Some(StemClass::UStem)
            } else {
                None
            };
        }
        if last == 'ि' || last == 'इ' {
            return if NominalMorphology::base_letters(lemma) >= 3 {
                Some(StemClass::IStem)
            } else {
                None
            };
        }
        if !is_consonant(last) || n < 2 {
            return None;
        }
        let cluster = last == 'ह' || (n >= 3 && chars[n - 2] == VIRAMA);
        if cluster || keeps_vowel {
            Some(StemClass::Cluster)
        } else {
            None
        }
    }

    fn is_ambiguous(lemma: &str) -> bool {
        let chars: Vec<char> = lemma.chars().collect();
        chars.len() >= 4 && is_consonant(chars[chars.len() - 3])
    }

    fn causative(
        stem: &str,
        cls: StemClass,
        options: &mut GeneratorOptions<'_>,
        sink: &mut dyn FnMut(&str, &FormCell),
    ) {
        let Some(att) = options.attested else {
            return;
        };
        if !matches!(cls, StemClass::Consonant | StemClass::Cluster) {
            return;
        }
        let mut rev = stem.chars().rev();
        let _last = rev.next();
        if rev.next() == Some('ा') {
            return;
        }
        const PROBES: &[&str] = &["ाउनु", "ाउने", "ाउन", "ाउँछ", "ाएको", "ायो", "ाए", "ाएर"];
        let hits = PROBES
            .iter()
            .filter(|&&p| att(&format!("{stem}{p}")))
            .count();
        if hits < 2 {
            return;
        }
        Self::emit(stem, &form_cells().causative, options, sink);
    }

    fn noun(
        lemma: &str,
        options: &mut GeneratorOptions<'_>,
        sink: &mut dyn FnMut(&str, &FormCell),
    ) {
        let fc = form_cells();
        match lemma.chars().next_back() {
            Some(VIRAMA) => Self::emit(lemma, &fc.noun_after_halanta, options, sink),
            Some('ो') => {
                Self::emit(lemma, &fc.noun_direct, options, sink);
                Self::emit(drop_last_chars(lemma, 1), &fc.noun_oblique, options, sink);
            }
            _ => Self::emit(lemma, &fc.noun, options, sink),
        }
        Self::derived(lemma, options, sink);
    }

    fn name(
        lemma: &str,
        options: &mut GeneratorOptions<'_>,
        sink: &mut dyn FnMut(&str, &FormCell),
    ) {
        let fc = form_cells();
        if lemma.ends_with(VIRAMA) {
            let filtered: Vec<FormCell> = fc
                .name
                .iter()
                .filter(|c| c.morphs[0].tag != MorphTag::Postposition)
                .cloned()
                .collect();
            Self::emit(lemma, &filtered, options, sink);
        } else {
            Self::emit(lemma, &fc.name, options, sink);
        }
    }

    fn adjective(
        lemma: &str,
        options: &mut GeneratorOptions<'_>,
        sink: &mut dyn FnMut(&str, &FormCell),
    ) {
        if !lemma.ends_with('ो') {
            return;
        }
        Self::emit(
            drop_last_chars(lemma, 1),
            &form_cells().adjective_o,
            options,
            sink,
        );
    }

    fn numeral(
        lemma: &str,
        options: &mut GeneratorOptions<'_>,
        sink: &mut dyn FnMut(&str, &FormCell),
    ) {
        let fc = form_cells();
        Self::emit(lemma, &fc.numeral, options, sink);
        const OWN_ORDINAL: &[&str] = &["एक", "दुई", "तीन", "तिन", "चार", "छ", "नौ"];
        if !OWN_ORDINAL.contains(&lemma) && lemma.chars().next_back().is_some_and(is_consonant) {
            sink(&format!("{lemma}ौँ"), &fc.ordinal);
        }
    }

    fn derived(
        lemma: &str,
        options: &mut GeneratorOptions<'_>,
        sink: &mut dyn FnMut(&str, &FormCell),
    ) {
        let Some(att) = options.attested else {
            return;
        };
        if options.max_rarity < 1 || NominalMorphology::base_letters(lemma) < 3 {
            return;
        }
        let Some(last) = lemma.chars().next_back() else {
            return;
        };
        if last == VIRAMA {
            return;
        }
        let fc = form_cells();
        for c in &fc.derived {
            let surf = format!("{}{lemma}{}", c.prefix, c.tail);
            if att(&surf) {
                sink(&surf, c);
            }
        }
        let stem = if is_consonant(last) {
            lemma
        } else if last == 'ा' {
            drop_last_chars(lemma, 1)
        } else {
            return;
        };
        for c in &fc.derived_by_sandhi {
            let surf = format!("{stem}{}", c.tail);
            if att(&surf) {
                sink(&surf, c);
            }
        }
    }

    fn pronoun(
        lemma: &str,
        options: &mut GeneratorOptions<'_>,
        sink: &mut dyn FnMut(&str, &FormCell),
    ) -> Option<GeneratorRefusal> {
        let Some(p) = pronoun_table().get(lemma) else {
            return Some(GeneratorRefusal::UnknownPronoun);
        };
        let fc = form_cells();
        sink(lemma, &fc.lemma);
        for c in &fc.pronoun {
            let outer = &c.morphs[0];
            if p.without.contains(&outer.surface.as_str()) {
                if let Some(short) = p.short {
                    Self::emit(short, std::slice::from_ref(c), options, sink);
                }
            } else {
                Self::emit(p.oblique, std::slice::from_ref(c), options, sink);
            }
        }
        for &form in p.own {
            sink(form, &fc.own_pronoun);
        }
        if let Some(pl) = p.plural {
            let pl_cells: Vec<FormCell> = fc
                .pronoun_plural
                .iter()
                .filter(|c| c.is_plural)
                .cloned()
                .collect();
            Self::emit(pl, &pl_cells, options, sink);
        }
        None
    }

    pub fn is_well_formed(word: &str) -> bool {
        if word.is_empty() || !NepaliWordForms::is_devanagari_word(word) {
            return false;
        }
        let chars: Vec<char> = word.chars().collect();
        let mut previous = '\0';
        for (i, &c) in chars.iter().enumerate() {
            let ok = if is_consonant(c) {
                true
            } else if is_independent_vowel(c) {
                previous != VIRAMA || (c == 'ऋ' && i >= 2 && chars[i - 2] == 'र')
            } else if is_dependent_vowel(c) || c == VIRAMA {
                is_consonant(previous)
            } else if c == ZWJ {
                previous == VIRAMA && i >= 2 && chars[i - 2] == LETTER_RA && i + 1 < chars.len()
            } else if matches!(c, 'ँ' | 'ं' | 'ः') {
                is_consonant(previous)
                    || is_independent_vowel(previous)
                    || is_dependent_vowel(previous)
            } else {
                false
            };
            if !ok {
                return false;
            }
            previous = c;
        }
        normalize_word_text(word) == word
    }
}

// -----------------------------------------------------------------------------
// RichWordRecognition & RecognitionCache (mirrors morph/WordRecognition.kt)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone)]
pub struct RichWordRecognition {
    pub word: String,
    pub is_listed: bool,
    pub is_personal: bool,
    pub flags: u8,
    pub weight: u16,
    pub analysis: Option<MorphAnalysis>,
    pub weak_analysis: Option<MorphAnalysis>,
    pub(crate) analysis_done: bool,
    pub(crate) weak_done: bool,
    config: EligibilityConfig,
}

impl RichWordRecognition {
    const INHERITED_BITS: u8 = FLAG_POSSIBLY_OFFENSIVE | FLAG_EXTENDED_VOCABULARY;

    pub fn is_form(&self) -> bool {
        !self.is_listed
            && !self.is_personal
            && self
                .analysis
                .as_ref()
                .is_some_and(|a| a.spelling <= Spelling::Variant)
    }

    pub fn root(&self) -> Option<&str> {
        if self.is_form() {
            self.analysis.as_ref().map(|a| a.root.as_str())
        } else if self.is_listed || self.is_personal {
            Some(self.word.as_str())
        } else {
            None
        }
    }

    pub fn tier(&self) -> Option<LexiconTier> {
        if self.is_listed || self.is_form() {
            Some(tier_of_config(self.flags, &self.config))
        } else {
            None
        }
    }

    pub fn eligibility(
        &self,
        lexicon: &dyn NepaliLexiconStore,
        feature: LexiconFeature,
        allow_offensive: bool,
    ) -> Option<LexiconEligibility> {
        if self.is_personal {
            Some(lexicon.eligibility_of_flags(self.flags, feature, allow_offensive, true))
        } else if self.is_listed || self.is_form() {
            Some(lexicon.eligibility_of_flags(self.flags, feature, allow_offensive, false))
        } else {
            None
        }
    }

    pub fn is_weak_form(&self) -> bool {
        !self.is_listed
            && !self.is_personal
            && self.config.weak_form_max_weight > 0
            && if self.analysis.is_some() {
                self.weight <= self.config.weak_form_max_weight
            } else {
                self.weak_analysis.is_some()
            }
    }

    pub fn is_known(&self, up_to: Spelling, weak_roots: bool) -> bool {
        if self.is_personal {
            return true;
        }
        if self.is_listed {
            return !self.config.tiers_enabled
                || !matches!(
                    tier_of_config(self.flags, &self.config),
                    LexiconTier::Fragment | LexiconTier::Misspelling
                );
        }
        if let Some(ref a) = self.analysis {
            if a.spelling <= up_to {
                return weak_roots || self.weight > self.config.weak_form_max_weight;
            }
        }
        weak_roots
            && self
                .weak_analysis
                .as_ref()
                .is_some_and(|w| w.spelling <= up_to)
    }

    pub fn to_wire_recognition(&self) -> WordRecognition {
        let spelling = self
            .analysis
            .as_ref()
            .or(self.weak_analysis.as_ref())
            .map(|a| a.spelling.to_wire_level());
        WordRecognition {
            word: self.word.clone(),
            is_listed: self.is_listed,
            is_personal: self.is_personal,
            is_form: self.is_form(),
            is_weak_form: self.is_weak_form(),
            flags: self.flags,
            weight: self.weight,
            root: self.root().map(str::to_owned),
            spelling,
        }
    }

    fn with_analysis(&self, analysis: Option<MorphAnalysis>, flags: u8, weight: u16) -> Self {
        Self {
            word: self.word.clone(),
            is_listed: self.is_listed,
            is_personal: self.is_personal,
            flags,
            weight,
            analysis,
            weak_analysis: self.weak_analysis.clone(),
            analysis_done: true,
            weak_done: self.weak_done,
            config: self.config.clone(),
        }
    }

    fn with_weak(&self, weak: Option<MorphAnalysis>) -> Self {
        Self {
            word: self.word.clone(),
            is_listed: self.is_listed,
            is_personal: self.is_personal,
            flags: self.flags,
            weight: self.weight,
            analysis: self.analysis.clone(),
            weak_analysis: weak,
            analysis_done: self.analysis_done,
            weak_done: true,
            config: self.config.clone(),
        }
    }

    fn form_flags(root_flags: Option<u8>, derived: bool, config: &EligibilityConfig) -> u8 {
        let Some(rf) = root_flags else {
            return with_tier(
                0,
                if derived {
                    LexiconTier::Rare
                } else {
                    LexiconTier::Inflected
                },
            );
        };
        let tier = match tier_of_config(rf, config) {
            LexiconTier::Rare => LexiconTier::Rare,
            LexiconTier::Regional => LexiconTier::Regional,
            LexiconTier::Unverified | LexiconTier::Fragment | LexiconTier::Misspelling => {
                LexiconTier::Unverified
            }
            _ => {
                if derived {
                    LexiconTier::Rare
                } else {
                    LexiconTier::Inflected
                }
            }
        };
        let bits = rf & Self::INHERITED_BITS;
        let extended = if derived {
            bits | FLAG_EXTENDED_VOCABULARY
        } else {
            bits
        };
        with_tier(extended, tier)
    }
}

const CACHE_SHARDS: usize = 64;
const SLOTS_PER_SHARD: usize = 64;
pub const DEFAULT_CACHE_SLOTS: usize = CACHE_SHARDS * SLOTS_PER_SHARD;

#[derive(Clone, PartialEq, Eq)]
struct CacheTag {
    word_count: usize,
    tail_count: usize,
    tiers_enabled: bool,
    weak_form_max_weight: u16,
    recognition_tail_roots: bool,
}

impl CacheTag {
    fn of(lexicon: &dyn NepaliLexiconStore) -> Self {
        let cfg = lexicon.eligibility_config();
        Self {
            word_count: lexicon.word_count(),
            tail_count: lexicon.recognition_tail_count(),
            tiers_enabled: cfg.tiers_enabled,
            weak_form_max_weight: cfg.weak_form_max_weight,
            recognition_tail_roots: cfg.recognition_tail_roots,
        }
    }
}

struct CacheEntry {
    tag: CacheTag,
    rec: RichWordRecognition,
}

/// Sharded 4,096-slot session recognition cache (`RecognitionCache` in `WordRecognition.kt`).
pub struct RecognitionCache {
    shards: Vec<RwLock<Vec<Option<CacheEntry>>>>,
}

impl Default for RecognitionCache {
    fn default() -> Self {
        Self::new()
    }
}

impl RecognitionCache {
    pub fn new() -> Self {
        let mut shards = Vec::with_capacity(CACHE_SHARDS);
        for _ in 0..CACHE_SHARDS {
            let mut slots = Vec::with_capacity(SLOTS_PER_SHARD);
            for _ in 0..SLOTS_PER_SHARD {
                slots.push(None);
            }
            shards.push(RwLock::new(slots));
        }
        Self { shards }
    }

    fn slot_of(word: &str) -> (usize, usize) {
        let h = java_string_hash_code(word);
        let idx = ((h ^ ((h as u32) >> 15) as i32) as usize) & (DEFAULT_CACHE_SLOTS - 1);
        (idx >> 6, idx & (SLOTS_PER_SHARD - 1))
    }

    fn get(&self, word: &str, tag: &CacheTag) -> Option<RichWordRecognition> {
        let (shard_idx, slot_idx) = Self::slot_of(word);
        let guard = self.shards[shard_idx]
            .read()
            .unwrap_or_else(|e| e.into_inner());
        guard[slot_idx]
            .as_ref()
            .filter(|e| e.rec.word == word && e.tag == *tag)
            .map(|e| e.rec.clone())
    }

    fn put(&self, rec: RichWordRecognition, tag: CacheTag) {
        let (shard_idx, slot_idx) = Self::slot_of(&rec.word);
        let mut guard = self.shards[shard_idx]
            .write()
            .unwrap_or_else(|e| e.into_inner());
        guard[slot_idx] = Some(CacheEntry { tag, rec });
    }

    pub fn clear(&self) {
        for shard in &self.shards {
            let mut guard = shard.write().unwrap_or_else(|e| e.into_inner());
            for slot in guard.iter_mut() {
                *slot = None;
            }
        }
    }

    pub fn size(&self) -> usize {
        let mut filled = 0usize;
        for shard in &self.shards {
            let guard = shard.read().unwrap_or_else(|e| e.into_inner());
            filled += guard.iter().filter(|s| s.is_some()).count();
        }
        filled
    }
}

// -----------------------------------------------------------------------------
// NepaliMorphology (mirrors morph/NepaliMorphology.kt + implements MorphologyAnalyzer)
// -----------------------------------------------------------------------------

const MORPH_MAX_LENGTH: usize = 40;

#[derive(Default)]
pub struct NepaliMorphology {
    cache: RecognitionCache,
}

impl fmt::Debug for NepaliMorphology {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("NepaliMorphology")
            .field("cache_len", &self.cache.size())
            .finish()
    }
}

impl NepaliMorphology {
    pub fn new() -> Self {
        Self {
            cache: RecognitionCache::new(),
        }
    }

    pub fn analyze(
        word: &str,
        lexicon: &dyn NepaliLexiconStore,
        overlay: Option<&dyn OverlayView>,
        up_to: Spelling,
        weak_roots: bool,
    ) -> Option<MorphAnalysis> {
        let u16_len = utf16_len(word);
        if !(2..=MORPH_MAX_LENGTH).contains(&u16_len) {
            return None;
        }
        if overlay.is_some_and(|ov| ov.is_blocked(word)) {
            return None;
        }
        if let Some(marker) = NominalMorphology::bound_marker(word) {
            let alternative = NominalMorphology::alternative_marker_standard(word).is_some();
            let spelling = if alternative {
                Spelling::Alternative
            } else {
                Spelling::Standard
            };
            if spelling > up_to {
                return None;
            }
            return Some(MorphAnalysis {
                root: word.to_owned(),
                root_class: RootClass::Marker,
                morphs: vec![Morph::new(word, marker)],
                confidence: 0.95,
                spelling,
                verb: None,
                participle: None,
            });
        }
        let roots = StoreRootLexicon::new(lexicon, weak_roots);
        let verb = VerbMorphology::read(word, &roots);
        if let Some(ref v) = verb {
            if v.spelling <= Spelling::Variant && v.spelling <= up_to {
                return Some(v.clone().to_analysis());
            }
        }
        let nominal = NominalMorphology::read(word, &roots, overlay);
        if let Some(nom) = nominal {
            if nom.spelling <= up_to && verb.as_ref().is_none_or(|v| nom.spelling <= v.spelling) {
                return Some(nom);
            }
        }
        verb.filter(|v| v.spelling <= up_to)
            .map(VerbReading::to_analysis)
    }

    pub fn is_recognised(
        &self,
        word: &str,
        lexicon: &dyn NepaliLexiconStore,
        overlay: Option<&dyn OverlayView>,
        up_to: Spelling,
    ) -> bool {
        self.recognise_rich(word, lexicon, overlay, false, false)
            .is_known(up_to, false)
    }

    pub fn standard_form(
        word: &str,
        lexicon: &dyn NepaliLexiconStore,
        overlay: Option<&dyn OverlayView>,
    ) -> Option<String> {
        if let Some(std) = NominalMorphology::alternative_marker_standard(word) {
            return Some(std.to_owned());
        }
        let reading = Self::analyze(word, lexicon, overlay, Spelling::Alternative, false)?;
        if reading.spelling != Spelling::Alternative {
            return None;
        }
        for &(alternative, standard) in NominalMorphology::ALTERNATIVE_MARKERS {
            let mut search_start = 0usize;
            while let Some(rel) = word[search_start..].find(alternative) {
                let at = search_start + rel;
                let mut candidate = String::with_capacity(word.len() + standard.len());
                candidate.push_str(&word[..at]);
                candidate.push_str(standard);
                candidate.push_str(&word[at + alternative.len()..]);
                if let Some(other) =
                    Self::analyze(&candidate, lexicon, overlay, Spelling::Joined, false)
                {
                    if other.root == reading.root {
                        return Some(candidate);
                    }
                }
                let next_char_len = word[at..].chars().next().map_or(1, char::len_utf8);
                search_start = at + next_char_len;
            }
        }
        None
    }

    pub fn recognise_rich(
        &self,
        text: &str,
        lexicon: &dyn NepaliLexiconStore,
        overlay: Option<&dyn OverlayView>,
        weak_roots: bool,
        analyse_listed: bool,
    ) -> RichWordRecognition {
        let config = lexicon.eligibility_config().clone();
        let word = NepaliWordForms::lookup_key(text);
        if let Some(ov) = overlay {
            if ov.is_blocked(text) {
                return Self::unknown_rec(word.into_owned(), config, true);
            }
            if ov.is_personal_word(text) {
                let own = lexicon.entry(&word);
                let ov_freq = ov.personal_word(text).map_or(1, |p| p.frequency);
                let weight = own.as_ref().map_or(0, |e| e.frequency).max(ov_freq);
                let flags = own.as_ref().map_or(0, |e| e.flags);
                return RichWordRecognition {
                    word: word.into_owned(),
                    is_listed: own.is_some(),
                    is_personal: true,
                    flags,
                    weight,
                    analysis: None,
                    weak_analysis: None,
                    analysis_done: false,
                    weak_done: false,
                    config,
                };
            }
        }
        let tag = CacheTag::of(lexicon);
        let mut found = match self.cache.get(&word, &tag) {
            Some(cached) => cached,
            None => {
                let own = lexicon.entry(&word);
                let rec = match own {
                    Some(entry) => RichWordRecognition {
                        word: word.into_owned(),
                        is_listed: true,
                        is_personal: false,
                        flags: entry.flags,
                        weight: entry.frequency,
                        analysis: None,
                        weak_analysis: None,
                        analysis_done: false,
                        weak_done: false,
                        config: config.clone(),
                    },
                    None => {
                        let base = Self::unknown_rec(word.into_owned(), config.clone(), false);
                        Self::analysed(base, lexicon)
                    }
                };
                self.cache.put(rec.clone(), tag.clone());
                rec
            }
        };
        if analyse_listed && !found.analysis_done {
            found = Self::analysed(found, lexicon);
            self.cache.put(found.clone(), tag.clone());
        }
        if weak_roots && !found.weak_done && found.analysis_done && found.analysis.is_none() {
            let weak = Self::analyze(&found.word, lexicon, None, Spelling::Misspelt, true);
            found = found.with_weak(weak);
            self.cache.put(found.clone(), tag);
        }
        let Some(ov) = overlay else {
            return found;
        };
        if found.is_listed || found.analysis.is_some() || !ov.has_active_data() {
            return found;
        }
        let Some(personal) = Self::analyze(
            &found.word,
            lexicon,
            Some(ov),
            Spelling::Misspelt,
            weak_roots,
        ) else {
            return found;
        };
        Self::form_of(
            Self::unknown_rec(found.word, config, true),
            personal,
            lexicon,
        )
    }

    fn analysed(
        base: RichWordRecognition,
        lexicon: &dyn NepaliLexiconStore,
    ) -> RichWordRecognition {
        let analysis = Self::analyze(&base.word, lexicon, None, Spelling::Misspelt, false);
        if base.is_listed || analysis.is_none() {
            let flags = base.flags;
            let weight = base.weight;
            return base.with_analysis(analysis, flags, weight);
        }
        Self::form_of(base, analysis.unwrap(), lexicon)
    }

    fn form_of(
        base: RichWordRecognition,
        analysis: MorphAnalysis,
        lexicon: &dyn NepaliLexiconStore,
    ) -> RichWordRecognition {
        let root = lexicon.entry(&analysis.root);
        let weight = MorphWeights::derive(root.as_ref().map_or(0, |e| e.frequency), &analysis);
        let cfg = lexicon.eligibility_config();
        let own = RichWordRecognition::form_flags(
            root.as_ref().map(|e| e.flags),
            analysis.is_derived(),
            cfg,
        );
        let weak = weight <= cfg.weak_form_max_weight;
        let flags = if weak {
            with_tier(own, LexiconTier::Unverified)
        } else {
            own
        };
        base.with_analysis(Some(analysis), flags, weight)
    }

    fn unknown_rec(word: String, config: EligibilityConfig, done: bool) -> RichWordRecognition {
        RichWordRecognition {
            word,
            is_listed: false,
            is_personal: false,
            flags: 0,
            weight: 0,
            analysis: None,
            weak_analysis: None,
            analysis_done: done,
            weak_done: done,
            config,
        }
    }

    pub fn guess_root(
        word: &str,
        lexicon: &dyn NepaliLexiconStore,
        any_suffix: bool,
    ) -> Option<MorphAnalysis> {
        let u16_len = utf16_len(word);
        if !(4..=MORPH_MAX_LENGTH).contains(&u16_len) {
            return None;
        }
        RootGuess::read(word, lexicon, any_suffix)
    }

    pub fn class_of(root: &str, lexicon: &dyn NepaliLexiconStore) -> Option<RootClass> {
        if !lexicon.contains(root) {
            return None;
        }
        if NominalMorphology::bound_marker(root).is_some() && root != "को" {
            return Some(RootClass::Marker);
        }
        if NepaliFormGenerator::is_pronoun(root) {
            return Some(RootClass::Pronoun);
        }
        if root.ends_with("नु") {
            let roots = StoreRootLexicon::new(lexicon, false);
            if let Some(verb) = VerbMorphology::read(root, &roots) {
                if verb.verb_infinitive == root && verb.ending.is_some_and(|e| e.is_infinitive) {
                    return Some(verb.root_class);
                }
            }
        }
        if root.ends_with('ो') && lexicon.contains(&format!("{}ा", drop_last_chars(root, 1))) {
            return Some(RootClass::NominalO);
        }
        Some(RootClass::Nominal)
    }

    pub fn generate(
        root: &str,
        lexicon: &dyn NepaliLexiconStore,
        max_rarity: u8,
    ) -> Vec<GeneratedForm> {
        let Some(cls) = Self::class_of(root, lexicon) else {
            return Vec::new();
        };
        let mut forms: Vec<GeneratedForm> = Vec::new();
        let mut opts = GeneratorOptions {
            max_rarity,
            variants: false,
            attested: None,
            withheld: None,
        };
        let mut sink = |surface: &str, cell: &FormCell| {
            if surface != root {
                forms.push(GeneratedForm {
                    surface: surface.to_owned(),
                    morphs: cell.morphs.clone(),
                    rarity: cell.rarity,
                });
            }
        };
        match cls {
            RootClass::VerbConsonant
            | RootClass::VerbCluster
            | RootClass::VerbI
            | RootClass::VerbU
            | RootClass::VerbIrregular => {
                let kind = if cls == RootClass::VerbCluster {
                    LemmaClass::VerbKeepsVowel
                } else {
                    LemmaClass::Verb
                };
                NepaliFormGenerator::forms(root, kind, &mut opts, &mut sink);
            }
            RootClass::NominalO => {
                let stem = drop_last_chars(root, 1);
                {
                    let mut sink_adj = |surface: &str, cell: &FormCell| {
                        if surface != root {
                            forms.push(GeneratedForm {
                                surface: surface.to_owned(),
                                morphs: cell.morphs.clone(),
                                rarity: cell.rarity,
                            });
                        }
                    };
                    NepaliFormGenerator::forms(
                        root,
                        LemmaClass::Adjective,
                        &mut opts,
                        &mut sink_adj,
                    );
                }
                let fem = format!("{stem}ी");
                if !lexicon.contains(&fem) {
                    forms.retain(|f| f.surface != fem);
                }
                if Self::takes_case(&format!("{stem}ा"), lexicon) {
                    let mut sink_noun = |surface: &str, cell: &FormCell| {
                        if surface != root {
                            forms.push(GeneratedForm {
                                surface: surface.to_owned(),
                                morphs: cell.morphs.clone(),
                                rarity: cell.rarity,
                            });
                        }
                    };
                    NepaliFormGenerator::forms(root, LemmaClass::Noun, &mut opts, &mut sink_noun);
                }
            }
            RootClass::Nominal | RootClass::Numeral => {
                if Self::takes_case(root, lexicon) {
                    NepaliFormGenerator::forms(root, LemmaClass::Noun, &mut opts, &mut sink);
                }
            }
            RootClass::Pronoun => {
                NepaliFormGenerator::forms(root, LemmaClass::Pronoun, &mut opts, &mut sink);
            }
            RootClass::Marker => {}
        }
        let mut seen = HashSet::with_capacity(forms.len());
        forms.retain(|f| seen.insert(f.surface.clone()));
        forms.sort_by_key(|f| f.rarity);
        forms
    }

    fn takes_case(word: &str, lexicon: &dyn NepaliLexiconStore) -> bool {
        let roots = StoreRootLexicon::new(lexicon, false);
        NominalMorphology::read(&format!("{word}को"), &roots, None)
            .is_some_and(|a| !a.root_class.is_verb())
    }
}

impl MorphologyAnalyzer for NepaliMorphology {
    fn recognise(
        &self,
        word: &str,
        lexicon: &dyn NepaliLexiconStore,
        overlay: Option<&dyn OverlayView>,
        weak_roots: bool,
        analyse_listed: bool,
    ) -> WordRecognition {
        self.recognise_rich(word, lexicon, overlay, weak_roots, analyse_listed)
            .to_wire_recognition()
    }

    fn decompose_romanized_inflection(
        &self,
        lower: &str,
        enhanced: bool,
        lexicon: &dyn NepaliLexiconStore,
        overlay: Option<&dyn OverlayView>,
    ) -> Vec<(String, f64)> {
        if enhanced {
            NepaliMorphologyEngine::decompose_enhanced_romanized_inflection(
                lower, lexicon, overlay, None,
            )
        } else {
            NepaliMorphologyEngine::decompose_romanized_inflection(lower, lexicon, overlay)
        }
    }

    fn decompose_devanagari(
        &self,
        word: &str,
        lexicon: &dyn NepaliLexiconStore,
    ) -> Option<(String, String)> {
        NepaliMorphologyEngine::decompose_devanagari(word, lexicon)
    }

    fn clear_session_cache(&self) {
        self.cache.clear();
    }

    fn session_cache_len(&self) -> usize {
        self.cache.size()
    }
}

// -----------------------------------------------------------------------------
// NepaliMorphologyEngine (mirrors NepaliMorphologyEngine.kt)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum VerbKind {
    NuFamily,
    ConsonantAttach,
    EVowel,
    ICompound,
    AuVowel,
    PastY,
}

struct NominalSuffixDef {
    devanagari: &'static str,
    roman_variants: &'static [&'static str],
    allowed_on_ma: bool,
}

struct VerbSuffixDef {
    devanagari: &'static str,
    kind: VerbKind,
    roman_variants: &'static [&'static str],
    min_stem_length: usize,
    require_exact_stem: bool,
}

const LOANWORD_NOMINAL_STEMS: &[(&str, &str)] = &[
    ("school", "स्कुल"),
    ("college", "कलेज"),
    ("office", "अफिस"),
    ("hospital", "अस्पताल"),
    ("hotel", "होटल"),
    ("bank", "बैंक"),
    ("phone", "फोन"),
    ("mobile", "मोबाइल"),
    ("computer", "कम्प्युटर"),
    ("ticket", "टिकट"),
    ("bus", "बस"),
];

const NOMINAL_SUFFIXES: &[NominalSuffixDef] = &[
    NominalSuffixDef {
        devanagari: "हरूबाट",
        roman_variants: &["harubaata", "harubata"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "हरूसँग",
        roman_variants: &["harusanga", "harusang"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "हरूसित",
        roman_variants: &["harusita"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "हरूसम्म",
        roman_variants: &["harusamma"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "हरूलाई",
        roman_variants: &["harulaai", "harulai"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "हरूको",
        roman_variants: &["haruko"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "हरूकी",
        roman_variants: &["harukii", "haruki"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "हरूका",
        roman_variants: &["harukaa", "haruka"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "हरूले",
        roman_variants: &["harule"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "हरूमा",
        roman_variants: &["harumaa", "haruma"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "हरू",
        roman_variants: &["haru"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "जस्तै",
        roman_variants: &["jastai"],
        allowed_on_ma: true,
    },
    NominalSuffixDef {
        devanagari: "जस्तो",
        roman_variants: &["jasto"],
        allowed_on_ma: true,
    },
    NominalSuffixDef {
        devanagari: "भन्दा",
        roman_variants: &["bhanda", "vanda"],
        allowed_on_ma: true,
    },
    NominalSuffixDef {
        devanagari: "द्वारा",
        roman_variants: &["dwaara", "dwara"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "बाहिर",
        roman_variants: &["baahira", "bahira"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "भित्र",
        roman_variants: &["bhitra", "vitra"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "माथि",
        roman_variants: &["maathi", "mathi"],
        allowed_on_ma: true,
    },
    NominalSuffixDef {
        devanagari: "पछि",
        roman_variants: &["pachhi", "pachi", "paxi"],
        allowed_on_ma: true,
    },
    NominalSuffixDef {
        devanagari: "अघि",
        roman_variants: &["aghi"],
        allowed_on_ma: true,
    },
    NominalSuffixDef {
        devanagari: "बाट",
        roman_variants: &["baata", "bata"],
        allowed_on_ma: true,
    },
    NominalSuffixDef {
        devanagari: "सँग",
        roman_variants: &["sanga", "sang"],
        allowed_on_ma: true,
    },
    NominalSuffixDef {
        devanagari: "सित",
        roman_variants: &["sita"],
        allowed_on_ma: true,
    },
    NominalSuffixDef {
        devanagari: "सम्म",
        roman_variants: &["samma"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "तिर",
        roman_variants: &["tira"],
        allowed_on_ma: true,
    },
    NominalSuffixDef {
        devanagari: "तल",
        roman_variants: &["tala"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "लागि",
        roman_variants: &["laagi", "lagi"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "प्रति",
        roman_variants: &["prati"],
        allowed_on_ma: true,
    },
    NominalSuffixDef {
        devanagari: "लाई",
        roman_variants: &["laai", "lai"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "को",
        roman_variants: &["ko"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "की",
        roman_variants: &["kii", "ki"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "का",
        roman_variants: &["kaa", "ka"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "ले",
        roman_variants: &["le"],
        allowed_on_ma: false,
    },
    NominalSuffixDef {
        devanagari: "मा",
        roman_variants: &["maa", "ma"],
        allowed_on_ma: true,
    },
    NominalSuffixDef {
        devanagari: "नै",
        roman_variants: &["nai"],
        allowed_on_ma: true,
    },
];

const VERB_SUFFIXES: &[VerbSuffixDef] = &[
    VerbSuffixDef {
        devanagari: "इदिनुहोस्",
        kind: VerbKind::ICompound,
        roman_variants: &["idinuhosh", "idinuhos"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "इदिन्छु",
        kind: VerbKind::ICompound,
        roman_variants: &["idinchhu", "idinchu", "idinxu"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "इदिन्छ",
        kind: VerbKind::ICompound,
        roman_variants: &["idinchha", "idincha", "idinxa"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "इदिनुस्",
        kind: VerbKind::ICompound,
        roman_variants: &["idinus"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "इदिनु",
        kind: VerbKind::ICompound,
        roman_variants: &["idinu"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "इदेऊ",
        kind: VerbKind::ICompound,
        roman_variants: &["ideu"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "इदियो",
        kind: VerbKind::ICompound,
        roman_variants: &["idiyo"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "इरहन्छु",
        kind: VerbKind::ICompound,
        roman_variants: &["irahanchhu", "irahanchu", "irahanxu"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "इरहन्छ",
        kind: VerbKind::ICompound,
        roman_variants: &["irahanchha", "irahancha", "irahanxa"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "इरहेको",
        kind: VerbKind::ICompound,
        roman_variants: &["iraheko"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "इरहेकी",
        kind: VerbKind::ICompound,
        roman_variants: &["iraheki"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "इरहेका",
        kind: VerbKind::ICompound,
        roman_variants: &["iraheka"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "औंला",
        kind: VerbKind::AuVowel,
        roman_variants: &["aunla", "aula", "amla"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "नुहुन्छ",
        kind: VerbKind::NuFamily,
        roman_variants: &["nuhunchha", "nuhuncha", "nuhunxa"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "नुपर्छ",
        kind: VerbKind::NuFamily,
        roman_variants: &["nuparchha", "nuparcha", "nuparxa"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "नुपर्ने",
        kind: VerbKind::NuFamily,
        roman_variants: &["nuparne"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "नुभयो",
        kind: VerbKind::NuFamily,
        roman_variants: &["nubhayo", "nuvayo"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "नुहोस्",
        kind: VerbKind::NuFamily,
        roman_variants: &["nuhosh", "nuhos"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "नुस्",
        kind: VerbKind::NuFamily,
        roman_variants: &["nus"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "नेछौं",
        kind: VerbKind::NuFamily,
        roman_variants: &["nechhaun", "nechaun", "nexaun"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "नेछन्",
        kind: VerbKind::NuFamily,
        roman_variants: &["nechhan", "nechan", "nexan"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "नेछु",
        kind: VerbKind::NuFamily,
        roman_variants: &["nechhu", "nechu", "nexu"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "नेछ",
        kind: VerbKind::NuFamily,
        roman_variants: &["nechha", "necha", "nexa"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "दैछन्",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["daichhan", "daichan", "daixan"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "दैछु",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["daichhu", "daichu", "daixu"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "दैछ",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["daichha", "daicha", "daixa"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "दैनन्",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["dainan"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "दैन",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["daina"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "दिनँ",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["dina"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "थियो",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["thiyo"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "थ्यो",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["thyo"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "छौं",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["chhaun", "chaun", "xaun"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "छन्",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["chhan", "chan", "xan"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "छौ",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["chhau", "chau", "xau"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "छिन्",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["chhin", "chin", "xin"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "छु",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["chhu", "chu", "xu"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "छ",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["chha", "cha", "xa"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "दै",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["dai"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "दा",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["daa", "da"],
        min_stem_length: 3,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "एपछि",
        kind: VerbKind::EVowel,
        roman_variants: &[
            "yepachhi", "epachhi", "yepachi", "epachi", "yepaxi", "epaxi",
        ],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "एकाले",
        kind: VerbKind::EVowel,
        roman_variants: &["yekale", "ekale"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "एको",
        kind: VerbKind::EVowel,
        roman_variants: &["yeko", "eko"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "एकी",
        kind: VerbKind::EVowel,
        roman_variants: &["yeki", "eki"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "एका",
        kind: VerbKind::EVowel,
        roman_variants: &["yeka", "eka"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "एर",
        kind: VerbKind::EVowel,
        roman_variants: &["yera", "era"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "एन",
        kind: VerbKind::EVowel,
        roman_variants: &["yena", "ena"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "एँ",
        kind: VerbKind::EVowel,
        roman_variants: &["yen", "en"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "ए",
        kind: VerbKind::EVowel,
        roman_variants: &["ye", "e"],
        min_stem_length: 3,
        require_exact_stem: true,
    },
    VerbSuffixDef {
        devanagari: "यौं",
        kind: VerbKind::PastY,
        roman_variants: &["yaun"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "यौ",
        kind: VerbKind::PastY,
        roman_variants: &["yau"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "यो",
        kind: VerbKind::PastY,
        roman_variants: &["yo"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "नु",
        kind: VerbKind::NuFamily,
        roman_variants: &["nu"],
        min_stem_length: 3,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "ने",
        kind: VerbKind::NuFamily,
        roman_variants: &["ne"],
        min_stem_length: 3,
        require_exact_stem: false,
    },
];

const ENHANCED_NOMINAL_SUFFIXES_RAW: &[(&str, &str)] = &[
    ("harumadhyeka", "हरूमध्येका"),
    ("harumadhyeko", "हरूमध्येको"),
    ("harumadhye", "हरूमध्ये"),
    ("harudwaara", "हरूद्वारा"),
    ("harudwara", "हरूद्वारा"),
    ("harumaathi", "हरूमाथि"),
    ("harumathi", "हरूमाथि"),
    ("harudekhi", "हरूदेखि"),
    ("harubhitra", "हरूभित्र"),
    ("harupachhi", "हरूपछि"),
    ("harupaxi", "हरूपछि"),
    ("madhyeka", "मध्येका"),
    ("madhyeko", "मध्येको"),
    ("madhye", "मध्ये"),
    ("pachhika", "पछिका"),
    ("pachhiko", "पछिको"),
    ("pachhiki", "पछिकी"),
    ("paxiko", "पछिको"),
    ("barema", "बारेमा"),
    ("baarema", "बारेमा"),
    ("baare", "बारे"),
    ("bare", "बारे"),
    ("dekhi", "देखि"),
    ("samma", "सम्म"),
    ("bhitrako", "भित्रको"),
    ("mathiko", "माथिको"),
];

const ENHANCED_VERB_SUFFIXES: &[VerbSuffixDef] = &[
    VerbSuffixDef {
        devanagari: "नुपरेकोमा",
        kind: VerbKind::NuFamily,
        roman_variants: &["nuparekoma", "nuparekomaa"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "नुपरेको",
        kind: VerbKind::NuFamily,
        roman_variants: &["nupareko"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "नुपरेका",
        kind: VerbKind::NuFamily,
        roman_variants: &["nupareka"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "नुभएकोमा",
        kind: VerbKind::NuFamily,
        roman_variants: &["nubhayekoma", "nubhaekoma"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "नुभएको",
        kind: VerbKind::NuFamily,
        roman_variants: &["nubhayeko", "nubhaeko", "nuvayeko", "nuvaeko"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "नुभएकी",
        kind: VerbKind::NuFamily,
        roman_variants: &["nubhayeki", "nubhaeki"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "नुभएका",
        kind: VerbKind::NuFamily,
        roman_variants: &["nubhayeka", "nubhaeka"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "दैनौ",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["dainau"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "दैनौं",
        kind: VerbKind::ConsonantAttach,
        roman_variants: &["dainaun"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "एकोमा",
        kind: VerbKind::EVowel,
        roman_variants: &["yekoma", "ekoma", "yekomaa", "ekomaa"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "एकोले",
        kind: VerbKind::EVowel,
        roman_variants: &["yekole", "ekole"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "एकाले",
        kind: VerbKind::EVowel,
        roman_variants: &["yekale", "ekale"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
    VerbSuffixDef {
        devanagari: "एकै",
        kind: VerbKind::EVowel,
        roman_variants: &["yekai", "ekai"],
        min_stem_length: 2,
        require_exact_stem: false,
    },
];

const NON_NOMINAL_STEMS: &[&str] = &[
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
    "छ",
    "छन्",
    "छु",
    "छौ",
    "छौं",
    "छिन्",
    "छैन",
    "हुन्छ",
    "थियो",
    "थिए",
    "भयो",
    "हो",
    "होइन",
    "हैन",
    "पर्छ",
    "को",
    "का",
    "की",
    "मा",
    "ले",
    "लाई",
    "बाट",
    "सँग",
    "हरु",
    "हरू",
    "माफ",
];

const NON_VERB_INFINITIVES: &[&str] =
    &["प्रश्न", "साउन", "रत्न", "यत्न", "प्रयत्न", "विघ्न", "मग्न", "लग्न"];

const VERB_FORM_ENDINGS: &[&str] = &[
    "ने",
    "नु",
    "एको",
    "एकी",
    "एका",
    "ेर",
    "े",
    "ेको",
    "ेकी",
    "ेका",
    "ेपछि",
    "ेकाले",
    "छ",
    "छु",
    "छौ",
    "छौं",
    "छौँ",
    "छन्",
    "छिन्",
    "यो",
    "दै",
    "दा",
    "दिए",
    "दियो",
    "हुने",
    "भएको",
    "भएकी",
    "भएका",
    "लागे",
    "गरे",
    "खाने",
    "जाने",
    "आउने",
    "पाउने",
    "हुनु",
    "नुस्",
];

struct EngineTables {
    roman_nominal: Vec<(&'static str, &'static NominalSuffixDef)>,
    roman_verb: Vec<(&'static str, &'static VerbSuffixDef)>,
    enhanced_nominal: Vec<(&'static str, &'static str)>,
    enhanced_roman_verb: Vec<(&'static str, &'static VerbSuffixDef)>,
    non_nominal_stems: HashSet<&'static str>,
    non_verb_infinitives: HashSet<&'static str>,
    loanword_stems: HashMap<&'static str, &'static str>,
}

static ENGINE_TABLES: OnceLock<EngineTables> = OnceLock::new();

fn engine_tables() -> &'static EngineTables {
    ENGINE_TABLES.get_or_init(|| {
        let mut roman_nominal = Vec::new();
        for suf in NOMINAL_SUFFIXES {
            for &rv in suf.roman_variants {
                roman_nominal.push((rv, suf));
            }
        }
        roman_nominal.sort_by_key(|a| std::cmp::Reverse(a.0.len()));

        let mut roman_verb = Vec::new();
        for suf in VERB_SUFFIXES {
            for &rv in suf.roman_variants {
                roman_verb.push((rv, suf));
            }
        }
        roman_verb.sort_by_key(|a| std::cmp::Reverse(a.0.len()));

        let mut enhanced_nominal = ENHANCED_NOMINAL_SUFFIXES_RAW.to_vec();
        enhanced_nominal.sort_by_key(|a| std::cmp::Reverse(a.0.len()));

        let mut enhanced_roman_verb = Vec::new();
        for suf in ENHANCED_VERB_SUFFIXES {
            for &rv in suf.roman_variants {
                enhanced_roman_verb.push((rv, suf));
            }
        }
        enhanced_roman_verb.sort_by_key(|a| std::cmp::Reverse(a.0.len()));

        EngineTables {
            roman_nominal,
            roman_verb,
            enhanced_nominal,
            enhanced_roman_verb,
            non_nominal_stems: NON_NOMINAL_STEMS.iter().copied().collect(),
            non_verb_infinitives: NON_VERB_INFINITIVES.iter().copied().collect(),
            loanword_stems: LOANWORD_NOMINAL_STEMS.iter().copied().collect(),
        }
    })
}

const MIN_STEM_QUALITY: f64 = 0.9;
const MIN_STEM_FIDELITY: f64 = 0.78;
const MAX_DECOMPOSITIONS: usize = 6;
const CURATED_STEM_FREQUENCY: u16 = 200;

struct RomanMatch {
    entry: LexiconEntry,
    quality: f64,
    explicit_alias: bool,
    auto_exact: bool,
    romanization: String,
    listed_spelling: bool,
}

impl RomanMatch {
    fn is_exact(&self) -> bool {
        self.explicit_alias || self.auto_exact || self.listed_spelling
    }
}

/// Faithful replication of `NepaliCoreLexicon.lookupRomanized` over [`NepaliLexiconStore`].
fn lookup_romanized(lexicon: &dyn NepaliLexiconStore, input: &str) -> Vec<RomanMatch> {
    const BINARY_ROMAN_LIMIT: usize = 64;
    const BINARY_TYPO_LIMIT: usize = 16;
    const MIN_MATCH_QUALITY: f64 = 0.6;
    const TYPO_TRANSPOSITION_LONG_QUALITY: f64 = 0.78;
    const TYPO_TRANSPOSITION_SHORT_QUALITY: f64 = 0.74;
    const TYPO_DELETION_QUALITY: f64 = 0.74;
    const OMITTED_NASAL_QUALITY: f64 = 0.96;
    const GLIDE_ELIDED_QUALITY: f64 = 0.96;
    const LISTED_SPELLING_QUALITY: f64 = 0.97;
    const RIVAL_QUALITY: f64 = 0.99;
    const RIVAL_FREQUENCY: u16 = 120;

    let lower = kotlin_lowercase(input);
    let query_keys = loose_keys(&lower);
    if query_keys.is_empty() {
        return Vec::new();
    }

    let mut candidates: OrderedMap<LexiconEntry> = OrderedMap::new();
    let listed = lexicon.listed_roman_spellings(&lower);
    for word in &listed {
        if let Some(e) = lexicon.entry(word) {
            candidates.insert(word.clone(), e);
        }
    }

    let mut has_exact_loose_hit = false;
    let q_count = query_keys.len();
    let mut query_with_nasal: Vec<Option<String>> = vec![None; q_count];
    let mut query_elided: Vec<Option<String>> = vec![None; q_count];

    for (q_idx, qk) in query_keys.iter().enumerate() {
        let exact_hits = lexicon.lookup_roman_loose(qk, BINARY_ROMAN_LIMIT);
        if !exact_hits.is_empty() {
            has_exact_loose_hit = true;
            for e in exact_hits {
                if !candidates.contains_key(&e.word) {
                    candidates.insert(e.word.clone(), e);
                }
            }
        }
        if qk.len() >= 3 && !qk.ends_with('n') {
            let with_nasal = format!("{qk}n");
            for e in lexicon.lookup_roman_loose(&with_nasal, BINARY_TYPO_LIMIT) {
                if !candidates.contains_key(&e.word) {
                    candidates.insert(e.word.clone(), e);
                }
            }
            query_with_nasal[q_idx] = Some(with_nasal);
        }
        if let Some(elided) = elide_intervocalic_y(qk) {
            for e in lexicon.lookup_roman_loose(&elided, BINARY_TYPO_LIMIT) {
                if !candidates.contains_key(&e.word) {
                    candidates.insert(e.word.clone(), e);
                }
            }
            query_elided[q_idx] = Some(elided);
        }
        let sk = skeleton(qk);
        for e in lexicon.lookup_roman_skeleton(&sk, BINARY_ROMAN_LIMIT) {
            if !candidates.contains_key(&e.word) {
                candidates.insert(e.word.clone(), e);
            }
        }
    }

    let mut typo_quality_by_word: Option<HashMap<String, f64>> = None;
    if !has_exact_loose_hit && utf16_len(&lower) >= 4 {
        let mut map: HashMap<String, f64> = HashMap::new();
        let mut probe_typo = |variant_key: &str, typo_q: f64| {
            for e in lexicon.lookup_roman_loose(variant_key, BINARY_TYPO_LIMIT) {
                let w = e.word.clone();
                if !candidates.contains_key(&w) {
                    candidates.insert(w.clone(), e);
                }
                let entry = map.entry(w).or_insert(0.0);
                if typo_q > *entry {
                    *entry = typo_q;
                }
            }
        };
        let mut seen_variants = HashSet::new();
        for qk in &query_keys {
            let bytes = qk.as_bytes();
            if bytes.len() >= 4 {
                let trans_q = if bytes.len() >= 5 {
                    TYPO_TRANSPOSITION_LONG_QUALITY
                } else {
                    TYPO_TRANSPOSITION_SHORT_QUALITY
                };
                let mut swapped_bytes = bytes.to_vec();
                for i in 0..(bytes.len() - 1) {
                    if swapped_bytes[i] == swapped_bytes[i + 1] {
                        continue;
                    }
                    swapped_bytes.swap(i, i + 1);
                    let swapped = String::from_utf8(swapped_bytes.clone()).unwrap_or_default();
                    swapped_bytes.swap(i, i + 1);
                    if seen_variants.insert(swapped.clone()) {
                        probe_typo(&swapped, trans_q);
                    }
                }
            }
            if bytes.len() >= 6 {
                for i in 0..bytes.len() {
                    let mut del = Vec::with_capacity(bytes.len() - 1);
                    del.extend_from_slice(&bytes[..i]);
                    del.extend_from_slice(&bytes[i + 1..]);
                    if del.len() >= 5 {
                        let deleted = String::from_utf8(del).unwrap_or_default();
                        if seen_variants.insert(deleted.clone()) {
                            probe_typo(&deleted, TYPO_DELETION_QUALITY);
                        }
                    }
                }
            }
        }
        typo_quality_by_word = Some(map);
    }

    let mut result = Vec::with_capacity(candidates.len());
    for e in candidates.values() {
        let r = lexicon
            .romanization_of(&e.word)
            .unwrap_or_else(|| romanize_devanagari(&e.word));
        let mut quality = 0.0f64;
        let mut nasal_checked = false;
        let mut has_nasal_mark = false;
        let mut score_key = |k: &str| {
            for (q_idx, qk) in query_keys.iter().enumerate() {
                let q = similarity(qk, k);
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
        };

        let rk = loose_key(&r);
        if !rk.is_empty() {
            score_key(&rk);
        }
        if !e.aliases.is_empty() {
            let has_ksha = e.word.contains("\u{0915}\u{094D}\u{0937}");
            let mut seen_aliases: Vec<String> = Vec::with_capacity(e.aliases.len());
            for alias in &e.aliases {
                let ak = loose_key_mode(alias, has_ksha);
                if !ak.is_empty() && ak != rk && !seen_aliases.contains(&ak) {
                    score_key(&ak);
                    seen_aliases.push(ak);
                }
            }
        }
        if let Some(ref tmap) = typo_quality_by_word {
            if let Some(&tq) = tmap.get(&e.word) {
                if tq > quality {
                    quality = tq;
                }
            }
        }
        if !listed.is_empty()
            && listed.iter().any(|w| w == &e.word)
            && LISTED_SPELLING_QUALITY > quality
        {
            quality = LISTED_SPELLING_QUALITY;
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
                || lower == single_vowel_roman(&r).as_ref()
                || (has_trailing_schwa && lower == single_vowel_roman(r_no_schwa).as_ref())
        };
        let explicit_alias = e.aliases.iter().any(|a| a == &lower);
        result.push(RomanMatch {
            entry: e.clone(),
            quality,
            explicit_alias,
            auto_exact,
            romanization: r,
            listed_spelling: false,
        });
    }

    if !listed.is_empty() {
        let pos = listed
            .iter()
            .find_map(|word| result.iter().position(|m| m.entry.word == *word));
        if let Some(at) = pos {
            let m_freq = result[at].entry.frequency;
            let has_rival = result.iter().enumerate().any(|(idx, it)| {
                idx != at
                    && (it.is_exact()
                        || (it.quality >= RIVAL_QUALITY && it.entry.frequency >= m_freq))
                    && !listed.iter().any(|w| w == &it.entry.word)
                    && it.entry.frequency >= RIVAL_FREQUENCY
            });
            if !has_rival {
                result[at].quality = 1.0;
                result[at].listed_spelling = true;
            }
        }
    }

    result
}

fn elide_intervocalic_y(key: &str) -> Option<String> {
    let bytes = key.as_bytes();
    if bytes.len() < 4 || !bytes.contains(&b'y') {
        return None;
    }
    let mut out = Vec::with_capacity(bytes.len());
    let mut changed = false;
    for i in 0..bytes.len() {
        let c = bytes[i];
        if c == b'y'
            && i > 0
            && i + 1 < bytes.len()
            && matches!(bytes[i - 1], b'a' | b'e' | b'i' | b'o' | b'u')
            && bytes[i + 1] == b'e'
        {
            changed = true;
            continue;
        }
        out.push(c);
    }
    if changed && out.len() >= 3 {
        String::from_utf8(out).ok()
    } else {
        None
    }
}

pub struct NepaliMorphologyEngine;

impl NepaliMorphologyEngine {
    pub fn is_valid_inflected_devanagari(
        word: &str,
        lexicon: &dyn NepaliLexiconStore,
        morphology: &NepaliMorphology,
        overlay: Option<&dyn OverlayView>,
    ) -> bool {
        let w = normalize_devanagari(kotlin_trim(word));
        if w.is_empty() || !contains_devanagari(&w) {
            return false;
        }
        let known = morphology.recognise_rich(&w, lexicon, overlay, true, true);
        if known.is_personal {
            return true;
        }
        if known.is_listed {
            if !known.is_known(Spelling::Variant, false) {
                return false;
            }
            if (known.flags & FLAG_EXTENDED_VOCABULARY) == 0 {
                return true;
            }
        }
        let reading = known.analysis.as_ref().or(known.weak_analysis.as_ref());
        reading.is_some_and(|r| r.spelling <= Spelling::Joined)
    }

    pub fn decompose_devanagari(
        word: &str,
        lexicon: &dyn NepaliLexiconStore,
    ) -> Option<(String, String)> {
        let w = normalize_devanagari(kotlin_trim(word));
        if w.is_empty() || !contains_devanagari(&w) {
            return None;
        }
        Self::decompose_devanagari_internal(&w, lexicon, None)
    }

    pub fn decompose_romanized_inflection(
        lower_latin: &str,
        lexicon: &dyn NepaliLexiconStore,
        overlay: Option<&dyn OverlayView>,
    ) -> Vec<(String, f64)> {
        let lower = kotlin_lowercase(kotlin_trim(lower_latin));
        let direct = Self::decompose_romanized(&lower, lexicon, overlay);
        if !direct.is_empty() {
            return direct;
        }
        let single = single_vowel_roman(&lower);
        if single.as_ref() == lower.as_str() {
            direct
        } else {
            Self::decompose_romanized(&single, lexicon, overlay)
        }
    }

    fn decompose_romanized(
        lower: &str,
        lexicon: &dyn NepaliLexiconStore,
        overlay: Option<&dyn OverlayView>,
    ) -> Vec<(String, f64)> {
        if utf16_len(lower) < 4 {
            return Vec::new();
        }
        let tables = engine_tables();
        let mut best: OrderedMap<f64> = OrderedMap::new();
        let mut rom_cache: HashMap<String, Vec<RomanMatch>> = HashMap::new();
        let mut offer = |word: String, score: f64| {
            let normalized = normalize_devanagari(&word).into_owned();
            if best.get(&normalized).is_none_or(|&old| score > old) {
                best.insert(normalized, score);
            }
        };

        // 1. Nominal stem + postposition
        for &(roman_suf, suf) in &tables.roman_nominal {
            if !lower.ends_with(roman_suf) {
                continue;
            }
            let stem_latin = &lower[..lower.len() - roman_suf.len()];
            let min_len = if stem_latin == "ma" && suf.allowed_on_ma {
                2
            } else {
                3
            };
            if utf16_len(stem_latin) < min_len {
                continue;
            }
            if let Some(&loan_stem) = tables.loanword_stems.get(stem_latin) {
                if lexicon.is_recognized(loan_stem, None) {
                    let freq = lexicon.frequency_of(loan_stem).max(350);
                    offer(
                        format!("{loan_stem}{}", suf.devanagari),
                        Self::score_candidate(1.0, freq, true, roman_suf.len()),
                    );
                }
            }
            let matches = rom_cache
                .entry(stem_latin.to_owned())
                .or_insert_with(|| lookup_romanized(lexicon, stem_latin));
            for m in matches.iter() {
                if m.quality < MIN_STEM_QUALITY {
                    continue;
                }
                if !Self::is_valid_nominal_stem(&m.entry.word, suf) {
                    continue;
                }
                let score = Self::score_candidate(
                    m.quality,
                    m.entry.frequency,
                    m.is_exact(),
                    roman_suf.len(),
                );
                offer(format!("{}{}", m.entry.word, suf.devanagari), score);
            }
            if let Some(ov) = overlay {
                for (p, q) in ov.personal_words_matching_roman(stem_latin) {
                    if q < MIN_STEM_QUALITY || !Self::is_valid_nominal_stem(&p.word, suf) {
                        continue;
                    }
                    let score = Self::score_candidate(q, p.frequency, q >= 1.0, roman_suf.len());
                    offer(format!("{}{}", p.word, suf.devanagari), score);
                }
            }
        }

        // 2. Verb stem + inflectional suffix
        for &(roman_suf, suf) in &tables.roman_verb {
            if !lower.ends_with(roman_suf) {
                continue;
            }
            let stem_latin = &lower[..lower.len() - roman_suf.len()];
            if utf16_len(stem_latin) < suf.min_stem_length {
                continue;
            }
            for probe in Self::verb_infinitive_probes(stem_latin, suf) {
                let matches = rom_cache
                    .entry(probe.clone())
                    .or_insert_with(|| lookup_romanized(lexicon, &probe));
                for m in matches.iter() {
                    let min_q = if suf.require_exact_stem {
                        1.0
                    } else {
                        MIN_STEM_QUALITY
                    };
                    if m.quality < min_q || !Self::is_verb_infinitive(&m.entry.word) {
                        continue;
                    }
                    let fidelity = Self::stem_phonetic_fidelity(&probe, m);
                    if utf16_len(&probe) >= 4
                        && fidelity < MIN_STEM_FIDELITY
                        && !Self::drops_only_aspiration(&probe, m)
                    {
                        continue;
                    }
                    let Some(fused) = Self::fuse_verb_inflection(&m.entry.word, suf) else {
                        continue;
                    };
                    let effective_q = m.quality.min(fidelity);
                    let score = Self::score_candidate(
                        effective_q,
                        m.entry.frequency,
                        m.is_exact(),
                        roman_suf.len(),
                    );
                    offer(fused, score);
                }
            }
        }

        Self::finish_decompositions(best)
    }

    pub fn decompose_enhanced_romanized_inflection(
        lower_latin: &str,
        lexicon: &dyn NepaliLexiconStore,
        overlay: Option<&dyn OverlayView>,
        curated_stems: Option<CuratedStemsFn<'_>>,
    ) -> Vec<(String, f64)> {
        let lower = kotlin_lowercase(kotlin_trim(lower_latin));
        if utf16_len(&lower) < 5 {
            return Vec::new();
        }
        let tables = engine_tables();
        let mut best: OrderedMap<f64> = OrderedMap::new();
        let mut offer = |word: String, score: f64| {
            let normalized = normalize_devanagari(&word).into_owned();
            if best.get(&normalized).is_none_or(|&old| score > old) {
                best.insert(normalized, score);
            }
        };

        // 1. Extended chained nominal postpositions
        for &(roman_suf, dev_suf) in &tables.enhanced_nominal {
            if !lower.ends_with(roman_suf) {
                continue;
            }
            let stem_latin = &lower[..lower.len() - roman_suf.len()];
            if utf16_len(stem_latin) < 3 {
                continue;
            }
            for m in lookup_romanized(lexicon, stem_latin) {
                if m.quality < MIN_STEM_QUALITY {
                    continue;
                }
                if tables.non_nominal_stems.contains(m.entry.word.as_str())
                    || NominalMorphology::base_letters(&m.entry.word) < 2
                {
                    continue;
                }
                let score = Self::score_candidate(
                    m.quality,
                    m.entry.frequency,
                    m.is_exact(),
                    roman_suf.len(),
                );
                offer(format!("{}{dev_suf}", m.entry.word), score);
            }
            if let Some(ov) = overlay {
                for (p, q) in ov.personal_words_matching_roman(stem_latin) {
                    if q < MIN_STEM_QUALITY || NominalMorphology::base_letters(&p.word) < 2 {
                        continue;
                    }
                    let score = Self::score_candidate(q, p.frequency, q >= 1.0, roman_suf.len());
                    offer(format!("{}{dev_suf}", p.word), score);
                }
            }
        }

        // 2. Extended verb suffixes
        for &(roman_suf, suf) in &tables.enhanced_roman_verb {
            if !lower.ends_with(roman_suf) {
                continue;
            }
            let stem_latin = &lower[..lower.len() - roman_suf.len()];
            if utf16_len(stem_latin) < suf.min_stem_length {
                continue;
            }
            for probe in Self::verb_infinitive_probes(stem_latin, suf) {
                for m in &lookup_romanized(lexicon, &probe) {
                    if m.quality < MIN_STEM_QUALITY || !Self::is_verb_infinitive(&m.entry.word) {
                        continue;
                    }
                    let fidelity = Self::stem_phonetic_fidelity(&probe, m);
                    if utf16_len(&probe) >= 4
                        && fidelity < MIN_STEM_FIDELITY
                        && !Self::drops_only_aspiration(&probe, m)
                    {
                        continue;
                    }
                    let Some(fused) = Self::fuse_verb_inflection(&m.entry.word, suf) else {
                        continue;
                    };
                    let effective_q = m.quality.min(fidelity);
                    offer(
                        fused,
                        Self::score_candidate(
                            effective_q,
                            m.entry.frequency,
                            m.is_exact(),
                            roman_suf.len(),
                        ),
                    );
                }
            }
        }

        // 3. Negative verb prefix `na-`
        if let Some(rest) = lower.strip_prefix("na") {
            if utf16_len(&lower) >= 6 {
                for m in lookup_romanized(lexicon, rest) {
                    if m.quality < 0.94 {
                        continue;
                    }
                    if Self::looks_like_nepali_verb_form(&m.entry.word) {
                        let score =
                            Self::score_candidate(m.quality, m.entry.frequency, m.is_exact(), 3);
                        offer(format!("न{}", m.entry.word), score);
                    }
                }
                for (pos_verb, q) in Self::decompose_romanized_inflection(rest, lexicon, overlay) {
                    if Self::looks_like_nepali_verb_form(&pos_verb) {
                        offer(format!("न{pos_verb}"), (q - 0.04).max(0.05));
                    }
                }
                for &(roman_suf, suf) in &tables.roman_nominal {
                    if !rest.ends_with(roman_suf) {
                        continue;
                    }
                    let inner_verb = &rest[..rest.len() - roman_suf.len()];
                    if utf16_len(inner_verb) < 3 {
                        continue;
                    }
                    for m in lookup_romanized(lexicon, inner_verb) {
                        if m.quality < 0.95 {
                            continue;
                        }
                        if Self::looks_like_nepali_verb_form(&m.entry.word) {
                            let score = Self::score_candidate(
                                m.quality,
                                m.entry.frequency,
                                m.is_exact(),
                                roman_suf.len() + 2,
                            );
                            offer(format!("न{}{}", m.entry.word, suf.devanagari), score);
                        }
                    }
                    for (pos_verb, q) in
                        Self::decompose_romanized_inflection(inner_verb, lexicon, overlay)
                    {
                        if Self::looks_like_nepali_verb_form(&pos_verb) {
                            offer(
                                format!("न{pos_verb}{}", suf.devanagari),
                                (q - 0.03).max(0.05),
                            );
                        }
                    }
                }
            }
        }

        // 4. Demonym / adjectival `-eli`
        if let Some(base_stem) = lower.strip_suffix("eli") {
            if utf16_len(&lower) >= 6 {
                for probe in [format!("{base_stem}a"), base_stem.to_owned()] {
                    for m in lookup_romanized(lexicon, &probe) {
                        if m.quality < 0.94 || char_len(&m.entry.word) < 3 {
                            continue;
                        }
                        let stripped = m.entry.word.strip_suffix('ा').unwrap_or(&m.entry.word);
                        if stripped.chars().next_back().is_some_and(is_consonant) {
                            offer(
                                format!("{stripped}ेली"),
                                Self::score_candidate(
                                    m.quality,
                                    m.entry.frequency,
                                    m.auto_exact,
                                    3,
                                ),
                            );
                        }
                    }
                }
            }
        }

        // 5. Curated direct-alias noun stems + nominal postposition
        if let Some(curated) = curated_stems {
            for &(roman_suf, suf) in &tables.roman_nominal {
                if !lower.ends_with(roman_suf) {
                    continue;
                }
                let stem_latin = &lower[..lower.len() - roman_suf.len()];
                if utf16_len(stem_latin) < 3 {
                    continue;
                }
                let Some(stems) = curated(stem_latin) else {
                    continue;
                };
                for (idx, stem_deva) in stems.into_iter().enumerate() {
                    if tables.non_nominal_stems.contains(stem_deva.as_str())
                        || NominalMorphology::base_letters(&stem_deva) < 2
                        || stem_deva.ends_with(VIRAMA)
                    {
                        continue;
                    }
                    let score = Self::score_candidate(
                        1.0,
                        CURATED_STEM_FREQUENCY,
                        idx == 0,
                        roman_suf.len(),
                    ) - 0.05 * (idx as f64);
                    offer(format!("{stem_deva}{}", suf.devanagari), score);
                }
            }
        }

        Self::finish_decompositions(best)
    }

    fn finish_decompositions(best: OrderedMap<f64>) -> Vec<(String, f64)> {
        if best.is_empty() {
            return Vec::new();
        }
        let mut out: Vec<(String, f64)> = best.iter().map(|(k, &v)| (k.to_owned(), v)).collect();
        out.sort_by(|a, b| b.1.total_cmp(&a.1).then_with(|| cmp_utf16(&a.0, &b.0)));
        if out.len() > MAX_DECOMPOSITIONS {
            out.truncate(MAX_DECOMPOSITIONS);
        }
        out
    }

    fn looks_like_nepali_verb_form(word: &str) -> bool {
        char_len(word) >= 3 && VERB_FORM_ENDINGS.iter().any(|&e| word.ends_with(e))
    }

    fn decompose_devanagari_internal(
        w: &str,
        lexicon: &dyn NepaliLexiconStore,
        overlay: Option<&dyn OverlayView>,
    ) -> Option<(String, String)> {
        let nominal = Self::match_devanagari_nominal_suffix(w, lexicon, overlay);
        let verb = Self::match_devanagari_verb_suffixes(w, lexicon);
        match (nominal, verb) {
            (None, v) => v,
            (n, None) => n,
            (Some(n), Some(v)) => {
                if utf16_len(&v.1) > utf16_len(&n.1) {
                    Some(v)
                } else {
                    Some(n)
                }
            }
        }
    }

    fn match_devanagari_nominal_suffix(
        w: &str,
        lexicon: &dyn NepaliLexiconStore,
        overlay: Option<&dyn OverlayView>,
    ) -> Option<(String, String)> {
        let w_chars = char_len(w);
        for suf in NOMINAL_SUFFIXES {
            if !w.ends_with(suf.devanagari) || w_chars <= char_len(suf.devanagari) {
                continue;
            }
            if suf.devanagari == "नै" {
                let without_nai = w.strip_suffix("नै").unwrap_or(w);
                let wn_chars = char_len(without_nai);
                for inner in NOMINAL_SUFFIXES {
                    if inner.devanagari == "नै" {
                        continue;
                    }
                    if !without_nai.ends_with(inner.devanagari)
                        || wn_chars <= char_len(inner.devanagari)
                    {
                        continue;
                    }
                    let stem = without_nai
                        .strip_suffix(inner.devanagari)
                        .unwrap_or(without_nai);
                    if Self::is_known_nominal_stem(stem, inner, lexicon, overlay) {
                        return Some((stem.to_owned(), format!("{}नै", inner.devanagari)));
                    }
                }
            }
            let stem = w.strip_suffix(suf.devanagari).unwrap_or(w);
            if Self::is_known_nominal_stem(stem, suf, lexicon, overlay) {
                return Some((stem.to_owned(), suf.devanagari.to_owned()));
            }
            let with_virama = format!("{stem}{VIRAMA}");
            if Self::is_known_nominal_stem(&with_virama, suf, lexicon, overlay) {
                return Some((with_virama, suf.devanagari.to_owned()));
            }
        }
        None
    }

    fn match_devanagari_verb_suffixes(
        w: &str,
        lexicon: &dyn NepaliLexiconStore,
    ) -> Option<(String, String)> {
        for suf in VERB_SUFFIXES {
            if let Some(m) = Self::match_devanagari_verb_suffix(w, suf, lexicon) {
                return Some(m);
            }
        }
        None
    }

    fn is_known_nominal_stem(
        stem: &str,
        suf: &NominalSuffixDef,
        lexicon: &dyn NepaliLexiconStore,
        overlay: Option<&dyn OverlayView>,
    ) -> bool {
        if !Self::is_valid_nominal_stem(stem, suf) {
            return false;
        }
        if overlay.is_some_and(|ov| ov.is_blocked(stem)) {
            return false;
        }
        if !lexicon.is_recognized(stem, overlay) {
            return false;
        }
        overlay.is_some_and(|ov| ov.is_personal_word(stem))
            || lexicon
                .flags_of(stem)
                .is_none_or(|f| may_be_root(stem, f, lexicon))
    }

    fn is_valid_nominal_stem(stem: &str, suf: &NominalSuffixDef) -> bool {
        if stem.is_empty() {
            return false;
        }
        if stem == "म" {
            return suf.allowed_on_ma;
        }
        if engine_tables().non_nominal_stems.contains(stem) {
            return false;
        }
        NominalMorphology::base_letters(stem) >= 2
    }

    fn match_devanagari_verb_suffix(
        w: &str,
        suf: &VerbSuffixDef,
        lexicon: &dyn NepaliLexiconStore,
    ) -> Option<(String, String)> {
        let w_chars = char_len(w);
        let s_chars = char_len(suf.devanagari);
        match suf.kind {
            VerbKind::NuFamily => {
                if !w.ends_with(suf.devanagari) || w_chars <= s_chars {
                    return None;
                }
                let raw_stem = &w[..w.len() - suf.devanagari.len()];
                if Self::has_verb_infinitive_for_raw_stem(raw_stem, lexicon) {
                    Some((raw_stem.to_owned(), suf.devanagari.to_owned()))
                } else {
                    None
                }
            }
            VerbKind::ConsonantAttach => {
                if !w.ends_with(suf.devanagari) || w_chars <= s_chars {
                    return None;
                }
                let raw_stem = &w[..w.len() - suf.devanagari.len()];
                if Self::has_verb_infinitive_for_raw_stem(raw_stem, lexicon) {
                    return Some((raw_stem.to_owned(), suf.devanagari.to_owned()));
                }
                if raw_stem.ends_with(CANDRABINDU) {
                    let base = drop_last_chars(raw_stem, 1);
                    if Self::has_verb_infinitive_for_raw_stem(base, lexicon) {
                        return Some((base.to_owned(), suf.devanagari.to_owned()));
                    }
                }
                if let Some(base) = raw_stem.strip_suffix("\u{0928}\u{094D}") {
                    if Self::has_verb_infinitive_for_raw_stem(base, lexicon) {
                        return Some((base.to_owned(), suf.devanagari.to_owned()));
                    }
                }
                None
            }
            VerbKind::EVowel => {
                let tail = suf.devanagari.strip_prefix('ए').unwrap_or(suf.devanagari);
                let matra_suf = format!("{MATRA_E_CHAR}{tail}");
                if w.ends_with(&matra_suf) && w_chars > char_len(&matra_suf) {
                    let base = &w[..w.len() - matra_suf.len()];
                    if suf.devanagari != "ए" || NominalMorphology::base_letters(base) >= 2 {
                        let virama_stem = format!("{base}{VIRAMA}");
                        if Self::has_verb_infinitive_for_raw_stem(&virama_stem, lexicon) {
                            return Some((virama_stem, suf.devanagari.to_owned()));
                        }
                        if Self::has_verb_infinitive_for_raw_stem(base, lexicon) {
                            return Some((base.to_owned(), suf.devanagari.to_owned()));
                        }
                    }
                }
                if w.ends_with(suf.devanagari) && w_chars > s_chars {
                    let raw_stem = &w[..w.len() - suf.devanagari.len()];
                    if raw_stem == "ग" && lexicon.contains("जानु") {
                        return Some((String::from("ग"), suf.devanagari.to_owned()));
                    }
                    if raw_stem == "भ" && lexicon.contains("हुनु") {
                        return Some((String::from("भ"), suf.devanagari.to_owned()));
                    }
                    if Self::has_verb_infinitive_for_raw_stem(raw_stem, lexicon)
                        || Self::has_verb_infinitive_for_raw_stem(&format!("{raw_stem}उ"), lexicon)
                    {
                        return Some((raw_stem.to_owned(), suf.devanagari.to_owned()));
                    }
                }
                None
            }
            VerbKind::ICompound => {
                let tail = suf.devanagari.strip_prefix('इ').unwrap_or(suf.devanagari);
                let matra_suf = format!("{MATRA_I_CHAR}{tail}");
                if w.ends_with(&matra_suf) && w_chars > char_len(&matra_suf) {
                    let base = &w[..w.len() - matra_suf.len()];
                    let virama_stem = format!("{base}{VIRAMA}");
                    if Self::has_verb_infinitive_for_raw_stem(&virama_stem, lexicon) {
                        return Some((virama_stem, suf.devanagari.to_owned()));
                    }
                    if Self::has_verb_infinitive_for_raw_stem(base, lexicon) {
                        return Some((base.to_owned(), suf.devanagari.to_owned()));
                    }
                }
                if w.ends_with(suf.devanagari) && w_chars > s_chars {
                    let raw_stem = &w[..w.len() - suf.devanagari.len()];
                    if raw_stem == "ग" && lexicon.contains("जानु") {
                        return Some((String::from("ग"), suf.devanagari.to_owned()));
                    }
                    if raw_stem == "भ" && lexicon.contains("हुनु") {
                        return Some((String::from("भ"), suf.devanagari.to_owned()));
                    }
                    if Self::has_verb_infinitive_for_raw_stem(raw_stem, lexicon)
                        || Self::has_verb_infinitive_for_raw_stem(&format!("{raw_stem}उ"), lexicon)
                    {
                        return Some((raw_stem.to_owned(), suf.devanagari.to_owned()));
                    }
                }
                None
            }
            VerbKind::AuVowel => {
                let tail = suf.devanagari.strip_prefix('औ').unwrap_or(suf.devanagari);
                let matra_suf = format!("{MATRA_AU_CHAR}{tail}");
                if w.ends_with(&matra_suf) && w_chars > char_len(&matra_suf) {
                    let base = &w[..w.len() - matra_suf.len()];
                    let virama_stem = format!("{base}{VIRAMA}");
                    if Self::has_verb_infinitive_for_raw_stem(&virama_stem, lexicon) {
                        return Some((virama_stem, suf.devanagari.to_owned()));
                    }
                    if Self::has_verb_infinitive_for_raw_stem(base, lexicon) {
                        return Some((base.to_owned(), suf.devanagari.to_owned()));
                    }
                }
                if w.ends_with(suf.devanagari) && w_chars > s_chars {
                    let raw_stem = &w[..w.len() - suf.devanagari.len()];
                    if Self::has_verb_infinitive_for_raw_stem(raw_stem, lexicon)
                        || Self::has_verb_infinitive_for_raw_stem(&format!("{raw_stem}उ"), lexicon)
                    {
                        return Some((raw_stem.to_owned(), suf.devanagari.to_owned()));
                    }
                }
                None
            }
            VerbKind::PastY => {
                if !w.ends_with(suf.devanagari) || w_chars <= s_chars {
                    return None;
                }
                let raw_stem = &w[..w.len() - suf.devanagari.len()];
                let cleaned = raw_stem.strip_suffix(ZWJ).unwrap_or(raw_stem);
                if cleaned == "ग" && lexicon.contains("जानु") {
                    return Some((String::from("ग"), suf.devanagari.to_owned()));
                }
                if cleaned == "भ" && lexicon.contains("हुनु") {
                    return Some((String::from("भ"), suf.devanagari.to_owned()));
                }
                if Self::has_verb_infinitive_for_raw_stem(cleaned, lexicon)
                    || Self::has_verb_infinitive_for_raw_stem(&format!("{cleaned}उ"), lexicon)
                {
                    return Some((cleaned.to_owned(), suf.devanagari.to_owned()));
                }
                None
            }
        }
    }

    fn has_verb_infinitive_for_raw_stem(raw_stem: &str, lexicon: &dyn NepaliLexiconStore) -> bool {
        if raw_stem.is_empty() {
            return false;
        }
        let nu_form = format!("{raw_stem}नु");
        if lexicon.contains(&nu_form) && Self::is_verb_infinitive(&nu_form) {
            return true;
        }
        let na_form = format!("{raw_stem}न");
        lexicon.contains(&na_form) && Self::is_verb_infinitive(&na_form)
    }

    fn is_verb_infinitive(word: &str) -> bool {
        if engine_tables().non_verb_infinitives.contains(word) || char_len(word) < 3 {
            return false;
        }
        word.ends_with("नु")
            || word.ends_with("\u{094D}\u{0928}")
            || word.ends_with("\u{0909}\u{0928}")
    }

    fn verb_infinitive_probes(stem_latin: &str, suf: &VerbSuffixDef) -> Vec<String> {
        let mut probes = Vec::with_capacity(6);
        probes.push(format!("{stem_latin}nu"));
        probes.push(format!("{stem_latin}na"));
        let ends_with_consonant = stem_latin
            .chars()
            .next_back()
            .is_some_and(|c| !matches!(c, 'a' | 'e' | 'i' | 'o' | 'u'));
        if ends_with_consonant && utf16_len(stem_latin) >= 2 {
            probes.push(format!("{stem_latin}anu"));
            probes.push(format!("{stem_latin}ana"));
        }
        match suf.kind {
            VerbKind::ConsonantAttach => {
                if let Some(base) = stem_latin.strip_suffix('n') {
                    if utf16_len(stem_latin) >= 3 {
                        probes.push(format!("{base}nu"));
                    }
                }
            }
            VerbKind::EVowel | VerbKind::ICompound | VerbKind::PastY => {
                probes.push(format!("{stem_latin}unu"));
                if stem_latin == "ga" {
                    probes.push(String::from("janu"));
                }
                if stem_latin == "bha" {
                    probes.push(String::from("hunu"));
                }
            }
            VerbKind::AuVowel => {
                probes.push(format!("{stem_latin}unu"));
            }
            VerbKind::NuFamily => {}
        }
        probes
    }

    fn stem_phonetic_fidelity(probe: &str, m: &RomanMatch) -> f64 {
        if m.explicit_alias || m.listed_spelling {
            return 1.0;
        }
        let owned;
        let roman = if m.romanization.is_empty() {
            owned = romanize_devanagari(&m.entry.word);
            owned.as_str()
        } else {
            m.romanization.as_str()
        };
        phonetic_fidelity(probe, &m.entry.word, Some(roman), true)
    }

    fn drops_only_aspiration(probe: &str, m: &RomanMatch) -> bool {
        let owned;
        let roman = if m.romanization.is_empty() {
            owned = romanize_devanagari(&m.entry.word);
            owned.as_str()
        } else {
            m.romanization.as_str()
        };
        let typed_cow = single_vowel_roman(probe);
        let target_cow = single_vowel_roman(roman);
        let typed: Vec<char> = typed_cow.chars().collect();
        let target: Vec<char> = target_cow.chars().collect();
        let mut t = 0usize;
        let mut dropped = false;
        for (i, &c) in target.iter().enumerate() {
            if t < typed.len() && typed[t] == c {
                t += 1;
            } else if c == 'h'
                && i > 0
                && matches!(target[i - 1], 'k' | 'g' | 'j' | 't' | 'd' | 'p' | 'b')
            {
                dropped = true;
            } else {
                return false;
            }
        }
        dropped && t == typed.len()
    }

    fn fuse_verb_inflection(infinitive: &str, suf: &VerbSuffixDef) -> Option<String> {
        let stem = infinitive
            .strip_suffix("नु")
            .or_else(|| infinitive.strip_suffix("न"))?;
        if stem.is_empty() {
            return None;
        }
        let out = match suf.kind {
            VerbKind::NuFamily => format!("{stem}{}", suf.devanagari),
            VerbKind::ConsonantAttach => {
                if stem.ends_with(VIRAMA) {
                    format!("{stem}{}", suf.devanagari)
                } else if stem.ends_with('\u{0909}') || suf.devanagari.starts_with('द') {
                    format!("{stem}{CANDRABINDU}{}", suf.devanagari)
                } else {
                    format!("{stem}\u{0928}\u{094D}{}", suf.devanagari)
                }
            }
            VerbKind::EVowel => {
                let tail = suf.devanagari.strip_prefix('ए').unwrap_or(suf.devanagari);
                if stem == "जा" {
                    format!("ग{}", suf.devanagari)
                } else if stem == "हु" {
                    format!("भ{}", suf.devanagari)
                } else if stem.ends_with(VIRAMA) {
                    format!("{}{MATRA_E_CHAR}{tail}", drop_last_chars(stem, 1))
                } else if stem.ends_with('\u{0909}') {
                    format!("{}{}", drop_last_chars(stem, 1), suf.devanagari)
                } else if stem.chars().next_back().is_some_and(is_consonant) {
                    format!("{stem}{MATRA_E_CHAR}{tail}")
                } else {
                    format!("{stem}{}", suf.devanagari)
                }
            }
            VerbKind::ICompound => {
                let tail = suf.devanagari.strip_prefix('इ').unwrap_or(suf.devanagari);
                if stem == "जा" {
                    format!("ग{}", suf.devanagari)
                } else if stem == "हु" {
                    format!("भ{}", suf.devanagari)
                } else if stem.ends_with(VIRAMA) {
                    format!("{}{MATRA_I_CHAR}{tail}", drop_last_chars(stem, 1))
                } else if stem.ends_with('\u{0909}') {
                    format!("{}{}", drop_last_chars(stem, 1), suf.devanagari)
                } else if stem.chars().next_back().is_some_and(is_consonant) {
                    format!("{stem}{MATRA_I_CHAR}{tail}")
                } else {
                    format!("{stem}{}", suf.devanagari)
                }
            }
            VerbKind::AuVowel => {
                let tail = suf.devanagari.strip_prefix('औ').unwrap_or(suf.devanagari);
                if stem.ends_with(VIRAMA) {
                    format!("{}{MATRA_AU_CHAR}{tail}", drop_last_chars(stem, 1))
                } else if stem.ends_with('\u{0909}') {
                    format!("{}{}", drop_last_chars(stem, 1), suf.devanagari)
                } else if stem.chars().next_back().is_some_and(is_consonant) {
                    format!("{stem}{MATRA_AU_CHAR}{tail}")
                } else {
                    format!("{stem}{}", suf.devanagari)
                }
            }
            VerbKind::PastY => {
                if stem == "जा" {
                    format!("ग{}", suf.devanagari)
                } else if stem == "हु" {
                    format!("भ{}", suf.devanagari)
                } else if stem.ends_with("\u{0930}\u{094D}") {
                    format!("{stem}{ZWJ}{}", suf.devanagari)
                } else if stem.ends_with(VIRAMA) {
                    format!("{stem}{}", suf.devanagari)
                } else if stem.ends_with('\u{0909}') {
                    format!("{}{}", drop_last_chars(stem, 1), suf.devanagari)
                } else if stem.chars().next_back().is_some_and(is_consonant) {
                    format!("{stem}{VIRAMA}{}", suf.devanagari)
                } else {
                    format!("{stem}{}", suf.devanagari)
                }
            }
        };
        Some(out)
    }

    fn score_candidate(quality: f64, frequency: u16, exact_stem: bool, suffix_len: usize) -> f64 {
        let base = 0.52 * quality * quality + 0.24 * frequency_norm(frequency);
        let exact_bonus = if exact_stem { 0.14 } else { 0.0 };
        let suffix_bonus = 0.08_f64.min((suffix_len as f64) * 0.012);
        (base + exact_bonus + suffix_bonus).clamp(0.01, 0.98)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::intelligence::verb_forms::NepaliVerbForms;
    use crate::types::{CandidateUse, LexiconAlias, MisspellingMatch};

    struct MiniLexicon {
        entries: HashMap<String, LexiconEntry>,
        config: EligibilityConfig,
    }

    impl MiniLexicon {
        fn new(words: &[(&str, u16)]) -> Self {
            let mut entries = HashMap::new();
            for &(w, f) in words {
                entries.insert(
                    w.to_owned(),
                    LexiconEntry {
                        word: w.to_owned(),
                        frequency: f,
                        aliases: Vec::new(),
                        flags: 1 << 4,
                    },
                );
            }
            Self {
                entries,
                config: EligibilityConfig {
                    weak_form_max_weight: 0,
                    ..EligibilityConfig::default()
                },
            }
        }
    }

    impl NepaliLexiconStore for MiniLexicon {
        fn word_count(&self) -> usize {
            self.entries.len()
        }
        fn recognition_tail_count(&self) -> usize {
            0
        }
        fn contains(&self, word: &str) -> bool {
            self.entries.contains_key(word)
        }
        fn has_record(&self, word: &str) -> bool {
            self.entries.contains_key(word)
        }
        fn in_recognition_tail(&self, _word: &str) -> bool {
            false
        }
        fn entry(&self, word: &str) -> Option<LexiconEntry> {
            self.entries.get(word).cloned()
        }
        fn flags_of(&self, word: &str) -> Option<u8> {
            self.entries.get(word).map(|e| e.flags)
        }
        fn frequency_of(&self, word: &str) -> u16 {
            self.entries.get(word).map_or(0, |e| e.frequency)
        }
        fn eligibility_config(&self) -> &EligibilityConfig {
            &self.config
        }
        fn eligibility_of_flags(
            &self,
            _flags: u8,
            _feature: LexiconFeature,
            _allow_offensive: bool,
            _is_personal: bool,
        ) -> LexiconEligibility {
            LexiconEligibility {
                recognized: true,
                candidate_use: CandidateUse::Normal,
                correctable: false,
            }
        }
        fn is_recognized(&self, word: &str, overlay: Option<&dyn OverlayView>) -> bool {
            overlay.is_some_and(|ov| ov.is_personal_word(word)) || self.entries.contains_key(word)
        }
        fn alias_of(&self, _text: &str) -> Option<LexiconAlias> {
            None
        }
        fn preferred_form_of(
            &self,
            _word: &str,
            _overlay: Option<&dyn OverlayView>,
        ) -> Option<String> {
            None
        }
        fn listed_roman_spellings(&self, _lower: &str) -> Vec<String> {
            Vec::new()
        }
        fn words_with_prefix(&self, _prefix: &str, _limit: usize) -> Vec<LexiconEntry> {
            Vec::new()
        }
        fn lookup_roman_loose(&self, loose_k: &str, _limit: usize) -> Vec<LexiconEntry> {
            self.entries
                .values()
                .filter(|e| loose_key(&romanize_devanagari(&e.word)) == loose_k)
                .cloned()
                .collect()
        }
        fn lookup_roman_skeleton(&self, sk: &str, _limit: usize) -> Vec<LexiconEntry> {
            self.entries
                .values()
                .filter(|e| skeleton(&loose_key(&romanize_devanagari(&e.word))) == sk)
                .cloned()
                .collect()
        }
        fn roman_prefix_entries(&self, _p: &str, _l: usize, _s: bool) -> Vec<LexiconEntry> {
            Vec::new()
        }
        fn lookup_deva_skeleton(&self, _sk: &str, _limit: usize) -> Vec<LexiconEntry> {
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
        fn next_word_weights(
            &self,
            _prev_prev: Option<&str>,
            _previous: &str,
        ) -> Vec<(String, u32)> {
            Vec::new()
        }
        fn starter_entries(&self) -> &[LexiconEntry] {
            &[]
        }
        fn swipe_entries(&self, _l: usize, _m: u16, _o: bool) -> Vec<LexiconEntry> {
            Vec::new()
        }
        fn romanization_of(&self, word: &str) -> Option<String> {
            self.entries
                .contains_key(word)
                .then(|| romanize_devanagari(word))
        }
        fn misspelled_words(&self, _lower: &str) -> Vec<MisspellingMatch> {
            Vec::new()
        }
    }

    #[test]
    fn analyses_verbs_and_nouns_and_generates_forms() {
        let lex = MiniLexicon::new(&[
            ("गर्नु", 800),
            ("पर्नु", 700),
            ("हुनु", 900),
            ("जानु", 850),
            ("घर", 750),
            ("राम्रो", 700),
            ("राम्रा", 500),
            ("राम्री", 400),
        ]);
        let morph = NepaliMorphology::new();

        let a = NepaliMorphology::analyze("गर्छु", &lex, None, Spelling::Misspelt, false)
            .expect("garchhu");
        assert_eq!(a.root, "गर्नु");
        assert_eq!(a.spelling, Spelling::Standard);
        assert_eq!(a.label(), "VERB.PRESENT.FIRST_SINGULAR:्छु");

        let eyelash =
            NepaliMorphology::analyze("गर्\u{200D}यो", &lex, None, Spelling::Misspelt, false)
                .expect("garyo eyelash");
        assert_eq!(eyelash.root, "गर्नु");
        assert_eq!(eyelash.spelling, Spelling::Standard);

        let misspelt = NepaliMorphology::analyze("गर्यो", &lex, None, Spelling::Misspelt, false)
            .expect("garyo misspelt");
        assert_eq!(misspelt.spelling, Spelling::Misspelt);

        let noun = NepaliMorphology::analyze("घरहरूमा", &lex, None, Spelling::Misspelt, false)
            .expect("gharharuma");
        assert_eq!(noun.root, "घर");
        assert_eq!(noun.label(), "NOUN.PLURAL+CASE:हरू+मा");

        let std = NepaliMorphology::standard_form("घरहरुमा", &lex, None);
        assert_eq!(std.as_deref(), Some("घरहरूमा"));

        let v = NepaliVerbForms::analyze("गर्नुहुन्छ", &lex).expect("honorific");
        assert_eq!(v.infinitive, "गर्नु");
        assert_eq!(v.person, Person::Honorific);
        assert_eq!(v.finiteness, Finiteness::Finite);

        let rec = morph.recognise("घरहरूमा", &lex, None, false, false);
        assert!(rec.is_form);
        assert_eq!(rec.root.as_deref(), Some("घर"));
        assert_eq!(morph.session_cache_len(), 1);
        morph.clear_session_cache();
        assert_eq!(morph.session_cache_len(), 0);

        let roman = morph.decompose_romanized_inflection("gharharuma", false, &lex, None);
        assert!(roman.iter().any(|(w, _)| w == "घरहरूमा"));
    }
}
