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

//! On-device personal lexicon overlay, canonicalization, and sensitive token filtering.
//!
//! Mirrors `PersonalizationNormalizer.kt`, `SensitiveTokenFilter.kt`, and `UserLexiconOverlay.kt`.

use std::borrow::Cow;
use std::cmp::Ordering;
use std::collections::{HashMap, HashSet};
use std::sync::{Arc, OnceLock, RwLock};

use crate::error::CoreResult;
use crate::text::{
    cmp_utf16, contains_devanagari, devanagari_block_mark_rank, is_already_canonical,
    is_combining_mark, is_composable_nukta_base, is_consonant, is_independent_vowel, is_joiner,
    is_kotlin_whitespace, kotlin_is_blank, kotlin_lowercase, kotlin_trim, kotlin_trim_start,
    loose_key, loose_keys, lower_bound_utf16, normalize_devanagari, romanize, similarity,
    to_preferred_eyelash_ra, utf16_len, KotlinLines, OrderedMap, ANUSVARA, AVAGRAHA, CANDRABINDU,
    LETTER_RRA, VIRAMA, ZWJ, ZWNJ,
};
use crate::traits::{OverlayStore, OverlayView};
use crate::types::{
    ManualDictionaryEntry, OverlayMutation, PersonalWord, PrivacyMode, RomanizedPreference,
};

// -----------------------------------------------------------------------------
// SensitiveTokenFilter (mirrors SensitiveTokenFilter.kt)
// -----------------------------------------------------------------------------

pub const MIN_DEVANAGARI_LETTERS: usize = 2;
pub const MIN_LATIN_LETTERS: usize = 3;
pub const MAX_TOKEN_LENGTH: usize = 32;
pub const MAX_ALL_CAPS_LENGTH: usize = 6;

const MIN_HEX_LENGTH: usize = 8;
const MIN_UPPER_HEX_LENGTH: usize = 6;
const MIN_VOWELLESS_LENGTH: usize = 6;
const MIN_LOW_VOWEL_LENGTH: usize = 12;
const MAX_ALLOWED_CONSONANT_RUN: usize = 6;

/// Pure token safety filter deciding whether a single committed word token is safe to learn.
pub struct SensitiveTokenFilter;

impl SensitiveTokenFilter {
    /// Returns `true` if `token` is safe to consider as a learnable single-word vocabulary item.
    pub fn is_learnable(token: &str) -> bool {
        let trimmed = kotlin_trim(token);
        if trimmed.is_empty() {
            return false;
        }
        let mut chars = ['\0'; MAX_TOKEN_LENGTH];
        let mut char_count = 0usize;
        let mut len_u16 = 0usize;
        for c in trimmed.chars() {
            len_u16 += c.len_utf16();
            if len_u16 > MAX_TOKEN_LENGTH {
                return false;
            }
            chars[char_count] = c;
            char_count += 1;
        }
        let chars = &chars[..char_count];
        let last_index = char_count - 1;

        let mut has_latin = false;
        let mut has_devanagari = false;
        let mut latin_letters = 0usize;
        let mut devanagari_letters = 0usize;
        let mut has_upper = false;
        let mut has_lower = false;
        let mut has_non_hex_latin = false;
        let mut latin_vowels = 0usize;
        let mut current_consonant_run = 0usize;
        let mut max_consonant_run = 0usize;

        for (i, &c) in chars.iter().enumerate() {
            if is_ascii_letter(c) {
                if has_devanagari {
                    return false;
                }
                has_latin = true;
                latin_letters += 1;
                if c.is_ascii_uppercase() {
                    if has_lower {
                        return false;
                    }
                    has_upper = true;
                } else {
                    has_lower = true;
                }
                let lower = ascii_lower(c);
                if !('a'..='f').contains(&lower) {
                    has_non_hex_latin = true;
                }
                if is_ascii_vowel(lower) {
                    latin_vowels += 1;
                    current_consonant_run = 0;
                } else {
                    current_consonant_run += 1;
                    if current_consonant_run > max_consonant_run {
                        max_consonant_run = current_consonant_run;
                    }
                }
            } else if c == '\'' || c == '\u{2019}' || c == '-' {
                if has_devanagari {
                    return false;
                }
                if i == 0 || i == last_index {
                    return false;
                }
                if !is_ascii_letter(chars[i - 1]) || !is_ascii_letter(chars[i + 1]) {
                    return false;
                }
                current_consonant_run = 0;
            } else if is_devanagari_letter(c) {
                if has_latin {
                    return false;
                }
                has_devanagari = true;
                devanagari_letters += 1;
            } else if is_combining_mark(c) || c == AVAGRAHA {
                if has_latin || !has_devanagari {
                    return false;
                }
            } else if is_joiner(c) {
                if has_latin || !has_devanagari {
                    return false;
                }
                if i == 0 || i == last_index {
                    return false;
                }
                let prev = chars[i - 1];
                let next = chars[i + 1];
                if is_joiner(prev) || is_joiner(next) {
                    return false;
                }
                if !is_devanagari_letter(next) && !is_combining_mark(next) {
                    return false;
                }
            } else {
                return false;
            }
        }

        if has_devanagari {
            return devanagari_letters >= MIN_DEVANAGARI_LETTERS;
        }

        if has_latin {
            if latin_letters < MIN_LATIN_LETTERS {
                return false;
            }
            if has_upper && has_lower {
                for &c in &chars[1..] {
                    if c.is_ascii_uppercase() {
                        return false;
                    }
                }
            }
            if has_upper && !has_lower && len_u16 > MAX_ALL_CAPS_LENGTH {
                return false;
            }
            if !has_non_hex_latin
                && (latin_letters >= MIN_HEX_LENGTH
                    || (has_upper && !has_lower && latin_letters >= MIN_UPPER_HEX_LENGTH))
            {
                return false;
            }
            if latin_letters >= MIN_VOWELLESS_LENGTH && latin_vowels == 0 {
                return false;
            }
            if latin_letters >= MIN_LOW_VOWEL_LENGTH && latin_vowels <= 1 {
                return false;
            }
            if max_consonant_run > MAX_ALLOWED_CONSONANT_RUN {
                return false;
            }
            return true;
        }

        false
    }
}

#[inline]
const fn is_ascii_letter(c: char) -> bool {
    c.is_ascii_alphabetic()
}

#[inline]
const fn ascii_lower(c: char) -> char {
    if c.is_ascii_uppercase() {
        (c as u8 + 32) as char
    } else {
        c
    }
}

#[inline]
const fn is_ascii_vowel(lower: char) -> bool {
    matches!(lower, 'a' | 'e' | 'i' | 'o' | 'u' | 'y')
}

#[inline]
const fn is_devanagari_letter(c: char) -> bool {
    is_consonant(c) || is_independent_vowel(c)
}

// -----------------------------------------------------------------------------
// PersonalizationNormalizer (mirrors PersonalizationNormalizer.kt)
// -----------------------------------------------------------------------------

pub struct PersonalizationNormalizer;

impl PersonalizationNormalizer {
    /// Canonical display text preserving user spelling (no eyelash-ra rewrite).
    pub fn normalize_display<'a>(text: &'a str) -> Cow<'a, str> {
        if text.is_empty() {
            return Cow::Borrowed(text);
        }
        let first = text.chars().next().unwrap();
        let last = text.chars().next_back().unwrap();
        if is_clean_edge_char(first) && is_clean_edge_char(last) && is_already_canonical(text) {
            return Cow::Borrowed(text);
        }
        let trimmed = kotlin_trim(text);
        if trimmed.is_empty() {
            return Cow::Borrowed("");
        }
        let normalized = normalize_devanagari(trimmed);
        match normalized {
            Cow::Borrowed(s) => Cow::Borrowed(strip_orphan_joiners(s)),
            Cow::Owned(s) => {
                let stripped = strip_orphan_joiners(&s);
                if stripped.len() == s.len() {
                    Cow::Owned(s)
                } else {
                    Cow::Owned(stripped.to_owned())
                }
            }
        }
    }

    /// Case-insensitive deduplication and lookup key unifying eyelash-ra, nukta, and marks.
    pub fn lookup_key<'a>(text: &'a str) -> Cow<'a, str> {
        if Self::is_already_lookup_key(text) {
            return Cow::Borrowed(text);
        }
        let trimmed = kotlin_trim(text);
        if trimmed.is_empty() {
            return Cow::Borrowed("");
        }
        let normalized = normalize_devanagari(trimmed);
        let unified = to_preferred_eyelash_ra(&normalized);
        let stripped = strip_orphan_joiners(&unified);
        Cow::Owned(kotlin_lowercase(stripped))
    }

    /// Allocation-free check for whether `lookup_key` would return `text` unchanged.
    pub fn is_already_lookup_key(text: &str) -> bool {
        if text.is_empty() {
            return true;
        }
        let mut chars = text.chars();
        let first = chars.next().unwrap();
        let last = text.chars().next_back().unwrap();
        if first <= ' ' || last <= ' ' {
            return false;
        }
        for (byte_idx, c) in text.char_indices() {
            if c >= '\u{0080}' {
                return is_already_non_ascii_lookup_key(text, byte_idx, first, last);
            }
            if c.is_ascii_uppercase() {
                return false;
            }
        }
        true
    }

    /// Case-folded form of a Romanized input: trimmed, ASCII `A..Z` lowered.
    pub fn roman_input_key<'a>(roman_input: &'a str) -> Cow<'a, str> {
        if roman_input.is_empty() {
            return Cow::Borrowed(roman_input);
        }
        let first = roman_input.chars().next().unwrap();
        let last = roman_input.chars().next_back().unwrap();
        let trimmed = if is_clean_edge_char(first) && is_clean_edge_char(last) {
            roman_input
        } else {
            kotlin_trim(roman_input)
        };
        if !trimmed.as_bytes().iter().any(u8::is_ascii_uppercase) {
            return Cow::Borrowed(trimmed);
        }
        let mut out = String::with_capacity(trimmed.len());
        for c in trimmed.chars() {
            if c.is_ascii_uppercase() {
                out.push((c as u8 + 32) as char);
            } else {
                out.push(c);
            }
        }
        Cow::Owned(out)
    }

    /// Strips orphan leading/trailing `ZWJ`/`ZWNJ` and surrounding whitespace while preserving
    /// valid medial joiners.
    pub fn strip_orphan_joiners(text: &str) -> &str {
        strip_orphan_joiners(text)
    }
}

fn is_already_non_ascii_lookup_key(text: &str, start_byte: usize, first: char, last: char) -> bool {
    if first == ZWJ || first == ZWNJ || last == ZWJ || last == ZWNJ {
        return false;
    }
    let mut prev_rank: i8 = -1;
    let mut prev_char: Option<char> = text[..start_byte].chars().next_back();
    let mut iter = text[start_byte..].chars().peekable();
    while let Some(c) = iter.next() {
        if c < '\u{0080}' {
            if c.is_ascii_uppercase() {
                return false;
            }
            prev_rank = -1;
        } else if ('\u{0900}'..='\u{097F}').contains(&c) {
            if ('\u{0958}'..='\u{095F}').contains(&c) {
                return false;
            }
            if c == LETTER_RRA && iter.peek() == Some(&VIRAMA) {
                return false;
            }
            let rank = devanagari_block_mark_rank(c);
            if rank < 0 {
                prev_rank = -1;
            } else {
                if rank < prev_rank {
                    return false;
                }
                if rank == 0 && prev_rank < 0 {
                    if let Some(pc) = prev_char {
                        if is_composable_nukta_base(pc) {
                            return false;
                        }
                    }
                }
                prev_rank = rank;
            }
        } else if c == ZWJ || c == ZWNJ {
            prev_rank = -1;
        } else if ('\u{A8E0}'..='\u{A8F1}').contains(&c) {
            prev_rank = 3;
        } else if ('\u{A8F2}'..='\u{A8FF}').contains(&c) {
            prev_rank = -1;
        } else {
            return false;
        }
        prev_char = Some(c);
    }
    true
}

#[inline]
const fn is_clean_edge_char(c: char) -> bool {
    (c > ' ' && c < '\u{0080}') || (c >= '\u{0900}' && c <= '\u{097F}')
}

fn strip_orphan_joiners(text: &str) -> &str {
    text.trim_matches(|c| is_kotlin_whitespace(c) || is_joiner(c))
}

// -----------------------------------------------------------------------------
// UserLexiconOverlay constants & auxiliary types (mirrors UserLexiconOverlay.kt)
// -----------------------------------------------------------------------------

pub const DEFAULT_PERSONAL_FREQUENCY: u16 = 400;
pub const DEFAULT_LEARNED_FREQUENCY: u16 = 120;
pub const REJECTION_SUPPRESS_THRESHOLD: u32 = 1;
pub const MAX_USER_BIGRAMS: usize = 512;
pub const MAX_USER_WORD_USAGE: usize = 1024;
pub const MAX_LEARNED_NEPALI_WORDS: usize = 2_000;
pub const MAX_LEARNED_ENGLISH_WORDS: usize = 1_000;
pub const MAX_STAGING_WORDS: usize = 256;
pub const LEARNED_COMMIT_THRESHOLD: u32 = 3;
pub const LEARNED_EXPLICIT_TAP_THRESHOLD: u32 = 2;
pub const MAX_ROMAN_PREFS_PER_INPUT: usize = 4;
pub const MAX_ROMAN_PREFERENCES: usize = 1_500;
pub const ROMAN_PREF_MIN_ACCEPTS: u32 = 2;
pub const MIN_ROMAN_PREFIX_LENGTH: usize = 3;
pub const EXPLICIT_ROMAN_MATCH_MIN_QUALITY: f64 = 0.6;
pub const LEARNED_ROMAN_MATCH_MIN_QUALITY: f64 = 0.78;
pub const MAX_WORD_USAGE_BOOST: f64 = 0.45;
pub const CHOICE_CONFIRM_PICKS: i32 = 3;
pub const CHOICE_CONFIRM_LEAD: i32 = 2;
pub const CHOICE_EVIDENCE_CAP: i32 = 5;
pub const CHOICE_LEAD_MARGIN: f64 = 0.5;
pub const CHOICE_SINGLE_PICK_GAP: f64 = 0.01;
pub const MAX_ROMAN_PREF_BOOST: f64 = 1.15;
pub const ROMAN_PREF_SINGLE_ACCEPT_TIEBREAK: f64 = 0.20;
pub const LEARNED_WORD_DECAY_AGE_DAYS: i64 = 30;
pub const ROMAN_PREF_DECAY_AGE_DAYS: i64 = 90;
pub const DECAY_FACTOR: f64 = 0.85;
pub const TSV_HEADER: &str = "# akshar-user-lexicon v1";

const MAX_SHORT_CHOICE_TARGET_LENGTH: usize = 4;
const MAX_USER_BIGRAM_COUNT: u32 = 10_000;
const MAX_USER_WORD_USAGE_COUNT: u32 = 100_000;
const MAX_CONFIRM_COUNT: u32 = 10_000;
const MAX_ROMAN_PREF_COUNT: u32 = 10_000;
const MAX_REJECTION_COUNT: u32 = 1_000;
const MAX_LEARNED_FREQUENCY: u16 = 600;
const LEARNED_FREQUENCY_STEP: u16 = 20;

const USAGE_FREQ_WEIGHT: f64 = 0.30;
const USAGE_RECENCY_WEIGHT: f64 = 0.15;
const ROMAN_PREF_BASE_BOOST: f64 = 0.45;
const ROMAN_PREF_LOG_SCALE: f64 = 0.35;
const WORD_EVICTION_AGE_RATE: f64 = 0.02;
const PREF_EVICTION_AGE_RATE: f64 = 0.015;

const KIND_WORD: &str = "word";
const KIND_LEARNED: &str = "learned";
const KIND_SHORTCUT: &str = "shortcut";
const KIND_BLOCKED: &str = "blocked";
const KIND_REJECTION: &str = "rejection";
const KIND_BIGRAM: &str = "bigram";
const KIND_USAGE: &str = "usage";
const KIND_ROMAN_PREF: &str = "roman_pref";

/// A text-expansion shortcut (`UserLexiconOverlay.Shortcut`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Shortcut {
    pub shortcut: String,
    pub expansion: String,
}

/// A rejected auto-correction (`UserLexiconOverlay.Rejection`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Rejection {
    pub raw_typed: String,
    pub rejected_text: String,
    pub count: u32,
}

/// A locally learned word transition (`UserLexiconOverlay.UserBigram`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UserBigram {
    pub previous_word: String,
    pub next_word: String,
    pub count: u32,
}

/// A locally learned word usage entry (`UserLexiconOverlay.UserWordUsage`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UserWordUsage {
    pub word: String,
    pub count: u32,
    pub last_used_seq: i64,
}

/// The word the user keeps choosing for one Romanized input (`UserLexiconOverlay.RomanizedChoice`).
#[derive(Debug, Clone, PartialEq)]
pub struct RomanizedChoice {
    pub target_word: String,
    pub is_verbatim: bool,
    pub evidence: i32,
    pub lead: i32,
    pub strength: f64,
}

impl RomanizedChoice {
    pub fn is_confirmed(&self) -> bool {
        self.strength >= 1.0
    }
}

/// Volatile RAM-only staging entry awaiting promotion (`UserLexiconOverlay.StagedWord`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct StagedWord {
    pub word: String,
    pub locale_tag: String,
    pub commit_count: u32,
    pub explicit_tap_count: u32,
    pub last_used_epoch_day: i64,
}

struct SortedRomanIndex {
    keys: Vec<String>,
    words: Vec<PersonalWord>,
}

#[inline]
pub fn pref_net_accepts(pref: &RomanizedPreference) -> i32 {
    pref.accept_count as i32 - pref.reject_count as i32
}

#[inline]
pub fn pref_is_active(pref: &RomanizedPreference) -> bool {
    pref.accept_count >= ROMAN_PREF_MIN_ACCEPTS && pref_net_accepts(pref) >= 1
}

#[inline]
pub fn choice_evidence(pref: &RomanizedPreference) -> i32 {
    pref_net_accepts(pref).clamp(0, CHOICE_EVIDENCE_CAP)
}

fn is_short_latin_word(text: &str) -> bool {
    let len = text.len();
    (1..=2).contains(&len) && text.bytes().all(|b| b.is_ascii_alphabetic())
}

