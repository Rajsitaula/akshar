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

//! Context classification and Romanized previous-word context tables (`AKCC`).
//!
//! Mirrors `context/PreviousWordKind.kt`, `context/RomanContextClassTable.kt`,
//! and `context/RomanContextRule.kt`.

use std::collections::{HashMap, HashSet};

use crate::error::{CoreError, CoreResult};
use crate::intelligence::morphology::{MorphTag, NepaliMorphology, NominalMorphology, RootClass};
use crate::intelligence::verb_forms::NepaliWordForms;
use crate::text::{cmp_utf16, contains_devanagari, crc32, kotlin_trim, normalize_devanagari};
use crate::traits::NepaliLexiconStore;
use crate::translit::numbers::{
    is_digit as is_any_digit, is_follower as is_number_follower, value_of as value_of_number_token,
};

// -----------------------------------------------------------------------------
// PreviousWordKind & PreviousWordKinds (mirrors context/PreviousWordKind.kt)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum PreviousWordKind {
    Number = 0,
    Marked = 1,
    Verb = 2,
    Other = 3,
}

impl PreviousWordKind {
    pub const COUNT: usize = 4;
    pub const ALL: [Self; 4] = [Self::Number, Self::Marked, Self::Verb, Self::Other];

    pub const fn ordinal(self) -> usize {
        self as usize
    }
}

pub struct PreviousWordKinds;

impl PreviousWordKinds {
    pub const NUMBER_TOKEN: &'static str = "<num>";

    pub fn of(
        previous: &str,
        lexicon: &dyn NepaliLexiconStore,
        morphology: &NepaliMorphology,
    ) -> PreviousWordKind {
        let Some(text) = Self::letters_of(previous) else {
            return PreviousWordKind::Number;
        };
        if text.is_empty() {
            PreviousWordKind::Other
        } else {
            Self::of_word(text, lexicon, morphology)
        }
    }

    pub fn is_number(previous: &str) -> bool {
        let Some(text) = Self::letters_of(previous) else {
            return true;
        };
        if text.is_empty() {
            return false;
        }
        let norm = normalize_devanagari(text);
        let word = NepaliWordForms::lookup_key(&norm);
        contains_devanagari(&word) && Self::is_number_word(&word)
    }

    pub fn context_token(previous: &str) -> Option<String> {
        let Some(text) = Self::letters_of(previous) else {
            return Some(Self::NUMBER_TOKEN.to_owned());
        };
        if text.is_empty() {
            return None;
        }
        let norm = normalize_devanagari(text);
        let word = NepaliWordForms::lookup_key(&norm);
        if contains_devanagari(&word) {
            Some(word.into_owned())
        } else {
            None
        }
    }

    fn letters_of(previous: &str) -> Option<&str> {
        let text = kotlin_trim(previous);
        if text.is_empty() {
            return Some("");
        }
        if text == Self::NUMBER_TOKEN {
            return None;
        }
        let mut last_digit_end: Option<usize> = None;
        for (idx, c) in text.char_indices() {
            if is_any_digit(c) {
                last_digit_end = Some(idx + c.len_utf8());
            }
        }
        let Some(after_digit) = last_digit_end else {
            return Some(text);
        };
        for (rel_idx, c) in text[after_digit..].char_indices() {
            if Self::is_letter(c) {
                return Some(&text[after_digit + rel_idx..]);
            }
        }
        None
    }

    #[inline]
    const fn is_letter(c: char) -> bool {
        c >= '\u{0900}' && c <= '\u{097F}' && !is_any_digit(c)
    }

    fn is_number_word(word: &str) -> bool {
        !NominalMorphology::is_particle_or_copula(word)
            && (NominalMorphology::is_numeral_root(word) || value_of_number_token(word).is_some())
    }

