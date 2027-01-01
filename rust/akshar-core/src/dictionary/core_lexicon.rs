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

//! Core Nepali lexicon combining starter entries/bigrams/trigrams, `AKD1` binary lexicon,
//! correction aliases, Roman spellings, eligibility rules, and misspelling index.
//!
//! Mirrored from `NepaliCoreLexicon.kt` and `AksharDictionaryLoader.kt`.

use std::cmp::Ordering;
use std::collections::{HashMap, HashSet};
use std::sync::OnceLock;

use crate::dictionary::akd::{AkdLexicon, DictionaryRow, MAX_FREQUENCY, RECOGNITION_TAIL_FLAGS};
use crate::dictionary::aliases::LexiconAliasTable;
use crate::dictionary::eligibility::{merge_flags, EligibilityTable};
use crate::dictionary::misspelling::MisspellingIndex;
use crate::dictionary::starter_data::{NEPALI_BIGRAMS, NEPALI_ENTRY_CHUNKS, NEPALI_TRIGRAMS};
use crate::text::{
    canonical_word, contains_devanagari, devanagari_skeleton, kotlin_lines, loose_key,
    loose_key_with_mode, loose_keys, romanize, similarity_with_bufs, single_vowel_roman, skeleton,
    utf16_cmp, ANUSVARA, CANDRABINDU,
};
use crate::traits::{NepaliLexiconStore, OverlayView};
pub use crate::types::RomanMatch;
use crate::types::{
    CandidateUse, EligibilityConfig, LexiconAlias, LexiconEligibility, LexiconEntry,
    LexiconFeature, MisspellingMatch, FLAG_EXTENDED_VOCABULARY,
};

/// Default minimum frequency for swipe vocabulary (`MorphWeights.FLOOR + 1 = 5`).
pub const SWIPE_MIN_FREQUENCY: u16 = 5;

/// Default frequency for TSV dictionary rows lacking a frequency column.
pub const DEFAULT_TSV_FREQUENCY: u16 = 100;

/// Header prefix for `tools/dict-pipeline` TSV files.
pub const AKSHAR_DICT_V1_HEADER: &str = "# akshar-dict-v1";

/// Maximum quantized frequency in `akshar-dict-v1` TSV files.
pub const AKSHAR_DICT_V1_SCALE_MAX: u32 = 255;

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
const MIN_MATCH_QUALITY: f64 = 0.6;
const TOP_K_SELECTION_MAX: usize = 64;

/// A bigram record (`NepaliCoreLexicon.Bigram`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Bigram {
    pub previous: String,
    pub next: String,
    pub weight: u16,
}

/// A trigram record (`NepaliCoreLexicon.Trigram`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Trigram {
    pub prev_prev: String,
    pub previous: String,
    pub next: String,
    pub weight: u16,
}

#[derive(Debug)]
struct RomanIndex {
    romanization: HashMap<String, String>,
    loose_keys_by_idx: Vec<Vec<String>>,
    loose_index: HashMap<String, Vec<usize>>,
    skeleton_index: HashMap<String, Vec<usize>>,
    sorted_loose_keys: Vec<(String, usize)>,
    misspellings: MisspellingIndex,
}

/// Read-only Nepali lexicon combining starter entries, optional `AKD1` binary lexicon,
/// correction aliases, Roman spellings, bigrams, and trigrams (`NepaliCoreLexicon.kt`).
#[derive(Debug)]
pub struct CoreLexicon {
    by_word: HashMap<String, usize>,
    entries: Vec<LexiconEntry>,
    sorted_words: Vec<String>,
    /// Preserves insertion order per `previous` (matching Kotlin's `LinkedHashMap`).
    bigrams_by_previous: HashMap<String, Vec<(String, u16)>>,
    /// Preserves insertion order per `(prev_prev, previous)` (matching Kotlin's `LinkedHashMap`).
    trigrams_by_context: HashMap<String, HashMap<String, Vec<(String, u16)>>>,
    binary: Option<AkdLexicon>,
    roman_index: OnceLock<RomanIndex>,
    eligibility: EligibilityConfig,
    elig_table: EligibilityTable,
    aliases: LexiconAliasTable,
}

impl CoreLexicon {
    /// Builds the default built-in starter lexicon (`NepaliCoreLexicon.default()`).
    pub fn starter() -> Self {
        let mut raw_entries = Vec::with_capacity(2048);
        for chunk in NEPALI_ENTRY_CHUNKS {
            parse_starter_entries_into(chunk, &mut raw_entries);
        }
        let raw_bigrams = parse_starter_bigrams(NEPALI_BIGRAMS);
        let raw_trigrams = parse_starter_trigrams(NEPALI_TRIGRAMS);
        Self::new(
            raw_entries,
            raw_bigrams,
            raw_trigrams,
            None,
            EligibilityConfig::default(),
            LexiconAliasTable::empty(),
        )
    }

    /// Parses a lexicon from starter-format text (`NepaliCoreLexicon.fromText`).
    pub fn from_text(entries_text: &str, bigrams_text: &str, trigrams_text: &str) -> Self {
        let mut raw_entries = Vec::new();
        parse_starter_entries_into(entries_text, &mut raw_entries);
        let raw_bigrams = parse_starter_bigrams(bigrams_text);
        let raw_trigrams = parse_starter_trigrams(trigrams_text);
        Self::new(
            raw_entries,
            raw_bigrams,
            raw_trigrams,
            None,
            EligibilityConfig::default(),
            LexiconAliasTable::empty(),
        )
    }

    /// Constructs a lexicon from explicit entries, bigrams, trigrams, binary index, eligibility, and aliases.
    pub fn new(
        raw_entries: Vec<LexiconEntry>,
        raw_bigrams: Vec<Bigram>,
        raw_trigrams: Vec<Trigram>,
        binary: Option<AkdLexicon>,
        eligibility: EligibilityConfig,
        aliases: LexiconAliasTable,
    ) -> Self {
        let elig_table = EligibilityTable::new(&eligibility);
        let mut merged: HashMap<String, LexiconEntry> = HashMap::with_capacity(raw_entries.len());
        for e in raw_entries {
            match merged.get_mut(&e.word) {
                None => {
                    merged.insert(e.word.clone(), e);
                }
                Some(old) => {
                    let e_ext = e.is_extended_vocabulary();
                    let e_flags = e.flags;
                    old.frequency = old.frequency.max(e.frequency);
                    for a in e.aliases {
                        if !old.aliases.contains(&a) {
                            old.aliases.push(a);
                        }
                    }
                    let both_ext = old.is_extended_vocabulary() && e_ext;
                    old.flags = merge_flags(old.flags, e_flags, both_ext);
                }
            }
        }

        let mut entries: Vec<LexiconEntry> = merged.into_values().collect();
        entries.sort_by(|a, b| compare_entries(&elig_table, a, b));

        let mut by_word = HashMap::with_capacity(entries.len());
        let mut sorted_words = Vec::with_capacity(entries.len());
        for (idx, e) in entries.iter().enumerate() {
            by_word.insert(e.word.clone(), idx);
            sorted_words.push(e.word.clone());
        }
        sorted_words.sort_by(|a, b| utf16_cmp(a, b));

        let mut bigrams_by_previous: HashMap<String, Vec<(String, u16)>> = HashMap::new();
        for b in raw_bigrams {
            let list = bigrams_by_previous.entry(b.previous).or_default();
            if let Some(existing) = list.iter_mut().find(|(n, _)| *n == b.next) {
                existing.1 = existing.1.max(b.weight);
            } else {
                list.push((b.next, b.weight));
            }
        }

        let mut trigrams_by_context: HashMap<String, HashMap<String, Vec<(String, u16)>>> =
            HashMap::new();
        for t in raw_trigrams {
            let by_prev = trigrams_by_context.entry(t.prev_prev).or_default();
            let list = by_prev.entry(t.previous).or_default();
            if let Some(existing) = list.iter_mut().find(|(n, _)| *n == t.next) {
                existing.1 = existing.1.max(t.weight);
            } else {
                list.push((t.next, t.weight));
            }
        }

        let binary = binary.map(|b| b.with_eligibility(&eligibility));

        Self {
            by_word,
            entries,
            sorted_words,
            bigrams_by_previous,
            trigrams_by_context,
            binary,
            roman_index: OnceLock::new(),
            eligibility,
            elig_table,
            aliases,
        }
    }