pub fn is_choice_input(folded: &str) -> bool {
    SensitiveTokenFilter::is_learnable(folded) || is_short_latin_word(folded)
}

pub fn is_choice_target(word: &str) -> bool {
    if SensitiveTokenFilter::is_learnable(word) {
        return true;
    }
    let trimmed = kotlin_trim(word);
    if is_short_latin_word(trimmed) {
        return true;
    }
    let u16_len = utf16_len(trimmed);
    if u16_len == 0 || u16_len > MAX_SHORT_CHOICE_TARGET_LENGTH {
        return false;
    }
    let mut letters = 0usize;
    for c in trimmed.chars() {
        if is_consonant(c) || is_independent_vowel(c) {
            letters += 1;
        } else if is_combining_mark(c) {
            if letters == 0 {
                return false;
            }
        } else {
            return false;
        }
    }
    letters == 1
}

// -----------------------------------------------------------------------------
// OverlaySnapshot (immutable copy-on-write snapshot implementing OverlayView)
// -----------------------------------------------------------------------------

pub struct OverlaySnapshot {
    words: Arc<OrderedMap<PersonalWord>>,
    shortcuts: Arc<OrderedMap<Shortcut>>,
    blocked: Arc<OrderedMap<String>>,
    rejections: Arc<OrderedMap<Rejection>>,
    bigrams: Arc<OrderedMap<UserBigram>>,
    word_usages: Arc<OrderedMap<UserWordUsage>>,
    usage_seq: i64,
    roman_preferences: Arc<OrderedMap<Vec<RomanizedPreference>>>,
    staging: Arc<OrderedMap<StagedWord>>,
    version: u64,
    vocabulary_version: u64,

    // Lazy snapshot indices (built at most once per immutable snapshot).
    sorted_word_keys: OnceLock<Vec<String>>,
    roman_keys: OnceLock<Vec<(PersonalWord, String)>>,
    sorted_roman_index: OnceLock<SortedRomanIndex>,
    bigrams_by_previous: OnceLock<HashMap<String, Vec<UserBigram>>>,
    bigrams_by_prev_and_next: OnceLock<HashMap<String, HashMap<String, UserBigram>>>,
    rejections_by_raw: OnceLock<HashMap<String, HashMap<String, Rejection>>>,
}

impl std::fmt::Debug for OverlaySnapshot {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("OverlaySnapshot")
            .field("words", &self.words.len())
            .field("shortcuts", &self.shortcuts.len())
            .field("blocked", &self.blocked.len())
            .field("rejections", &self.rejections.len())
            .field("bigrams", &self.bigrams.len())
            .field("word_usages", &self.word_usages.len())
            .field("roman_preferences", &self.roman_preferences.len())
            .field("staging", &self.staging.len())
            .field("version", &self.version)
            .field("vocabulary_version", &self.vocabulary_version)
            .finish()
    }
}

impl OverlaySnapshot {
    pub fn empty() -> Self {
        Self::from_parts(
            Arc::new(OrderedMap::new()),
            Arc::new(OrderedMap::new()),
            Arc::new(OrderedMap::new()),
            Arc::new(OrderedMap::new()),
            Arc::new(OrderedMap::new()),
            Arc::new(OrderedMap::new()),
            0,
            Arc::new(OrderedMap::new()),
            Arc::new(OrderedMap::new()),
            0,
            0,
        )
    }

    #[allow(clippy::too_many_arguments)]
    fn from_parts(
        words: Arc<OrderedMap<PersonalWord>>,
        shortcuts: Arc<OrderedMap<Shortcut>>,
        blocked: Arc<OrderedMap<String>>,
        rejections: Arc<OrderedMap<Rejection>>,
        bigrams: Arc<OrderedMap<UserBigram>>,
        word_usages: Arc<OrderedMap<UserWordUsage>>,
        usage_seq: i64,
        roman_preferences: Arc<OrderedMap<Vec<RomanizedPreference>>>,
        staging: Arc<OrderedMap<StagedWord>>,
        version: u64,
        vocabulary_version: u64,
    ) -> Self {
        Self {
            words,
            shortcuts,
            blocked,
            rejections,
            bigrams,
            word_usages,
            usage_seq,
            roman_preferences,
            staging,
            version,
            vocabulary_version,
            sorted_word_keys: OnceLock::new(),
            roman_keys: OnceLock::new(),
            sorted_roman_index: OnceLock::new(),
            bigrams_by_previous: OnceLock::new(),
            bigrams_by_prev_and_next: OnceLock::new(),
            rejections_by_raw: OnceLock::new(),
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn derive(
        &self,
        words: Option<Arc<OrderedMap<PersonalWord>>>,
        shortcuts: Option<Arc<OrderedMap<Shortcut>>>,
        blocked: Option<Arc<OrderedMap<String>>>,
        rejections: Option<Arc<OrderedMap<Rejection>>>,
        bigrams: Option<Arc<OrderedMap<UserBigram>>>,
        word_usages: Option<Arc<OrderedMap<UserWordUsage>>>,
        usage_seq: Option<i64>,
        roman_preferences: Option<Arc<OrderedMap<Vec<RomanizedPreference>>>>,
        staging: Option<Arc<OrderedMap<StagedWord>>>,
    ) -> Self {
        let next_words = words.unwrap_or_else(|| Arc::clone(&self.words));
        let next_shortcuts = shortcuts.unwrap_or_else(|| Arc::clone(&self.shortcuts));
        let vocab_same = (Arc::ptr_eq(&next_words, &self.words)
            || next_words.same_keys(&self.words))
            && (Arc::ptr_eq(&next_shortcuts, &self.shortcuts)
                || next_shortcuts.same_keys(&self.shortcuts));
        let next_vocab_version = if vocab_same {
            self.vocabulary_version
        } else {
            self.vocabulary_version + 1
        };
        Self::from_parts(
            next_words,
            next_shortcuts,
            blocked.unwrap_or_else(|| Arc::clone(&self.blocked)),
            rejections.unwrap_or_else(|| Arc::clone(&self.rejections)),
            bigrams.unwrap_or_else(|| Arc::clone(&self.bigrams)),
            word_usages.unwrap_or_else(|| Arc::clone(&self.word_usages)),
            usage_seq.unwrap_or(self.usage_seq),
            roman_preferences.unwrap_or_else(|| Arc::clone(&self.roman_preferences)),
            staging.unwrap_or_else(|| Arc::clone(&self.staging)),
            self.version + 1,
            next_vocab_version,
        )
    }

    pub fn is_empty(&self) -> bool {
        self.words.is_empty()
            && self.shortcuts.is_empty()
            && self.blocked.is_empty()
            && self.rejections.is_empty()
            && self.bigrams.is_empty()
            && self.word_usages.is_empty()
            && self.roman_preferences.is_empty()
            && self.staging.is_empty()
    }

    pub fn has_same_choices_as(&self, other: &Self) -> bool {
        Arc::ptr_eq(&self.words, &other.words)
            && Arc::ptr_eq(&self.roman_preferences, &other.roman_preferences)
            && Arc::ptr_eq(&self.rejections, &other.rejections)
            && Arc::ptr_eq(&self.blocked, &other.blocked)
    }

    pub fn explicit_words(&self) -> Vec<PersonalWord> {
        self.words
            .values()
            .filter(|w| w.is_explicit)
            .cloned()
            .collect()
    }

    pub fn learned_words(&self) -> Vec<PersonalWord> {
        self.words
            .values()
            .filter(|w| !w.is_explicit)
            .cloned()
            .collect()
    }

    pub fn blocked_words(&self) -> Vec<String> {
        self.blocked.values().cloned().collect()
    }

    pub fn rejection_list(&self) -> Vec<Rejection> {
        self.rejections.values().cloned().collect()
    }

    pub fn user_bigram_list(&self) -> Vec<UserBigram> {
        self.bigrams.values().cloned().collect()
    }

    pub fn user_word_usage_list(&self) -> Vec<UserWordUsage> {
        self.word_usages.values().cloned().collect()
    }

    pub fn roman_preference_list(&self) -> Vec<RomanizedPreference> {
        self.roman_preferences
            .values()
            .flat_map(|v| v.iter().cloned())
            .collect()
    }

    pub fn staged_word_list(&self) -> Vec<StagedWord> {
        self.staging.values().cloned().collect()
    }

    pub fn usage_seq(&self) -> i64 {
        self.usage_seq
    }

    fn sorted_word_keys(&self) -> &[String] {
        self.sorted_word_keys.get_or_init(|| {
            let mut keys: Vec<String> = self.words.keys().map(str::to_owned).collect();
            keys.sort_by(|a, b| cmp_utf16(a, b));
            keys
        })
    }

    fn roman_keys(&self) -> &[(PersonalWord, String)] {
        self.roman_keys.get_or_init(|| {
            let mut out = Vec::new();
            for w in self.words.values() {
                if !contains_devanagari(&w.word) {
                    continue;
                }
                let wk = lookup_key(&w.word);
                if self.blocked.contains_key(&wk) {
                    continue;
                }
                let rk = loose_key(&romanize(&w.word));
                if !rk.is_empty() {
                    out.push((w.clone(), rk));
                }
            }
            out
        })
    }

    fn sorted_roman_index(&self) -> &SortedRomanIndex {
        self.sorted_roman_index.get_or_init(|| {
            let pairs = self.roman_keys();
            if pairs.is_empty() {
                return SortedRomanIndex {
                    keys: Vec::new(),
                    words: Vec::new(),
                };
            }
            let mut sorted: Vec<(PersonalWord, String)> = pairs.to_vec();
            sorted.sort_by(|a, b| {
                let k_cmp = cmp_utf16(&a.1, &b.1);
                if k_cmp != Ordering::Equal {
                    return k_cmp;
                }
                if a.0.is_explicit != b.0.is_explicit {
                    return if a.0.is_explicit {
                        Ordering::Less
                    } else {
                        Ordering::Greater
                    };
                }
                let f_cmp = b.0.frequency.cmp(&a.0.frequency);
                if f_cmp != Ordering::Equal {
                    f_cmp
                } else {
                    cmp_utf16(&a.0.word, &b.0.word)
                }
            });
            let mut keys = Vec::with_capacity(sorted.len());
            let mut words = Vec::with_capacity(sorted.len());
            for (w, k) in sorted {
                keys.push(k);
                words.push(w);
            }
            SortedRomanIndex { keys, words }
        })
    }

    fn bigrams_by_previous(&self) -> &HashMap<String, Vec<UserBigram>> {
        self.bigrams_by_previous.get_or_init(|| {
            let mut grouped: HashMap<String, Vec<UserBigram>> = HashMap::new();
            for b in self.bigrams.values() {
                grouped
                    .entry(lookup_key(&b.previous_word).into_owned())
                    .or_default()
                    .push(b.clone());
            }
            grouped
        })
    }

    fn bigrams_by_prev_and_next(&self) -> &HashMap<String, HashMap<String, UserBigram>> {
        self.bigrams_by_prev_and_next.get_or_init(|| {
            let mut grouped: HashMap<String, HashMap<String, UserBigram>> = HashMap::new();
            for b in self.bigrams.values() {
                grouped
                    .entry(lookup_key(&b.previous_word).into_owned())
                    .or_default()
                    .insert(lookup_key(&b.next_word).into_owned(), b.clone());
            }
            grouped
        })
    }

    fn rejections_by_raw(&self) -> &HashMap<String, HashMap<String, Rejection>> {
        self.rejections_by_raw.get_or_init(|| {
            let mut grouped: HashMap<String, HashMap<String, Rejection>> = HashMap::new();
            for r in self.rejections.values() {
                grouped
                    .entry(lookup_key(&r.raw_typed).into_owned())
                    .or_default()
                    .insert(lookup_key(&r.rejected_text).into_owned(), r.clone());
            }
            grouped
        })
    }

    pub fn personal_words_with_prefix_locale(
        &self,
        prefix: &str,
        locale_tag: Option<&str>,
        limit: usize,
    ) -> Vec<PersonalWord> {
        if limit == 0 || self.words.is_empty() {
            return Vec::new();
        }
        let key = lookup_key(prefix);
        if key.is_empty() {
            return Vec::new();
        }
        let keys = self.sorted_word_keys();
        let mut result = Vec::new();
        let mut i = lower_bound_utf16(keys, &key);
        while i < keys.len() && keys[i].starts_with(key.as_ref()) {
            if let Some(w) = self.words.get(&keys[i]) {
                if (self.blocked.is_empty() || !self.blocked.contains_key(&keys[i]))
                    && locale_tag.is_none_or(|tag| w.locale_tag == tag)
                {
                    result.push(w.clone());
                }
            }
            i += 1;
        }
        result.sort_by(|a, b| {
            let f_cmp = b.frequency.cmp(&a.frequency);
            if f_cmp != Ordering::Equal {
                f_cmp
            } else {
                cmp_utf16(&a.word, &b.word)
            }
        });
        if result.len() > limit {
            result.truncate(limit);
        }
        result
    }

    pub fn romanized_preferences(&self, roman_input: &str) -> Vec<RomanizedPreference> {
        if self.roman_preferences.is_empty() {
            return Vec::new();
        }
        let raw_key = lookup_key(roman_input);
        if raw_key.is_empty() {
            return Vec::new();
        }
        let Some(entries) = self.roman_preferences.get(&raw_key) else {
            return Vec::new();
        };
        if self.blocked.is_empty() {
            entries.clone()
        } else {
            entries
                .iter()
                .filter(|p| {
                    !self
                        .blocked
                        .contains_key(lookup_key(&p.target_word).as_ref())
                })
                .cloned()
                .collect()
        }
    }

    pub fn romanized_choice(&self, roman_input: &str) -> Option<RomanizedChoice> {
        if self.roman_preferences.is_empty() {
            return None;
        }
        let raw_key = lookup_key(roman_input);
        let entries = self.roman_preferences.get(&raw_key)?;
        let mut best: Option<&RomanizedPreference> = None;
        let mut best_evidence = 0i32;
        let mut next_evidence = 0i32;
        for pref in entries {
            let evidence = choice_evidence(pref);
            if evidence <= 0 {
                continue;
            }
            if !self.blocked.is_empty()
                && self
                    .blocked
                    .contains_key(lookup_key(&pref.target_word).as_ref())
            {
                continue;
            }
            let leads = match best {
                None => true,
                Some(b) => {
                    evidence > best_evidence
                        || (evidence == best_evidence
                            && pref.last_used_epoch_day > b.last_used_epoch_day)
                }
            };
            if leads {
                next_evidence = best_evidence;
                best = Some(pref);
                best_evidence = evidence;
            } else if evidence > next_evidence {
                next_evidence = evidence;
            }
        }
        let leader = best?;
        let lead = best_evidence - next_evidence;
        if lead <= 0 {
            return None;
        }
        let strength = if best_evidence >= CHOICE_CONFIRM_PICKS && lead >= CHOICE_CONFIRM_LEAD {
            1.0
        } else if lead >= 2 {
            2.0 / 3.0
        } else {
            1.0 / 3.0
        };
        Some(RomanizedChoice {
            target_word: leader.target_word.clone(),
            is_verbatim: leader.is_verbatim,
            evidence: best_evidence,
            lead,
            strength,
        })
    }

    pub fn apply_romanized_choice_scaled(
        &self,
        roman_input: &str,
        scores: &mut [(String, f64)],
        boost_scale: f64,
    ) {
        if scores.len() < 2 {
            return;
        }
        let Some(choice) = self.romanized_choice(roman_input) else {
            return;
        };
        if choice.is_verbatim {
            return;
        }
        let word_idx = if let Some(idx) = scores.iter().position(|(k, _)| k == &choice.target_word)
        {
            idx
        } else {
            let key = lookup_key(&choice.target_word);
            match scores
                .iter()
                .position(|(k, _)| lookup_key(k).as_ref() == key.as_ref())
            {
                Some(idx) => idx,
                None => return,
            }
        };
        let own = scores[word_idx].1;
        let mut top = f64::NEG_INFINITY;
        for (i, (other, score)) in scores.iter().enumerate() {
            if i != word_idx && other != &scores[word_idx].0 && *score > top {
                top = *score;
            }
        }
        if choice.evidence == 1 {
            if own >= top {
                let word = &scores[word_idx].0;
                let used_once = self
                    .word_usages
                    .get(lookup_key(word).as_ref())
                    .map_or(0, |u| u.count)
                    <= 1;
                let from_the_pick = ROMAN_PREF_SINGLE_ACCEPT_TIEBREAK
                    + if used_once {
                        self.word_usage_boost(word)
                    } else {
                        0.0
                    };
                if own - boost_scale * from_the_pick < top {
                    scores[word_idx].1 = top - CHOICE_SINGLE_PICK_GAP;
                }
            }
            return;
        }
        if choice.strength >= 1.0 {
            if own < top + CHOICE_LEAD_MARGIN {
                scores[word_idx].1 = top + CHOICE_LEAD_MARGIN;
            }
        } else if own < top {
            scores[word_idx].1 = own + choice.strength * (top - own);
        }
    }

    /// Exports complete overlay state as TSV (`UserLexiconOverlay.exportToTsv`).
    pub fn export_to_tsv(&self) -> String {
        let mut sb = String::new();
        sb.push_str(TSV_HEADER);
        sb.push('\n');

        let mut explicit: Vec<&PersonalWord> =
            self.words.values().filter(|w| w.is_explicit).collect();
        explicit.sort_by(|a, b| cmp_utf16(&a.word, &b.word));
        for w in explicit {
            sb.push_str(KIND_WORD);
            sb.push('\t');
            sb.push_str(&escape_tsv(&w.word));
            sb.push('\t');
            sb.push_str(&w.frequency.to_string());
            sb.push('\t');
            sb.push_str(&escape_tsv(&w.locale_tag));
            sb.push('\n');
        }

        let mut learned: Vec<&PersonalWord> =
            self.words.values().filter(|w| !w.is_explicit).collect();
        learned.sort_by(|a, b| cmp_utf16(&a.word, &b.word));
        for w in learned {
            sb.push_str(KIND_LEARNED);
            sb.push('\t');
            sb.push_str(&escape_tsv(&w.word));
            sb.push('\t');
            sb.push_str(&w.frequency.to_string());
            sb.push('\t');
            sb.push_str(&escape_tsv(&w.locale_tag));
            sb.push('\t');
            sb.push_str(&w.confirm_count.to_string());
            sb.push('\t');
            sb.push_str(&w.last_used_epoch_day.to_string());
            sb.push('\n');
        }

        let mut shortcuts: Vec<&Shortcut> = self.shortcuts.values().collect();
        shortcuts.sort_by(|a, b| cmp_utf16(&a.shortcut, &b.shortcut));
        for sc in shortcuts {
            sb.push_str(KIND_SHORTCUT);
            sb.push('\t');
            sb.push_str(&escape_tsv(&sc.shortcut));
            sb.push('\t');
            sb.push_str(&escape_tsv(&sc.expansion));
            sb.push('\n');
        }

        let mut blocked: Vec<&String> = self.blocked.values().collect();
        blocked.sort_by(|a, b| cmp_utf16(a, b));
        for b in blocked {
            sb.push_str(KIND_BLOCKED);
            sb.push('\t');
            sb.push_str(&escape_tsv(b));
            sb.push('\n');
        }

        let mut rejections: Vec<&Rejection> = self.rejections.values().collect();
        rejections.sort_by(|a, b| {
            cmp_utf16(&a.raw_typed, &b.raw_typed)
                .then_with(|| cmp_utf16(&a.rejected_text, &b.rejected_text))
        });
        for r in rejections {
            sb.push_str(KIND_REJECTION);
            sb.push('\t');
            sb.push_str(&escape_tsv(&r.raw_typed));
            sb.push('\t');
            sb.push_str(&escape_tsv(&r.rejected_text));
            sb.push('\t');
            sb.push_str(&r.count.to_string());
            sb.push('\n');
        }

        let mut bigrams: Vec<&UserBigram> = self.bigrams.values().collect();
        bigrams.sort_by(|a, b| {
            cmp_utf16(&a.previous_word, &b.previous_word)
                .then_with(|| cmp_utf16(&a.next_word, &b.next_word))
        });
        for b in bigrams {
            sb.push_str(KIND_BIGRAM);
            sb.push('\t');
            sb.push_str(&escape_tsv(&b.previous_word));
            sb.push('\t');
            sb.push_str(&escape_tsv(&b.next_word));
            sb.push('\t');
            sb.push_str(&b.count.to_string());
            sb.push('\n');
        }

        let mut usages: Vec<&UserWordUsage> = self.word_usages.values().collect();
        usages.sort_by(|a, b| {
            a.last_used_seq
                .cmp(&b.last_used_seq)
                .then_with(|| cmp_utf16(&a.word, &b.word))
        });
        for u in usages {
            sb.push_str(KIND_USAGE);
            sb.push('\t');
            sb.push_str(&escape_tsv(&u.word));
            sb.push('\t');
            sb.push_str(&u.count.to_string());
            sb.push('\t');
            sb.push_str(&u.last_used_seq.to_string());
            sb.push('\n');
        }

        let mut prefs: Vec<&RomanizedPreference> = self
            .roman_preferences
            .values()
            .flat_map(|v| v.iter())
            .collect();
        prefs.sort_by(|a, b| {
            cmp_utf16(&a.roman_key, &b.roman_key)
                .then_with(|| cmp_utf16(&a.target_word, &b.target_word))
        });
        for p in prefs {
            sb.push_str(KIND_ROMAN_PREF);
            sb.push('\t');
            sb.push_str(&escape_tsv(&p.roman_key));
            sb.push('\t');
            sb.push_str(&escape_tsv(&p.target_word));
            sb.push('\t');
            sb.push(if p.is_verbatim { '1' } else { '0' });
            sb.push('\t');
            sb.push_str(&p.accept_count.to_string());
            sb.push('\t');
            sb.push_str(&p.reject_count.to_string());
            sb.push('\t');
            sb.push_str(&p.last_used_epoch_day.to_string());
            sb.push('\n');
        }

        sb
    }

    /// Exports only persisted learned state (`UserLexiconOverlay.exportLearnedStateTsv`).
    pub fn export_learned_state_tsv(&self, include_usage_history: bool) -> String {
        let mut sb = String::new();
        sb.push_str(TSV_HEADER);
        sb.push('\n');

        let mut learned: Vec<&PersonalWord> =
            self.words.values().filter(|w| !w.is_explicit).collect();
        learned.sort_by(|a, b| cmp_utf16(&a.word, &b.word));
        for w in learned {
            if !SensitiveTokenFilter::is_learnable(&w.word) {
                continue;
            }
            sb.push_str(KIND_LEARNED);
            sb.push('\t');
            sb.push_str(&escape_tsv(&w.word));
            sb.push('\t');
            sb.push_str(&w.frequency.to_string());
            sb.push('\t');
            sb.push_str(&escape_tsv(&w.locale_tag));
            sb.push('\t');
            sb.push_str(&w.confirm_count.to_string());
            sb.push('\t');
            sb.push_str(&w.last_used_epoch_day.to_string());
            sb.push('\n');
        }

        let mut blocked: Vec<&String> = self.blocked.values().collect();
        blocked.sort_by(|a, b| cmp_utf16(a, b));
        for b in blocked {
            if !SensitiveTokenFilter::is_learnable(b) {
                continue;
            }
            sb.push_str(KIND_BLOCKED);
            sb.push('\t');
            sb.push_str(&escape_tsv(b));
            sb.push('\n');
        }

        let mut rejections: Vec<&Rejection> = self.rejections.values().collect();
        rejections.sort_by(|a, b| {
            cmp_utf16(&a.raw_typed, &b.raw_typed)
                .then_with(|| cmp_utf16(&a.rejected_text, &b.rejected_text))
        });
        for r in rejections {
            if !SensitiveTokenFilter::is_learnable(&r.raw_typed)
                || !SensitiveTokenFilter::is_learnable(&r.rejected_text)
            {
                continue;
            }
            sb.push_str(KIND_REJECTION);
            sb.push('\t');
            sb.push_str(&escape_tsv(&r.raw_typed));
            sb.push('\t');
            sb.push_str(&escape_tsv(&r.rejected_text));
            sb.push('\t');
            sb.push_str(&r.count.to_string());
            sb.push('\n');
        }

        if include_usage_history {
            let mut usages: Vec<&UserWordUsage> = self.word_usages.values().collect();
            usages.sort_by(|a, b| {
                a.last_used_seq
                    .cmp(&b.last_used_seq)
                    .then_with(|| cmp_utf16(&a.word, &b.word))
            });
            for u in usages {
                if !SensitiveTokenFilter::is_learnable(&u.word) {
                    continue;
                }
                sb.push_str(KIND_USAGE);
                sb.push('\t');
                sb.push_str(&escape_tsv(&u.word));
                sb.push('\t');
                sb.push_str(&u.count.to_string());
                sb.push('\t');
                sb.push_str(&u.last_used_seq.to_string());
                sb.push('\n');
            }
        }

        let mut prefs: Vec<&RomanizedPreference> = self
            .roman_preferences
            .values()
            .flat_map(|v| v.iter())
            .collect();
        prefs.sort_by(|a, b| {
            cmp_utf16(&a.roman_key, &b.roman_key)
                .then_with(|| cmp_utf16(&a.target_word, &b.target_word))
        });
        for p in prefs {
            if contains_devanagari(&p.roman_key)
                || !is_choice_input(&p.roman_key)
                || !is_choice_target(&p.target_word)
            {
                continue;
            }
            sb.push_str(KIND_ROMAN_PREF);
            sb.push('\t');
            sb.push_str(&escape_tsv(&p.roman_key));
            sb.push('\t');
            sb.push_str(&escape_tsv(&p.target_word));
            sb.push('\t');
            sb.push(if p.is_verbatim { '1' } else { '0' });
            sb.push('\t');
            sb.push_str(&p.accept_count.to_string());
            sb.push('\t');
            sb.push_str(&p.reject_count.to_string());
            sb.push('\t');
            sb.push_str(&p.last_used_epoch_day.to_string());
            sb.push('\n');
        }

        sb
    }
}

impl OverlayView for OverlaySnapshot {
    fn has_active_data(&self) -> bool {
        !self.words.is_empty()
            || !self.shortcuts.is_empty()
            || !self.blocked.is_empty()
            || !self.rejections.is_empty()
            || !self.bigrams.is_empty()
            || !self.word_usages.is_empty()
            || !self.roman_preferences.is_empty()
    }

    fn has_personal_words(&self) -> bool {
        !self.words.is_empty()
    }

    fn version(&self) -> u64 {
        self.version
    }

    fn vocabulary_version(&self) -> u64 {
        self.vocabulary_version
    }

    fn is_blocked(&self, word: &str) -> bool {
        if self.blocked.is_empty() {
            return false;
        }
        let key = lookup_key(word);
        !key.is_empty() && self.blocked.contains_key(&key)
    }

    fn is_personal_word(&self, word: &str) -> bool {
        if self.words.is_empty() {
            return false;
        }
        let key = lookup_key(word);
        !key.is_empty() && self.words.contains_key(&key)
    }

    fn personal_word(&self, word: &str) -> Option<PersonalWord> {
        self.personal_word_ref(word).map(Cow::into_owned)
    }

    fn personal_word_ref(&self, word: &str) -> Option<Cow<'_, PersonalWord>> {
        if self.words.is_empty() {
            return None;
        }
        let key = lookup_key(word);
        if key.is_empty() {
            return None;
        }
        self.words.get(&key).map(Cow::Borrowed)
    }

    fn expansion_for(&self, token: &str) -> Option<String> {
        self.expansion_for_ref(token).map(Cow::into_owned)
    }

    fn expansion_for_ref(&self, token: &str) -> Option<Cow<'_, str>> {
        if self.shortcuts.is_empty() {
            return None;
        }
        let key = lookup_key(token);
        if key.is_empty() {
            return None;
        }
        self.shortcuts
            .get(&key)
            .map(|s| Cow::Borrowed(s.expansion.as_str()))
    }