    fn of_word(
        text: &str,
        lexicon: &dyn NepaliLexiconStore,
        morphology: &NepaliMorphology,
    ) -> PreviousWordKind {
        let norm = normalize_devanagari(text);
        let word = NepaliWordForms::lookup_key(&norm);
        if !contains_devanagari(&word) {
            return PreviousWordKind::Other;
        }
        if NominalMorphology::is_particle_or_copula(&word) {
            return if NominalMorphology::bound_marker(&word).is_some() {
                PreviousWordKind::Marked
            } else {
                PreviousWordKind::Other
            };
        }
        if Self::is_number_word(&word) {
            return PreviousWordKind::Number;
        }
        let rec = morphology.recognise_rich(&word, lexicon, None, false, true);
        let Some(ref analysis) = rec.analysis else {
            return PreviousWordKind::Other;
        };
        if analysis.root_class == RootClass::Marker {
            return PreviousWordKind::Marked;
        }
        if analysis.verb.is_some() {
            return PreviousWordKind::Verb;
        }
        for morph in &analysis.morphs {
            if matches!(
                morph.tag,
                MorphTag::Case | MorphTag::Postposition | MorphTag::Plural
            ) {
                return PreviousWordKind::Marked;
            }
        }
        PreviousWordKind::Other
    }
}

// -----------------------------------------------------------------------------
// RomanContextClassTable (mirrors context/RomanContextClassTable.kt)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum ContextTableRows {
    WordByKind = 0,
    WordAfterWord = 1,
}

impl ContextTableRows {
    fn from_byte(b: u8) -> Option<Self> {
        match b {
            0 => Some(Self::WordByKind),
            1 => Some(Self::WordAfterWord),
            _ => None,
        }
    }
}

#[derive(Debug, Clone)]
pub struct RomanContextClassTable {
    hashes: Vec<u32>,
    values: Vec<i8>,
    kinds: usize,
    steps_per_unit: u8,
    rows: ContextTableRows,
    size_bytes: usize,
}

impl RomanContextClassTable {
    pub const VERSION: u8 = 1;
    pub const STEPS_PER_UNIT: u8 = 16;
    const HEADER_BYTES: usize = 12;
    const MAGIC: &'static [u8; 4] = b"AKCC";
    const FNV_START: u32 = 0x811c_9dc5;
    const FNV_PRIME: u32 = 16_777_619;

    pub fn rows(&self) -> ContextTableRows {
        self.rows
    }

    pub fn size(&self) -> usize {
        self.hashes.len()
    }

    pub fn size_bytes(&self) -> usize {
        self.size_bytes
    }

    pub fn preference(&self, word: &str, kind: PreviousWordKind) -> f64 {
        if self.rows != ContextTableRows::WordByKind || kind.ordinal() >= self.kinds {
            return 0.0;
        }
        match self.row_of(Self::hash_of(word)) {
            Some(row) => {
                f64::from(self.values[row * self.kinds + kind.ordinal()])
                    / f64::from(self.steps_per_unit)
            }
            None => 0.0,
        }
    }

    pub fn pair_preference(&self, previous: &str, word: &str) -> f64 {
        if self.rows != ContextTableRows::WordAfterWord {
            return 0.0;
        }
        match self.row_of(Self::hash_of_pair(previous, word)) {
            Some(row) => f64::from(self.values[row * self.kinds]) / f64::from(self.steps_per_unit),
            None => 0.0,
        }
    }

    pub fn contains(&self, word: &str) -> bool {
        self.rows == ContextTableRows::WordByKind && self.row_of(Self::hash_of(word)).is_some()
    }

    fn row_of(&self, hash: u32) -> Option<usize> {
        self.hashes.binary_search(&hash).ok()
    }

    /// FNV-1a over the UTF-16 code units of `NepaliWordForms.lookupKey(word)`.
    pub fn hash_of(word: &str) -> u32 {
        let key = NepaliWordForms::lookup_key(word);
        Self::hash_into(Self::FNV_START, &key)
    }

