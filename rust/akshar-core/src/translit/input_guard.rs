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

//! Input guard, Romanized case semantics, English code-switch list, and typing context extraction.
//!
//! Mirrors `RomanWordCase.kt`, `EnglishCodeSwitchWords.kt`, and `NepaliTypingContext.kt`.

use std::collections::HashSet;
use std::sync::OnceLock;

use crate::traits::{EnglishLexiconStore, MorphologyAnalyzer, NepaliLexiconStore, OverlayView};
use crate::translit::nikit::direct_candidates;
use crate::translit::phonetics::PhoneticScratch;
use crate::translit::transliterator::lookup_romanized;

/// What the capitals of a typed Roman word say about it (`RomanCaseReading`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum RomanCaseReading {
    /// The capitals carry no meaning: read as lower-case.
    Word,
    /// A listed mixed-case name (`eSewa`).
    Name,
    /// Inner capital in a word neither language knows, or an abbreviation (`kW`, `dB`, `pH`).
    Uncertain,
    /// Words joined by inner capitals (`getText`): identifier returned as typed.
    Identifier,
}

/// How strongly the lexicon, word forms, and user's own words know a lower-case Roman query.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum NepaliEvidence {
    None,
    Loose,
    Exact,
}

const LOOSE_QUALITY: f64 = 0.99;

/// Locale-independent lowercase fold (`String.lowercase()`).
#[inline]
pub fn fold_case(token: &str) -> String {
    token.to_lowercase()
}

/// Returns `true` when `token` contains an ASCII uppercase letter immediately after an ASCII
/// lowercase letter.
pub fn has_inner_capital(token: &str) -> bool {
    let b = token.as_bytes();
    for i in 1..b.len() {
        if b[i].is_ascii_uppercase() && b[i - 1].is_ascii_lowercase() {
            return true;
        }
    }
    false
}

/// Returns `true` for tokens that are not a plain ASCII Roman word by their form alone
/// (empty, URLs, emails, handles, hashtags, digits, underscores, punctuation, non-ASCII).
pub fn is_bypassed_form(trimmed: &str) -> bool {
    if trimmed.is_empty() {
        return true;
    }
    !trimmed.bytes().all(|b| b.is_ascii_alphabetic())
}

/// Capitalizes the first character of `word` (matching Kotlin's `replaceFirstChar { it.uppercaseChar() }`).
pub fn capitalize_first(word: &str) -> String {
    let mut chars = word.chars();
    let Some(first) = chars.next() else {
        return String::new();
    };
    let mut out = String::with_capacity(word.len());
    if first.is_ascii_lowercase() {
        out.push(first.to_ascii_uppercase());
    } else {
        for uc in first.to_uppercase() {
            out.push(uc);
        }
    }
    out.push_str(chars.as_str());
    out
}

/// Decides what letter case means for `token` (`RomanWordCase.read`).
#[allow(clippy::too_many_arguments)]
pub fn read_case(
    token: &str,
    query: &str,
    lexicon: &dyn NepaliLexiconStore,
    english: Option<&dyn EnglishLexiconStore>,
    morphology: Option<&dyn MorphologyAnalyzer>,
    overlay: Option<&dyn OverlayView>,
    curated_aliases: bool,
    scratch: &mut PhoneticScratch,
) -> RomanCaseReading {
    if !has_inner_capital(token) {
        return RomanCaseReading::Word;
    }
    if !query
        .bytes()
        .any(|b| matches!(b, b'a' | b'e' | b'i' | b'o' | b'u'))
        && english.is_some()
    {
        return RomanCaseReading::Uncertain;
    }
    if is_english_word(query, english) {
        return RomanCaseReading::Word;
    }
    match nepali_evidence(
        query,
        lexicon,
        morphology,
        overlay,
        curated_aliases,
        scratch,
    ) {
        NepaliEvidence::Exact => RomanCaseReading::Word,
        NepaliEvidence::Loose => {
            if is_joined_english(token, english) {
                RomanCaseReading::Uncertain
            } else {
                RomanCaseReading::Word
            }
        }
        NepaliEvidence::None => {
            if english.is_none() || is_joined_english(token, english) {
                RomanCaseReading::Identifier
            } else {
                RomanCaseReading::Uncertain
            }
        }
    }
}

/// What the lexicon, word forms, and personal overlay know about the lower-case `query`.
pub fn nepali_evidence(
    query: &str,
    lexicon: &dyn NepaliLexiconStore,
    morphology: Option<&dyn MorphologyAnalyzer>,
    overlay: Option<&dyn OverlayView>,
    curated_aliases: bool,
    scratch: &mut PhoneticScratch,
) -> NepaliEvidence {
    if curated_aliases && direct_candidates(query).is_some() {
        return NepaliEvidence::Exact;
    }
    if let Some(ov) = overlay {
        if ov.prefers_nepali_roman(query) {
            return NepaliEvidence::Exact;
        }
        if ov
            .personal_words_matching_roman(query)
            .iter()
            .any(|&(_, q)| q >= 1.0)
        {
            return NepaliEvidence::Exact;
        }
    }
    let matches = lookup_romanized(query, lexicon, scratch);
    if matches.iter().any(|m| m.is_exact()) {
        return NepaliEvidence::Exact;
    }
    if matches.iter().any(|m| m.quality >= LOOSE_QUALITY) {
        return NepaliEvidence::Loose;
    }
    if let Some(morph) = morphology {
        let forms = morph.decompose_romanized_inflection(query, false, lexicon, overlay);
        if !forms.is_empty() {
            return NepaliEvidence::Loose;
        }
    }
    NepaliEvidence::None
}