    fn personal_words_with_prefix(&self, prefix: &str, limit: usize) -> Vec<PersonalWord> {
        OverlaySnapshot::personal_words_with_prefix_locale(self, prefix, None, limit)
    }

    fn personal_words_with_prefix_locale(
        &self,
        prefix: &str,
        locale_tag: Option<&str>,
        limit: usize,
    ) -> Vec<PersonalWord> {
        OverlaySnapshot::personal_words_with_prefix_locale(self, prefix, locale_tag, limit)
    }

    fn personal_words_matching_roman(&self, lower_roman: &str) -> Vec<(PersonalWord, f64)> {
        if self.words.is_empty() {
            return Vec::new();
        }
        let query_keys = loose_keys(&kotlin_lowercase(lower_roman));
        if query_keys.is_empty() {
            return Vec::new();
        }
        let mut result = Vec::new();
        for (w, k) in self.roman_keys() {
            let min_q = if w.is_explicit {
                EXPLICIT_ROMAN_MATCH_MIN_QUALITY
            } else {
                LEARNED_ROMAN_MATCH_MIN_QUALITY
            };
            let mut q = 0.0f64;
            for qk in &query_keys {
                if k.len() > qk.len() && k.starts_with(qk.as_str()) {
                    let omitted_final_nasal = k.len() == qk.len() + 1
                        && k.as_bytes()[qk.len()] == b'n'
                        && (w.word.contains(CANDRABINDU) || w.word.contains(ANUSVARA));
                    if !omitted_final_nasal {
                        continue;
                    }
                }
                let min_len = qk.len().min(k.len());
                let max_len = qk.len().max(k.len());
                if max_len > 0 && (min_len as f64) / (max_len as f64) < min_q {
                    continue;
                }
                let sim = similarity(qk, k);
                if sim > q {
                    q = sim;
                }
            }
            if q >= min_q {
                result.push((w.clone(), q));
            }
        }
        result
    }

    fn personal_words_with_roman_prefix(
        &self,
        lower_roman: &str,
        limit: usize,
    ) -> Vec<PersonalWord> {
        if limit == 0 || self.words.is_empty() {
            return Vec::new();
        }
        let trimmed = kotlin_lowercase(kotlin_trim(lower_roman));
        if utf16_len(&trimmed) < MIN_ROMAN_PREFIX_LENGTH {
            return Vec::new();
        }
        let query_keys = loose_keys(&trimmed);
        if query_keys.is_empty() {
            return Vec::new();
        }
        let index = self.sorted_roman_index();
        if index.keys.is_empty() {
            return Vec::new();
        }

        let mut matched: OrderedMap<PersonalWord> = OrderedMap::new();
        for qk in &query_keys {
            if qk.len() < MIN_ROMAN_PREFIX_LENGTH {
                continue;
            }
            let mut i = lower_bound_utf16(&index.keys, qk);
            while i < index.keys.len() && index.keys[i].starts_with(qk.as_str()) {
                if index.keys[i].len() > qk.len() {
                    let w = &index.words[i];
                    let wk = lookup_key(&w.word);
                    if !self.blocked.contains_key(&wk) && !matched.contains_key(&wk) {
                        matched.insert(wk.into_owned(), w.clone());
                    }
                }
                i += 1;
            }
        }
        if matched.is_empty() {
            return Vec::new();
        }
        let mut result: Vec<PersonalWord> = matched.values().cloned().collect();
        result.sort_by(|a, b| {
            if a.is_explicit != b.is_explicit {
                return if a.is_explicit {
                    Ordering::Less
                } else {
                    Ordering::Greater
                };
            }
            let f_cmp = b.frequency.cmp(&a.frequency);
            if f_cmp != Ordering::Equal {
                f_cmp
            } else {
                cmp_utf16(&a.word, &b.word)
            }
        });
        if result.len() > limit {
            result.truncate(limit);
        }
        result
    }

    fn word_usage_boost(&self, word: &str) -> f64 {
        if self.word_usages.is_empty() {
            return 0.0;
        }
        let key = lookup_key(word);
        if key.is_empty() {
            return 0.0;
        }
        let Some(usage) = self.word_usages.get(&key) else {
            return 0.0;
        };
        if !self.blocked.is_empty() && self.blocked.contains_key(&key) {
            return 0.0;
        }
        if usage.count == 0 {
            return 0.0;
        }
        let freq_part = USAGE_FREQ_WEIGHT
            * ((1.0 + f64::from(usage.count)).ln() / 33.0f64.ln()).clamp(0.0, 1.0);
        let age = (self.usage_seq - usage.last_used_seq).max(0) as f64;
        let recency_part = USAGE_RECENCY_WEIGHT / (1.0 + age / 24.0);
        (freq_part + recency_part).clamp(0.0, MAX_WORD_USAGE_BOOST)
    }

    fn user_bigram_weight(&self, previous: &str, next: &str) -> u16 {
        if self.bigrams.is_empty() {
            return 0;
        }
        let prev_key = lookup_key(previous);
        if prev_key.is_empty() {
            return 0;
        }
        let Some(by_next) = self.bigrams_by_prev_and_next().get(prev_key.as_ref()) else {
            return 0;
        };
        let next_key = lookup_key(next);
        if next_key.is_empty() {
            return 0;
        }
        if !self.blocked.is_empty() && self.blocked.contains_key(&next_key) {
            return 0;
        }
        let Some(entry) = by_next.get(next_key.as_ref()) else {
            return 0;
        };
        count_to_bigram_weight(entry.count)
    }

    fn user_next_words(&self, previous: &str, limit: usize) -> Vec<(String, u16)> {
        if limit == 0 || self.bigrams.is_empty() {
            return Vec::new();
        }
        let prev_key = lookup_key(previous);
        if prev_key.is_empty() {
            return Vec::new();
        }
        let Some(entries) = self.bigrams_by_previous().get(prev_key.as_ref()) else {
            return Vec::new();
        };
        let mut out: Vec<(String, u16)> = entries
            .iter()
            .filter(|b| {
                self.blocked.is_empty()
                    || !self.blocked.contains_key(lookup_key(&b.next_word).as_ref())
            })
            .map(|b| (b.next_word.clone(), count_to_bigram_weight(b.count)))
            .collect();
        out.sort_by(|a, b| {
            let w_cmp = b.1.cmp(&a.1);
            if w_cmp != Ordering::Equal {
                w_cmp
            } else {
                cmp_utf16(&a.0, &b.0)
            }
        });
        if out.len() > limit {
            out.truncate(limit);
        }
        out
    }

    fn romanized_preference_boost(&self, lower_roman: &str, target: &str) -> f64 {
        if self.roman_preferences.is_empty() {
            return 0.0;
        }
        let raw_key = lookup_key(lower_roman);
        if raw_key.is_empty() {
            return 0.0;
        }
        let Some(entries) = self.roman_preferences.get(&raw_key) else {
            return 0.0;
        };
        let cand_key = lookup_key(target);
        if cand_key.is_empty() || (!self.blocked.is_empty() && self.blocked.contains_key(&cand_key))
        {
            return 0.0;
        }
        let Some(pref) = entries
            .iter()
            .find(|p| lookup_key(&p.target_word).as_ref() == cand_key.as_ref())
        else {
            return 0.0;
        };
        let net = pref_net_accepts(pref);
        if net <= 0 {
            return 0.0;
        }
        if pref_is_active(pref) {
            MAX_ROMAN_PREF_BOOST
                .min(ROMAN_PREF_BASE_BOOST + ROMAN_PREF_LOG_SCALE * (1.0 + f64::from(net)).ln())
        } else if pref.accept_count == 1 {
            ROMAN_PREF_SINGLE_ACCEPT_TIEBREAK
        } else {
            0.0
        }
    }

    fn active_romanized_preferences(&self, lower_roman: &str) -> Vec<RomanizedPreference> {
        let entries = self.romanized_preferences(lower_roman);
        if entries.is_empty() {
            return Vec::new();
        }
        let mut active: Vec<RomanizedPreference> =
            entries.into_iter().filter(pref_is_active).collect();
        active.sort_by(|a, b| {
            let n_cmp = pref_net_accepts(b).cmp(&pref_net_accepts(a));
            if n_cmp != Ordering::Equal {
                return n_cmp;
            }
            let d_cmp = b.last_used_epoch_day.cmp(&a.last_used_epoch_day);
            if d_cmp != Ordering::Equal {
                d_cmp
            } else {
                cmp_utf16(&a.target_word, &b.target_word)
            }
        });
        active
    }