    /// Attaches an `AKD1` binary lexicon (`NepaliCoreLexicon.withBinaryIndex`).
    pub fn with_binary_index(mut self, binary: AkdLexicon) -> Self {
        self.binary = Some(binary.with_eligibility(&self.eligibility));
        self
    }

    /// Attaches an alias + Roman spelling table (`NepaliCoreLexicon.withAliases`).
    pub fn with_aliases(mut self, aliases: LexiconAliasTable) -> Self {
        self.aliases = aliases;
        self
    }

    /// Applies a new eligibility configuration, re-sorting entries if their rank order changed.
    pub fn with_eligibility(mut self, config: EligibilityConfig) -> Self {
        if config == self.eligibility {
            return self;
        }
        let new_table = EligibilityTable::new(&config);
        let old_words: Vec<String> = self.entries.iter().map(|e| e.word.clone()).collect();
        self.entries
            .sort_by(|a, b| compare_entries(&new_table, a, b));
        let same_order = self
            .entries
            .iter()
            .zip(old_words.iter())
            .all(|(e, w)| e.word == *w);
        if !same_order {
            self.by_word.clear();
            for (idx, e) in self.entries.iter().enumerate() {
                self.by_word.insert(e.word.clone(), idx);
            }
            self.roman_index = OnceLock::new();
        }
        self.binary = self.binary.map(|b| b.with_eligibility(&config));
        self.eligibility = config;
        self.elig_table = new_table;
        self
    }

    /// Merges Devanagari TSV rows into this lexicon (`AksharDictionaryLoader.mergeIntoNepaliLexicon`).
    pub fn merge_rows(&self, rows: &[DictionaryRow], override_frequencies: bool) -> Self {
        let mut merged: HashMap<String, LexiconEntry> =
            HashMap::with_capacity(self.entries.len() + rows.len());
        for e in &self.entries {
            merged.insert(e.word.clone(), e.clone());
        }
        for r in rows {
            let word = canonical_word(r.word.trim()).into_owned();
            if word.is_empty() || !contains_devanagari(&word) {
                continue;
            }
            let freq = r.frequency.clamp(1, MAX_FREQUENCY);
            match merged.get_mut(&word) {
                None => {
                    merged.insert(
                        word.clone(),
                        LexiconEntry {
                            word,
                            frequency: freq,
                            aliases: Vec::new(),
                            flags: r.flags,
                        },
                    );
                }
                Some(old) => {
                    if override_frequencies {
                        old.frequency = freq;
                        old.flags = r.flags;
                    } else {
                        old.frequency = old.frequency.max(freq);
                        let ext = old.is_extended_vocabulary() || r.is_extended_vocabulary();
                        old.flags = merge_flags(r.flags, old.flags, ext);
                    }
                }
            }
        }
        Self::new(
            merged.into_values().collect(),
            self.bigrams(),
            self.trigrams(),
            self.binary.clone(),
            self.eligibility.clone(),
            self.aliases.clone(),
        )
    }

    /// Eagerly builds the lazy Romanized phonetic index off the typing path.
    pub fn warm_up_indexes(&self) {
        let _ = self.roman_index();
    }

    /// Returns the attached `AKD1` binary lexicon, if any.
    pub fn binary_index(&self) -> Option<&AkdLexicon> {
        self.binary.as_ref()
    }

    /// Returns the attached alias table.
    pub fn alias_table(&self) -> &LexiconAliasTable {
        &self.aliases
    }

    pub fn bigram_count(&self) -> usize {
        self.bigrams_by_previous.values().map(Vec::len).sum()
    }

    pub fn trigram_count(&self) -> usize {
        self.trigrams_by_context
            .values()
            .flat_map(HashMap::values)
            .map(Vec::len)
            .sum()
    }

    pub fn bigrams(&self) -> Vec<Bigram> {
        let mut out = Vec::with_capacity(self.bigram_count());
        for (prev, list) in &self.bigrams_by_previous {
            for (next, weight) in list {
                out.push(Bigram {
                    previous: prev.clone(),
                    next: next.clone(),
                    weight: *weight,
                });
            }
        }
        out
    }

    pub fn trigrams(&self) -> Vec<Trigram> {
        let mut out = Vec::with_capacity(self.trigram_count());
        for (pp, by_prev) in &self.trigrams_by_context {
            for (prev, list) in by_prev {
                for (next, weight) in list {
                    out.push(Trigram {
                        prev_prev: pp.clone(),
                        previous: prev.clone(),
                        next: next.clone(),
                        weight: *weight,
                    });
                }
            }
        }
        out
    }

    /// `true` when `word` is known only through the recognition tail (`NepaliCoreLexicon.isRecognitionOnly`).
    pub fn is_recognition_only(&self, word: &str) -> bool {
        !self.by_word.contains_key(word)
            && self
                .binary
                .as_ref()
                .is_some_and(|b| b.in_recognition_tail(word))
    }

    /// `true` when `word` with `flags` may be used as a morphological root (`NepaliCoreLexicon.mayBeRoot`).
    pub fn may_be_root(&self, word: &str, flags: u8) -> bool {
        flags != RECOGNITION_TAIL_FLAGS
            || self.eligibility.recognition_tail_roots
            || self.recognition_tail_count() == 0
            || !self.is_recognition_only(word)
    }

    /// Up to `limit` entries glide typing may produce, ordinary class before penalized (`NepaliCoreLexicon.topEntries`).
    pub fn top_entries(&self, limit: usize, allow_offensive: bool) -> Vec<LexiconEntry> {
        if limit == 0 {
            return Vec::new();
        }
        let bin = self.binary.as_ref();
        let use_of = |e: &LexiconEntry| {
            self.elig_table
                .of(LexiconFeature::GlideTyping, e.flags, allow_offensive)
                .candidate_use
        };
        let mut list: Vec<LexiconEntry> = Vec::with_capacity(
            limit
                .min(self.word_count())
                .saturating_add(self.entries.len()),
        );
        for entry in &self.entries {
            let whole = match bin {
                None => entry.clone(),
                Some(b) => match b.entry_with_record_flag(&entry.word) {
                    Some((be, true)) => merge_entry(Some(entry), Some(be)).unwrap(),
                    _ => entry.clone(),
                },
            };
            if use_of(&whole) >= CandidateUse::Penalized {
                list.push(whole);
            }
        }
        if let Some(b) = bin {
            for entry in b.top_entries(limit, allow_offensive) {
                if !self.by_word.contains_key(&entry.word) {
                    list.push(entry);
                }
            }
        }
        list.sort_by(|a, b| {
            let a_norm = u8::from(use_of(a) == CandidateUse::Normal);
            let b_norm = u8::from(use_of(b) == CandidateUse::Normal);
            b_norm
                .cmp(&a_norm)
                .then_with(|| b.frequency.cmp(&a.frequency))
                .then_with(|| utf16_cmp(&a.word, &b.word))
        });
        list.truncate(limit);
        list
    }

