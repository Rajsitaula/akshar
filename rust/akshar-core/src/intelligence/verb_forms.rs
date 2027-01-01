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

//! Verb-form sentence analysis and word-form support queries.
//!
//! Mirrors `NepaliVerbForms.kt` and `NepaliWordForms.kt`.

use std::borrow::Cow;
use std::sync::OnceLock;

use crate::intelligence::helpers::{
    char_len, is_consonant, is_independent_vowel, is_joiner, is_nepali_digit, LETTER_RA, VIRAMA,
    ZWJ, ZWNJ,
};
use crate::intelligence::morphology::{
    NepaliMorphology, Spelling, StoreRootLexicon, VerbMorphology, VerbTense,
};
use crate::traits::{NepaliLexiconStore, OverlayView};

// -----------------------------------------------------------------------------
// NepaliVerbForms (mirrors NepaliVerbForms.kt)
// -----------------------------------------------------------------------------

/// Whether a verb form can close a sentence (`NepaliVerbForms.Finiteness`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Finiteness {
    Finite,
    Weak,
    NonFinite,
}

/// Grammatical person of a verb form (`NepaliVerbForms.Person`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Person {
    FirstSingular,
    FirstPlural,
    Second,
    Third,
    Honorific,
    Unknown,
}

impl Person {
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::FirstSingular => "FIRST_SINGULAR",
            Self::FirstPlural => "FIRST_PLURAL",
            Self::Second => "SECOND",
            Self::Third => "THIRD",
            Self::Honorific => "HONORIFIC",
            Self::Unknown => "UNKNOWN",
        }
    }
}

/// Verb form analysis (`NepaliVerbForms.Analysis`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct VerbAnalysis {
    pub infinitive: String,
    pub finiteness: Finiteness,
    pub person: Person,
    pub is_imperative: bool,
    pub is_negative: bool,
}

pub struct NepaliVerbForms;

impl NepaliVerbForms {
    /// Analyses `word` (canonical Devanagari, one token) or returns `None` when not a verb form.
    pub fn analyze(word: &str, lexicon: &dyn NepaliLexiconStore) -> Option<VerbAnalysis> {
        let roots = StoreRootLexicon::new(lexicon, false);
        let reading = VerbMorphology::read(word, &roots)?;
        if reading.spelling == Spelling::Joined {
            return None;
        }
        let f = reading.features;
        if !reading.ranked {
            if let Some(own) = lexicon.entry(word) {
                if !own.is_extended_vocabulary() {
                    return None;
                }
            }
        }
        Some(VerbAnalysis {
            infinitive: reading.verb_infinitive,
            finiteness: f.finiteness,
            person: f.person,
            is_imperative: f.is_imperative,
            is_negative: f.is_negative,
        })
    }

    /// `true` when `word` is a finite verb form (strong reading only).
    pub fn is_finite(word: &str, lexicon: &dyn NepaliLexiconStore) -> bool {
        Self::analyze(word, lexicon).is_some_and(|a| a.finiteness == Finiteness::Finite)
    }

    /// The infinitive in `lexicon` for a bare verb stem (`गर्`, `खा`, `आउ`, `फर्क`), or `None`.
    pub fn infinitive_of_stem(raw_stem: &str, lexicon: &dyn NepaliLexiconStore) -> Option<String> {
        let mut probe = String::with_capacity(raw_stem.len() + 6);
        probe.push_str(raw_stem);
        probe.push_str("नु");
        let roots = StoreRootLexicon::new(lexicon, false);
        let reading = VerbMorphology::read(&probe, &roots)?;
        if reading.features.tense == VerbTense::Infinitive {
            Some(reading.verb_infinitive)
        } else {
            None
        }
    }
}

// -----------------------------------------------------------------------------
// NepaliWordForms (mirrors NepaliWordForms.kt)
// -----------------------------------------------------------------------------

/// How well a token is supported by the lexicon and grammar (`NepaliWordForms.Support`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum WordSupport {
    None,
    Inflected,
    Headword,
}