    fn prefers_verbatim_roman(&self, lower_roman: &str) -> bool {
        let active = self.active_romanized_preferences(lower_roman);
        if active.is_empty() {
            return false;
        }
        let Some(best_verbatim) = active.iter().find(|p| p.is_verbatim) else {
            return false;
        };
        let Some(best_nepali) = active.iter().find(|p| !p.is_verbatim) else {
            return true;
        };
        let v_net = pref_net_accepts(best_verbatim);
        let n_net = pref_net_accepts(best_nepali);
        v_net > n_net
            || (v_net == n_net
                && best_verbatim.last_used_epoch_day >= best_nepali.last_used_epoch_day)
    }

    fn prefers_nepali_roman(&self, lower_roman: &str) -> bool {
        let active = self.active_romanized_preferences(lower_roman);
        if active.is_empty() {
            return false;
        }
        let Some(best_nepali) = active.iter().find(|p| !p.is_verbatim) else {
            return false;
        };
        let Some(best_verbatim) = active.iter().find(|p| p.is_verbatim) else {
            return true;
        };
        let n_net = pref_net_accepts(best_nepali);
        let v_net = pref_net_accepts(best_verbatim);
        n_net > v_net
            || (n_net == v_net
                && best_nepali.last_used_epoch_day > best_verbatim.last_used_epoch_day)
    }

    fn apply_romanized_choice(&self, lower_roman: &str, scores: &mut [(String, f64)]) {
        OverlaySnapshot::apply_romanized_choice_scaled(self, lower_roman, scores, 1.0);
    }

    fn apply_romanized_choice_scaled(
        &self,
        lower_roman: &str,
        scores: &mut [(String, f64)],
        boost_scale: f64,
    ) {
        OverlaySnapshot::apply_romanized_choice_scaled(self, lower_roman, scores, boost_scale);
    }

    fn rejection_count(&self, raw_typed: &str, target: &str) -> u32 {
        if self.rejections.is_empty() {
            return 0;
        }
        let raw_key = lookup_key(raw_typed);
        let Some(by_rejected) = self.rejections_by_raw().get(raw_key.as_ref()) else {
            return 0;
        };
        let target_key = lookup_key(target);
        by_rejected.get(target_key.as_ref()).map_or(0, |r| r.count)
    }

    fn is_correction_suppressed(&self, raw_typed: &str, target: &str) -> bool {
        self.rejection_count(raw_typed, target) >= REJECTION_SUPPRESS_THRESHOLD
    }

    fn all_personal_words(&self) -> Vec<PersonalWord> {
        self.words.values().cloned().collect()
    }

    fn visit_personal_words(&self, visit: &mut dyn FnMut(&PersonalWord)) {
        for word in self.words.values() {
            visit(word);
        }
    }

    fn all_shortcuts(&self) -> Vec<(String, String)> {
        self.shortcuts
            .values()
            .map(|s| (s.shortcut.clone(), s.expansion.clone()))
            .collect()
    }
}

// -----------------------------------------------------------------------------
// UserLexiconOverlay (copy-on-write owner implementing OverlayStore)
// -----------------------------------------------------------------------------

struct OverlayWriteState {
    snapshot: Arc<OverlaySnapshot>,
    synced_manual_words: HashMap<String, String>,
    synced_manual_shortcuts: HashMap<String, String>,
}

/// Thread-safe owner of copy-on-write [`OverlaySnapshot`]s (`UserLexiconOverlay.kt`).
pub struct UserLexiconOverlay {
    state: RwLock<OverlayWriteState>,
}

impl Default for UserLexiconOverlay {
    fn default() -> Self {
        Self::new()
    }
}

impl std::fmt::Debug for UserLexiconOverlay {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let snap = self.snapshot();
        f.debug_struct("UserLexiconOverlay")
            .field("snapshot", &snap)
            .finish()
    }
}

impl UserLexiconOverlay {
    pub fn new() -> Self {
        Self {
            state: RwLock::new(OverlayWriteState {
                snapshot: Arc::new(OverlaySnapshot::empty()),
                synced_manual_words: HashMap::new(),
                synced_manual_shortcuts: HashMap::new(),
            }),
        }
    }

    pub fn from_snapshot(snapshot: OverlaySnapshot) -> Self {
        Self {
            state: RwLock::new(OverlayWriteState {
                snapshot: Arc::new(snapshot),
                synced_manual_words: HashMap::new(),
                synced_manual_shortcuts: HashMap::new(),
            }),
        }
    }

    /// Returns an immutable [`Arc<OverlaySnapshot>`] for lock-free reads.
    pub fn snapshot(&self) -> Arc<OverlaySnapshot> {
        let guard = self.state.read().unwrap_or_else(|e| e.into_inner());
        Arc::clone(&guard.snapshot)
    }

    fn update_snapshot<R>(
        &self,
        f: impl FnOnce(&Arc<OverlaySnapshot>) -> (Option<OverlaySnapshot>, R),
    ) -> R {
        let mut guard = self.state.write().unwrap_or_else(|e| e.into_inner());
        let (next, out) = f(&guard.snapshot);
        if let Some(snap) = next {
            guard.snapshot = Arc::new(snap);
        }
        out
    }

    // ---------------------------------------------------------------- personal words

    pub fn add_word(&self, word: &str, frequency: u16, locale_tag: Option<&str>) -> bool {
        let display = canonical(word);
        if display.is_empty() {
            return false;
        }
        let key = lookup_key(&display);
        if key.is_empty() {
            return false;
        }
        let tag = locale_tag
            .map(str::to_owned)
            .unwrap_or_else(|| default_locale_for(&display).to_owned());
        let freq = frequency.clamp(1, 1000);
        let key_owned = key.into_owned();
        let display_owned = display.into_owned();
        self.update_snapshot(|s| {
            let mut next_words = (*s.words).clone();
            next_words.insert(
                key_owned.clone(),
                PersonalWord {
                    word: display_owned,
                    frequency: freq,
                    locale_tag: tag,
                    is_explicit: true,
                    confirm_count: 1,
                    last_used_epoch_day: 0,
                },
            );
            let next_blocked = if s.blocked.contains_key(&key_owned) {
                let mut m = (*s.blocked).clone();
                m.remove(&key_owned);
                Some(Arc::new(m))
            } else {
                None
            };
            let next_staging = if s.staging.contains_key(&key_owned) {
                let mut m = (*s.staging).clone();
                m.remove(&key_owned);
                Some(Arc::new(m))
            } else {
                None
            };
            let snap = s.derive(
                Some(Arc::new(next_words)),
                None,
                next_blocked,
                None,
                None,
                None,
                None,
                None,
                next_staging,
            );
            (Some(snap), true)
        })
    }

    pub fn add_learned_word(
        &self,
        word: &str,
        frequency: u16,
        locale_tag: Option<&str>,
        confirm_count: u32,
        last_used_epoch_day: i64,
        is_private_session: bool,
    ) -> bool {
        if is_private_session {
            return false;
        }
        let display = canonical(word);
        if display.is_empty() || !SensitiveTokenFilter::is_learnable(&display) {
            return false;
        }
        let key = lookup_key(&display);
        if key.is_empty() {
            return false;
        }
        let safe_day = last_used_epoch_day.max(0);
        let raw_tag = locale_tag.unwrap_or_else(|| default_locale_for(&display));
        let bucket = normalize_lang_bucket(raw_tag, &display).to_owned();
        let key_owned = key.into_owned();
        let display_owned = display.into_owned();
        self.update_snapshot(|s| {
            if s.blocked.contains_key(&key_owned) {
                return (None, false);
            }
            let existing = s.words.get(&key_owned);
            if let Some(ex) = existing {
                if ex.is_explicit {
                    return (None, false);
                }
            }
            let entry = PersonalWord {
                word: display_owned,
                frequency: frequency.clamp(1, 1000),
                locale_tag: bucket,
                is_explicit: false,
                confirm_count: confirm_count.clamp(1, MAX_CONFIRM_COUNT),
                last_used_epoch_day: existing.map_or(0, |e| e.last_used_epoch_day).max(safe_day),
            };
            let mut merged = (*s.words).clone();
            merged.insert(key_owned.clone(), entry);
            let bounded = enforce_learned_word_caps(
                merged,
                safe_day,
                MAX_LEARNED_NEPALI_WORDS,
                MAX_LEARNED_ENGLISH_WORDS,
                Some(&key_owned),
            );
            let next_staging = if s.staging.contains_key(&key_owned) {
                let mut m = (*s.staging).clone();
                m.remove(&key_owned);
                Some(Arc::new(m))
            } else {
                None
            };
            let snap = s.derive(
                Some(Arc::new(bounded)),
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                next_staging,
            );
            (Some(snap), true)
        })
    }

    pub fn remove_word(&self, word: &str) -> bool {
        let key = lookup_key(word);
        if key.is_empty() {
            return false;
        }
        let key_owned = key.into_owned();
        self.update_snapshot(|s| {
            if !s.words.contains_key(&key_owned) {
                return (None, false);
            }
            let mut next_words = (*s.words).clone();
            next_words.remove(&key_owned);
            let mut removed_set = HashSet::with_capacity(1);
            removed_set.insert(key_owned);
            let next_prefs = remove_blocked_from_preferences(&s.roman_preferences, &removed_set);
            let snap = s.derive(
                Some(Arc::new(next_words)),
                None,
                None,
                None,
                None,
                None,
                None,
                next_prefs.map(Arc::new),
                None,
            );
            (Some(snap), true)
        })
    }

    // ---------------------------------------------------------------- learned-word staging

    pub fn record_confirmed_word(
        &self,
        word: &str,
        is_explicit_tap: bool,
        known_in_static_lexicon: bool,
        epoch_day: i64,
        is_private_session: bool,
        locale_tag: Option<&str>,
    ) -> bool {
        if is_private_session {
            return false;
        }
        let display = canonical(word);
        if display.is_empty() {
            return false;
        }
        let key = lookup_key(&display);
        if key.is_empty() {
            return false;
        }
        let safe_day = epoch_day.max(0);
        let raw_tag = locale_tag.unwrap_or_else(|| default_locale_for(&display));
        let bucket = normalize_lang_bucket(raw_tag, &display).to_owned();
        let key_owned = key.into_owned();
        let display_owned = display.into_owned();

        self.update_snapshot(|s| {
            if s.blocked.contains_key(&key_owned) {
                return (None, false);
            }
            let existing = s.words.get(&key_owned);

            if known_in_static_lexicon || existing.is_some_and(|e| e.is_explicit) {
                let (updated_usages, next_seq) =
                    append_word_usage(&s.word_usages, s.usage_seq, &key_owned, &display_owned);
                let snap = s.derive(
                    None,
                    None,
                    None,
                    None,
                    None,
                    Some(Arc::new(updated_usages)),
                    Some(next_seq),
                    None,
                    None,
                );
                return (Some(snap), false);
            }

            if let Some(ex) = existing {
                let updated_entry = PersonalWord {
                    word: ex.word.clone(),
                    frequency: ex
                        .frequency
                        .saturating_add(LEARNED_FREQUENCY_STEP)
                        .min(MAX_LEARNED_FREQUENCY),
                    locale_tag: ex.locale_tag.clone(),
                    is_explicit: false,
                    confirm_count: ex.confirm_count.saturating_add(1).min(MAX_CONFIRM_COUNT),
                    last_used_epoch_day: ex.last_used_epoch_day.max(safe_day),
                };
                let mut next_words = (*s.words).clone();
                next_words.insert(key_owned.clone(), updated_entry);
                let (updated_usages, next_seq) =
                    append_word_usage(&s.word_usages, s.usage_seq, &key_owned, &ex.word);
                let snap = s.derive(
                    Some(Arc::new(next_words)),
                    None,
                    None,
                    None,
                    None,
                    Some(Arc::new(updated_usages)),
                    Some(next_seq),
                    None,
                    None,
                );
                return (Some(snap), false);
            }

            if !SensitiveTokenFilter::is_learnable(&display_owned) {
                return (None, false);
            }

            let prev_stage = s.staging.get(&key_owned);
            let new_commits = prev_stage.map_or(0, |st| st.commit_count) + 1;
            let new_taps =
                prev_stage.map_or(0, |st| st.explicit_tap_count) + u32::from(is_explicit_tap);
            let should_promote = new_commits >= LEARNED_COMMIT_THRESHOLD
                || new_taps >= LEARNED_EXPLICIT_TAP_THRESHOLD;

            if should_promote {
                let learned_entry = PersonalWord {
                    word: display_owned.clone(),
                    frequency: DEFAULT_LEARNED_FREQUENCY,
                    locale_tag: bucket,
                    is_explicit: false,
                    confirm_count: new_commits.clamp(1, MAX_CONFIRM_COUNT),
                    last_used_epoch_day: safe_day,
                };
                let mut merged_words = (*s.words).clone();
                merged_words.insert(key_owned.clone(), learned_entry);
                let bounded_words = enforce_learned_word_caps(
                    merged_words,
                    safe_day,
                    MAX_LEARNED_NEPALI_WORDS,
                    MAX_LEARNED_ENGLISH_WORDS,
                    Some(&key_owned),
                );
                let (updated_usages, next_seq) =
                    append_word_usage(&s.word_usages, s.usage_seq, &key_owned, &display_owned);
                let next_staging = if s.staging.contains_key(&key_owned) {
                    let mut m = (*s.staging).clone();
                    m.remove(&key_owned);
                    Some(Arc::new(m))
                } else {
                    None
                };
                let snap = s.derive(
                    Some(Arc::new(bounded_words)),
                    None,
                    None,
                    None,
                    None,
                    Some(Arc::new(updated_usages)),
                    Some(next_seq),
                    None,
                    next_staging,
                );
                (Some(snap), true)
            } else {
                let mut updated_staging = (*s.staging).clone();
                updated_staging.insert(
                    key_owned,
                    StagedWord {
                        word: display_owned,
                        locale_tag: bucket,
                        commit_count: new_commits,
                        explicit_tap_count: new_taps,
                        last_used_epoch_day: prev_stage
                            .map_or(0, |st| st.last_used_epoch_day)
                            .max(safe_day),
                    },
                );
                updated_staging.truncate_front_to(MAX_STAGING_WORDS);
                let snap = s.derive(
                    None,
                    None,
                    None,
                    None,
                    None,
                    None,
                    None,
                    None,
                    Some(Arc::new(updated_staging)),
                );
                (Some(snap), false)
            }
        })
    }

    pub fn rollback_word_confirmation(
        &self,
        word: &str,
        was_explicit_tap: bool,
        is_private_session: bool,
    ) -> bool {
        if is_private_session {
            return false;
        }
        let key = lookup_key(word);
        if key.is_empty() {
            return false;
        }
        let key_owned = key.into_owned();
        self.update_snapshot(|s| {
            let mut rolled_back = false;
            let mut next_words: Option<Arc<OrderedMap<PersonalWord>>> = None;
            let mut next_staging: Option<Arc<OrderedMap<StagedWord>>> = None;
            let mut next_usages: Option<Arc<OrderedMap<UserWordUsage>>> = None;

            if let Some(staged) = s.staging.get(&key_owned) {
                let new_commits = staged.commit_count.saturating_sub(1);
                let new_taps = staged
                    .explicit_tap_count
                    .saturating_sub(u32::from(was_explicit_tap));
                let mut updated = (*s.staging).clone();
                if new_commits == 0 {
                    updated.remove(&key_owned);
                } else {
                    updated.insert(
                        key_owned.clone(),
                        StagedWord {
                            word: staged.word.clone(),
                            locale_tag: staged.locale_tag.clone(),
                            commit_count: new_commits,
                            explicit_tap_count: new_taps,
                            last_used_epoch_day: staged.last_used_epoch_day,
                        },
                    );
                }
                next_staging = Some(Arc::new(updated));
                rolled_back = true;
            } else if let Some(learned) = s.words.get(&key_owned) {
                if !learned.is_explicit {
                    let new_confirms = learned.confirm_count.saturating_sub(1);
                    let threshold = if was_explicit_tap {
                        LEARNED_EXPLICIT_TAP_THRESHOLD
                    } else {
                        LEARNED_COMMIT_THRESHOLD
                    };
                    let mut updated_words = (*s.words).clone();
                    if new_confirms == 0 {
                        updated_words.remove(&key_owned);
                    } else if new_confirms < threshold {
                        updated_words.remove(&key_owned);
                        let mut updated_staging = (*s.staging).clone();
                        let staged_taps = if was_explicit_tap {
                            new_confirms.min(LEARNED_EXPLICIT_TAP_THRESHOLD - 1)
                        } else {
                            0
                        };
                        updated_staging.insert(
                            key_owned.clone(),
                            StagedWord {
                                word: learned.word.clone(),
                                locale_tag: normalize_lang_bucket(
                                    &learned.locale_tag,
                                    &learned.word,
                                )
                                .to_owned(),
                                commit_count: new_confirms,
                                explicit_tap_count: staged_taps,
                                last_used_epoch_day: learned.last_used_epoch_day,
                            },
                        );
                        updated_staging.truncate_front_to(MAX_STAGING_WORDS);
                        next_staging = Some(Arc::new(updated_staging));
                    } else {
                        let reduced_freq = learned
                            .frequency
                            .saturating_sub(LEARNED_FREQUENCY_STEP)
                            .max(DEFAULT_LEARNED_FREQUENCY);
                        let mut updated = learned.clone();
                        updated.confirm_count = new_confirms;
                        updated.frequency = reduced_freq;
                        updated_words.insert(key_owned.clone(), updated);
                    }
                    next_words = Some(Arc::new(updated_words));
                    rolled_back = true;
                }
            }

            if let Some(usage) = s.word_usages.get(&key_owned) {
                let new_count = usage.count.saturating_sub(1);
                let mut updated = (*s.word_usages).clone();
                if new_count == 0 {
                    updated.remove(&key_owned);
                } else {
                    let mut u = usage.clone();
                    u.count = new_count;
                    updated.insert(key_owned.clone(), u);
                }
                next_usages = Some(Arc::new(updated));
                rolled_back = true;
            }

            if !rolled_back {
                (None, false)
            } else {
                let snap = s.derive(
                    next_words,
                    None,
                    None,
                    None,
                    None,
                    next_usages,
                    None,
                    None,
                    next_staging,
                );
                (Some(snap), true)
            }
        })
    }