    /// Devanagari phonetic-skeleton candidates including single-char deletions (`NepaliCoreLexicon.devaSkeletonCandidates`).
    pub fn deva_skeleton_candidates(&self, word: &str, limit: usize) -> Vec<LexiconEntry> {
        let Some(bin) = &self.binary else {
            return Vec::new();
        };
        if limit == 0 || word.is_empty() {
            return Vec::new();
        }
        let sk = devanagari_skeleton(word);
        if sk.is_empty() {
            return Vec::new();
        }
        let mut merged: HashMap<String, LexiconEntry> = HashMap::new();
        let mut order: Vec<String> = Vec::new();
        let mut collect = |key: &str, cap: usize| {
            for e in bin.lookup_devanagari_skeleton(key, cap) {
                if !merged.contains_key(&e.word) {
                    let core = self.by_word.get(&e.word).map(|&idx| &self.entries[idx]);
                    let w = e.word.clone();
                    let m = merge_entry(core, Some(e)).unwrap();
                    order.push(w.clone());
                    merged.insert(w, m);
                }
            }
        };
        collect(&sk, limit);
        let sk_chars: Vec<char> = sk.chars().collect();
        if sk_chars.len() >= 4 {
            let per_variant_cap = 16.max(limit / 2);
            let mut seen_variants = HashSet::with_capacity(sk_chars.len());
            let mut variant = String::with_capacity(sk.len());
            for i in 0..sk_chars.len() {
                variant.clear();
                for (j, &c) in sk_chars.iter().enumerate() {
                    if j != i {
                        variant.push(c);
                    }
                }
                if !variant.is_empty() && seen_variants.insert(variant.clone()) {
                    collect(&variant, per_variant_cap);
                }
            }
        }
        if order.is_empty() {
            return Vec::new();
        }
        let list: Vec<LexiconEntry> = order
            .into_iter()
            .filter_map(|w| merged.remove(&w))
            .collect();
        select_top_entries(&list, limit, &self.elig_table)
    }

    /// Words known to follow `previous`, strongest first (`NepaliCoreLexicon.nextWords`).
    pub fn next_words(&self, previous: &str) -> Vec<(String, u16)> {
        let Some(list) = self.bigrams_by_previous.get(previous) else {
            return Vec::new();
        };
        let mut out = list.clone();
        out.sort_by(|a, b| {
            b.1.cmp(&a.1)
                .then_with(|| self.frequency_of(&b.0).cmp(&self.frequency_of(&a.0)))
        });
        out
    }

    /// Words known to follow `[prev_prev, previous]` (`NepaliCoreLexicon.nextWordsForContext`).
    pub fn next_words_for_context(
        &self,
        prev_prev: Option<&str>,
        previous: &str,
    ) -> Vec<(String, u32)> {
        if let Some(mut combined) = self.combined_trigram_weights(prev_prev, previous) {
            combined.sort_by(|a, b| {
                b.1.cmp(&a.1)
                    .then_with(|| self.frequency_of(&b.0).cmp(&self.frequency_of(&a.0)))
                    .then_with(|| utf16_cmp(&a.0, &b.0))
            });
            return combined;
        }
        self.next_words(previous)
            .into_iter()
            .map(|(w, wt)| (w, u32::from(wt)))
            .collect()
    }