    /// FNV-1a over `lookupKey(previous) + " " + lookupKey(word)`.
    pub fn hash_of_pair(previous: &str, word: &str) -> u32 {
        let p = NepaliWordForms::lookup_key(previous);
        let w = NepaliWordForms::lookup_key(word);
        let first = Self::hash_into(Self::FNV_START, &p);
        let spaced = Self::hash_into(first, " ");
        Self::hash_into(spaced, &w)
    }

    fn hash_into(start: u32, text: &str) -> u32 {
        let mut hash = start;
        for u in text.encode_utf16() {
            hash = (hash ^ u32::from(u & 0xFF)).wrapping_mul(Self::FNV_PRIME);
            hash = (hash ^ u32::from(u >> 8)).wrapping_mul(Self::FNV_PRIME);
        }
        hash
    }

    /// Parses and validates an `AKCC` binary table.
    pub fn load(bytes: &[u8]) -> CoreResult<Self> {
        if bytes.len() < Self::HEADER_BYTES + 4 {
            return Err(CoreError::InvalidFormat {
                format: "AKCC",
                detail: String::from("context table: too short"),
            });
        }
        if &bytes[0..4] != Self::MAGIC {
            return Err(CoreError::InvalidFormat {
                format: "AKCC",
                detail: String::from("context table: not an AKCC file"),
            });
        }
        if bytes[4] != Self::VERSION {
            return Err(CoreError::InvalidFormat {
                format: "AKCC",
                detail: format!("context table: version {}", bytes[4] as i8),
            });
        }
        let kinds = usize::from(bytes[5]);
        let steps = bytes[6];
        let rows = ContextTableRows::from_byte(bytes[7]);
        let Some(rows) = rows else {
            return Err(CoreError::InvalidFormat {
                format: "AKCC",
                detail: String::from("context table: bad header"),
            });
        };
        if !(1..=PreviousWordKind::COUNT).contains(&kinds) || steps == 0 || (steps as i8) <= 0 {
            return Err(CoreError::InvalidFormat {
                format: "AKCC",
                detail: String::from("context table: bad header"),
            });
        }
        if rows == ContextTableRows::WordAfterWord && kinds != 1 {
            return Err(CoreError::InvalidFormat {
                format: "AKCC",
                detail: String::from("context table: a pair row has one value"),
            });
        }
        let raw_count = i32::from_le_bytes([bytes[8], bytes[9], bytes[10], bytes[11]]);
        if raw_count < 0 {
            return Err(CoreError::InvalidFormat {
                format: "AKCC",
                detail: format!("context table: length does not match {raw_count} rows"),
            });
        }
        let count_u64 = raw_count as u64;
        let expected_len = (Self::HEADER_BYTES as u64)
            .checked_add(count_u64.checked_mul(4 + kinds as u64).ok_or_else(|| {
                CoreError::InvalidFormat {
                    format: "AKCC",
                    detail: String::from("context table: size overflow"),
                }
            })?)
            .and_then(|v| v.checked_add(4))
            .ok_or_else(|| CoreError::InvalidFormat {
                format: "AKCC",
                detail: String::from("context table: size overflow"),
            })?;
        if (bytes.len() as u64) != expected_len {
            return Err(CoreError::InvalidFormat {
                format: "AKCC",
                detail: format!("context table: length does not match {raw_count} rows"),
            });
        }
        let end = bytes.len() - 4;
        let expected_crc =
            u32::from_le_bytes([bytes[end], bytes[end + 1], bytes[end + 2], bytes[end + 3]]);
        let actual_crc = crc32(&bytes[..end]);
        if actual_crc != expected_crc {
            return Err(CoreError::ChecksumMismatch {
                format: "AKCC",
                expected: expected_crc,
                actual: actual_crc,
            });
        }
        let count = usize::try_from(raw_count).map_err(|_| CoreError::InvalidFormat {
            format: "AKCC",
            detail: String::from("context table: count exceeds address space"),
        })?;
        let mut hashes = Vec::with_capacity(count);
        for i in 0..count {
            let off = Self::HEADER_BYTES + i * 4;
            let h =
                u32::from_le_bytes([bytes[off], bytes[off + 1], bytes[off + 2], bytes[off + 3]]);
            if i > 0 && hashes[i - 1] >= h {
                return Err(CoreError::InvalidFormat {
                    format: "AKCC",
                    detail: String::from("context table: order"),
                });
            }
            hashes.push(h);
        }
        let values_start = Self::HEADER_BYTES + count * 4;
        let values: Vec<i8> = bytes[values_start..end].iter().map(|&b| b as i8).collect();
        Ok(Self {
            hashes,
            values,
            kinds,
            steps_per_unit: steps,
            rows,
            size_bytes: bytes.len(),
        })
    }