    // ---------------------------------------------------------------- Romanized preferences

    pub fn record_romanized_preference(
        &self,
        roman_input: &str,
        target_word: &str,
        is_verbatim: bool,
        epoch_day: i64,
        is_private_session: bool,
    ) -> bool {
        if is_private_session {
            return false;
        }
        let folded_input = PersonalizationNormalizer::roman_input_key(roman_input);
        if contains_devanagari(&folded_input)
            || !is_choice_input(&folded_input)
            || !is_choice_target(target_word)
        {
            return false;
        }
        let raw_key = lookup_key(&folded_input);
        let display_target = canonical(target_word);
        let target_key = lookup_key(&display_target);
        if raw_key.is_empty() || display_target.is_empty() || target_key.is_empty() {
            return false;
        }
        let safe_day = epoch_day.max(0);
        let raw_key_owned = raw_key.into_owned();
        let target_key_owned = target_key.into_owned();
        let display_target_owned = display_target.into_owned();
        let undo_key = rejection_key(&folded_input, &display_target_owned);

        self.update_snapshot(|s| {
            if s.blocked.contains_key(&target_key_owned) {
                return (None, false);
            }
            let existing_list = s
                .roman_preferences
                .get(&raw_key_owned)
                .map(Vec::as_slice)
                .unwrap_or(&[]);
            let mut updated_list = Vec::with_capacity(existing_list.len() + 1);
            let mut found = false;
            let picked_before = existing_list
                .iter()
                .find(|p| lookup_key(&p.target_word).as_ref() == target_key_owned.as_str());
            let competes = picked_before.is_some_and(|p| pref_net_accepts(p) >= 1);

            for pref in existing_list {
                if lookup_key(&pref.target_word).as_ref() == target_key_owned.as_str() {
                    updated_list.push(RomanizedPreference {
                        roman_key: pref.roman_key.clone(),
                        target_word: display_target_owned.clone(),
                        is_verbatim,
                        accept_count: pref
                            .accept_count
                            .saturating_add(1)
                            .min(MAX_ROMAN_PREF_COUNT),
                        reject_count: pref.reject_count,
                        last_used_epoch_day: pref.last_used_epoch_day.max(safe_day),
                    });
                    found = true;
                } else if competes && pref_net_accepts(pref) >= 1 {
                    let remaining = choice_evidence(pref) - 1;
                    if remaining >= 1 {
                        updated_list.push(RomanizedPreference {
                            roman_key: pref.roman_key.clone(),
                            target_word: pref.target_word.clone(),
                            is_verbatim: pref.is_verbatim,
                            accept_count: remaining as u32,
                            reject_count: 0,
                            last_used_epoch_day: pref.last_used_epoch_day,
                        });
                    }
                } else {
                    updated_list.push(pref.clone());
                }
            }
            if !found {
                updated_list.push(RomanizedPreference {
                    roman_key: raw_key_owned.clone(),
                    target_word: display_target_owned.clone(),
                    is_verbatim,
                    accept_count: 1,
                    reject_count: 0,
                    last_used_epoch_day: safe_day,
                });
            }

            while updated_list.len() > MAX_ROMAN_PREFS_PER_INPUT {
                let Some(victim_idx) =
                    lowest_scoring_pref_index(&updated_list, safe_day, Some(&target_key_owned))
                else {
                    break;
                };
                updated_list.remove(victim_idx);
            }

            let mut next_map = (*s.roman_preferences).clone();
            next_map.insert(raw_key_owned.clone(), updated_list);
            let bounded = enforce_roman_pref_cap(
                next_map,
                safe_day,
                MAX_ROMAN_PREFERENCES,
                Some(&raw_key_owned),
                Some(&target_key_owned),
            );
            let next_rejections = if s.rejections.contains_key(&undo_key) {
                let mut m = (*s.rejections).clone();
                m.remove(&undo_key);
                Some(Arc::new(m))
            } else {
                None
            };
            let snap = s.derive(
                None,
                None,
                None,
                next_rejections,
                None,
                None,
                None,
                Some(Arc::new(bounded)),
                None,
            );
            (Some(snap), true)
        })
    }

    pub fn refresh_romanized_preference_recency(
        &self,
        roman_input: &str,
        target_word: &str,
        epoch_day: i64,
        is_private_session: bool,
    ) -> bool {
        if is_private_session {
            return false;
        }
        let raw_key = lookup_key(roman_input);
        let target_key = lookup_key(target_word);
        if raw_key.is_empty() || target_key.is_empty() {
            return false;
        }
        let safe_day = epoch_day.max(0);
        let raw_key_owned = raw_key.into_owned();
        let target_key_owned = target_key.into_owned();
        self.update_snapshot(|s| {
            let Some(existing_list) = s.roman_preferences.get(&raw_key_owned) else {
                return (None, false);
            };
            let Some(idx) = existing_list
                .iter()
                .position(|p| lookup_key(&p.target_word).as_ref() == target_key_owned.as_str())
            else {
                return (None, false);
            };
            let entry = &existing_list[idx];
            if !pref_is_active(entry) || safe_day <= entry.last_used_epoch_day {
                return (None, false);
            }
            let mut updated_list = existing_list.clone();
            updated_list[idx].last_used_epoch_day = safe_day;
            let mut next_map = (*s.roman_preferences).clone();
            next_map.insert(raw_key_owned, updated_list);
            let snap = s.derive(
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                Some(Arc::new(next_map)),
                None,
            );
            (Some(snap), true)
        })
    }

    pub fn record_romanized_preference_rejection(
        &self,
        roman_input: &str,
        rejected_target: &str,
        epoch_day: i64,
        is_private_session: bool,
    ) -> bool {
        if is_private_session {
            return false;
        }
        let raw_key = lookup_key(roman_input);
        let target_key = lookup_key(rejected_target);
        if raw_key.is_empty() || target_key.is_empty() {
            return false;
        }
        let safe_day = epoch_day.max(0);
        let raw_key_owned = raw_key.into_owned();
        let target_key_owned = target_key.into_owned();
        self.update_snapshot(|s| {
            let Some(existing_list) = s.roman_preferences.get(&raw_key_owned) else {
                return (None, false);
            };
            let Some(idx) = existing_list
                .iter()
                .position(|p| lookup_key(&p.target_word).as_ref() == target_key_owned.as_str())
            else {
                return (None, false);
            };
            let mut updated_list = existing_list.clone();
            let old = &mut updated_list[idx];
            old.reject_count = old.reject_count.saturating_add(1).min(MAX_REJECTION_COUNT);
            old.last_used_epoch_day = old.last_used_epoch_day.max(safe_day);
            let mut next_map = (*s.roman_preferences).clone();
            next_map.insert(raw_key_owned, updated_list);
            let snap = s.derive(
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                Some(Arc::new(next_map)),
                None,
            );
            (Some(snap), true)
        })
    }

    // ---------------------------------------------------------------- decay and eviction

    pub fn apply_decay(&self, now_epoch_day: i64) -> bool {
        self.update_snapshot(|s| match decay_snapshot(s, now_epoch_day) {
            Some(decayed) => (Some(decayed), true),
            None => (None, false),
        })
    }

    pub fn evict_learned_over_cap(
        &self,
        now_epoch_day: i64,
        max_learned_nepali: usize,
        max_learned_english: usize,
        max_roman_preferences: usize,
    ) -> bool {
        self.update_snapshot(|s| {
            match evict_over_cap(
                s,
                now_epoch_day,
                max_learned_nepali,
                max_learned_english,
                max_roman_preferences,
            ) {
                Some(evicted) => (Some(evicted), true),
                None => (None, false),
            }
        })
    }

    // ---------------------------------------------------------------- shortcuts

    pub fn add_shortcut(&self, shortcut: &str, expansion: &str) -> bool {
        let trigger = canonical(shortcut);
        if trigger.is_empty() || expansion.is_empty() {
            return false;
        }
        let key = lookup_key(&trigger);
        if key.is_empty() {
            return false;
        }
        let key_owned = key.into_owned();
        let trigger_owned = trigger.into_owned();
        let exp_owned = expansion.to_owned();
        self.update_snapshot(|s| {
            let mut next_shortcuts = (*s.shortcuts).clone();
            next_shortcuts.insert(
                key_owned,
                Shortcut {
                    shortcut: trigger_owned,
                    expansion: exp_owned,
                },
            );
            let snap = s.derive(
                None,
                Some(Arc::new(next_shortcuts)),
                None,
                None,
                None,
                None,
                None,
                None,
                None,
            );
            (Some(snap), true)
        })
    }

    pub fn remove_shortcut(&self, shortcut: &str) -> bool {
        let key = lookup_key(shortcut);
        if key.is_empty() {
            return false;
        }
        let key_owned = key.into_owned();
        self.update_snapshot(|s| {
            if !s.shortcuts.contains_key(&key_owned) {
                return (None, false);
            }
            let mut next_shortcuts = (*s.shortcuts).clone();
            next_shortcuts.remove(&key_owned);
            let snap = s.derive(
                None,
                Some(Arc::new(next_shortcuts)),
                None,
                None,
                None,
                None,
                None,
                None,
                None,
            );
            (Some(snap), true)
        })
    }

    // ---------------------------------------------------------------- blocked words

    pub fn block_word(&self, word: &str) -> bool {
        let display = canonical(word);
        if display.is_empty() {
            return false;
        }
        let key = lookup_key(&display);
        if key.is_empty() {
            return false;
        }
        let key_owned = key.into_owned();
        let display_owned = display.into_owned();
        self.update_snapshot(|s| {
            let mut next_blocked = (*s.blocked).clone();
            next_blocked.insert(key_owned.clone(), display_owned);
            let next_words = if s.words.contains_key(&key_owned) {
                let mut m = (*s.words).clone();
                m.remove(&key_owned);
                Some(Arc::new(m))
            } else {
                None
            };
            let next_usages = if s.word_usages.contains_key(&key_owned) {
                let mut m = (*s.word_usages).clone();
                m.remove(&key_owned);
                Some(Arc::new(m))
            } else {
                None
            };
            let next_staging = if s.staging.contains_key(&key_owned) {
                let mut m = (*s.staging).clone();
                m.remove(&key_owned);
                Some(Arc::new(m))
            } else {
                None
            };
            let mut blocked_set = HashSet::with_capacity(1);
            blocked_set.insert(key_owned);
            let next_prefs =
                remove_blocked_from_preferences(&s.roman_preferences, &blocked_set).map(Arc::new);
            let snap = s.derive(
                next_words,
                None,
                Some(Arc::new(next_blocked)),
                None,
                None,
                next_usages,
                None,
                next_prefs,
                next_staging,
            );
            (Some(snap), true)
        })
    }

    pub fn unblock_word(&self, word: &str) -> bool {
        let key = lookup_key(word);
        if key.is_empty() {
            return false;
        }
        let key_owned = key.into_owned();
        self.update_snapshot(|s| {
            if !s.blocked.contains_key(&key_owned) {
                return (None, false);
            }
            let mut next_blocked = (*s.blocked).clone();
            next_blocked.remove(&key_owned);
            let snap = s.derive(
                None,
                None,
                Some(Arc::new(next_blocked)),
                None,
                None,
                None,
                None,
                None,
                None,
            );
            (Some(snap), true)
        })
    }

    // ---------------------------------------------------------------- rejection learning

    pub fn record_rejection(
        &self,
        raw_typed: &str,
        rejected_text: &str,
        is_private_session: bool,
    ) -> bool {
        if is_private_session {
            return false;
        }
        let raw = canonical(raw_typed);
        let rejected = canonical(rejected_text);
        if raw.is_empty() || rejected.is_empty() || lookup_key(&raw) == lookup_key(&rejected) {
            return false;
        }
        let key = rejection_key(&raw, &rejected);
        let raw_owned = raw.into_owned();
        let rejected_owned = rejected.into_owned();
        self.update_snapshot(|s| {
            let next_count = s
                .rejections
                .get(&key)
                .map_or(0, |r| r.count)
                .saturating_add(1)
                .min(MAX_REJECTION_COUNT);
            let mut next_rej = (*s.rejections).clone();
            next_rej.insert(
                key,
                Rejection {
                    raw_typed: raw_owned,
                    rejected_text: rejected_owned,
                    count: next_count,
                },
            );
            let snap = s.derive(
                None,
                None,
                None,
                Some(Arc::new(next_rej)),
                None,
                None,
                None,
                None,
                None,
            );
            (Some(snap), true)
        })
    }

    pub fn clear_rejections(&self) -> bool {
        self.update_snapshot(|s| {
            if s.rejections.is_empty() {
                (None, false)
            } else {
                let snap = s.derive(
                    None,
                    None,
                    None,
                    Some(Arc::new(OrderedMap::new())),
                    None,
                    None,
                    None,
                    None,
                    None,
                );
                (Some(snap), true)
            }
        })
    }

    // ---------------------------------------------------------------- local bigrams & usage

    pub fn record_committed_bigram(
        &self,
        previous_word: &str,
        next_word: &str,
        is_private_session: bool,
    ) -> bool {
        if is_private_session {
            return false;
        }
        let prev = canonical(previous_word);
        let next = canonical(next_word);
        if prev.is_empty() || next.is_empty() {
            return false;
        }
        let key = bigram_key(&prev, &next);
        let prev_owned = prev.into_owned();
        let next_owned = next.into_owned();
        self.update_snapshot(|s| {
            let next_count = s
                .bigrams
                .get(&key)
                .map_or(0, |b| b.count)
                .saturating_add(1)
                .min(MAX_USER_BIGRAM_COUNT);
            let mut updated = (*s.bigrams).clone();
            updated.insert_move_to_back(
                key,
                UserBigram {
                    previous_word: prev_owned,
                    next_word: next_owned,
                    count: next_count,
                },
            );
            updated.truncate_front_to(MAX_USER_BIGRAMS);
            let snap = s.derive(
                None,
                None,
                None,
                None,
                Some(Arc::new(updated)),
                None,
                None,
                None,
                None,
            );
            (Some(snap), true)
        })
    }

    pub fn record_committed_word(&self, word: &str, is_private_session: bool) -> bool {
        if is_private_session {
            return false;
        }
        let display = canonical(word);
        if display.is_empty() {
            return false;
        }
        let key = lookup_key(&display);
        if key.is_empty() {
            return false;
        }
        let key_owned = key.into_owned();
        let display_owned = display.into_owned();
        self.update_snapshot(|s| {
            if s.blocked.contains_key(&key_owned) {
                return (None, false);
            }
            let (updated, next_seq) =
                append_word_usage(&s.word_usages, s.usage_seq, &key_owned, &display_owned);
            let snap = s.derive(
                None,
                None,
                None,
                None,
                None,
                Some(Arc::new(updated)),
                Some(next_seq),
                None,
                None,
            );
            (Some(snap), true)
        })
    }

    pub fn clear_learned_history(&self) -> bool {
        self.update_snapshot(|s| {
            let has_learned_words = s.words.values().any(|w| !w.is_explicit);
            if !has_learned_words
                && s.bigrams.is_empty()
                && s.word_usages.is_empty()
                && s.rejections.is_empty()
                && s.roman_preferences.is_empty()
                && s.staging.is_empty()
            {
                return (None, false);
            }
            let next_words = if has_learned_words {
                let mut explicit_only = OrderedMap::new();
                for (k, w) in s.words.iter() {
                    if w.is_explicit {
                        explicit_only.insert(k.to_owned(), w.clone());
                    }
                }
                Some(Arc::new(explicit_only))
            } else {
                None
            };
            let snap = s.derive(
                next_words,
                None,
                None,
                Some(Arc::new(OrderedMap::new())),
                Some(Arc::new(OrderedMap::new())),
                Some(Arc::new(OrderedMap::new())),
                Some(0),
                Some(Arc::new(OrderedMap::new())),
                Some(Arc::new(OrderedMap::new())),
            );
            (Some(snap), true)
        })
    }

    pub fn clear(&self) -> bool {
        self.update_snapshot(|s| {
            if s.is_empty() {
                (None, false)
            } else {
                let snap = OverlaySnapshot::from_parts(
                    Arc::new(OrderedMap::new()),
                    Arc::new(OrderedMap::new()),
                    Arc::new(OrderedMap::new()),
                    Arc::new(OrderedMap::new()),
                    Arc::new(OrderedMap::new()),
                    Arc::new(OrderedMap::new()),
                    0,
                    Arc::new(OrderedMap::new()),
                    Arc::new(OrderedMap::new()),
                    s.version + 1,
                    s.vocabulary_version + 1,
                );
                (Some(snap), true)
            }
        })
    }

    // ---------------------------------------------------------------- import / export

    pub fn export_to_tsv(&self) -> String {
        self.snapshot().export_to_tsv()
    }

    pub fn export_learned_state_tsv(&self, include_usage_history: bool) -> String {
        self.snapshot()
            .export_learned_state_tsv(include_usage_history)
    }