/// Word support snapshot (`NepaliWordForms.Info`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct WordInfo {
    pub support: WordSupport,
    pub lemma: Option<String>,
    pub verb: Option<VerbAnalysis>,
}

impl WordInfo {
    pub const fn unknown() -> Self {
        Self {
            support: WordSupport::None,
            lemma: None,
            verb: None,
        }
    }

    pub const fn is_known(&self) -> bool {
        !matches!(self.support, WordSupport::None)
    }
}

const RAW_POSTPOSITIONS: &[&str] = &[
    "ले",
    "लाई",
    "को",
    "का",
    "की",
    "कै",
    "मा",
    "मै",
    "बाट",
    "बाटै",
    "देखि",
    "सँग",
    "सँगै",
    "सित",
    "सम्म",
    "सम्मै",
    "तिर",
    "तिरै",
    "तर्फ",
    "पट्टि",
    "भित्र",
    "भित्रै",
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
    "भरि",
    "भर",
    "बिना",
    "विना",
    "सहित",
    "समेत",
    "बाहेक",
    "जस्तो",
    "जस्तै",
    "जस्ता",
    "जस्ती",
    "झैँ",
    "भन्दा",
    "प्रति",
    "द्वारा",
    "लागि",
    "निम्ति",
    "अनुसार",
    "अन्तर्गत",
    "बमोजिम",
    "सम्बन्धी",
    "विरुद्ध",
    "बारे",
    "बीच",
    "बिच",
    "मध्ये",
    "मार्फत",
    "लगायत",
    "सरह",
    "उपर",
];

static SORTED_POSTPOSITIONS: OnceLock<Vec<&'static str>> = OnceLock::new();

pub struct NepaliWordForms;