    /// Full phonetic Romanized lookup (`NepaliCoreLexicon.lookupRomanized`).
    pub fn lookup_romanized(&self, input: &str) -> Vec<RomanMatch> {
        let lower = input.to_lowercase();
        let query_keys = loose_keys(&lower);
        if query_keys.is_empty() {
            return Vec::new();
        }
        let index = self.roman_index();
        let bin = self.binary.as_ref();

        let mut cand_map: HashMap<String, LexiconEntry> = HashMap::new();
        let mut cand_order: Vec<String> = Vec::new();
        let listed = self.aliases.words_spelled(&lower);
        for word in &listed {
            if let Some(e) = self.entry(word) {
                if !cand_map.contains_key(word) {
                    cand_order.push(word.clone());
                    cand_map.insert(word.clone(), e);
                }
            }
        }
        let mut has_exact_loose_hit = false;

        let add_core = |cand_map: &mut HashMap<String, LexiconEntry>,
                        cand_order: &mut Vec<String>,
                        has_exact: &mut bool,
                        idxs: Option<&Vec<usize>>,
                        exact_loose: bool| {
            let Some(idxs) = idxs else {
                return;
            };
            if idxs.is_empty() {
                return;
            }
            if exact_loose {
                *has_exact = true;
            }
            for &idx in idxs {
                let e = &self.entries[idx];
                if !cand_map.contains_key(&e.word) {
                    let merged = self
                        .merge_with_bin(Some(e), bin.and_then(|b| b.entry(&e.word)))
                        .unwrap_or_else(|| e.clone());
                    cand_order.push(e.word.clone());
                    cand_map.insert(e.word.clone(), merged);
                }
            }
        };

        let add_binary = |cand_map: &mut HashMap<String, LexiconEntry>,
                          cand_order: &mut Vec<String>,
                          has_exact: &mut bool,
                          list: Vec<LexiconEntry>,
                          exact_loose: bool| {
            if list.is_empty() {
                return;
            }
            if exact_loose {
                *has_exact = true;
            }
            for e in list {
                if !cand_map.contains_key(&e.word) {
                    let core = self.by_word.get(&e.word).map(|&idx| &self.entries[idx]);
                    let w = e.word.clone();
                    let merged = merge_entry(core, Some(e)).unwrap();
                    cand_order.push(w.clone());
                    cand_map.insert(w, merged);
                }
            }
        };

        let q_count = query_keys.len();
        let mut query_with_nasal: Vec<Option<String>> = vec![None; q_count];
        let mut query_elided: Vec<Option<String>> = vec![None; q_count];

        for (q_idx, qk) in query_keys.iter().enumerate() {
            add_core(
                &mut cand_map,
                &mut cand_order,
                &mut has_exact_loose_hit,
                index.loose_index.get(qk),
                true,
            );
            if let Some(b) = bin {
                add_binary(
                    &mut cand_map,
                    &mut cand_order,
                    &mut has_exact_loose_hit,
                    b.lookup_roman_loose_key(qk, BINARY_ROMAN_LIMIT),
                    true,
                );
            }
            if qk.len() >= 3 && !qk.ends_with('n') {
                let mut with_nasal = String::with_capacity(qk.len() + 1);
                with_nasal.push_str(qk);
                with_nasal.push('n');
                add_core(
                    &mut cand_map,
                    &mut cand_order,
                    &mut has_exact_loose_hit,
                    index.loose_index.get(&with_nasal),
                    false,
                );
                if let Some(b) = bin {
                    add_binary(
                        &mut cand_map,
                        &mut cand_order,
                        &mut has_exact_loose_hit,
                        b.lookup_roman_loose_key(&with_nasal, BINARY_TYPO_LIMIT),
                        false,
                    );
                }
                query_with_nasal[q_idx] = Some(with_nasal);
            }
            if let Some(elided) = elide_intervocalic_y(qk) {
                add_core(
                    &mut cand_map,
                    &mut cand_order,
                    &mut has_exact_loose_hit,
                    index.loose_index.get(&elided),
                    false,
                );
                if let Some(b) = bin {
                    add_binary(
                        &mut cand_map,
                        &mut cand_order,
                        &mut has_exact_loose_hit,
                        b.lookup_roman_loose_key(&elided, BINARY_TYPO_LIMIT),
                        false,
                    );
                }
                query_elided[q_idx] = Some(elided);
            }
            let sk = skeleton(qk);
            add_core(
                &mut cand_map,
                &mut cand_order,
                &mut has_exact_loose_hit,
                index.skeleton_index.get(&sk),
                false,
            );
            if let Some(b) = bin {
                add_binary(
                    &mut cand_map,
                    &mut cand_order,
                    &mut has_exact_loose_hit,
                    b.lookup_roman_skeleton(&sk, BINARY_ROMAN_LIMIT),
                    false,
                );
            }
        }

        let typo_quality: Option<HashMap<String, f64>> =
            if !has_exact_loose_hit && lower.encode_utf16().count() >= 4 {
                let mut map: HashMap<String, f64> = HashMap::new();
                let mut probe_typo = |variant_key: &str, typo_q: f64| {
                    if let Some(idxs) = index.loose_index.get(variant_key) {
                        for &idx in idxs {
                            let e = &self.entries[idx];
                            if !cand_map.contains_key(&e.word) {
                                let merged = self
                                    .merge_with_bin(Some(e), bin.and_then(|b| b.entry(&e.word)))
                                    .unwrap_or_else(|| e.clone());
                                cand_order.push(e.word.clone());
                                cand_map.insert(e.word.clone(), merged);
                            }
                            let entry_q = map.entry(e.word.clone()).or_insert(f64::NEG_INFINITY);
                            if typo_q > *entry_q {
                                *entry_q = typo_q;
                            }
                        }
                    }
                    if let Some(b) = bin {
                        for e in b.lookup_roman_loose_key(variant_key, BINARY_TYPO_LIMIT) {
                            let w = e.word.clone();
                            if !cand_map.contains_key(&w) {
                                let core = self.by_word.get(&w).map(|&idx| &self.entries[idx]);
                                let merged = merge_entry(core, Some(e)).unwrap();
                                cand_order.push(w.clone());
                                cand_map.insert(w.clone(), merged);
                            }
                            let entry_q = map.entry(w).or_insert(f64::NEG_INFINITY);
                            if typo_q > *entry_q {
                                *entry_q = typo_q;
                            }
                        }
                    }
                };

                let mut seen_variants = HashSet::new();
                for qk in &query_keys {
                    if qk.len() >= 4 {
                        let trans_q = if qk.len() >= 5 {
                            TYPO_TRANSPOSITION_LONG_QUALITY
                        } else {
                            TYPO_TRANSPOSITION_SHORT_QUALITY
                        };
                        let mut bytes = qk.as_bytes().to_vec();
                        for i in 0..bytes.len() - 1 {
                            if bytes[i] == bytes[i + 1] {
                                continue;
                            }
                            bytes.swap(i, i + 1);
                            if let Ok(swapped) = std::str::from_utf8(&bytes) {
                                let swapped_owned = swapped.to_owned();
                                if seen_variants.insert(swapped_owned.clone()) {
                                    probe_typo(&swapped_owned, trans_q);
                                }
                            }
                            bytes.swap(i, i + 1);
                        }
                    }
                    if qk.len() >= 6 {
                        for i in 0..qk.len() {
                            let mut deleted = String::with_capacity(qk.len() - 1);
                            deleted.push_str(&qk[..i]);
                            deleted.push_str(&qk[i + 1..]);
                            if deleted.len() >= 5 && seen_variants.insert(deleted.clone()) {
                                probe_typo(&deleted, TYPO_DELETION_QUALITY);
                            }
                        }
                    }
                }
                Some(map)
            } else {
                None
            };

        let mut result = Vec::with_capacity(cand_order.len());
        let mut lev_prev = vec![0usize; 32];
        let mut lev_cur = vec![0usize; 32];

        for word in cand_order {
            let Some(e) = cand_map.remove(&word) else {
                continue;
            };
            let core_idx = self.by_word.get(&e.word).copied();
            let r = match index.romanization.get(&e.word) {
                Some(s) => s.clone(),
                None => romanize(&e.word),
            };
            let mut quality = 0.0f64;
            let mut nasal_checked = false;
            let mut has_nasal_mark = false;

            let mut score_key = |k: &str| {
                for (q_idx, qk) in query_keys.iter().enumerate() {
                    let q = similarity_with_bufs(qk, k, &mut lev_prev, &mut lev_cur);
                    if q > quality {
                        quality = q;
                    }
                    if let Some(with_nasal) = &query_with_nasal[q_idx] {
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
                    if let Some(elided) = &query_elided[q_idx] {
                        if k == elided && GLIDE_ELIDED_QUALITY > quality {
                            quality = GLIDE_ELIDED_QUALITY;
                        }
                    }
                }
            };

            if let Some(idx) = core_idx {
                for k in &index.loose_keys_by_idx[idx] {
                    score_key(k);
                }
            } else {
                let k = loose_key(&r);
                if !k.is_empty() {
                    score_key(&k);
                }
            }

            if let Some(tq) = typo_quality.as_ref().and_then(|m| m.get(&e.word)) {
                if *tq > quality {
                    quality = *tq;
                }
            }
            if !listed.is_empty() && listed.iter().any(|w| w == &e.word) {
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
                    || lower == single_vowel_roman(&r).as_ref()
                    || (has_trailing_schwa && lower == single_vowel_roman(r_no_schwa).as_ref())
            };
            let explicit_alias = e.aliases.iter().any(|a| a == &lower);
            result.push(RomanMatch {
                entry: e,
                quality,
                explicit_alias,
                auto_exact,
                romanization: r,
                in_core_lexicon: core_idx.is_some(),
                listed_spelling: false,
            });
        }

        if !listed.is_empty() {
            prefer_listed(&listed, &mut result);
        }
        result
    }

    fn roman_index(&self) -> &RomanIndex {
        self.roman_index.get_or_init(|| self.build_roman_index())
    }

    fn build_roman_index(&self) -> RomanIndex {
        let n = self.entries.len();
        let mut romanization = HashMap::with_capacity(n * 2);
        let mut loose_keys_by_idx = Vec::with_capacity(n);
        let mut loose_index: HashMap<String, Vec<usize>> = HashMap::new();
        let mut skeleton_index: HashMap<String, Vec<usize>> = HashMap::new();
        let mut key_pairs: Vec<(String, usize)> = Vec::with_capacity(n + n / 2);

        for (idx, e) in self.entries.iter().enumerate() {
            let r = romanize(&e.word);
            let has_ksha = e.word.contains("\u{0915}\u{094D}\u{0937}");
            let mut entry_keys: Vec<String> = Vec::with_capacity(1 + e.aliases.len());
            let k0 = loose_key(&r);
            if !k0.is_empty() {
                entry_keys.push(k0);
            }
            for alias in &e.aliases {
                let ka = loose_key_with_mode(alias, has_ksha);
                if !ka.is_empty() && !entry_keys.contains(&ka) {
                    entry_keys.push(ka);
                }
            }
            for k in &entry_keys {
                loose_index.entry(k.clone()).or_default().push(idx);
                let s = skeleton(k);
                let sk_list = skeleton_index.entry(s).or_default();
                if sk_list.last() != Some(&idx) {
                    sk_list.push(idx);
                }
                key_pairs.push((k.clone(), idx));
            }
            romanization.insert(e.word.clone(), r);
            loose_keys_by_idx.push(entry_keys);
        }
        // Stable sort matches Kotlin's TimSort on key_pairs.
        key_pairs.sort_by(|a, b| utf16_cmp(&a.0, &b.0));
        let misspellings = MisspellingIndex::build(&self.entries, &loose_keys_by_idx);
        RomanIndex {
            romanization,
            loose_keys_by_idx,
            loose_index,
            skeleton_index,
            sorted_loose_keys: key_pairs,
            misspellings,
        }
    }

    fn merge_with_bin(
        &self,
        core: Option<&LexiconEntry>,
        bin: Option<LexiconEntry>,
    ) -> Option<LexiconEntry> {
        if let (Some(c), Some(_)) = (core, &bin) {
            if !self.binary.as_ref().is_some_and(|b| b.has_record(&c.word)) {
                return Some(c.clone());
            }
        }
        merge_entry(core, bin)
    }

    fn combined_trigram_weights(
        &self,
        prev_prev: Option<&str>,
        previous: &str,
    ) -> Option<Vec<(String, u32)>> {
        let pp = prev_prev.filter(|s| !s.is_empty())?;
        let trigram_list = self.trigrams_by_context.get(pp)?.get(previous)?;
        let bigram_list = self.bigrams_by_previous.get(previous);
        let mut combined: Vec<(String, u32)> =
            Vec::with_capacity(trigram_list.len() + bigram_list.map_or(0, Vec::len));
        let mut seen: HashSet<&str> = HashSet::with_capacity(trigram_list.len() * 2);
        for (w, tw) in trigram_list {
            let bw = bigram_list
                .and_then(|bl| bl.iter().find(|(bw_w, _)| bw_w == w).map(|(_, wt)| *wt))
                .unwrap_or(0);
            combined.push((w.clone(), 100 + u32::from(*tw) * 2 + u32::from(bw)));
            seen.insert(w.as_str());
        }
        if let Some(bl) = bigram_list {
            for (w, bw) in bl {
                if !seen.contains(w.as_str()) {
                    combined.push((w.clone(), u32::from(*bw)));
                }
            }
        }
        Some(combined)
    }
}

impl NepaliLexiconStore for CoreLexicon {
    fn word_count(&self) -> usize {
        match &self.binary {
            None => self.entries.len(),
            Some(bin) => self.entries.len().max(bin.word_count()),
        }
    }