    pub fn import_learned_state_tsv(&self, tsv: &str) -> usize {
        let mut learned_words: OrderedMap<PersonalWord> = OrderedMap::new();
        let mut blocked: OrderedMap<String> = OrderedMap::new();
        let mut rejections: OrderedMap<Rejection> = OrderedMap::new();
        let mut usages: OrderedMap<UserWordUsage> = OrderedMap::new();
        let mut roman_prefs: OrderedMap<Vec<RomanizedPreference>> = OrderedMap::new();
        let mut max_epoch_day = 0i64;

        for raw_line in KotlinLines::new(tsv) {
            let line = raw_line.strip_prefix('\u{FEFF}').unwrap_or(raw_line);
            let line = line.trim_end_matches('\r');
            if kotlin_is_blank(line) || kotlin_trim_start(line).starts_with('#') {
                continue;
            }
            let cols: Vec<String> = line
                .split('\t')
                .map(|c| unescape_tsv(kotlin_trim(c)))
                .collect();
            match cols[0].as_str() {
                KIND_LEARNED => {
                    let w = canonical(cols.get(1).map(String::as_str).unwrap_or(""));
                    let key = lookup_key(&w);
                    if w.is_empty() || key.is_empty() || !SensitiveTokenFilter::is_learnable(&w) {
                        continue;
                    }
                    let f = match cols.get(2).filter(|s| !s.is_empty()) {
                        Some(s) => match s.parse::<i32>() {
                            Ok(v) => v.clamp(1, 1000) as u16,
                            Err(_) => continue,
                        },
                        None => DEFAULT_LEARNED_FREQUENCY,
                    };
                    let raw_tag = cols
                        .get(3)
                        .filter(|s| !s.is_empty())
                        .map(String::as_str)
                        .unwrap_or_else(|| default_locale_for(&w));
                    let tag = normalize_lang_bucket(raw_tag, &w).to_owned();
                    let confirms = match cols.get(4).filter(|s| !s.is_empty()) {
                        Some(s) => match s.parse::<i32>() {
                            Ok(v) => v.clamp(1, MAX_CONFIRM_COUNT as i32) as u32,
                            Err(_) => continue,
                        },
                        None => LEARNED_COMMIT_THRESHOLD,
                    };
                    let day = match cols.get(5).filter(|s| !s.is_empty()) {
                        Some(s) => match s.parse::<i64>() {
                            Ok(v) => v.max(0),
                            Err(_) => continue,
                        },
                        None => 0,
                    };
                    if day > max_epoch_day {
                        max_epoch_day = day;
                    }
                    learned_words.insert(
                        key.into_owned(),
                        PersonalWord {
                            word: w.into_owned(),
                            frequency: f,
                            locale_tag: tag,
                            is_explicit: false,
                            confirm_count: confirms,
                            last_used_epoch_day: day,
                        },
                    );
                }
                KIND_BLOCKED => {
                    let b = canonical(cols.get(1).map(String::as_str).unwrap_or(""));
                    let key = lookup_key(&b);
                    if b.is_empty() || key.is_empty() || !SensitiveTokenFilter::is_learnable(&b) {
                        continue;
                    }
                    blocked.insert(key.into_owned(), b.into_owned());
                }
                KIND_REJECTION => {
                    let raw = canonical(cols.get(1).map(String::as_str).unwrap_or(""));
                    let rej = canonical(cols.get(2).map(String::as_str).unwrap_or(""));
                    if raw.is_empty()
                        || rej.is_empty()
                        || lookup_key(&raw) == lookup_key(&rej)
                        || !SensitiveTokenFilter::is_learnable(&raw)
                        || !SensitiveTokenFilter::is_learnable(&rej)
                    {
                        continue;
                    }
                    let count = match cols.get(3).filter(|s| !s.is_empty()) {
                        Some(s) => match s.parse::<i32>() {
                            Ok(v) => v.clamp(1, MAX_REJECTION_COUNT as i32) as u32,
                            Err(_) => continue,
                        },
                        None => 1,
                    };
                    rejections.insert(
                        rejection_key(&raw, &rej),
                        Rejection {
                            raw_typed: raw.into_owned(),
                            rejected_text: rej.into_owned(),
                            count,
                        },
                    );
                }
                KIND_USAGE => {
                    let w = canonical(cols.get(1).map(String::as_str).unwrap_or(""));
                    let key = lookup_key(&w);
                    if w.is_empty() || key.is_empty() || !SensitiveTokenFilter::is_learnable(&w) {
                        continue;
                    }
                    let count = match cols.get(2).filter(|s| !s.is_empty()) {
                        Some(s) => match s.parse::<i32>() {
                            Ok(v) => v.clamp(1, MAX_USER_WORD_USAGE_COUNT as i32) as u32,
                            Err(_) => continue,
                        },
                        None => 1,
                    };
                    let seq = match cols.get(3).filter(|s| !s.is_empty()) {
                        Some(s) => match s.parse::<i64>() {
                            Ok(v) => v.max(1),
                            Err(_) => continue,
                        },
                        None => 1,
                    };
                    usages.insert(
                        key.into_owned(),
                        UserWordUsage {
                            word: w.into_owned(),
                            count,
                            last_used_seq: seq,
                        },
                    );
                }
                KIND_ROMAN_PREF => {
                    let raw_input = cols.get(1).map(String::as_str).unwrap_or("");
                    let rk = lookup_key(raw_input);
                    let target = canonical(cols.get(2).map(String::as_str).unwrap_or(""));
                    let target_key = lookup_key(&target);
                    if rk.is_empty() || target.is_empty() || target_key.is_empty() {
                        continue;
                    }
                    if contains_devanagari(raw_input)
                        || !is_choice_input(&PersonalizationNormalizer::roman_input_key(raw_input))
                        || !is_choice_target(&target)
                    {
                        continue;
                    }
                    let is_verbatim = match cols.get(3).filter(|s| !s.is_empty()) {
                        None => false,
                        Some(s) => match kotlin_lowercase(s).as_str() {
                            "0" | "false" => false,
                            "1" | "true" => true,
                            _ => continue,
                        },
                    };
                    let accepts = match cols.get(4).filter(|s| !s.is_empty()) {
                        Some(s) => match s.parse::<i32>() {
                            Ok(v) => v.clamp(1, MAX_ROMAN_PREF_COUNT as i32) as u32,
                            Err(_) => continue,
                        },
                        None => 1,
                    };
                    let rejects = match cols.get(5).filter(|s| !s.is_empty()) {
                        Some(s) => match s.parse::<i32>() {
                            Ok(v) => v.clamp(0, MAX_REJECTION_COUNT as i32) as u32,
                            Err(_) => continue,
                        },
                        None => 0,
                    };
                    let day = match cols.get(6).filter(|s| !s.is_empty()) {
                        Some(s) => match s.parse::<i64>() {
                            Ok(v) => v.max(0),
                            Err(_) => continue,
                        },
                        None => 0,
                    };
                    if day > max_epoch_day {
                        max_epoch_day = day;
                    }
                    let rk_owned = rk.into_owned();
                    let tk_owned = target_key.into_owned();
                    let entry = RomanizedPreference {
                        roman_key: rk_owned.clone(),
                        target_word: target.into_owned(),
                        is_verbatim,
                        accept_count: accepts,
                        reject_count: rejects,
                        last_used_epoch_day: day,
                    };
                    if let Some(existing_list) = roman_prefs.get(&rk_owned) {
                        let mut list = existing_list.clone();
                        if let Some(idx) = list
                            .iter()
                            .position(|p| lookup_key(&p.target_word).as_ref() == tk_owned.as_str())
                        {
                            list[idx] = entry;
                        } else {
                            list.push(entry);
                        }
                        roman_prefs.insert(rk_owned, list);
                    } else {
                        roman_prefs.insert(rk_owned, vec![entry]);
                    }
                }
                _ => continue,
            }
        }

        if learned_words.is_empty()
            && blocked.is_empty()
            && rejections.is_empty()
            && usages.is_empty()
            && roman_prefs.is_empty()
        {
            return 0;
        }

        self.update_snapshot(|s| {
            let mut applied = 0usize;
            let mut evict_now_day = max_epoch_day;
            for w in s.words.values() {
                if !w.is_explicit && w.last_used_epoch_day > evict_now_day {
                    evict_now_day = w.last_used_epoch_day;
                }
            }
            for list in s.roman_preferences.values() {
                for p in list {
                    if p.last_used_epoch_day > evict_now_day {
                        evict_now_day = p.last_used_epoch_day;
                    }
                }
            }

            let mut merged_blocked = (*s.blocked).clone();
            for (k, b) in blocked.iter() {
                if s.words.get(k).is_some_and(|w| w.is_explicit) {
                    continue;
                }
                merged_blocked.insert(k.to_owned(), b.clone());
                applied += 1;
            }

            let mut merged_words: OrderedMap<PersonalWord> =
                OrderedMap::with_capacity(s.words.len() + learned_words.len());
            for (k, w) in s.words.iter() {
                if w.is_explicit || !merged_blocked.contains_key(k) {
                    merged_words.insert(k.to_owned(), w.clone());
                }
            }
            for (k, lw) in learned_words.iter() {
                if merged_blocked.contains_key(k) {
                    continue;
                }
                if let Some(existing) = merged_words.get(k) {
                    if existing.is_explicit {
                        continue;
                    }
                    let mut updated = lw.clone();
                    updated.frequency = existing.frequency.max(lw.frequency);
                    updated.confirm_count = existing.confirm_count.max(lw.confirm_count);
                    updated.last_used_epoch_day =
                        existing.last_used_epoch_day.max(lw.last_used_epoch_day);
                    merged_words.insert(k.to_owned(), updated);
                } else {
                    merged_words.insert(k.to_owned(), lw.clone());
                }
                applied += 1;
            }
            let bounded_words = enforce_learned_word_caps(
                merged_words,
                evict_now_day,
                MAX_LEARNED_NEPALI_WORDS,
                MAX_LEARNED_ENGLISH_WORDS,
                None,
            );

            let mut merged_rejections = (*s.rejections).clone();
            for (k, r) in rejections.iter() {
                if let Some(existing) = merged_rejections.get(k) {
                    let mut updated = r.clone();
                    updated.count = existing.count.max(r.count);
                    merged_rejections.insert(k.to_owned(), updated);
                } else {
                    merged_rejections.insert(k.to_owned(), r.clone());
                }
                applied += 1;
            }

            let mut merged_usages: OrderedMap<UserWordUsage> =
                OrderedMap::with_capacity(s.word_usages.len() + usages.len());
            for (k, u) in s.word_usages.iter() {
                if !merged_blocked.contains_key(k) {
                    merged_usages.insert(k.to_owned(), u.clone());
                }
            }
            for (k, u) in usages.iter() {
                if merged_blocked.contains_key(k) {
                    continue;
                }
                if let Some(existing) = merged_usages.get(k) {
                    let mut updated = u.clone();
                    updated.count = existing.count.max(u.count);
                    updated.last_used_seq = existing.last_used_seq.max(u.last_used_seq);
                    merged_usages.insert(k.to_owned(), updated);
                } else {
                    merged_usages.insert(k.to_owned(), u.clone());
                }
                applied += 1;
            }
            merged_usages.truncate_front_to(MAX_USER_WORD_USAGE);
            let mut max_seq = s.usage_seq;
            for u in merged_usages.values() {
                if u.last_used_seq > max_seq {
                    max_seq = u.last_used_seq;
                }
            }

            let mut merged_prefs = (*s.roman_preferences).clone();
            for (rk, incoming) in roman_prefs.iter() {
                let mut current = merged_prefs.get(rk).cloned().unwrap_or_default();
                for pref in incoming {
                    let tk = lookup_key(&pref.target_word);
                    if merged_blocked.contains_key(&tk) {
                        continue;
                    }
                    if let Some(idx) = current
                        .iter()
                        .position(|p| lookup_key(&p.target_word).as_ref() == tk.as_ref())
                    {
                        let existing = &current[idx];
                        let is_verb = if existing.last_used_epoch_day > pref.last_used_epoch_day {
                            existing.is_verbatim
                        } else {
                            pref.is_verbatim
                        };
                        current[idx] = RomanizedPreference {
                            roman_key: pref.roman_key.clone(),
                            target_word: pref.target_word.clone(),
                            is_verbatim: is_verb,
                            accept_count: existing.accept_count.max(pref.accept_count),
                            reject_count: existing.reject_count.max(pref.reject_count),
                            last_used_epoch_day: existing
                                .last_used_epoch_day
                                .max(pref.last_used_epoch_day),
                        };
                    } else {
                        current.push(pref.clone());
                    }
                    applied += 1;
                }
                while current.len() > MAX_ROMAN_PREFS_PER_INPUT {
                    let Some(victim_idx) = lowest_scoring_pref_index(&current, evict_now_day, None)
                    else {
                        break;
                    };
                    current.remove(victim_idx);
                }
                if !current.is_empty() {
                    merged_prefs.insert(rk.to_owned(), current);
                }
            }

            let blocked_keys: HashSet<String> = merged_blocked.keys().map(str::to_owned).collect();
            let unblocked_prefs = remove_blocked_from_preferences(&merged_prefs, &blocked_keys)
                .unwrap_or(merged_prefs);
            let bounded_prefs = enforce_roman_pref_cap(
                unblocked_prefs,
                evict_now_day,
                MAX_ROMAN_PREFERENCES,
                None,
                None,
            );

            if applied == 0 {
                return (None, 0);
            }

            let mut merged_staging = (*s.staging).clone();
            for k in merged_blocked.keys() {
                merged_staging.remove(k);
            }
            for k in bounded_words.keys() {
                merged_staging.remove(k);
            }

            let snap = s.derive(
                Some(Arc::new(bounded_words)),
                None,
                Some(Arc::new(merged_blocked)),
                Some(Arc::new(merged_rejections)),
                None,
                Some(Arc::new(merged_usages)),
                Some(max_seq),
                Some(Arc::new(bounded_prefs)),
                Some(Arc::new(merged_staging)),
            );
            (Some(snap), applied)
        })
    }