fn is_english_word(word: &str, english: Option<&dyn EnglishLexiconStore>) -> bool {
    if is_code_switch_word(&fold_case(word)) {
        return true;
    }
    let Some(en) = english else {
        return false;
    };
    en.is_known_word(word) || en.is_known_word(&capitalize_first(word))
}

fn is_joined_english(token: &str, english: Option<&dyn EnglishLexiconStore>) -> bool {
    let bytes = token.as_bytes();
    let mut start = 0usize;
    for i in 1..=bytes.len() {
        let at_end = i == bytes.len();
        if !at_end && !(bytes[i].is_ascii_uppercase() && bytes[i - 1].is_ascii_lowercase()) {
            continue;
        }
        if !is_english_word(&token[start..i], english) {
            return false;
        }
        start = i;
    }
    true
}

/// Returns `true` when `lower` is in Akshar's curated English code-switch word list.
pub fn is_code_switch_word(lower: &str) -> bool {
    code_switch_set().contains(lower)
}

fn code_switch_set() -> &'static HashSet<&'static str> {
    static SET: OnceLock<HashSet<&'static str>> = OnceLock::new();
    SET.get_or_init(|| ENGLISH_CODE_SWITCH_RAW.split_ascii_whitespace().collect())
}

const ENGLISH_CODE_SWITCH_RAW: &str = "\
office meeting email mail gmail document documents website web update updates upgrade install
phone mobile message messages sms school college university campus computer laptop internet wifi
app apps link video videos photo photos file files number ok okay thanks thank thankyou sorry
please hello hi hey bye goodbye yes no good nice bro sir madam check send call time date project
code bug test server online offline facebook google youtube instagram tiktok twitter whatsapp
viber messenger zoom password login logout account username profile settings setting download
upload share post comment like likes group chat status story reel busy free cool super great
awesome best happy sad ready done wait late fast slow news model version admin user support
review task deadline budget invoice payment bill rent salary client order delivery market shop
price offer sale ticket class exam result report team boss manager job work company party
birthday weekend plan idea problem system data software hardware network database backup screen
keyboard mouse printer charger charge battery camera selfie hotel restaurant menu coffee juice
cake pizza burger doctor hospital bus taxi tv radio movie music song bank atm card cash dear friend
friends welcome morning night congratulations congrats anyway actually basically seriously really
maybe sure fine ai ui id mb gb km pm am
reschedule schedule screenshot location submit push pull commit branch merge reset low high down
drive folder cloud browser attachment forwarded cancelled confirmed pending approved feedback
agenda calendar spreadsheet presentation signal adapter bluetooth hotspot router verify otp pin
transfer wallet booking flight airport boarding luggage passport visa receipt discount refund
warranty service shift leave holiday internship assignment syllabus lecture semester tuition
scholarship hostel canteen pharmacy clinic ambulance prescription appointment emergency traffic
parking petrol diesel helmet license pdf github android";

// -----------------------------------------------------------------------------
// NepaliTypingContext (mirrors NepaliTypingContext.kt)
// -----------------------------------------------------------------------------

#[inline]
const fn is_context_break(c: char) -> bool {
    matches!(
        c,
        ' ' | '\n' | '\t' | '.' | '\u{0964}' | '\u{0965}' | ',' | '?' | '!'
    )
}

#[inline]
const fn is_sentence_break(c: char) -> bool {
    matches!(c, '.' | '\u{0964}' | '\u{0965}' | '?' | '!' | '\n')
}

/// Extracts `(previous, before_previous)` from `text_before_cursor`, stripping `composing` suffix.
/// Mirrors `NepaliTypingContext.previousTwoWords`.
pub fn previous_two_words(
    text_before_cursor: &str,
    composing: &str,
) -> (Option<String>, Option<String>) {
    let stripped = text_before_cursor
        .strip_suffix(composing)
        .unwrap_or(text_before_cursor);
    let prefix = stripped.trim_end();
    if prefix.is_empty() {
        return (None, None);
    }
    let last_break = prefix
        .char_indices()
        .rev()
        .find(|&(_, c)| is_context_break(c));
    let (prev_slice, break_info) = match last_break {
        Some((idx, ch)) => (&prefix[idx + ch.len_utf8()..], Some((idx, ch))),
        None => (prefix, None),
    };
    let previous = if prev_slice.trim().is_empty() {
        None
    } else {
        Some(prev_slice.to_owned())
    };
    let Some(prev_word) = previous else {
        return (None, None);
    };
    let Some((break_idx, break_ch)) = break_info else {
        return (Some(prev_word), None);
    };
    if break_idx == 0 || is_sentence_break(break_ch) {
        return (Some(prev_word), None);
    }
    let before = prefix[..break_idx].trim_end();
    if before.is_empty() {
        return (Some(prev_word), None);
    }
    let before_prev_slice = match before
        .char_indices()
        .rev()
        .find(|&(_, c)| is_context_break(c))
    {
        Some((idx, ch)) => &before[idx + ch.len_utf8()..],
        None => before,
    };
    let before_prev = if before_prev_slice.trim().is_empty() {
        None
    } else {
        Some(before_prev_slice.to_owned())
    };
    (Some(prev_word), before_prev)
}