    fn recognition_tail_count(&self) -> usize {
        self.binary
            .as_ref()
            .map_or(0, AkdLexicon::recognition_tail_count)
    }

    fn contains(&self, word: &str) -> bool {
        self.by_word.contains_key(word) || self.binary.as_ref().is_some_and(|b| b.contains(word))
    }

    fn has_record(&self, word: &str) -> bool {
        self.by_word.contains_key(word) || self.binary.as_ref().is_some_and(|b| b.has_record(word))
    }

    fn in_recognition_tail(&self, word: &str) -> bool {
        self.binary
            .as_ref()
            .is_some_and(|b| b.in_recognition_tail(word))
    }

    fn is_in_core(&self, word: &str) -> bool {
        self.by_word.contains_key(word)
    }

    fn is_recognition_only(&self, word: &str) -> bool {
        CoreLexicon::is_recognition_only(self, word)
    }

    fn may_be_root(&self, word: &str, flags: u8) -> bool {
        CoreLexicon::may_be_root(self, word, flags)
    }

    fn entry(&self, word: &str) -> Option<LexiconEntry> {
        let core = self.by_word.get(word).map(|&idx| &self.entries[idx]);
        let bin = self
            .binary
            .as_ref()
            .and_then(|b| b.entry_with_record_flag(word));
        match (core, bin) {
            (None, None) => None,
            (None, Some((b, _))) => Some(b),
            (Some(c), None) => Some(c.clone()),
            (Some(c), Some((b, is_record))) => {
                if !is_record {
                    Some(c.clone())
                } else {
                    merge_entry(Some(c), Some(b))
                }
            }
        }
    }

    fn flags_of(&self, word: &str) -> Option<u8> {
        let core = self.by_word.get(word).map(|&idx| &self.entries[idx]);
        let bin = self
            .binary
            .as_ref()
            .and_then(|b| b.flags_with_record_flag(word));
        match (core, bin) {
            (None, None) => None,
            (None, Some((bf, _))) => Some(bf),
            (Some(c), None) => Some(c.flags),
            (Some(c), Some((bf, is_record))) => {
                if !is_record {
                    Some(c.flags)
                } else {
                    Some(merge_flags(bf, c.flags, c.is_extended_vocabulary()))
                }
            }
        }
    }

    fn frequency_of(&self, word: &str) -> u16 {
        self.entry(word).map_or(0, |e| e.frequency)
    }

    fn eligibility_config(&self) -> &EligibilityConfig {
        &self.eligibility
    }

    fn eligibility_of_flags(
        &self,
        flags: u8,
        feature: LexiconFeature,
        allow_offensive: bool,
        is_personal: bool,
    ) -> LexiconEligibility {
        if is_personal {
            self.elig_table.of_personal(feature, flags, allow_offensive)
        } else {
            self.elig_table.of(feature, flags, allow_offensive)
        }
    }

    fn is_recognized(&self, word: &str, overlay: Option<&dyn OverlayView>) -> bool {
        if overlay.is_some_and(|o| o.is_personal_word(word)) {
            return true;
        }
        self.flags_of(word)
            .is_some_and(|f| self.elig_table.is_word(f))
    }

    fn alias_of(&self, text: &str) -> Option<LexiconAlias> {
        self.aliases.alias_of(text)
    }

    fn preferred_form_of(&self, word: &str, overlay: Option<&dyn OverlayView>) -> Option<String> {
        if self.aliases.is_empty() {
            return None;
        }
        let alias = self.aliases.alias_of(word)?;
        if !alias.kind.is_correction() || alias.preferred == word {
            return None;
        }
        if overlay.is_some_and(|o| o.is_blocked(&alias.preferred)) {
            return None;
        }
        if self.is_recognized(&alias.preferred, overlay) {
            Some(alias.preferred)
        } else {
            None
        }
    }

    fn listed_roman_spellings(&self, lower: &str) -> Vec<String> {
        self.aliases.words_spelled(lower)
    }

    fn words_with_prefix(&self, prefix: &str, limit: usize) -> Vec<LexiconEntry> {
        if prefix.is_empty() || limit == 0 {
            return Vec::new();
        }
        let from = lower_bound_str(&self.sorted_words, prefix);
        let mut to = from;
        while to < self.sorted_words.len() && self.sorted_words[to].starts_with(prefix) {
            to += 1;
        }

        let Some(bin) = &self.binary else {
            if from == to {
                return Vec::new();
            }
            let matched: Vec<LexiconEntry> = (from..to)
                .map(|i| self.entries[self.by_word[&self.sorted_words[i]]].clone())
                .collect();
            return select_top_entries(&matched, limit, &self.elig_table);
        };

        let fetch_limit = limit.saturating_add(16);
        let mut merged: HashMap<String, LexiconEntry> = HashMap::new();
        let mut order: Vec<String> = Vec::new();
        if from < to {
            let core_matches: Vec<LexiconEntry> = (from..to)
                .map(|i| self.entries[self.by_word[&self.sorted_words[i]]].clone())
                .collect();
            for e in select_top_entries(&core_matches, fetch_limit, &self.elig_table) {
                let w = e.word.clone();
                let m = self.merge_with_bin(Some(&e), bin.entry(&w)).unwrap_or(e);
                order.push(w.clone());
                merged.insert(w, m);
            }
        }
        for b in bin.words_with_prefix(prefix, fetch_limit) {
            if !merged.contains_key(&b.word) {
                let core = self.by_word.get(&b.word).map(|&idx| &self.entries[idx]);
                let w = b.word.clone();
                let m = self.merge_with_bin(core, Some(b)).unwrap();
                order.push(w.clone());
                merged.insert(w, m);
            }
        }
        if order.is_empty() {
            return Vec::new();
        }
        let list: Vec<LexiconEntry> = order
            .into_iter()
            .filter_map(|w| merged.remove(&w))
            .collect();
        select_top_entries(&list, limit, &self.elig_table)
    }

    fn lookup_roman_loose(&self, loose_key: &str, limit: usize) -> Vec<LexiconEntry> {
        if loose_key.is_empty() || limit == 0 {
            return Vec::new();
        }
        let index = self.roman_index();
        let bin = self.binary.as_ref();
        let mut merged: HashMap<String, LexiconEntry> = HashMap::new();
        let mut order: Vec<String> = Vec::new();

        if let Some(idxs) = index.loose_index.get(loose_key) {
            for &idx in idxs {
                let e = &self.entries[idx];
                if !merged.contains_key(&e.word) {
                    let m = self
                        .merge_with_bin(Some(e), bin.and_then(|b| b.entry(&e.word)))
                        .unwrap_or_else(|| e.clone());
                    order.push(e.word.clone());
                    merged.insert(e.word.clone(), m);
                }
            }
        }
        if let Some(b) = bin {
            for e in b.lookup_roman_loose_key(loose_key, limit) {
                if !merged.contains_key(&e.word) {
                    let core = self.by_word.get(&e.word).map(|&idx| &self.entries[idx]);
                    let w = e.word.clone();
                    let m = self.merge_with_bin(core, Some(e)).unwrap();
                    order.push(w.clone());
                    merged.insert(w, m);
                }
            }
        }
        if order.is_empty() {
            return Vec::new();
        }
        let list: Vec<LexiconEntry> = order
            .into_iter()
            .filter_map(|w| merged.remove(&w))
            .collect();
        select_top_entries(&list, limit, &self.elig_table)
    }