    pub fn import_from_tsv(&self, tsv: &str, replace: bool) -> usize {
        let mut explicit_words: OrderedMap<PersonalWord> = OrderedMap::new();
        let mut learned_words: OrderedMap<PersonalWord> = OrderedMap::new();
        let mut shortcuts: OrderedMap<Shortcut> = OrderedMap::new();
        let mut blocked: OrderedMap<String> = OrderedMap::new();
        let mut rejections: OrderedMap<Rejection> = OrderedMap::new();
        let mut bigrams: OrderedMap<UserBigram> = OrderedMap::new();
        let mut usages: OrderedMap<UserWordUsage> = OrderedMap::new();
        let mut roman_prefs: OrderedMap<Vec<RomanizedPreference>> = OrderedMap::new();
        let mut max_epoch_day = 0i64;
        let mut imported = 0usize;

        for raw_line in KotlinLines::new(tsv) {
            let line = raw_line.strip_prefix('\u{FEFF}').unwrap_or(raw_line);
            let line = line.trim_end_matches('\r');
            if kotlin_is_blank(line) || kotlin_trim_start(line).starts_with('#') {
                continue;
            }
            let cols: Vec<String> = line
                .split('\t')
                .map(|c| unescape_tsv(kotlin_trim(c)))
                .collect();
            match cols[0].as_str() {
                KIND_WORD => {
                    let w = canonical(cols.get(1).map(String::as_str).unwrap_or(""));
                    let key = lookup_key(&w);
                    if w.is_empty() || key.is_empty() {
                        continue;
                    }
                    let f = cols
                        .get(2)
                        .and_then(|s| s.parse::<i32>().ok())
                        .map_or(DEFAULT_PERSONAL_FREQUENCY, |v| v.clamp(1, 1000) as u16);
                    let tag = cols
                        .get(3)
                        .filter(|s| !s.is_empty())
                        .cloned()
                        .unwrap_or_else(|| default_locale_for(&w).to_owned());
                    explicit_words.insert(
                        key.into_owned(),
                        PersonalWord {
                            word: w.into_owned(),
                            frequency: f,
                            locale_tag: tag,
                            is_explicit: true,
                            confirm_count: 1,
                            last_used_epoch_day: 0,
                        },
                    );
                }
                KIND_LEARNED => {
                    let w = canonical(cols.get(1).map(String::as_str).unwrap_or(""));
                    let key = lookup_key(&w);
                    if w.is_empty() || key.is_empty() || !SensitiveTokenFilter::is_learnable(&w) {
                        continue;
                    }
                    let f = cols
                        .get(2)
                        .and_then(|s| s.parse::<i32>().ok())
                        .map_or(DEFAULT_LEARNED_FREQUENCY, |v| v.clamp(1, 1000) as u16);
                    let raw_tag = cols
                        .get(3)
                        .filter(|s| !s.is_empty())
                        .map(String::as_str)
                        .unwrap_or_else(|| default_locale_for(&w));
                    let tag = normalize_lang_bucket(raw_tag, &w).to_owned();
                    let confirms = cols
                        .get(4)
                        .and_then(|s| s.parse::<i32>().ok())
                        .map_or(LEARNED_COMMIT_THRESHOLD, |v| {
                            v.clamp(1, MAX_CONFIRM_COUNT as i32) as u32
                        });
                    let day = cols
                        .get(5)
                        .and_then(|s| s.parse::<i64>().ok())
                        .map_or(0, |v| v.max(0));
                    if day > max_epoch_day {
                        max_epoch_day = day;
                    }
                    learned_words.insert(
                        key.into_owned(),
                        PersonalWord {
                            word: w.into_owned(),
                            frequency: f,
                            locale_tag: tag,
                            is_explicit: false,
                            confirm_count: confirms,
                            last_used_epoch_day: day,
                        },
                    );
                }
                KIND_SHORTCUT => {
                    let sc = canonical(cols.get(1).map(String::as_str).unwrap_or(""));
                    let exp = cols.get(2).map(String::as_str).unwrap_or("");
                    let key = lookup_key(&sc);
                    if sc.is_empty() || exp.is_empty() || key.is_empty() {
                        continue;
                    }
                    shortcuts.insert(
                        key.into_owned(),
                        Shortcut {
                            shortcut: sc.into_owned(),
                            expansion: exp.to_owned(),
                        },
                    );
                }
                KIND_BLOCKED => {
                    let b = canonical(cols.get(1).map(String::as_str).unwrap_or(""));
                    let key = lookup_key(&b);
                    if b.is_empty() || key.is_empty() {
                        continue;
                    }
                    blocked.insert(key.into_owned(), b.into_owned());
                }
                KIND_REJECTION => {
                    let raw = canonical(cols.get(1).map(String::as_str).unwrap_or(""));
                    let rej = canonical(cols.get(2).map(String::as_str).unwrap_or(""));
                    let count = cols
                        .get(3)
                        .and_then(|s| s.parse::<i32>().ok())
                        .map_or(1, |v| v.clamp(1, MAX_REJECTION_COUNT as i32) as u32);
                    if raw.is_empty() || rej.is_empty() {
                        continue;
                    }
                    rejections.insert(
                        rejection_key(&raw, &rej),
                        Rejection {
                            raw_typed: raw.into_owned(),
                            rejected_text: rej.into_owned(),
                            count,
                        },
                    );
                }
                KIND_BIGRAM => {
                    let prev = canonical(cols.get(1).map(String::as_str).unwrap_or(""));
                    let next = canonical(cols.get(2).map(String::as_str).unwrap_or(""));
                    let count = cols
                        .get(3)
                        .and_then(|s| s.parse::<i32>().ok())
                        .map_or(1, |v| v.clamp(1, MAX_USER_BIGRAM_COUNT as i32) as u32);
                    if prev.is_empty() || next.is_empty() {
                        continue;
                    }
                    bigrams.insert(
                        bigram_key(&prev, &next),
                        UserBigram {
                            previous_word: prev.into_owned(),
                            next_word: next.into_owned(),
                            count,
                        },
                    );
                }
                KIND_USAGE => {
                    let w = canonical(cols.get(1).map(String::as_str).unwrap_or(""));
                    let key = lookup_key(&w);
                    let count = cols
                        .get(2)
                        .and_then(|s| s.parse::<i32>().ok())
                        .map_or(1, |v| v.clamp(1, MAX_USER_WORD_USAGE_COUNT as i32) as u32);
                    let seq = cols
                        .get(3)
                        .and_then(|s| s.parse::<i64>().ok())
                        .map_or(1, |v| v.max(1));
                    if w.is_empty() || key.is_empty() {
                        continue;
                    }
                    usages.insert(
                        key.into_owned(),
                        UserWordUsage {
                            word: w.into_owned(),
                            count,
                            last_used_seq: seq,
                        },
                    );
                }
                KIND_ROMAN_PREF => {
                    let rk = lookup_key(cols.get(1).map(String::as_str).unwrap_or(""));
                    let target = canonical(cols.get(2).map(String::as_str).unwrap_or(""));
                    let target_key = lookup_key(&target);
                    if rk.is_empty() || target.is_empty() || target_key.is_empty() {
                        continue;
                    }
                    let raw_verb = cols.get(3).map(|s| kotlin_lowercase(s));
                    let is_verbatim = matches!(raw_verb.as_deref(), Some("1" | "true"));
                    let accepts = cols
                        .get(4)
                        .and_then(|s| s.parse::<i32>().ok())
                        .map_or(1, |v| v.clamp(1, MAX_ROMAN_PREF_COUNT as i32) as u32);
                    let rejects = cols
                        .get(5)
                        .and_then(|s| s.parse::<i32>().ok())
                        .map_or(0, |v| v.clamp(0, MAX_REJECTION_COUNT as i32) as u32);
                    let day = cols
                        .get(6)
                        .and_then(|s| s.parse::<i64>().ok())
                        .map_or(0, |v| v.max(0));
                    if day > max_epoch_day {
                        max_epoch_day = day;
                    }
                    let rk_owned = rk.into_owned();
                    let tk_owned = target_key.into_owned();
                    let entry = RomanizedPreference {
                        roman_key: rk_owned.clone(),
                        target_word: target.into_owned(),
                        is_verbatim,
                        accept_count: accepts,
                        reject_count: rejects,
                        last_used_epoch_day: day,
                    };
                    if let Some(existing_list) = roman_prefs.get(&rk_owned) {
                        let mut list = existing_list.clone();
                        if let Some(idx) = list
                            .iter()
                            .position(|p| lookup_key(&p.target_word).as_ref() == tk_owned.as_str())
                        {
                            list[idx] = entry;
                        } else {
                            list.push(entry);
                        }
                        roman_prefs.insert(rk_owned, list);
                    } else {
                        roman_prefs.insert(rk_owned, vec![entry]);
                    }
                }
                _ => {
                    let Some((row_word, row_freq)) = parse_plain_word_line(line) else {
                        continue;
                    };
                    let w = canonical(&row_word);
                    let key = lookup_key(&w);
                    if w.is_empty() || key.is_empty() {
                        continue;
                    }
                    let freq = if cols.len() >= 2 {
                        row_freq.clamp(1, 1000)
                    } else {
                        DEFAULT_PERSONAL_FREQUENCY
                    };
                    let loc = default_locale_for(&w).to_owned();
                    explicit_words.insert(
                        key.into_owned(),
                        PersonalWord {
                            word: w.into_owned(),
                            frequency: freq,
                            locale_tag: loc,
                            is_explicit: true,
                            confirm_count: 1,
                            last_used_epoch_day: 0,
                        },
                    );
                }
            }
            imported += 1;
        }

        self.update_snapshot(|s| {
            if imported == 0 && (!replace || s.is_empty()) {
                return (None, 0);
            }
            let mut merged_blocked = if replace {
                OrderedMap::new()
            } else {
                (*s.blocked).clone()
            };
            for (k, b) in blocked.iter() {
                merged_blocked.insert(k.to_owned(), b.clone());
            }

            let mut merged_words = if replace {
                OrderedMap::new()
            } else {
                (*s.words).clone()
            };
            for (k, lw) in learned_words.iter() {
                if merged_words.get(k).is_none_or(|e| !e.is_explicit) {
                    merged_words.insert(k.to_owned(), lw.clone());
                }
            }
            for (k, ew) in explicit_words.iter() {
                merged_words.insert(k.to_owned(), ew.clone());
            }
            for k in merged_blocked.keys() {
                merged_words.remove(k);
            }
            let bounded_words = enforce_learned_word_caps(
                merged_words,
                max_epoch_day,
                MAX_LEARNED_NEPALI_WORDS,
                MAX_LEARNED_ENGLISH_WORDS,
                None,
            );

            let mut merged_shortcuts = if replace {
                OrderedMap::new()
            } else {
                (*s.shortcuts).clone()
            };
            for (k, sc) in shortcuts.iter() {
                merged_shortcuts.insert(k.to_owned(), sc.clone());
            }

            let mut merged_rejections = if replace {
                OrderedMap::new()
            } else {
                (*s.rejections).clone()
            };
            for (k, r) in rejections.iter() {
                merged_rejections.insert(k.to_owned(), r.clone());
            }

            let mut merged_bigrams = if replace {
                OrderedMap::new()
            } else {
                (*s.bigrams).clone()
            };
            for (k, b) in bigrams.iter() {
                merged_bigrams.insert(k.to_owned(), b.clone());
            }
            merged_bigrams.truncate_front_to(MAX_USER_BIGRAMS);

            let mut merged_usages = if replace {
                OrderedMap::new()
            } else {
                (*s.word_usages).clone()
            };
            for (k, u) in usages.iter() {
                merged_usages.insert(k.to_owned(), u.clone());
            }
            for k in merged_blocked.keys() {
                merged_usages.remove(k);
            }
            merged_usages.truncate_front_to(MAX_USER_WORD_USAGE);
            let mut max_seq = if replace { 0 } else { s.usage_seq };
            for u in merged_usages.values() {
                if u.last_used_seq > max_seq {
                    max_seq = u.last_used_seq;
                }
            }

            let mut merged_prefs = if replace {
                OrderedMap::new()
            } else {
                (*s.roman_preferences).clone()
            };
            for (rk, incoming) in roman_prefs.iter() {
                let mut current = merged_prefs.get(rk).cloned().unwrap_or_default();
                for pref in incoming {
                    let tk = lookup_key(&pref.target_word);
                    if let Some(idx) = current
                        .iter()
                        .position(|p| lookup_key(&p.target_word).as_ref() == tk.as_ref())
                    {
                        current[idx] = pref.clone();
                    } else {
                        current.push(pref.clone());
                    }
                }
                while current.len() > MAX_ROMAN_PREFS_PER_INPUT {
                    let Some(victim_idx) = lowest_scoring_pref_index(&current, max_epoch_day, None)
                    else {
                        break;
                    };
                    current.remove(victim_idx);
                }
                merged_prefs.insert(rk.to_owned(), current);
            }
            let blocked_keys: HashSet<String> = merged_blocked.keys().map(str::to_owned).collect();
            let unblocked_prefs = remove_blocked_from_preferences(&merged_prefs, &blocked_keys)
                .unwrap_or(merged_prefs);
            let bounded_prefs = enforce_roman_pref_cap(
                unblocked_prefs,
                max_epoch_day,
                MAX_ROMAN_PREFERENCES,
                None,
                None,
            );

            let mut merged_staging = if replace {
                OrderedMap::new()
            } else {
                (*s.staging).clone()
            };
            for k in merged_blocked.keys() {
                merged_staging.remove(k);
            }
            for k in bounded_words.keys() {
                merged_staging.remove(k);
            }

            let snap = OverlaySnapshot::from_parts(
                Arc::new(bounded_words),
                Arc::new(merged_shortcuts),
                Arc::new(merged_blocked),
                Arc::new(merged_rejections),
                Arc::new(merged_bigrams),
                Arc::new(merged_usages),
                max_seq,
                Arc::new(bounded_prefs),
                Arc::new(merged_staging),
                s.version + 1,
                s.vocabulary_version + 1,
            );
            (Some(snap), imported)
        })
    }

    pub fn sync_manual_entries(&self, entries: &[ManualDictionaryEntry]) -> bool {
        let mut guard = self.state.write().unwrap_or_else(|e| e.into_inner());
        let mut current_words: HashMap<String, String> = HashMap::with_capacity(entries.len());
        let mut current_shortcuts: HashMap<String, String> = HashMap::new();

        let s = Arc::clone(&guard.snapshot);
        let mut next_words = (*s.words).clone();
        let mut next_shortcuts = (*s.shortcuts).clone();
        let mut next_blocked = (*s.blocked).clone();
        let mut next_staging = (*s.staging).clone();
        let mut removed_word_keys: HashSet<String> = HashSet::new();
        let mut changed = false;

        for entry in entries {
            let word = kotlin_trim(&entry.word);
            if word.is_empty() {
                continue;
            }
            let display = canonical(word);
            let word_key = lookup_key(&display);
            if display.is_empty() || word_key.is_empty() {
                continue;
            }
            let locale = kotlin_trim(&entry.locale_tag);
            let entry_locale = if locale.is_empty() {
                default_locale_for(&display).to_owned()
            } else {
                locale.to_owned()
            };
            let word_key_owned = word_key.into_owned();
            let display_owned = display.into_owned();
            next_words.insert(
                word_key_owned.clone(),
                PersonalWord {
                    word: display_owned.clone(),
                    frequency: entry.frequency.clamp(1, 1000),
                    locale_tag: entry_locale,
                    is_explicit: true,
                    confirm_count: 1,
                    last_used_epoch_day: 0,
                },
            );
            next_blocked.remove(&word_key_owned);
            next_staging.remove(&word_key_owned);
            current_words.insert(word_key_owned, display_owned.clone());
            changed = true;

            if let Some(raw_sc) = entry.shortcut.as_deref() {
                let sc = kotlin_trim(raw_sc);
                if !sc.is_empty() {
                    let trigger = canonical(sc);
                    let sc_key = lookup_key(&trigger);
                    if !trigger.is_empty() && !sc_key.is_empty() {
                        let sc_key_owned = sc_key.into_owned();
                        next_shortcuts.insert(
                            sc_key_owned.clone(),
                            Shortcut {
                                shortcut: trigger.into_owned(),
                                expansion: display_owned,
                            },
                        );
                        current_shortcuts.insert(sc_key_owned, sc.to_owned());
                    }
                }
            }
        }

        for stale_key in guard.synced_manual_words.keys() {
            if !current_words.contains_key(stale_key) && next_words.remove(stale_key).is_some() {
                removed_word_keys.insert(stale_key.clone());
                changed = true;
            }
        }
        for stale_key in guard.synced_manual_shortcuts.keys() {
            if !current_shortcuts.contains_key(stale_key)
                && next_shortcuts.remove(stale_key).is_some()
            {
                changed = true;
            }
        }

        guard.synced_manual_words = current_words;
        guard.synced_manual_shortcuts = current_shortcuts;

        if changed {
            let next_prefs = if removed_word_keys.is_empty() {
                None
            } else {
                remove_blocked_from_preferences(&s.roman_preferences, &removed_word_keys)
                    .map(Arc::new)
            };
            let snap = s.derive(
                Some(Arc::new(next_words)),
                Some(Arc::new(next_shortcuts)),
                Some(Arc::new(next_blocked)),
                None,
                None,
                None,
                None,
                next_prefs,
                Some(Arc::new(next_staging)),
            );
            guard.snapshot = Arc::new(snap);
        }
        changed
    }
}

impl OverlayStore for UserLexiconOverlay {
    fn snapshot_view(&self) -> Arc<dyn OverlayView> {
        self.snapshot()
    }

    fn apply_mutation(&self, mutation: OverlayMutation) -> CoreResult<bool> {
        match mutation {
            OverlayMutation::SyncManualEntries(entries) => Ok(self.sync_manual_entries(&entries)),
            OverlayMutation::AddWord {
                word,
                frequency,
                locale_tag,
            } => Ok(self.add_word(&word, frequency, locale_tag.as_deref())),
            OverlayMutation::RemoveWord { word } => Ok(self.remove_word(&word)),
            OverlayMutation::AddShortcut {
                shortcut,
                expansion,
            } => Ok(self.add_shortcut(&shortcut, &expansion)),
            OverlayMutation::RemoveShortcut { shortcut } => Ok(self.remove_shortcut(&shortcut)),
            OverlayMutation::RecordCommit {
                word,
                previous_word,
                privacy,
            } => {
                if privacy != PrivacyMode::Normal {
                    return Ok(false);
                }
                let mut changed = self.record_committed_word(&word, false);
                if let Some(prev) = previous_word.as_deref() {
                    changed |= self.record_committed_bigram(prev, &word, false);
                }
                Ok(changed)
            }
            OverlayMutation::RecordConfirmedWord {
                word,
                is_explicit_tap,
                known_in_static_lexicon,
                epoch_day,
                locale_tag,
                privacy,
            } => {
                if privacy != PrivacyMode::Normal {
                    return Ok(false);
                }
                Ok(self.record_confirmed_word(
                    &word,
                    is_explicit_tap,
                    known_in_static_lexicon,
                    epoch_day,
                    false,
                    locale_tag.as_deref(),
                ))
            }
            OverlayMutation::RollbackWordConfirmation {
                word,
                was_explicit_tap,
                privacy,
            } => {
                if privacy != PrivacyMode::Normal {
                    return Ok(false);
                }
                Ok(self.rollback_word_confirmation(&word, was_explicit_tap, false))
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
                if is_auto_committed {
                    Ok(self.refresh_romanized_preference_recency(
                        &roman_input,
                        &target_word,
                        epoch_day,
                        false,
                    ))
                } else {
                    Ok(self.record_romanized_preference(
                        &roman_input,
                        &target_word,
                        is_verbatim,
                        epoch_day,
                        false,
                    ))
                }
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
                let r1 = self.record_rejection(&raw_typed, &rejected_text, false);
                let r2 = self.record_romanized_preference_rejection(
                    &raw_typed,
                    &rejected_text,
                    epoch_day,
                    false,
                );
                Ok(r1 || r2)
            }
            OverlayMutation::BlockWord { word, privacy } => {
                if privacy != PrivacyMode::Normal {
                    return Ok(false);
                }
                Ok(self.block_word(&word))
            }
            OverlayMutation::UnblockWord { word, privacy } => {
                if privacy != PrivacyMode::Normal {
                    return Ok(false);
                }
                Ok(self.unblock_word(&word))
            }
            OverlayMutation::ClearLearnedHistory => Ok(self.clear_learned_history()),
            OverlayMutation::ApplyDailyMaintenance { epoch_day } => {
                let d = self.apply_decay(epoch_day);
                let e = self.evict_learned_over_cap(
                    epoch_day,
                    MAX_LEARNED_NEPALI_WORDS,
                    MAX_LEARNED_ENGLISH_WORDS,
                    MAX_ROMAN_PREFERENCES,
                );
                Ok(d || e)
            }
            OverlayMutation::ImportLearnedTsv(tsv) => Ok(self.import_learned_state_tsv(&tsv) > 0),
            OverlayMutation::ImportFullTsv { tsv, replace } => {
                Ok(self.import_from_tsv(&tsv, replace) > 0)
            }
        }
    }

    fn export_learned_tsv(&self, include_usage_history: bool) -> CoreResult<String> {
        Ok(self.export_learned_state_tsv(include_usage_history))
    }

    fn export_full_tsv(&self) -> CoreResult<String> {
        Ok(self.export_to_tsv())
    }
}

// -----------------------------------------------------------------------------
// Pure helper functions (mirrors UserLexiconOverlay.Companion)
// -----------------------------------------------------------------------------

pub fn decay_snapshot(snapshot: &OverlaySnapshot, now_epoch_day: i64) -> Option<OverlaySnapshot> {
    let mut any_changed = false;
    let mut next_words = OrderedMap::with_capacity(snapshot.words.len());
    for (k, w) in snapshot.words.iter() {
        if !w.is_explicit && now_epoch_day - w.last_used_epoch_day > LEARNED_WORD_DECAY_AGE_DAYS {
            let decayed_freq = ((f64::from(w.frequency) * DECAY_FACTOR) as i32).max(1) as u16;
            if decayed_freq != w.frequency {
                let mut updated = w.clone();
                updated.frequency = decayed_freq;
                next_words.insert(k.to_owned(), updated);
                any_changed = true;
            } else {
                next_words.insert(k.to_owned(), w.clone());
            }
        } else {
            next_words.insert(k.to_owned(), w.clone());
        }
    }

    let mut next_prefs = OrderedMap::with_capacity(snapshot.roman_preferences.len());
    for (rk, list) in snapshot.roman_preferences.iter() {
        let mut list_changed = false;
        let mut updated = Vec::with_capacity(list.len());
        for p in list {
            if now_epoch_day - p.last_used_epoch_day > ROMAN_PREF_DECAY_AGE_DAYS {
                let decayed_accept =
                    ((f64::from(p.accept_count) * DECAY_FACTOR) as i32).max(1) as u32;
                if decayed_accept != p.accept_count {
                    let mut np = p.clone();
                    np.accept_count = decayed_accept;
                    updated.push(np);
                    list_changed = true;
                    any_changed = true;
                } else {
                    updated.push(p.clone());
                }
            } else {
                updated.push(p.clone());
            }
        }
        next_prefs.insert(
            rk.to_owned(),
            if list_changed { updated } else { list.clone() },
        );
    }

    if !any_changed {
        None
    } else {
        Some(snapshot.derive(
            Some(Arc::new(next_words)),
            None,
            None,
            None,
            None,
            None,
            None,
            Some(Arc::new(next_prefs)),
            None,
        ))
    }
}