    pub fn load_or_none(bytes: &[u8]) -> Option<Self> {
        Self::load(bytes).ok()
    }

    pub fn write(
        rows: &HashMap<String, [f64; PreviousWordKind::COUNT]>,
        mut dropped: Option<&mut Vec<String>>,
    ) -> Vec<u8> {
        let mut keys: Vec<&String> = rows.keys().collect();
        keys.sort_by(|a, b| cmp_utf16(a, b));
        let mut by_hash: HashMap<u32, &str> = HashMap::new();
        let mut collided: HashSet<u32> = HashSet::new();
        for word in keys {
            let hash = Self::hash_of(word);
            if let Some(&other) = by_hash.get(&hash) {
                if NepaliWordForms::lookup_key(other) != NepaliWordForms::lookup_key(word) {
                    collided.insert(hash);
                    if let Some(ref mut d) = dropped {
                        d.push(word.clone());
                        if !d.iter().any(|x| x == other) {
                            d.push(other.to_owned());
                        }
                    }
                }
            } else {
                by_hash.insert(hash, word.as_str());
            }
        }
        for hash in collided {
            by_hash.remove(&hash);
        }
        let by_hash_vals: HashMap<u32, Vec<f64>> = by_hash
            .into_iter()
            .map(|(h, w)| (h, rows[w].to_vec()))
            .collect();
        Self::encode_file(
            ContextTableRows::WordByKind,
            PreviousWordKind::COUNT,
            &by_hash_vals,
        )
    }

    pub fn write_pairs(
        rows: &HashMap<(String, String), f64>,
        mut dropped: Option<&mut Vec<(String, String)>>,
    ) -> Vec<u8> {
        let mut pairs: Vec<&(String, String)> = rows.keys().collect();
        pairs.sort_by(|a, b| cmp_utf16(&a.0, &b.0).then_with(|| cmp_utf16(&a.1, &b.1)));
        let mut by_hash: HashMap<u32, &(String, String)> = HashMap::new();
        let mut collided: HashSet<u32> = HashSet::new();
        for pair in pairs {
            let hash = Self::hash_of_pair(&pair.0, &pair.1);
            if let Some(&other) = by_hash.get(&hash) {
                let f_other = (
                    NepaliWordForms::lookup_key(&other.0),
                    NepaliWordForms::lookup_key(&other.1),
                );
                let f_pair = (
                    NepaliWordForms::lookup_key(&pair.0),
                    NepaliWordForms::lookup_key(&pair.1),
                );
                if f_other != f_pair {
                    collided.insert(hash);
                    if let Some(ref mut d) = dropped {
                        d.push(pair.clone());
                        if !d.iter().any(|x| x == other) {
                            d.push(other.clone());
                        }
                    }
                }
            } else {
                by_hash.insert(hash, pair);
            }
        }
        for hash in collided {
            by_hash.remove(&hash);
        }
        let by_hash_vals: HashMap<u32, Vec<f64>> = by_hash
            .into_iter()
            .map(|(h, p)| (h, vec![rows[p]]))
            .collect();
        Self::encode_file(ContextTableRows::WordAfterWord, 1, &by_hash_vals)
    }