    fn lookup_roman_skeleton(&self, skeleton: &str, limit: usize) -> Vec<LexiconEntry> {
        if skeleton.is_empty() || limit == 0 {
            return Vec::new();
        }
        let index = self.roman_index();
        let bin = self.binary.as_ref();
        let mut merged: HashMap<String, LexiconEntry> = HashMap::new();
        let mut order: Vec<String> = Vec::new();

        if let Some(idxs) = index.skeleton_index.get(skeleton) {
            for &idx in idxs {
                let e = &self.entries[idx];
                if !merged.contains_key(&e.word) {
                    let m = self
                        .merge_with_bin(Some(e), bin.and_then(|b| b.entry(&e.word)))
                        .unwrap_or_else(|| e.clone());
                    order.push(e.word.clone());
                    merged.insert(e.word.clone(), m);
                }
            }
        }
        if let Some(b) = bin {
            for e in b.lookup_roman_skeleton(skeleton, limit) {
                if !merged.contains_key(&e.word) {
                    let core = self.by_word.get(&e.word).map(|&idx| &self.entries[idx]);
                    let w = e.word.clone();
                    let m = self.merge_with_bin(core, Some(e)).unwrap();
                    order.push(w.clone());
                    merged.insert(w, m);
                }
            }
        }
        if order.is_empty() {
            return Vec::new();
        }
        let list: Vec<LexiconEntry> = order
            .into_iter()
            .filter_map(|w| merged.remove(&w))
            .collect();
        select_top_entries(&list, limit, &self.elig_table)
    }

    fn roman_prefix_entries(
        &self,
        loose_key_prefix: &str,
        limit: usize,
        strictly_longer: bool,
    ) -> Vec<LexiconEntry> {
        if loose_key_prefix.is_empty() || limit == 0 {
            return Vec::new();
        }
        let index = self.roman_index();
        let bin = self.binary.as_ref();
        let keys = &index.sorted_loose_keys;
        let from = lower_bound_pair(keys, loose_key_prefix);
        let mut merged: HashMap<String, LexiconEntry> = HashMap::new();
        let mut order: Vec<String> = Vec::new();

        let mut i = from;
        while i < keys.len() && keys[i].0.starts_with(loose_key_prefix) {
            if !strictly_longer || keys[i].0.len() > loose_key_prefix.len() {
                let e = &self.entries[keys[i].1];
                if !merged.contains_key(&e.word) {
                    let m = self
                        .merge_with_bin(Some(e), bin.and_then(|b| b.entry(&e.word)))
                        .unwrap_or_else(|| e.clone());
                    order.push(e.word.clone());
                    merged.insert(e.word.clone(), m);
                }
            }
            i += 1;
        }
        if let Some(b) = bin {
            let bin_limit = limit.saturating_add(8);
            for e in b.roman_prefix_entries(loose_key_prefix, bin_limit, strictly_longer) {
                if !merged.contains_key(&e.word) {
                    let core = self.by_word.get(&e.word).map(|&idx| &self.entries[idx]);
                    let w = e.word.clone();
                    let m = self.merge_with_bin(core, Some(e)).unwrap();
                    order.push(w.clone());
                    merged.insert(w, m);
                }
            }
        }
        if order.is_empty() {
            return Vec::new();
        }
        let list: Vec<LexiconEntry> = order
            .into_iter()
            .filter_map(|w| merged.remove(&w))
            .collect();
        select_top_entries(&list, limit, &self.elig_table)
    }

    fn lookup_deva_skeleton(&self, skeleton: &str, limit: usize) -> Vec<LexiconEntry> {
        let Some(bin) = &self.binary else {
            return Vec::new();
        };
        if skeleton.is_empty() || limit == 0 {
            return Vec::new();
        }
        let mut merged: HashMap<String, LexiconEntry> = HashMap::new();
        let mut order: Vec<String> = Vec::new();
        for e in bin.lookup_devanagari_skeleton(skeleton, limit) {
            if !merged.contains_key(&e.word) {
                let core = self.by_word.get(&e.word).map(|&idx| &self.entries[idx]);
                let w = e.word.clone();
                let m = self.merge_with_bin(core, Some(e)).unwrap();
                order.push(w.clone());
                merged.insert(w, m);
            }
        }
        if order.is_empty() {
            return Vec::new();
        }
        let list: Vec<LexiconEntry> = order
            .into_iter()
            .filter_map(|w| merged.remove(&w))
            .collect();
        select_top_entries(&list, limit, &self.elig_table)
    }

    fn mwe_next_words(&self, previous: &str, limit: usize) -> Vec<(String, u16)> {
        self.binary
            .as_ref()
            .map_or_else(Vec::new, |b| b.mwe_next_words(previous, limit))
    }

    fn bigram_weight(&self, previous: &str, next: &str) -> u16 {
        self.bigrams_by_previous
            .get(previous)
            .and_then(|list| list.iter().find(|(n, _)| n == next).map(|(_, w)| *w))
            .unwrap_or(0)
    }

    fn trigram_weight(&self, prev_prev: &str, previous: &str, next: &str) -> u16 {
        self.trigrams_by_context
            .get(prev_prev)
            .and_then(|by_prev| by_prev.get(previous))
            .and_then(|list| list.iter().find(|(n, _)| n == next).map(|(_, w)| *w))
            .unwrap_or(0)
    }

    fn next_word_weights(&self, prev_prev: Option<&str>, previous: &str) -> Vec<(String, u32)> {
        if let Some(combined) = self.combined_trigram_weights(prev_prev, previous) {
            return combined;
        }
        self.bigrams_by_previous
            .get(previous)
            .map(|list| {
                list.iter()
                    .map(|(w, wt)| (w.clone(), u32::from(*wt)))
                    .collect()
            })
            .unwrap_or_default()
    }

    fn starter_entries(&self) -> &[LexiconEntry] {
        &self.entries
    }

    fn swipe_entries(
        &self,
        limit: usize,
        min_frequency: u16,
        allow_offensive: bool,
    ) -> Vec<LexiconEntry> {
        if limit == 0 {
            return Vec::new();
        }
        let bin = self.binary.as_ref();
        let use_of = |e: &LexiconEntry| {
            self.elig_table
                .of(LexiconFeature::GlideTyping, e.flags, allow_offensive)
                .candidate_use
        };
        let mut list: Vec<LexiconEntry> = Vec::with_capacity(
            limit
                .min(self.word_count())
                .saturating_add(self.entries.len()),
        );
        for entry in &self.entries {
            let whole = match bin {
                None => entry.clone(),
                Some(b) => match b.entry_with_record_flag(&entry.word) {
                    Some((be, true)) => merge_entry(Some(entry), Some(be)).unwrap(),
                    _ => entry.clone(),
                },
            };
            if use_of(&whole) >= CandidateUse::Penalized {
                list.push(whole);
            }
        }
        if let Some(b) = bin {
            for entry in b.swipe_entries(limit, min_frequency, allow_offensive) {
                if !self.by_word.contains_key(&entry.word) {
                    list.push(entry);
                }
            }
        }
        list.sort_by(|a, b| {
            b.frequency
                .cmp(&a.frequency)
                .then_with(|| {
                    let a_norm = u8::from(use_of(a) == CandidateUse::Normal);
                    let b_norm = u8::from(use_of(b) == CandidateUse::Normal);
                    b_norm.cmp(&a_norm)
                })
                .then_with(|| utf16_cmp(&a.word, &b.word))
        });
        list.truncate(limit);
        list
    }