impl NepaliWordForms {
    /// Postpositions sorted longest UTF-16 length first (`NepaliWordForms.POSTPOSITIONS`).
    pub fn postpositions() -> &'static [&'static str] {
        SORTED_POSTPOSITIONS.get_or_init(|| {
            let mut v = RAW_POSTPOSITIONS.to_vec();
            v.sort_by_key(|a| std::cmp::Reverse(char_len(a)));
            v
        })
    }

    /// Describes `word` (one canonical Devanagari token).
    pub fn describe(
        word: &str,
        lexicon: &dyn NepaliLexiconStore,
        morphology: &NepaliMorphology,
        overlay: Option<&dyn OverlayView>,
    ) -> WordInfo {
        if word.is_empty() {
            return WordInfo::unknown();
        }
        let key = Self::lookup_key(word);
        if overlay.is_some_and(|ov| ov.is_blocked(&key)) {
            return WordInfo::unknown();
        }
        let known = morphology.recognise_rich(&key, lexicon, overlay, true, false);
        if known.is_listed && !known.is_personal && !known.is_known(Spelling::Variant, false) {
            return WordInfo::unknown();
        }
        let verb = NepaliVerbForms::analyze(&key, lexicon);
        if known.is_listed || known.is_personal {
            return WordInfo {
                support: WordSupport::Headword,
                lemma: Some(key.into_owned()),
                verb,
            };
        }
        if let Some(v) = verb {
            let inf = v.infinitive.clone();
            return WordInfo {
                support: WordSupport::Inflected,
                lemma: Some(inf),
                verb: Some(v),
            };
        }
        let Some(form) = known.analysis.as_ref().or(known.weak_analysis.as_ref()) else {
            return WordInfo::unknown();
        };
        WordInfo {
            support: WordSupport::Inflected,
            lemma: if form.is_derived() {
                None
            } else {
                Some(form.root.clone())
            },
            verb: None,
        }
    }

    /// `true` when `word` is a headword, a personal word, or a regular inflection.
    pub fn is_known(
        word: &str,
        lexicon: &dyn NepaliLexiconStore,
        morphology: &NepaliMorphology,
        overlay: Option<&dyn OverlayView>,
    ) -> bool {
        if word.is_empty() {
            return false;
        }
        let key = Self::lookup_key(word);
        if overlay.is_some_and(|ov| ov.is_blocked(&key)) {
            return false;
        }
        let known = morphology.recognise_rich(&key, lexicon, overlay, true, false);
        if known.is_listed && !known.is_personal && !known.is_known(Spelling::Variant, false) {
            return false;
        }
        if known.is_listed || known.is_personal {
            return true;
        }
        if known.analysis.is_some() || known.weak_analysis.is_some() {
            return true;
        }
        NepaliVerbForms::analyze(&key, lexicon).is_some()
    }

    /// `true` when `word` is known and its headword belongs to ranked core vocabulary or personal words.
    pub fn is_core_word(
        word: &str,
        lexicon: &dyn NepaliLexiconStore,
        morphology: &NepaliMorphology,
        overlay: Option<&dyn OverlayView>,
    ) -> bool {
        let info = Self::describe(word, lexicon, morphology, overlay);
        let Some(lemma) = info.lemma.as_deref() else {
            return false;
        };
        if overlay.is_some_and(|ov| ov.is_personal_word(lemma)) {
            return true;
        }
        if let Some(entry) = lexicon.entry(lemma) {
            if !entry.is_extended_vocabulary() {
                return true;
            }
        }
        if let Some(ref verb) = info.verb {
            if let Some(verb_entry) = lexicon.entry(&verb.infinitive) {
                if !verb_entry.is_extended_vocabulary() {
                    return true;
                }
            }
        }
        if info.support != WordSupport::Headword {
            return false;
        }
        let key = Self::lookup_key(word);
        let Some(stem) =
            NepaliMorphology::analyze(&key, lexicon, overlay, Spelling::Misspelt, false)
                .filter(|a| !a.is_derived())
                .map(|a| a.root)
        else {
            return false;
        };
        lexicon
            .entry(&stem)
            .is_some_and(|e| !e.is_extended_vocabulary())
    }

    /// Strips non-eyelash joiners while preserving eyelash-ra `र्‍` (`NepaliWordForms.lookupKey`).
    pub fn lookup_key<'a>(word: &'a str) -> Cow<'a, str> {
        if !word.contains(ZWJ) && !word.contains(ZWNJ) {
            return Cow::Borrowed(word);
        }
        let chars: Vec<char> = word.chars().collect();
        let mut needs_copy = false;
        for (i, &c) in chars.iter().enumerate() {
            if (c == ZWJ || c == ZWNJ) && !is_eyelash_joiner(&chars, i) {
                needs_copy = true;
                break;
            }
        }
        if !needs_copy {
            return Cow::Borrowed(word);
        }
        let mut out = String::with_capacity(word.len());
        for (i, &c) in chars.iter().enumerate() {
            if (c == ZWJ || c == ZWNJ) && !is_eyelash_joiner(&chars, i) {
                continue;
            }
            out.push(c);
        }
        Cow::Owned(out)
    }

    /// `true` for a token made of digits (Devanagari or ASCII) with optional separators.
    pub fn is_number(word: &str) -> bool {
        if word.is_empty() {
            return false;
        }
        let mut digits = 0usize;
        for c in word.chars() {
            if c.is_ascii_digit() || is_nepali_digit(c) {
                digits += 1;
            } else if !matches!(c, '.' | ',' | ':' | '/' | '-') {
                return false;
            }
        }
        digits > 0
    }

    /// Number of consonants and independent vowels in `word`.
    pub fn base_letters(word: &str) -> usize {
        word.chars()
            .filter(|&c| is_consonant(c) || is_independent_vowel(c))
            .count()
    }

    /// `true` when every character of `word` is Devanagari (letters, signs, joiners).
    pub fn is_devanagari_word(word: &str) -> bool {
        if word.is_empty() {
            return false;
        }
        word.chars().all(|c| {
            ('\u{0900}'..='\u{0963}').contains(&c)
                || ('\u{0971}'..='\u{097F}').contains(&c)
                || is_joiner(c)
        })
    }
}

#[inline]
fn is_eyelash_joiner(chars: &[char], index: usize) -> bool {
    chars[index] == ZWJ && index >= 2 && chars[index - 1] == VIRAMA && chars[index - 2] == LETTER_RA
}