pub fn evict_over_cap(
    snapshot: &OverlaySnapshot,
    now_epoch_day: i64,
    max_learned_nepali: usize,
    max_learned_english: usize,
    max_roman_preferences: usize,
) -> Option<OverlaySnapshot> {
    let words_changed = count_learned_ne(&snapshot.words) > max_learned_nepali
        || count_learned_en(&snapshot.words) > max_learned_english;
    let total_prefs: usize = snapshot.roman_preferences.values().map(Vec::len).sum();
    let prefs_changed = total_prefs > max_roman_preferences;
    if !words_changed && !prefs_changed {
        return None;
    }
    let next_words = if words_changed {
        Some(Arc::new(enforce_learned_word_caps(
            (*snapshot.words).clone(),
            now_epoch_day,
            max_learned_nepali,
            max_learned_english,
            None,
        )))
    } else {
        None
    };
    let next_prefs = if prefs_changed {
        Some(Arc::new(enforce_roman_pref_cap(
            (*snapshot.roman_preferences).clone(),
            now_epoch_day,
            max_roman_preferences,
            None,
            None,
        )))
    } else {
        None
    };
    Some(snapshot.derive(
        next_words, None, None, None, None, None, None, next_prefs, None,
    ))
}

#[inline]
fn canonical<'a>(word: &'a str) -> Cow<'a, str> {
    PersonalizationNormalizer::normalize_display(word)
}

#[inline]
fn lookup_key<'a>(word: &'a str) -> Cow<'a, str> {
    PersonalizationNormalizer::lookup_key(word)
}

fn rejection_key(raw: &str, rejected: &str) -> String {
    let rk = lookup_key(raw);
    let tk = lookup_key(rejected);
    let mut out = String::with_capacity(rk.len() + 1 + tk.len());
    out.push_str(&rk);
    out.push('\0');
    out.push_str(&tk);
    out
}

fn bigram_key(previous: &str, next: &str) -> String {
    let pk = lookup_key(previous);
    let nk = lookup_key(next);
    let mut out = String::with_capacity(pk.len() + 1 + nk.len());
    out.push_str(&pk);
    out.push('\0');
    out.push_str(&nk);
    out
}

fn default_locale_for(word: &str) -> &'static str {
    if contains_devanagari(word) {
        "ne"
    } else {
        "en"
    }
}

fn normalize_lang_bucket(locale_tag: &str, word: &str) -> &'static str {
    let lower = kotlin_lowercase(kotlin_trim(locale_tag));
    if lower == "ne" || lower.starts_with("ne_") || lower.starts_with("ne-") {
        "ne"
    } else if lower == "en" || lower.starts_with("en_") || lower.starts_with("en-") {
        "en"
    } else if contains_devanagari(word) {
        "ne"
    } else {
        "en"
    }
}

fn count_learned_ne(words: &OrderedMap<PersonalWord>) -> usize {
    words
        .values()
        .filter(|w| !w.is_explicit && normalize_lang_bucket(&w.locale_tag, &w.word) == "ne")
        .count()
}

fn count_learned_en(words: &OrderedMap<PersonalWord>) -> usize {
    words
        .values()
        .filter(|w| !w.is_explicit && normalize_lang_bucket(&w.locale_tag, &w.word) != "ne")
        .count()
}

fn word_retention_score(word: &PersonalWord, now_epoch_day: i64) -> f64 {
    let age_days = (now_epoch_day - word.last_used_epoch_day).max(0) as f64;
    f64::from(word.frequency) * (-WORD_EVICTION_AGE_RATE * age_days).exp()
}

fn roman_pref_retention_score(pref: &RomanizedPreference, now_epoch_day: i64) -> f64 {
    let age_days = (now_epoch_day - pref.last_used_epoch_day).max(0) as f64;
    let net = pref_net_accepts(pref);
    if net > 0 {
        f64::from(net) * (-PREF_EVICTION_AGE_RATE * age_days).exp()
    } else {
        f64::from(net) - 0.01 * age_days
    }
}

fn enforce_learned_word_caps(
    words: OrderedMap<PersonalWord>,
    now_epoch_day: i64,
    max_learned_nepali: usize,
    max_learned_english: usize,
    protected_key: Option<&str>,
) -> OrderedMap<PersonalWord> {
    let mut learned_ne: Vec<(String, PersonalWord)> = Vec::new();
    let mut learned_en: Vec<(String, PersonalWord)> = Vec::new();
    for (k, w) in words.iter() {
        if w.is_explicit {
            continue;
        }
        if normalize_lang_bucket(&w.locale_tag, &w.word) == "ne" {
            learned_ne.push((k.to_owned(), w.clone()));
        } else {
            learned_en.push((k.to_owned(), w.clone()));
        }
    }
    if learned_ne.len() <= max_learned_nepali && learned_en.len() <= max_learned_english {
        return words;
    }
    let mut victims: HashSet<String> = HashSet::new();
    let mut collect_victims = |bucket: Vec<(String, PersonalWord)>, cap: usize| {
        if bucket.len() <= cap {
            return;
        }
        let excess = bucket.len() - cap;
        let mut sorted: Vec<(String, PersonalWord)> = bucket
            .into_iter()
            .filter(|(k, _)| protected_key != Some(k.as_str()))
            .collect();
        sorted.sort_by(|a, b| {
            let sa = word_retention_score(&a.1, now_epoch_day);
            let sb = word_retention_score(&b.1, now_epoch_day);
            sa.total_cmp(&sb)
                .then_with(|| a.1.last_used_epoch_day.cmp(&b.1.last_used_epoch_day))
                .then_with(|| cmp_utf16(&a.0, &b.0))
        });
        for (k, _) in sorted.into_iter().take(excess) {
            victims.insert(k);
        }
    };
    collect_victims(learned_ne, max_learned_nepali);
    collect_victims(learned_en, max_learned_english);
    if victims.is_empty() {
        return words;
    }
    let mut result = OrderedMap::with_capacity(words.len().saturating_sub(victims.len()));
    for (k, w) in words.iter() {
        if !victims.contains(k) {
            result.insert(k.to_owned(), w.clone());
        }
    }
    result
}

fn lowest_scoring_pref_index(
    list: &[RomanizedPreference],
    now_epoch_day: i64,
    protected_target_key: Option<&str>,
) -> Option<usize> {
    let mut best_idx: Option<usize> = None;
    let mut best_score = f64::INFINITY;
    let mut best_day = i64::MAX;
    let mut best_target = "";
    for (i, pref) in list.iter().enumerate() {
        if let Some(pk) = protected_target_key {
            if lookup_key(&pref.target_word).as_ref() == pk {
                continue;
            }
        }
        let score = roman_pref_retention_score(pref, now_epoch_day);
        let is_lower = best_idx.is_none()
            || score < best_score
            || (score == best_score && pref.last_used_epoch_day < best_day)
            || (score == best_score
                && pref.last_used_epoch_day == best_day
                && cmp_utf16(&pref.target_word, best_target) == Ordering::Less);
        if is_lower {
            best_idx = Some(i);
            best_score = score;
            best_day = pref.last_used_epoch_day;
            best_target = &pref.target_word;
        }
    }
    best_idx
}

fn enforce_roman_pref_cap(
    prefs: OrderedMap<Vec<RomanizedPreference>>,
    now_epoch_day: i64,
    max_total: usize,
    protected_input_key: Option<&str>,
    protected_target_key: Option<&str>,
) -> OrderedMap<Vec<RomanizedPreference>> {
    let total: usize = prefs.values().map(Vec::len).sum();
    if total <= max_total {
        return prefs;
    }
    let excess = total - max_total;
    let mut all: Vec<(String, String, RomanizedPreference)> = Vec::with_capacity(total);
    for (rk, list) in prefs.iter() {
        for p in list {
            let tk = lookup_key(&p.target_word).into_owned();
            if protected_input_key == Some(rk) && protected_target_key == Some(tk.as_str()) {
                continue;
            }
            all.push((rk.to_owned(), tk, p.clone()));
        }
    }
    all.sort_by(|a, b| {
        let sa = roman_pref_retention_score(&a.2, now_epoch_day);
        let sb = roman_pref_retention_score(&b.2, now_epoch_day);
        sa.total_cmp(&sb)
            .then_with(|| a.2.last_used_epoch_day.cmp(&b.2.last_used_epoch_day))
            .then_with(|| cmp_utf16(&a.0, &b.0))
            .then_with(|| cmp_utf16(&a.1, &b.1))
    });
    let mut victims: HashSet<(String, String)> = HashSet::new();
    for (rk, tk, _) in all.into_iter().take(excess) {
        victims.insert((rk, tk));
    }
    if victims.is_empty() {
        return prefs;
    }
    let mut result = OrderedMap::with_capacity(prefs.len());
    for (rk, list) in prefs.iter() {
        let kept: Vec<RomanizedPreference> = list
            .iter()
            .filter(|p| {
                !victims.contains(&(rk.to_owned(), lookup_key(&p.target_word).into_owned()))
            })
            .cloned()
            .collect();
        if !kept.is_empty() {
            result.insert(rk.to_owned(), kept);
        }
    }
    result
}

fn remove_blocked_from_preferences(
    prefs: &OrderedMap<Vec<RomanizedPreference>>,
    blocked_keys: &HashSet<String>,
) -> Option<OrderedMap<Vec<RomanizedPreference>>> {
    if prefs.is_empty() || blocked_keys.is_empty() {
        return None;
    }
    let mut changed = false;
    let mut result = OrderedMap::with_capacity(prefs.len());
    for (rk, list) in prefs.iter() {
        let kept: Vec<RomanizedPreference> = list
            .iter()
            .filter(|p| !blocked_keys.contains(lookup_key(&p.target_word).as_ref()))
            .cloned()
            .collect();
        if kept.len() != list.len() {
            changed = true;
        }
        if !kept.is_empty() {
            result.insert(rk.to_owned(), kept);
        }
    }
    if changed {
        Some(result)
    } else {
        None
    }
}

fn append_word_usage(
    existing: &OrderedMap<UserWordUsage>,
    current_seq: i64,
    key: &str,
    display: &str,
) -> (OrderedMap<UserWordUsage>, i64) {
    let next_count = existing
        .get(key)
        .map_or(0, |u| u.count)
        .saturating_add(1)
        .min(MAX_USER_WORD_USAGE_COUNT);
    let next_seq = current_seq + 1;
    let mut updated = existing.clone();
    updated.insert_move_to_back(
        key.to_owned(),
        UserWordUsage {
            word: display.to_owned(),
            count: next_count,
            last_used_seq: next_seq,
        },
    );
    updated.truncate_front_to(MAX_USER_WORD_USAGE);
    (updated, next_seq)
}

const fn count_to_bigram_weight(count: u32) -> u16 {
    match count {
        0 => 0,
        1 => 30,
        2 => 50,
        3 => 65,
        4 => 75,
        c => {
            let extra = (c - 4).saturating_mul(5);
            let total = 75u32.saturating_add(extra);
            if total > 100 {
                100
            } else {
                total as u16
            }
        }
    }
}

fn escape_tsv(value: &str) -> Cow<'_, str> {
    if !value
        .bytes()
        .any(|b| b == b'\\' || b == b'\t' || b == b'\n' || b == b'\r')
    {
        return Cow::Borrowed(value);
    }
    let mut sb = String::with_capacity(value.len() + 8);
    for c in value.chars() {
        match c {
            '\\' => sb.push_str("\\\\"),
            '\t' => sb.push_str("\\t"),
            '\n' => sb.push_str("\\n"),
            '\r' => sb.push_str("\\r"),
            _ => sb.push(c),
        }
    }
    Cow::Owned(sb)
}

fn unescape_tsv(value: &str) -> String {
    if !value.contains('\\') {
        return value.to_owned();
    }
    let mut sb = String::with_capacity(value.len());
    let mut chars = value.chars();
    while let Some(c) = chars.next() {
        if c == '\\' {
            if let Some(next) = chars.next() {
                match next {
                    't' => sb.push('\t'),
                    'n' => sb.push('\n'),
                    'r' => sb.push('\r'),
                    '\\' => sb.push('\\'),
                    other => {
                        sb.push('\\');
                        sb.push(other);
                    }
                }
            } else {
                sb.push('\\');
            }
        } else {
            sb.push(c);
        }
    }
    sb
}

/// Single-line fallback matching `AksharDictionaryLoader.parseTsv(line).firstOrNull()`.
fn parse_plain_word_line(line: &str) -> Option<(String, u16)> {
    let trimmed_end = line.trim_end_matches(['\r', '\n', ' ', '\t']);
    let t = kotlin_trim_start(trimmed_end);
    if t.is_empty() || t.starts_with('#') {
        return None;
    }
    let cols: Vec<&str> = if t.contains('\t') {
        t.split('\t').map(kotlin_trim).collect()
    } else {
        t.split(is_kotlin_whitespace)
            .filter(|s| !s.is_empty())
            .collect()
    };
    let raw_word = *cols.first()?;
    if raw_word.is_empty() {
        return None;
    }
    if cols.len() >= 2 {
        let c0 = kotlin_lowercase(cols[0]);
        let c1 = kotlin_lowercase(cols[1]);
        if c0 == "word" && matches!(c1.as_str(), "freq" | "frequency" | "count") {
            return None;
        }
    }
    let word = normalize_devanagari(kotlin_trim(raw_word)).into_owned();
    if word.is_empty() {
        return None;
    }
    let file_freq = cols
        .get(1)
        .filter(|s| !s.is_empty())
        .and_then(|s| s.parse::<i64>().ok())
        .map(|v| v.clamp(1, i32::MAX as i64) as i32);
    let freq = match file_freq {
        Some(f) if f > 1000 => 1000u16,
        Some(f) => f as u16,
        None => 100u16,
    };
    Some((word, freq))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sensitive_token_filter_accepts_and_rejects_expected_tokens() {
        assert!(SensitiveTokenFilter::is_learnable("नेपाल"));
        assert!(SensitiveTokenFilter::is_learnable("गर्\u{200D}यो"));
        assert!(SensitiveTokenFilter::is_learnable("Hello"));
        assert!(SensitiveTokenFilter::is_learnable("don't"));
        assert!(SensitiveTokenFilter::is_learnable("Kathmandu"));
        assert!(SensitiveTokenFilter::is_learnable("NASA"));

        assert!(!SensitiveTokenFilter::is_learnable("क")); // < 2 Devanagari letters
        assert!(!SensitiveTokenFilter::is_learnable("hi")); // < 3 Latin letters
        assert!(!SensitiveTokenFilter::is_learnable("camelCase"));
        assert!(!SensitiveTokenFilter::is_learnable("PASSWORD"));
        assert!(!SensitiveTokenFilter::is_learnable("deadbeef"));
        assert!(!SensitiveTokenFilter::is_learnable("ABCDEF"));
        assert!(!SensitiveTokenFilter::is_learnable("123456"));
        assert!(!SensitiveTokenFilter::is_learnable("user@example.com"));
        assert!(!SensitiveTokenFilter::is_learnable("nepalनेपाल"));
        assert!(!SensitiveTokenFilter::is_learnable("bcdfgh"));
    }

    #[test]
    fn normalizer_handles_eyelash_ra_and_orphan_joiners() {
        let alt = "ग\u{0931}\u{094D}यो";
        let pref = "ग\u{0930}\u{094D}\u{200D}यो";
        // Display preserves explicit eyelash-ra encoding.
        assert_eq!(PersonalizationNormalizer::normalize_display(alt), alt);
        // Lookup key unifies eyelash-ra.
        assert_eq!(PersonalizationNormalizer::lookup_key(alt), pref);
        assert_eq!(PersonalizationNormalizer::lookup_key(pref), pref);
        // Orphan joiners stripped, medial joiner preserved.
        assert_eq!(
            PersonalizationNormalizer::normalize_display("\u{200D}गर्\u{200D}यो\u{200C}"),
            pref
        );
        assert_eq!(
            PersonalizationNormalizer::roman_input_key("  HaMrO "),
            "hamro"
        );
    }

    #[test]
    fn overlay_staging_promotion_and_rollback() {
        let overlay = UserLexiconOverlay::new();
        assert!(!overlay.record_confirmed_word("कुनैशब्द", false, false, 100, false, None));
        assert!(!overlay.snapshot().is_personal_word("कुनैशब्द"));
        assert!(!overlay.record_confirmed_word("कुनैशब्द", false, false, 100, false, None));
        assert!(overlay.record_confirmed_word("कुनैशब्द", false, false, 100, false, None));
        assert!(overlay.snapshot().is_personal_word("कुनैशब्द"));
        assert!(overlay.rollback_word_confirmation("कुनैशब्द", false, false));
        assert!(!overlay.snapshot().is_personal_word("कुनैशब्द"));
        assert_eq!(overlay.snapshot().staged_word_list().len(), 1);
    }

    #[test]
    fn overlay_romanized_choice_and_tsv_roundtrip() {
        let overlay = UserLexiconOverlay::new();
        assert!(overlay.record_romanized_preference("hamro", "हाम्रो", false, 10, false));
        assert!(overlay.record_romanized_preference("hamro", "हाम्रो", false, 10, false));
        assert!(overlay.record_romanized_preference("hamro", "हाम्रो", false, 10, false));
        let snap = overlay.snapshot();
        let choice = snap.romanized_choice("hamro").expect("choice exists");
        assert!(choice.is_confirmed());
        assert_eq!(choice.target_word, "हाम्रो");

        let mut scores = vec![(String::from("हम्रो"), 10.0), (String::from("हाम्रो"), 8.0)];
        snap.apply_romanized_choice("hamro", &mut scores);
        assert!((scores[1].1 - 10.5).abs() < 1e-9);

        let tsv = overlay.export_learned_state_tsv(true);
        let overlay2 = UserLexiconOverlay::new();
        assert!(overlay2.import_learned_state_tsv(&tsv) > 0);
        assert_eq!(overlay2.export_learned_state_tsv(true), tsv);
    }
}