    fn romanization_of(&self, word: &str) -> Option<String> {
        if let Some(r) = self.roman_index().romanization.get(word) {
            return Some(r.clone());
        }
        if self.binary.as_ref().is_some_and(|b| b.contains(word)) {
            Some(romanize(word))
        } else {
            None
        }
    }

    fn lookup_romanized(&self, input: &str) -> Vec<RomanMatch> {
        CoreLexicon::lookup_romanized(self, input)
    }

    fn misspelled_words(&self, lower: &str) -> Vec<MisspellingMatch> {
        let idx = self.roman_index();
        let mut out = Vec::new();
        for key in loose_keys(lower) {
            out.extend(idx.misspellings.find(&key, &self.entries));
        }
        out
    }
}

// -----------------------------------------------------------------------------
// AksharDictionaryLoader TSV parsers (mirrors AksharDictionaryLoader.kt)
// -----------------------------------------------------------------------------

/// Parses a dictionary TSV file (`AksharDictionaryLoader.parseTsv`).
pub fn parse_dictionary_tsv(
    content: &str,
    default_frequency: u16,
    source_scale_max: Option<u32>,
) -> Vec<DictionaryRow> {
    let mut rows: HashMap<String, (usize, u32, u8)> = HashMap::new();
    let mut order: Vec<String> = Vec::new();
    let mut explicit: HashSet<String> = HashSet::new();
    let mut raw_max = 0u32;
    let mut first = true;
    let mut scale_max = source_scale_max;
    let def_freq = u32::from(default_frequency.clamp(1, MAX_FREQUENCY));

    for raw_line in kotlin_lines(content) {
        let mut line = raw_line;
        if first {
            line = line.strip_prefix('\u{FEFF}').unwrap_or(line);
            first = false;
        }
        line = line.trim_end_matches(['\r', '\n', ' ', '\t']);
        let t = line.trim_start();
        if t.starts_with(AKSHAR_DICT_V1_HEADER) && scale_max.is_none() {
            scale_max = Some(AKSHAR_DICT_V1_SCALE_MAX);
        }
        if t.is_empty() || t.starts_with('#') {
            continue;
        }
        let cols: Vec<&str> = if t.contains('\t') {
            t.split('\t').map(str::trim).collect()
        } else {
            t.split_whitespace().collect()
        };
        if cols.is_empty() || cols[0].is_empty() || is_column_title(&cols) {
            continue;
        }
        let word = canonical_word(cols[0].trim()).into_owned();
        if word.is_empty() {
            continue;
        }
        let file_freq: Option<u32> = cols
            .get(1)
            .filter(|s| !s.is_empty())
            .and_then(|s| s.parse::<i64>().ok())
            .map(|v| v.clamp(1, i64::from(i32::MAX)) as u32);
        let freq = file_freq.unwrap_or(def_freq);
        let flags = cols
            .get(2)
            .and_then(|s| s.parse::<i32>().ok())
            .map_or(0u8, |v| (v.max(0) & 0xFF) as u8);
        if let Some(ff) = file_freq {
            explicit.insert(word.clone());
            if ff > raw_max {
                raw_max = ff;
            }
        }
        match rows.get_mut(&word) {
            None => {
                let pos = order.len();
                order.push(word.clone());
                rows.insert(word, (pos, freq, flags));
            }
            Some(old) => {
                let ext = (old.2 & FLAG_EXTENDED_VOCABULARY) != 0
                    || (flags & FLAG_EXTENDED_VOCABULARY) != 0;
                old.1 = old.1.max(freq);
                old.2 = merge_flags(old.2, flags, ext);
            }
        }
    }

    let linear_max = scale_max.filter(|&m| m > 0);
    let log_denom = if linear_max.is_none() && raw_max > u32::from(MAX_FREQUENCY) {
        Some((1.0 + f64::from(raw_max)).ln())
    } else {
        None
    };

    order
        .into_iter()
        .map(|word| {
            let (_, raw_freq, flags) = rows[&word];
            let freq = if !explicit.contains(&word) {
                raw_freq.clamp(1, u32::from(MAX_FREQUENCY)) as u16
            } else if let Some(lm) = linear_max {
                ((f64::from(raw_freq) * f64::from(MAX_FREQUENCY) / f64::from(lm)) + 0.5)
                    .floor()
                    .clamp(1.0, f64::from(MAX_FREQUENCY)) as u16
            } else if let Some(denom) = log_denom {
                ((1.0 + f64::from(MAX_FREQUENCY - 1) * (1.0 + f64::from(raw_freq)).ln() / denom)
                    + 0.5)
                    .floor()
                    .clamp(1.0, f64::from(MAX_FREQUENCY)) as u16
            } else {
                raw_freq.clamp(1, u32::from(MAX_FREQUENCY)) as u16
            };
            DictionaryRow {
                word,
                frequency: freq,
                flags,
            }
        })
        .collect()
}

/// Parses a bigram TSV file (`AksharDictionaryLoader.parseBigramsTsv`).
pub fn parse_bigrams_tsv(content: &str) -> Vec<Bigram> {
    let mut out = Vec::new();
    for raw_line in kotlin_lines(content) {
        let t = raw_line.strip_prefix('\u{FEFF}').unwrap_or(raw_line).trim();
        if t.is_empty() || t.starts_with('#') {
            continue;
        }
        let cols: Vec<&str> = if t.contains('\t') {
            t.split('\t').map(str::trim).collect()
        } else {
            t.split_whitespace().collect()
        };
        if cols.len() < 2 || cols[0].is_empty() || cols[1].is_empty() {
            continue;
        }
        let weight = cols
            .get(2)
            .and_then(|s| s.parse::<i32>().ok())
            .map_or(50u16, |v| v.clamp(1, 100) as u16);
        out.push(Bigram {
            previous: canonical_word(cols[0].trim()).into_owned(),
            next: canonical_word(cols[1].trim()).into_owned(),
            weight,
        });
    }
    out
}

fn is_column_title(cols: &[&str]) -> bool {
    if cols.len() < 2 {
        return false;
    }
    let c0 = cols[0].to_ascii_lowercase();
    let c1 = cols[1].to_ascii_lowercase();
    c0 == "word" && (c1 == "freq" || c1 == "frequency" || c1 == "count")
}

// -----------------------------------------------------------------------------
// Internal helpers
// -----------------------------------------------------------------------------

fn parse_starter_entries_into(text: &str, out: &mut Vec<LexiconEntry>) {
    for line in kotlin_lines(text) {
        let t = line.trim();
        if t.is_empty() || t.starts_with('#') {
            continue;
        }
        let mut parts = t.split_whitespace();
        let Some(p0) = parts.next() else {
            continue;
        };
        let word = canonical_word(p0).into_owned();
        if word.is_empty() {
            continue;
        }
        let freq = parts
            .next()
            .and_then(|s| s.parse::<i32>().ok())
            .map_or(1u16, |v| v.clamp(1, 1000) as u16);
        let aliases: Vec<String> = parts.map(str::to_lowercase).collect();
        out.push(LexiconEntry {
            word,
            frequency: freq,
            aliases,
            flags: 0,
        });
    }
}

fn parse_starter_bigrams(text: &str) -> Vec<Bigram> {
    let mut out = Vec::new();
    for line in kotlin_lines(text) {
        let t = line.trim();
        if t.is_empty() || t.starts_with('#') {
            continue;
        }
        let mut parts = t.split_whitespace();
        let (Some(p0), Some(p1)) = (parts.next(), parts.next()) else {
            continue;
        };
        let weight = parts
            .next()
            .and_then(|s| s.parse::<i32>().ok())
            .map_or(50u16, |v| v.clamp(1, 100) as u16);
        out.push(Bigram {
            previous: canonical_word(p0).into_owned(),
            next: canonical_word(p1).into_owned(),
            weight,
        });
    }
    out
}

fn parse_starter_trigrams(text: &str) -> Vec<Trigram> {
    let mut out = Vec::new();
    for line in kotlin_lines(text) {
        let t = line.trim();
        if t.is_empty() || t.starts_with('#') {
            continue;
        }
        let mut parts = t.split_whitespace();
        let (Some(p0), Some(p1), Some(p2)) = (parts.next(), parts.next(), parts.next()) else {
            continue;
        };
        let weight = parts
            .next()
            .and_then(|s| s.parse::<i32>().ok())
            .map_or(50u16, |v| v.clamp(1, 100) as u16);
        out.push(Trigram {
            prev_prev: canonical_word(p0).into_owned(),
            previous: canonical_word(p1).into_owned(),
            next: canonical_word(p2).into_owned(),
            weight,
        });
    }
    out
}

fn merge_entry(core: Option<&LexiconEntry>, bin: Option<LexiconEntry>) -> Option<LexiconEntry> {
    match (core, bin) {
        (None, b) => b,
        (Some(c), None) => Some(c.clone()),
        (Some(c), Some(b)) => Some(LexiconEntry {
            word: c.word.clone(),
            frequency: c.frequency.max(b.frequency),
            aliases: c.aliases.clone(),
            flags: merge_flags(b.flags, c.flags, c.is_extended_vocabulary()),
        }),
    }
}

#[inline]
fn compare_entries(elig: &EligibilityTable, a: &LexiconEntry, b: &LexiconEntry) -> Ordering {
    elig.rank_class(a.flags)
        .cmp(&elig.rank_class(b.flags))
        .then_with(|| b.frequency.cmp(&a.frequency))
        .then_with(|| utf16_cmp(&a.word, &b.word))
}

fn select_top_entries(
    items: &[LexiconEntry],
    limit: usize,
    elig: &EligibilityTable,
) -> Vec<LexiconEntry> {
    let count = items.len();
    if count == 0 || limit == 0 {
        return Vec::new();
    }
    if limit >= count || limit > TOP_K_SELECTION_MAX {
        let mut all = items.to_vec();
        all.sort_by(|a, b| compare_entries(elig, a, b));
        all.truncate(limit);
        return all;
    }
    let mut best: Vec<LexiconEntry> = Vec::with_capacity(limit + 1);
    for e in items {
        if best.len() == limit && compare_entries(elig, e, &best[limit - 1]) != Ordering::Less {
            continue;
        }
        let mut pos = best.len();
        while pos > 0 && compare_entries(elig, e, &best[pos - 1]) == Ordering::Less {
            pos -= 1;
        }
        best.insert(pos, e.clone());
        if best.len() > limit {
            best.pop();
        }
    }
    best
}

fn lower_bound_str(slice: &[String], key: &str) -> usize {
    let mut lo = 0usize;
    let mut hi = slice.len();
    while lo < hi {
        let mid = lo + ((hi - lo) >> 1);
        if utf16_cmp(&slice[mid], key) == Ordering::Less {
            lo = mid + 1;
        } else {
            hi = mid;
        }
    }
    lo
}

fn lower_bound_pair(slice: &[(String, usize)], key: &str) -> usize {
    let mut lo = 0usize;
    let mut hi = slice.len();
    while lo < hi {
        let mid = lo + ((hi - lo) >> 1);
        if utf16_cmp(&slice[mid].0, key) == Ordering::Less {
            lo = mid + 1;
        } else {
            hi = mid;
        }
    }
    lo
}

fn elide_intervocalic_y(key: &str) -> Option<String> {
    let bytes = key.as_bytes();
    if bytes.len() < 4 || !bytes.contains(&b'y') {
        return None;
    }
    let mut out = String::with_capacity(bytes.len());
    let mut changed = false;
    for i in 0..bytes.len() {
        let b = bytes[i];
        if b == b'y'
            && i > 0
            && i + 1 < bytes.len()
            && matches!(bytes[i - 1], b'a' | b'e' | b'i' | b'o' | b'u')
            && bytes[i + 1] == b'e'
        {
            changed = true;
            continue;
        }
        out.push(b as char);
    }
    if changed && out.len() >= 3 {
        Some(out)
    } else {
        None
    }
}

fn prefer_listed(listed: &[String], matches: &mut [RomanMatch]) {
    let at = listed
        .iter()
        .find_map(|word| matches.iter().position(|m| m.entry.word == *word));
    let Some(at) = at else {
        return;
    };
    let target_freq = matches[at].entry.frequency;
    let has_rival = matches.iter().enumerate().any(|(i, it)| {
        i != at
            && (it.is_exact() || (it.quality >= RIVAL_QUALITY && it.entry.frequency >= target_freq))
            && !listed.iter().any(|w| w == &it.entry.word)
            && it.entry.frequency >= RIVAL_FREQUENCY
    });
    if has_rival {
        return;
    }
    matches[at].quality = 1.0;
    matches[at].listed_spelling = true;
}

/// Generic phonetic Romanized lookup over any [`NepaliLexiconStore`] implementation.
///
/// Used as the default body of [`NepaliLexiconStore::lookup_romanized`] for custom or mock
/// stores; [`CoreLexicon`] overrides the method with its faster native index.
pub fn lookup_romanized_via_store<L: NepaliLexiconStore + ?Sized>(
    lexicon: &L,
    input: &str,
) -> Vec<RomanMatch> {
    let lower = input.to_lowercase();
    let query_keys = loose_keys(&lower);
    if query_keys.is_empty() {
        return Vec::new();
    }

    let listed = lexicon.listed_roman_spellings(&lower);
    let mut cand_order: Vec<String> = Vec::new();
    let mut cand_map: HashMap<String, LexiconEntry> = HashMap::new();
    let mut insert_cand = |e: LexiconEntry| {
        if !cand_map.contains_key(&e.word) {
            cand_order.push(e.word.clone());
            cand_map.insert(e.word.clone(), e);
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
        if let Some(elided) = elide_intervocalic_y(qk) {
            for e in lexicon.lookup_roman_loose(&elided, BINARY_TYPO_LIMIT) {
                insert_cand(e);
            }
            query_elided[q_idx] = Some(elided);
        }
        let sk = skeleton(qk);
        for e in lexicon.lookup_roman_skeleton(&sk, BINARY_ROMAN_LIMIT) {
            insert_cand(e);
        }
    }

    let typo_quality: Option<HashMap<String, f64>> =
        if !has_exact_loose_hit && lower.encode_utf16().count() >= 4 {
            let mut map: HashMap<String, f64> = HashMap::new();
            let mut seen_variants: HashSet<String> = HashSet::new();
            let mut probe_typo = |variant_key: &str, typo_q: f64| {
                for e in lexicon.lookup_roman_loose(variant_key, BINARY_TYPO_LIMIT) {
                    let word = e.word.clone();
                    insert_cand(e);
                    let slot = map.entry(word).or_insert(f64::NEG_INFINITY);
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
                    for i in 0..chars.len() - 1 {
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

    let mut result = Vec::with_capacity(cand_order.len());
    let mut lev_prev = vec![0usize; 32];
    let mut lev_cur = vec![0usize; 32];

    for word in cand_order {
        let Some(e) = cand_map.remove(&word) else {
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

        let mut quality = 0.0f64;
        let mut nasal_checked = false;
        let mut has_nasal_mark = false;
        for k in &word_keys {
            for (q_idx, qk) in query_keys.iter().enumerate() {
                let q = similarity_with_bufs(qk, k, &mut lev_prev, &mut lev_cur);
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

        if let Some(tq) = typo_quality.as_ref().and_then(|m| m.get(&e.word)) {
            if *tq > quality {
                quality = *tq;
            }
        }
        if !listed.is_empty() && listed.iter().any(|w| w == &e.word) {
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
                || lower == single_vowel_roman(&r).as_ref()
                || (has_trailing_schwa && lower == single_vowel_roman(r_no_schwa).as_ref())
        };
        let explicit_alias = e.aliases.iter().any(|a| a == &lower);
        let in_core_lexicon = lexicon.is_in_core(&e.word);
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