    fn encode_file(
        kind: ContextTableRows,
        columns: usize,
        by_hash: &HashMap<u32, Vec<f64>>,
    ) -> Vec<u8> {
        let mut order: Vec<u32> = by_hash.keys().copied().collect();
        order.sort_unstable();
        let mut out = vec![0u8; Self::HEADER_BYTES + order.len() * (4 + columns) + 4];
        out[0..4].copy_from_slice(Self::MAGIC);
        out[4] = Self::VERSION;
        out[5] = columns as u8;
        out[6] = Self::STEPS_PER_UNIT;
        out[7] = kind as u8;
        out[8..12].copy_from_slice(&(order.len() as u32).to_le_bytes());
        for (i, &hash) in order.iter().enumerate() {
            let h_off = Self::HEADER_BYTES + i * 4;
            out[h_off..h_off + 4].copy_from_slice(&hash.to_le_bytes());
            let row = &by_hash[&hash];
            for (k, &val) in row.iter().enumerate().take(columns) {
                let steps = (val * f64::from(Self::STEPS_PER_UNIT))
                    .round_ties_even()
                    .clamp(-128.0, 127.0) as i8;
                out[Self::HEADER_BYTES + order.len() * 4 + i * columns + k] = steps as u8;
            }
        }
        let end = out.len() - 4;
        let checksum = crc32(&out[..end]);
        out[end..].copy_from_slice(&checksum.to_le_bytes());
        out
    }
}

// -----------------------------------------------------------------------------
// RomanContextConfig & RomanContextRule (mirrors context/RomanContextRule.kt)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq)]
pub struct RomanContextConfig {
    pub weight: f64,
    pub cap: f64,
    pub kinds: [bool; PreviousWordKind::COUNT],
    pub number_follower_boost: f64,
    pub pair_weight: f64,
    pub pair_cap: f64,
}

impl Default for RomanContextConfig {
    fn default() -> Self {
        Self {
            weight: Self::DEFAULT_WEIGHT,
            cap: Self::DEFAULT_CAP,
            kinds: [true; PreviousWordKind::COUNT],
            number_follower_boost: Self::DEFAULT_NUMBER_FOLLOWER_BOOST,
            pair_weight: Self::DEFAULT_PAIR_WEIGHT,
            pair_cap: Self::DEFAULT_PAIR_CAP,
        }
    }
}

impl RomanContextConfig {
    pub const DEFAULT_WEIGHT: f64 = 0.0;
    pub const DEFAULT_CAP: f64 = 2.0;
    pub const DEFAULT_NUMBER_FOLLOWER_BOOST: f64 = 0.1;
    pub const DEFAULT_PAIR_WEIGHT: f64 = 0.0;
    pub const DEFAULT_PAIR_CAP: f64 = 2.0;
    pub const FREQUENCY_SCORE_WEIGHT: f64 = 1.2;

    pub fn is_active(&self) -> bool {
        self.weight > 0.0 || self.number_follower_boost > 0.0 || self.pair_weight > 0.0
    }

    pub fn number_follower_boost_for(frequency_score_weight: f64) -> f64 {
        Self::DEFAULT_NUMBER_FOLLOWER_BOOST * frequency_score_weight / Self::FREQUENCY_SCORE_WEIGHT
    }
}

#[derive(Debug, Clone, Default)]
pub struct RomanContextRule {
    pub table: Option<RomanContextClassTable>,
    pub config: RomanContextConfig,
    pub pair_table: Option<RomanContextClassTable>,
}

impl RomanContextRule {
    pub fn new(
        table: Option<RomanContextClassTable>,
        config: RomanContextConfig,
        pair_table: Option<RomanContextClassTable>,
    ) -> Self {
        Self {
            table,
            config,
            pair_table,
        }
    }

    pub fn for_field(&self, suggestions_allowed: bool) -> Self {
        if suggestions_allowed {
            self.clone()
        } else {
            Self::default()
        }
    }

    /// Adds the rule's shifts to `scores` in place (`RomanContextRule.apply`).
    pub fn apply(
        &self,
        scores: &mut [(String, f64)],
        previous: Option<&str>,
        lexicon: &dyn NepaliLexiconStore,
        morphology: &NepaliMorphology,
    ) {
        let Some(previous) = previous else {
            return;
        };
        if scores.len() < 2 || !self.config.is_active() {
            return;
        }
        let pairs = if self.config.pair_weight > 0.0 {
            self.pair_table.as_ref()
        } else {
            None
        };
        let context = pairs.and_then(|_| PreviousWordKinds::context_token(previous));
        let use_table = self.config.weight > 0.0 && self.table.is_some();
        let kind = if use_table {
            Some(PreviousWordKinds::of(previous, lexicon, morphology))
        } else {
            None
        };
        let asked = match kind {
            Some(k) if self.config.kinds[k.ordinal()] => self.table.as_ref(),
            _ => None,
        };
        let after_number = match kind {
            Some(k) => k == PreviousWordKind::Number,
            None => PreviousWordKinds::is_number(previous),
        };
        let boost_followers = self.config.number_follower_boost > 0.0 && after_number;
        if asked.is_none() && !boost_followers && context.is_none() {
            return;
        }
        for (word, score) in scores.iter_mut() {
            if !contains_devanagari(word) {
                continue;
            }
            let mut shift = 0.0f64;
            if let (Some(tbl), Some(k)) = (asked, kind) {
                let preference = tbl.preference(word, k);
                if preference != 0.0 {
                    shift +=
                        self.config.weight * preference.clamp(-self.config.cap, self.config.cap);
                }
            }
            if boost_followers && is_number_follower(word) {
                shift += self.config.number_follower_boost;
            }
            if let (Some(pt), Some(ref ctx)) = (pairs, &context) {
                let preference = pt.pair_preference(ctx, word);
                if preference > 0.0 {
                    shift += self.config.pair_weight * preference.min(self.config.pair_cap);
                }
            }
            if shift != 0.0 {
                *score += shift;
            }
        }
    }

    pub fn shift_of(
        &self,
        word: &str,
        previous: &str,
        lexicon: &dyn NepaliLexiconStore,
        morphology: &NepaliMorphology,
    ) -> f64 {
        let mut scores = [(word.to_owned(), 0.0), (String::new(), 0.0)];
        self.apply(&mut scores, Some(previous), lexicon, morphology);
        scores[0].1
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn akcc_roundtrip_and_corruption_handling() {
        let mut rows = HashMap::new();
        rows.insert(String::from("जना"), [2.5, -1.0, 0.0, -0.5]);
        rows.insert(String::from("घर"), [-0.25, 0.75, 0.5, 0.125]);
        let bytes = RomanContextClassTable::write(&rows, None);
        let tbl = RomanContextClassTable::load(&bytes).expect("valid AKCC");
        assert_eq!(tbl.size(), 2);
        assert!(tbl.contains("जना"));
        assert!((tbl.preference("जना", PreviousWordKind::Number) - 2.5).abs() < 1e-9);
        assert!((tbl.preference("घर", PreviousWordKind::Marked) - 0.75).abs() < 1e-9);

        let mut bad = bytes.clone();
        bad[12] ^= 0xFF;
        assert!(matches!(
            RomanContextClassTable::load(&bad),
            Err(CoreError::ChecksumMismatch { format: "AKCC", .. })
        ));
        assert!(RomanContextClassTable::load(&bytes[..8]).is_err());
    }

    #[test]
    fn previous_word_kind_numbers_and_tokens() {
        assert!(PreviousWordKinds::is_number("१०"));
        assert!(PreviousWordKinds::is_number("2081"));
        assert!(PreviousWordKinds::is_number("पाँच"));
        assert!(PreviousWordKinds::is_number("धेरै"));
        assert!(!PreviousWordKinds::is_number("छ")); // copula takes precedence over 6
        assert!(!PreviousWordKinds::is_number("१०मा"));
        assert_eq!(
            PreviousWordKinds::context_token("१०").as_deref(),
            Some("<num>")
        );
        assert_eq!(
            PreviousWordKinds::context_token("१०मा").as_deref(),
            Some("मा")
        );
    }
}
