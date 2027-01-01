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

//! English word engine (`EnglishWordEngine.kt` + `EnglishStarterWords.kt` + `MixedCaseNames.kt`).

use std::collections::HashMap;
use std::sync::OnceLock;

use crate::dictionary::akd::{DictionaryRow, MAX_FREQUENCY};
use crate::dictionary::core_lexicon::{
    parse_bigrams_tsv, Bigram, AKSHAR_DICT_V1_HEADER, AKSHAR_DICT_V1_SCALE_MAX,
    DEFAULT_TSV_FREQUENCY,
};
use crate::dictionary::eligibility::merge_flags;
use crate::dictionary::names::MixedCaseNames;
use crate::dictionary::starter_data::{ENGLISH_STARTER_BIGRAMS, ENGLISH_STARTER_TIERS};
use crate::error::CoreResult;
use crate::text::{
    contains_devanagari, frequency_norm, kotlin_lines, softmax, utf16_cmp,
    weighted_edit_distance_bytes, weighted_edit_distance_slices,
};
use crate::traits::{EnglishLexiconStore, OverlayView};
use crate::types::{Candidate, CandidateKind, FLAG_EXTENDED_VOCABULARY, FLAG_POSSIBLY_OFFENSIVE};

pub const MIN_AUTOCORRECT_LENGTH: usize = 3;
pub const MIN_AUTOCORRECT_FREQUENCY: u16 = 50;
pub const MIN_AUTOCORRECT_MARGIN: f64 = 0.3;
pub const CHEAP_EDIT_COST: f64 = 0.75;

const PREFIX_POOL: usize = 12;
const CORRECTION_POOL: usize = 8;
const EXPLICIT_PERSONAL_BOOST: f64 = 0.80;
const LEARNED_PERSONAL_BOOST: f64 = 0.50;
const MAX_USAGE_BOOST: f64 = 0.50;
const MAX_TOTAL_PERSONAL_BOOST: f64 = 1.15;
const MIN_EDIT_COST: f64 = 0.6;
const SAME_AS_KEY: u32 = u32::MAX;

const QWERTY_ROWS: [&[u8]; 3] = [b"qwertyuiop", b"asdfghjkl", b"zxcvbnm"];

const QWERTY_SUB_TABLE: [f64; 26 * 26] = {
    let mut table = [1.0f64; 26 * 26];
    let mut ai = 0usize;
    while ai < 26 {
        let mut bi = 0usize;
        while bi < 26 {
            let a = b'a' + ai as u8;
            let b = b'a' + bi as u8;
            let mut cost = 1.0;
            let mut r = 0usize;
            while r < 3 {
                let row = QWERTY_ROWS[r];
                let mut idx = 0usize;
                let mut found = false;
                while idx < row.len() {
                    if row[idx] == a {
                        found = true;
                        break;
                    }
                    idx += 1;
                }
                if found {
                    if (idx > 0 && row[idx - 1] == b) || (idx + 1 < row.len() && row[idx + 1] == b)
                    {
                        cost = 0.6;
                    } else if r + 1 < 3 {
                        let below = QWERTY_ROWS[r + 1];
                        if (idx < below.len() && below[idx] == b)
                            || (idx > 0 && idx - 1 < below.len() && below[idx - 1] == b)
                        {
                            cost = 0.8;
                        }
                    }
                    if cost == 1.0 && r > 0 {
                        let above = QWERTY_ROWS[r - 1];
                        if (idx < above.len() && above[idx] == b)
                            || (idx + 1 < above.len() && above[idx + 1] == b)
                        {
                            cost = 0.8;
                        }
                    }
                    break;
                }
                r += 1;
            }
            table[ai * 26 + bi] = cost;
            bi += 1;
        }
        ai += 1;
    }
    table
};

/// Linear 1..255 -> 1..1000 scaling table matching `EnglishWordEngine.SCALE_255_TABLE`.
fn scale_255_table() -> &'static [u16; 256] {
    static TABLE: OnceLock<[u16; 256]> = OnceLock::new();
    TABLE.get_or_init(|| {
        let mut t = [1u16; 256];
        for (f, slot) in t.iter_mut().enumerate().skip(1) {
            let scaled = ((f as f64) * f64::from(MAX_FREQUENCY) / (AKSHAR_DICT_V1_SCALE_MAX as f64)
                + 0.5)
                .floor()
                .clamp(1.0, f64::from(MAX_FREQUENCY)) as u16;
            *slot = scaled;
        }
        t
    })
}

/// Internal correction candidate (`EnglishWordEngine.Correction`).
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct EnglishCorrection {
    pub index: usize,
    pub cost: f64,
}

/// Read-only English word engine (`EnglishWordEngine.kt`).
///
/// Keys and capitalized display forms are stored in flat contiguous ASCII byte arenas
/// (`key_arena`, `display_arena`) instead of 116k individual heap `String` allocations.
#[derive(Debug, Clone)]
pub struct EnglishLexicon {
    word_count: usize,
    /// Flat contiguous ASCII lowercase keys, indexed by `key_offsets[i]..key_offsets[i + 1]`.
    key_arena: Box<[u8]>,
    key_offsets: Box<[u32]>,
    /// Flat contiguous display strings for capitalized-only entries (`display_idx[i] != SAME_AS_KEY`).
    display_arena: Box<[u8]>,
    display_offsets: Box<[u32]>,
    /// `SAME_AS_KEY` when `display(i) == key(i)`, else index into `display_offsets`.
    display_idx: Box<[u32]>,
    freqs: Box<[u16]>,
    flag_bits: Box<[u32]>,
    has_lowercase_form: Box<[bool]>,
    char_masks: Box<[u32]>,
    first_letter_bounds: [usize; 27],
    bigrams_by_previous: HashMap<String, Vec<(String, u16)>>,
    uses_built_in_starter: bool,
    names: MixedCaseNames,
}

impl EnglishLexicon {
    /// Builds the engine backed by the built-in everyday-English starter list.
    pub fn built_in(names: MixedCaseNames) -> Self {
        Self::from_rows(&[], &[], names)
    }

    /// Builds an engine from parsed [`DictionaryRow`]s and optional extra bigrams.
    pub fn from_rows(rows: &[DictionaryRow], bigrams: &[Bigram], names: MixedCaseNames) -> Self {
        let latin: Vec<&DictionaryRow> = rows.iter().filter(|r| is_word_token(&r.word)).collect();
        let uses_starter = latin.is_empty();
        let owned_starter: Vec<DictionaryRow>;
        let source_slice: Vec<(&str, u16, u32)> = if uses_starter {
            owned_starter = starter_rows();
            owned_starter
                .iter()
                .map(|r| (r.word.as_str(), r.frequency, u32::from(r.flags)))
                .collect()
        } else {
            latin
                .into_iter()
                .map(|r| (r.word.as_str(), r.frequency, u32::from(r.flags)))
                .collect()
        };

        struct Agg {
            display: String,
            freq: u16,
            flags: u32,
            lower: bool,
        }
        let mut agg: HashMap<String, Agg> = HashMap::with_capacity(source_slice.len() * 2);
        for (word, freq, flags) in source_slice {
            let key = word.to_ascii_lowercase();
            let is_lower = word == key;
            let clamped = freq.clamp(1, MAX_FREQUENCY);
            match agg.get_mut(&key) {
                None => {
                    agg.insert(
                        key,
                        Agg {
                            display: word.to_owned(),
                            freq: clamped,
                            flags,
                            lower: is_lower,
                        },
                    );
                }
                Some(a) => {
                    a.freq = a.freq.max(clamped);
                    a.flags |= flags;
                    if is_lower && !a.lower {
                        a.display = word.to_owned();
                        a.lower = true;
                    }
                }
            }
        }

        let mut sorted: Vec<(String, Agg)> = agg.into_iter().collect();
        sorted.sort_by(|a, b| a.0.as_bytes().cmp(b.0.as_bytes()));

        let n = sorted.len();
        let total_key_bytes: usize = sorted.iter().map(|(k, _)| k.len()).sum();
        let mut key_arena = Vec::with_capacity(total_key_bytes);
        let mut key_offsets = Vec::with_capacity(n + 1);
        key_offsets.push(0u32);
        let mut display_arena = Vec::new();
        let mut display_offsets = Vec::new();
        display_offsets.push(0u32);
        let mut display_idx = Vec::with_capacity(n);
        let mut freqs = Vec::with_capacity(n);
        let mut flag_bits = Vec::with_capacity(n);
        let mut has_lowercase_form = Vec::with_capacity(n);
        let mut char_masks = Vec::with_capacity(n);

        for (k, a) in sorted {
            char_masks.push(ascii_char_mask_bytes(k.as_bytes()));
            key_arena.extend_from_slice(k.as_bytes());
            key_offsets.push(key_arena.len() as u32);
            if a.display.as_bytes() == k.as_bytes() {
                display_idx.push(SAME_AS_KEY);
            } else {
                let d_id = (display_offsets.len() - 1) as u32;
                display_arena.extend_from_slice(a.display.as_bytes());
                display_offsets.push(display_arena.len() as u32);
                display_idx.push(d_id);
            }
            freqs.push(a.freq);
            flag_bits.push(a.flags);
            has_lowercase_form.push(a.lower);
        }

        let first_letter_bounds = build_first_letter_bounds(&key_arena, &key_offsets, n);
        Self {
            word_count: n,
            key_arena: key_arena.into_boxed_slice(),
            key_offsets: key_offsets.into_boxed_slice(),
            display_arena: display_arena.into_boxed_slice(),
            display_offsets: display_offsets.into_boxed_slice(),
            display_idx: display_idx.into_boxed_slice(),
            freqs: freqs.into_boxed_slice(),
            flag_bits: flag_bits.into_boxed_slice(),
            has_lowercase_form: has_lowercase_form.into_boxed_slice(),
            char_masks: char_masks.into_boxed_slice(),
            first_letter_bounds,
            bigrams_by_previous: build_bigrams_map(bigrams),
            uses_built_in_starter: uses_starter,
            names,
        }
    }

    /// Single-pass zero-String-per-row parser matching `EnglishWordEngine.fromTsv`.
    pub fn from_tsv(content: &str, bigrams_tsv: &str, names_text: &str) -> Self {
        let names = if names_text.is_empty() {
            MixedCaseNames::empty()
        } else {
            MixedCaseNames::from_text(names_text)
        };
        let extra_bigrams = if bigrams_tsv.is_empty() {
            Vec::new()
        } else {
            parse_bigrams_tsv(bigrams_tsv)
        };
        let bigrams_map = build_bigrams_map(&extra_bigrams);

        let bytes = content.as_bytes();
        let len = bytes.len();
        let init_cap = (len / 13 + 64).clamp(64, 65_536);

        // Flat arenas avoid 116k individual heap String allocations while parsing.
        let mut raw_key_arena: Vec<u8> = Vec::with_capacity(init_cap * 8);
        let mut raw_key_offs: Vec<u32> = Vec::with_capacity(init_cap + 1);
        raw_key_offs.push(0);
        let mut raw_disp_arena: Vec<u8> = Vec::with_capacity(init_cap);
        let mut raw_disp_offs: Vec<u32> = Vec::with_capacity(init_cap / 8 + 16);
        raw_disp_offs.push(0);
        let mut raw_disp_idx: Vec<u32> = Vec::with_capacity(init_cap);

        // Positive = explicit frequency from file; negative = negated default frequency.
        let mut raw_freqs: Vec<i32> = Vec::with_capacity(init_cap);
        let mut raw_flags: Vec<u32> = Vec::with_capacity(init_cap);
        let mut raw_masks: Vec<u32> = Vec::with_capacity(init_cap);
        let mut bucket_counts = [0usize; 26];

        let mut raw_max = 0u32;
        let mut scale_max = 0u32;
        let default_freq = i32::from(DEFAULT_TSV_FREQUENCY.clamp(1, MAX_FREQUENCY));
        let mut first = true;

        for raw_line in kotlin_lines(content) {
            let mut line = raw_line;
            if first {
                line = line.strip_prefix('\u{FEFF}').unwrap_or(line);
                first = false;
            }
            line = line.trim_end_matches(['\r', '\n', ' ', '\t']);
            let t = line.trim_start();
            if t.is_empty() {
                continue;
            }
            if t.starts_with('#') {
                if scale_max == 0 && t.starts_with(AKSHAR_DICT_V1_HEADER) {
                    scale_max = AKSHAR_DICT_V1_SCALE_MAX;
                }
                continue;
            }

            let (w_str, col1_opt, col2_opt): (&str, Option<&str>, Option<&str>) =
                if let Some(tab1) = t.find('\t') {
                    let w = t[..tab1].trim_end();
                    if w.is_empty() {
                        continue;
                    }
                    let rest1 = &t[tab1 + 1..];
                    if let Some(tab2) = rest1.find('\t') {
                        let c1 = rest1[..tab2].trim();
                        let rest2 = &rest1[tab2 + 1..];
                        let c2 = match rest2.find('\t') {
                            Some(tab3) => rest2[..tab3].trim(),
                            None => rest2.trim(),
                        };
                        (w, Some(c1), Some(c2))
                    } else {
                        (w, Some(rest1.trim()), None)
                    }
                } else {
                    let mut it = t.split_whitespace();
                    let Some(w) = it.next() else {
                        continue;
                    };
                    (w, it.next(), it.next())
                };

            if let Some(c1) = col1_opt {
                if is_word_column_title(w_str, c1) {
                    continue;
                }
            }

            let file_freq: Option<u32> = col1_opt
                .filter(|s| !s.is_empty())
                .and_then(|s| s.parse::<i64>().ok())
                .map(|v| v.clamp(1, i64::from(i32::MAX)) as u32);
            if let Some(ff) = file_freq {
                if ff > raw_max {
                    raw_max = ff;
                }
            }

            let wb = w_str.as_bytes();
            let Some(&first_b) = wb.first() else {
                continue;
            };
            let (bucket, mut all_lower) = if first_b.is_ascii_lowercase() {
                ((first_b - b'a') as usize, true)
            } else if first_b.is_ascii_uppercase() {
                ((first_b - b'A') as usize, false)
            } else {
                continue;
            };
            let mut mask = 1u32 << bucket;
            let mut valid = true;
            for &b in &wb[1..] {
                if b.is_ascii_lowercase() {
                    mask |= 1u32 << (b - b'a');
                } else if b.is_ascii_uppercase() {
                    all_lower = false;
                    mask |= 1u32 << (b - b'A');
                } else if b == b'\'' || b == b'-' {
                    // allowed inner punctuation
                } else {
                    valid = false;
                    break;
                }
            }
            if !valid {
                continue;
            }

            let flags: u32 = col2_opt
                .filter(|s| !s.is_empty())
                .and_then(|s| s.parse::<i32>().ok())
                .map_or(0u32, |v| v.max(0) as u32);

            if all_lower {
                raw_key_arena.extend_from_slice(wb);
                raw_disp_idx.push(SAME_AS_KEY);
            } else {
                for &b in wb {
                    raw_key_arena.push(b.to_ascii_lowercase());
                }
                let d_id = (raw_disp_offs.len() - 1) as u32;
                raw_disp_arena.extend_from_slice(wb);
                raw_disp_offs.push(raw_disp_arena.len() as u32);
                raw_disp_idx.push(d_id);
            }
            raw_key_offs.push(raw_key_arena.len() as u32);
            raw_freqs.push(match file_freq {
                Some(ff) => ff as i32,
                None => -default_freq,
            });
            raw_flags.push(flags);
            raw_masks.push(mask);
            bucket_counts[bucket] += 1;
        }

        let count = raw_freqs.len();
        if count == 0 {
            return Self::from_rows(&[], &extra_bigrams, names);
        }

        let raw_key_of = |idx: usize| -> &[u8] {
            let s = raw_key_offs[idx] as usize;
            let e = raw_key_offs[idx + 1] as usize;
            &raw_key_arena[s..e]
        };
        let raw_disp_of = |idx: usize| -> &[u8] {
            let d = raw_disp_idx[idx];
            if d == SAME_AS_KEY {
                raw_key_of(idx)
            } else {
                let s = raw_disp_offs[d as usize] as usize;
                let e = raw_disp_offs[d as usize + 1] as usize;
                &raw_disp_arena[s..e]
            }
        };

        // Bucket-scatter by first ASCII letter, preserving file order within each bucket.
        let mut bucket_starts = [0usize; 26];
        let mut bucket_cursors = [0usize; 26];
        let mut offset = 0usize;
        for b in 0..26 {
            bucket_starts[b] = offset;
            bucket_cursors[b] = offset;
            offset += bucket_counts[b];
        }
        let mut order = vec![0usize; count];
        for i in 0..count {
            let b = (raw_key_arena[raw_key_offs[i] as usize] - b'a') as usize;
            order[bucket_cursors[b]] = i;
            bucket_cursors[b] += 1;
        }

        // Stable sort inside each bucket.
        for b in 0..26 {
            let lo = bucket_starts[b];
            let hi = bucket_cursors[b];
            if hi - lo > 1 {
                order[lo..hi].sort_by(|&a, &b| raw_key_of(a).cmp(raw_key_of(b)));
            }
        }

        let has_duplicates = (1..count).any(|i| raw_key_of(order[i]) == raw_key_of(order[i - 1]));
        let log_denom = if scale_max == 0 && raw_max > u32::from(MAX_FREQUENCY) {
            (1.0 + f64::from(raw_max)).ln()
        } else {
            0.0
        };

        let mut key_arena = Vec::with_capacity(raw_key_arena.len());
        let mut key_offsets = Vec::with_capacity(count + 1);
        key_offsets.push(0u32);
        let mut display_arena = Vec::with_capacity(raw_disp_arena.len());
        let mut display_offsets = Vec::with_capacity(raw_disp_offs.len());
        display_offsets.push(0u32);
        let mut display_idx = Vec::with_capacity(count);
        let mut freqs = Vec::with_capacity(count);
        let mut flag_bits = Vec::with_capacity(count);
        let mut has_lower = Vec::with_capacity(count);
        let mut char_masks = Vec::with_capacity(count);

        if !has_duplicates {
            for &idx in &order {
                let kb = raw_key_of(idx);
                let db = raw_disp_of(idx);
                let is_low = raw_disp_idx[idx] == SAME_AS_KEY;
                key_arena.extend_from_slice(kb);
                key_offsets.push(key_arena.len() as u32);
                if is_low {
                    display_idx.push(SAME_AS_KEY);
                } else {
                    let d_id = (display_offsets.len() - 1) as u32;
                    display_arena.extend_from_slice(db);
                    display_offsets.push(display_arena.len() as u32);
                    display_idx.push(d_id);
                }
                freqs.push(scale_parsed_freq(raw_freqs[idx], scale_max, log_denom));
                flag_bits.push(raw_flags[idx]);
                has_lower.push(is_low);
                char_masks.push(raw_masks[idx]);
            }
            let first_letter_bounds = build_first_letter_bounds(&key_arena, &key_offsets, count);
            return Self {
                word_count: count,
                key_arena: key_arena.into_boxed_slice(),
                key_offsets: key_offsets.into_boxed_slice(),
                display_arena: display_arena.into_boxed_slice(),
                display_offsets: display_offsets.into_boxed_slice(),
                display_idx: display_idx.into_boxed_slice(),
                freqs: freqs.into_boxed_slice(),
                flag_bits: flag_bits.into_boxed_slice(),
                has_lowercase_form: has_lower.into_boxed_slice(),
                char_masks: char_masks.into_boxed_slice(),
                first_letter_bounds,
                bigrams_by_previous: bigrams_map,
                uses_built_in_starter: false,
                names,
            };
        }

        // General path with duplicate lowercase keys: exact two-stage merge matching Kotlin.
        let mut i = 0usize;
        while i < count {
            let kb = raw_key_of(order[i]);
            let mut j = i + 1;
            while j < count && raw_key_of(order[j]) == kb {
                j += 1;
            }
            if j == i + 1 {
                let idx = order[i];
                let is_low = raw_disp_idx[idx] == SAME_AS_KEY;
                key_arena.extend_from_slice(kb);
                key_offsets.push(key_arena.len() as u32);
                if is_low {
                    display_idx.push(SAME_AS_KEY);
                } else {
                    let db = raw_disp_of(idx);
                    let d_id = (display_offsets.len() - 1) as u32;
                    display_arena.extend_from_slice(db);
                    display_offsets.push(display_arena.len() as u32);
                    display_idx.push(d_id);
                }
                freqs.push(scale_parsed_freq(raw_freqs[idx], scale_max, log_denom));
                flag_bits.push(raw_flags[idx]);
                has_lower.push(is_low);
                char_masks.push(raw_masks[idx]);
            } else {
                struct ExactRow<'a> {
                    word: &'a [u8],
                    freq: i32,
                    flags: u32,
                    explicit: bool,
                }
                let mut exact: Vec<ExactRow<'_>> = Vec::with_capacity(4);
                for &idx in &order[i..j] {
                    let w = raw_disp_of(idx);
                    let rf = raw_freqs[idx];
                    let is_exp = rf > 0;
                    let f = if is_exp { rf } else { -rf };
                    let fl = raw_flags[idx];
                    if let Some(ex) = exact.iter_mut().find(|r| r.word == w) {
                        let old_fl = ex.flags;
                        let ext = (old_fl & u32::from(FLAG_EXTENDED_VOCABULARY)) != 0
                            || (fl & u32::from(FLAG_EXTENDED_VOCABULARY)) != 0;
                        if f > ex.freq {
                            ex.freq = f;
                        }
                        let merged_byte =
                            merge_flags((old_fl & 0xFF) as u8, (fl & 0xFF) as u8, ext);
                        ex.flags = u32::from(merged_byte);
                        if is_exp {
                            ex.explicit = true;
                        }
                    } else {
                        exact.push(ExactRow {
                            word: w,
                            freq: f,
                            flags: fl,
                            explicit: is_exp,
                        });
                    }
                }

                let mut best_display: &[u8] = b"";
                let mut best_freq = 0u16;
                let mut best_flags = 0u32;
                let mut best_lower = false;
                for (e_idx, ex) in exact.iter().enumerate() {
                    let signed_f = if ex.explicit { ex.freq } else { -ex.freq };
                    let sf = scale_parsed_freq(signed_f, scale_max, log_denom);
                    let is_low = ex.word == kb;
                    if e_idx == 0 {
                        best_display = ex.word;
                        best_freq = sf;
                        best_flags = ex.flags;
                        best_lower = is_low;
                    } else {
                        if sf > best_freq {
                            best_freq = sf;
                        }
                        best_flags |= ex.flags;
                        if is_low && !best_lower {
                            best_display = ex.word;
                            best_lower = true;
                        }
                    }
                }
                key_arena.extend_from_slice(kb);
                key_offsets.push(key_arena.len() as u32);
                if best_display == kb {
                    display_idx.push(SAME_AS_KEY);
                } else {
                    let d_id = (display_offsets.len() - 1) as u32;
                    display_arena.extend_from_slice(best_display);
                    display_offsets.push(display_arena.len() as u32);
                    display_idx.push(d_id);
                }
                freqs.push(best_freq);
                flag_bits.push(best_flags);
                has_lower.push(best_lower);
                char_masks.push(raw_masks[order[i]]);
            }
            i = j;
        }

        let n = freqs.len();
        let first_letter_bounds = build_first_letter_bounds(&key_arena, &key_offsets, n);
        Self {
            word_count: n,
            key_arena: key_arena.into_boxed_slice(),
            key_offsets: key_offsets.into_boxed_slice(),
            display_arena: display_arena.into_boxed_slice(),
            display_offsets: display_offsets.into_boxed_slice(),
            display_idx: display_idx.into_boxed_slice(),
            freqs: freqs.into_boxed_slice(),
            flag_bits: flag_bits.into_boxed_slice(),
            has_lowercase_form: has_lower.into_boxed_slice(),
            char_masks: char_masks.into_boxed_slice(),
            first_letter_bounds,
            bigrams_by_previous: bigrams_map,
            uses_built_in_starter: false,
            names,
        }
    }

    pub fn uses_built_in_starter(&self) -> bool {
        self.uses_built_in_starter
    }

    pub fn names(&self) -> &MixedCaseNames {
        &self.names
    }

    #[inline]
    fn key_bytes(&self, i: usize) -> &[u8] {
        let s = self.key_offsets[i] as usize;
        let e = self.key_offsets[i + 1] as usize;
        &self.key_arena[s..e]
    }

    #[inline]
    fn key_str(&self, i: usize) -> &str {
        // Every key is validated ASCII lowercase.
        std::str::from_utf8(self.key_bytes(i)).unwrap_or("")
    }

    #[inline]
    fn display_str(&self, i: usize) -> &str {
        let d = self.display_idx[i];
        if d == SAME_AS_KEY {
            self.key_str(i)
        } else {
            let s = self.display_offsets[d as usize] as usize;
            let e = self.display_offsets[d as usize + 1] as usize;
            std::str::from_utf8(&self.display_arena[s..e]).unwrap_or("")
        }
    }

    /// Dictionary words starting with `prefix`, most frequent first, in display form.
    pub fn words_with_prefix(
        &self,
        prefix: &str,
        limit: usize,
        allow_offensive: bool,
    ) -> Vec<String> {
        let lower = prefix.trim().to_lowercase();
        let indices = self.prefix_indices(&lower, limit, allow_offensive, None);
        indices
            .into_iter()
            .map(|idx| self.display_str(idx).to_owned())
            .collect()
    }

    /// Words that typically follow `previous_word`, strongest first (`predictNextWords`).
    pub fn predict_next_words(
        &self,
        previous_word: &str,
        max_candidates: usize,
        allow_offensive: bool,
        overlay: Option<&dyn OverlayView>,
    ) -> Vec<Candidate> {
        if max_candidates == 0 {
            return Vec::new();
        }
        let active_overlay = overlay.filter(|o| o.has_active_data());
        let prev_lower = previous_word.trim().to_lowercase();
        let Some(entries) = self.bigrams_by_previous.get(&prev_lower) else {
            return Vec::new();
        };
        let mut next: Vec<(&str, u16)> = entries
            .iter()
            .filter_map(|(w, wt)| {
                let idx = self.index_of(w);
                let ok_dict = idx.is_none_or(|i| self.allowed(i, allow_offensive, active_overlay));
                let not_blocked = active_overlay.is_none_or(|o| !o.is_blocked(w));
                if ok_dict && not_blocked {
                    Some((w.as_str(), *wt))
                } else {
                    None
                }
            })
            .collect();
        next.sort_by(|a, b| {
            b.1.cmp(&a.1)
                .then_with(|| self.frequency_of(b.0).cmp(&self.frequency_of(a.0)))
        });
        next.truncate(max_candidates);
        let total: f64 = next.iter().map(|(_, wt)| f64::from(*wt)).sum();
        next.into_iter()
            .map(|(w, wt)| {
                let text = match self.index_of(w) {
                    Some(i) => self.display_str(i).to_owned(),
                    None => w.to_owned(),
                };
                let conf = if total > 0.0 {
                    (f64::from(wt) / total).clamp(0.0, 1.0)
                } else {
                    0.0
                };
                Candidate {
                    text,
                    secondary_text: None,
                    raw_typed_text: None,
                    confidence: conf,
                    kind: CandidateKind::Word,
                    is_auto_commit: false,
                    is_verbatim: false,
                    is_eligible_for_user_removal: true,
                }
            })
            .collect()
    }

    #[inline]
    fn index_of(&self, lower_key: &str) -> Option<usize> {
        self.index_of_bytes(lower_key.as_bytes())
    }

    /// Zero-allocation case-insensitive lookup for trimmed ASCII inputs.
    #[inline]
    fn index_of_trimmed_ci(&self, trimmed: &str) -> Option<usize> {
        let bytes = trimmed.as_bytes();
        let n = bytes.len();
        if n == 0 {
            return None;
        }
        let mut has_upper = false;
        for &b in bytes {
            if b >= 0x80 {
                // Dictionary keys are purely ASCII, so any non-ASCII trimmed word is absent.
                return None;
            }
            if b.is_ascii_uppercase() {
                has_upper = true;
            }
        }
        if !has_upper {
            return self.index_of_bytes(bytes);
        }
        if n <= 64 {
            let mut stack = [0u8; 64];
            for i in 0..n {
                stack[i] = bytes[i].to_ascii_lowercase();
            }
            return self.index_of_bytes(&stack[..n]);
        }
        let lower = trimmed.to_ascii_lowercase();
        self.index_of_bytes(lower.as_bytes())
    }

    #[inline]
    fn index_of_bytes(&self, key: &[u8]) -> Option<usize> {
        let &first = key.first()?;
        if !first.is_ascii_lowercase() {
            return None;
        }
        let b = (first - b'a') as usize;
        let mut lo = self.first_letter_bounds[b];
        let mut hi = self.first_letter_bounds[b + 1];
        if lo >= hi {
            return None;
        }
        let arena = &self.key_arena;
        let offs = &self.key_offsets;
        while lo < hi {
            let mid = lo + ((hi - lo) >> 1);
            let s = offs[mid] as usize;
            let e = offs[mid + 1] as usize;
            match arena[s..e].cmp(key) {
                std::cmp::Ordering::Less => lo = mid + 1,
                std::cmp::Ordering::Greater => hi = mid,
                std::cmp::Ordering::Equal => return Some(mid),
            }
        }
        None
    }

    fn lower_bound_in_bucket(&self, lower_key: &[u8]) -> usize {
        let Some(&first) = lower_key.first() else {
            return self.word_count;
        };
        if !first.is_ascii_lowercase() {
            return self.word_count;
        }
        let b = (first - b'a') as usize;
        let mut lo = self.first_letter_bounds[b];
        let mut hi = self.first_letter_bounds[b + 1];
        let arena = &self.key_arena;
        let offs = &self.key_offsets;
        while lo < hi {
            let mid = lo + ((hi - lo) >> 1);
            let s = offs[mid] as usize;
            let e = offs[mid + 1] as usize;
            if &arena[s..e] < lower_key {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        lo
    }

    #[inline]
    fn allowed(&self, i: usize, allow_offensive: bool, overlay: Option<&dyn OverlayView>) -> bool {
        if !allow_offensive && (self.flag_bits[i] & u32::from(FLAG_POSSIBLY_OFFENSIVE)) != 0 {
            return false;
        }
        overlay.is_none_or(|o| !o.is_blocked(self.key_str(i)))
    }

    #[inline]
    fn is_top_word_candidate(&self, i: usize, allow_offensive: bool) -> bool {
        if !allow_offensive && (self.flag_bits[i] & u32::from(FLAG_POSSIBLY_OFFENSIVE)) != 0 {
            return false;
        }
        let kb = self.key_bytes(i);
        (2..=20).contains(&kb.len()) && kb.iter().all(|b| b.is_ascii_lowercase())
    }

    fn prefix_indices(
        &self,
        lower_prefix: &str,
        limit: usize,
        allow_offensive: bool,
        overlay: Option<&dyn OverlayView>,
    ) -> Vec<usize> {
        if lower_prefix.is_empty() || limit == 0 {
            return Vec::new();
        }
        let pb = lower_prefix.as_bytes();
        let Some(&first) = pb.first() else {
            return Vec::new();
        };
        if !first.is_ascii_lowercase() {
            return Vec::new();
        }
        let b = (first - b'a') as usize;
        let bucket_end = self.first_letter_bounds[b + 1];
        let mut best: Vec<usize> = Vec::with_capacity(limit);
        let mut i = self.lower_bound_in_bucket(pb);
        while i < bucket_end && self.key_bytes(i).starts_with(pb) {
            let freq = self.freqs[i];
            if (best.len() < limit || freq > self.freqs[best[best.len() - 1]])
                && self.allowed(i, allow_offensive, overlay)
            {
                let mut pos = if best.len() < limit {
                    best.push(i);
                    best.len() - 1
                } else {
                    limit - 1
                };
                while pos > 0 && self.freqs[best[pos - 1]] < freq {
                    best[pos] = best[pos - 1];
                    pos -= 1;
                }
                best[pos] = i;
            }
            i += 1;
        }
        best
    }

    fn is_proper_prefix_of_known_word(
        &self,
        lower_token: &str,
        allow_offensive: bool,
        overlay: Option<&dyn OverlayView>,
    ) -> bool {
        let tb = lower_token.as_bytes();
        let Some(&first) = tb.first() else {
            return false;
        };
        if !first.is_ascii_lowercase() {
            return false;
        }
        let b = (first - b'a') as usize;
        let bucket_end = self.first_letter_bounds[b + 1];
        let mut i = self.lower_bound_in_bucket(tb);
        while i < bucket_end && self.key_bytes(i).starts_with(tb) {
            if self.key_bytes(i).len() > tb.len()
                && self.has_lowercase_form[i]
                && self.allowed(i, allow_offensive, overlay)
            {
                return true;
            }
            i += 1;
        }
        false
    }

    fn corrections(
        &self,
        lower_token: &str,
        max_cost: f64,
        allow_offensive: bool,
        overlay: Option<&dyn OverlayView>,
    ) -> Vec<EnglishCorrection> {
        let tb = lower_token.as_bytes();
        let n = tb.len();
        let mut found: Vec<EnglishCorrection> = Vec::with_capacity(16);
        let mut stack0 = [0.0f64; 64];
        let mut stack1 = [0.0f64; 64];
        let mut stack2 = [0.0f64; 64];
        let mut buf0 = Vec::new();
        let mut buf1 = Vec::new();
        let mut buf2 = Vec::new();

        let mut consider = |idx: Option<usize>| {
            let Some(i) = idx else {
                return;
            };
            let kb = self.key_bytes(i);
            if kb == tb {
                return;
            }
            if found.iter().any(|c| c.index == i) {
                return;
            }
            if !self.allowed(i, allow_offensive, overlay) {
                return;
            }
            let d = if kb.len() < stack0.len() {
                cost_with_slices(tb, kb, max_cost, &mut stack0, &mut stack1, &mut stack2)
            } else {
                cost_with_scratch(tb, kb, max_cost, &mut buf0, &mut buf1, &mut buf2)
            };
            if d <= max_cost {
                found.push(EnglishCorrection { index: i, cost: d });
            }
        };

        // 1. Single edits via stack-allocated byte buffers (zero heap allocation for len < 64).
        if n < 64 {
            let mut work = [0u8; 64];
            if n > 1 {
                for p in 0..n {
                    work[..p].copy_from_slice(&tb[..p]);
                    work[p..n - 1].copy_from_slice(&tb[p + 1..]);
                    consider(self.index_of_bytes(&work[..n - 1]));
                }
            }
            work[..n].copy_from_slice(tb);
            for p in 0..n.saturating_sub(1) {
                if work[p] != work[p + 1] {
                    work.swap(p, p + 1);
                    consider(self.index_of_bytes(&work[..n]));
                    work.swap(p, p + 1);
                }
            }
            for p in 0..=n {
                work[..p].copy_from_slice(&tb[..p]);
                work[p + 1..=n].copy_from_slice(&tb[p..]);
                for ch in b'a'..=b'z' {
                    work[p] = ch;
                    consider(self.index_of_bytes(&work[..=n]));
                }
            }
            work[..n].copy_from_slice(tb);
            for p in 0..n {
                let orig = work[p];
                for ch in b'a'..=b'z' {
                    if ch != orig {
                        work[p] = ch;
                        consider(self.index_of_bytes(&work[..n]));
                    }
                }
                work[p] = orig;
            }
        } else {
            let mut del_buf = vec![0u8; n - 1];
            for p in 0..n {
                del_buf[..p].copy_from_slice(&tb[..p]);
                del_buf[p..].copy_from_slice(&tb[p + 1..]);
                consider(self.index_of_bytes(&del_buf));
            }
            let mut swap_buf = tb.to_vec();
            for p in 0..n - 1 {
                if swap_buf[p] != swap_buf[p + 1] {
                    swap_buf.swap(p, p + 1);
                    consider(self.index_of_bytes(&swap_buf));
                    swap_buf.swap(p, p + 1);
                }
            }
            let mut ins_buf = vec![0u8; n + 1];
            for p in 0..=n {
                ins_buf[..p].copy_from_slice(&tb[..p]);
                ins_buf[p + 1..].copy_from_slice(&tb[p..]);
                for ch in b'a'..=b'z' {
                    ins_buf[p] = ch;
                    consider(self.index_of_bytes(&ins_buf));
                }
            }
            let mut sub_buf = tb.to_vec();
            for p in 0..n {
                let orig = sub_buf[p];
                for ch in b'a'..=b'z' {
                    if ch != orig {
                        sub_buf[p] = ch;
                        consider(self.index_of_bytes(&sub_buf));
                    }
                }
                sub_buf[p] = orig;
            }
        }

        // 2. Longer tokens: bounded scan of same first-letter bucket with bitmask prefilter.
        if n >= 5 && max_cost > 1.0 {
            if let Some(&first) = tb.first() {
                if first.is_ascii_lowercase() {
                    let b = (first - b'a') as usize;
                    let token_mask = ascii_char_mask_bytes(tb);
                    let max_distinct_diff = (max_cost / MIN_EDIT_COST + 1e-9) as u32;
                    let min_len = n - 2;
                    let max_len = n + 2;
                    let bucket_end = self.first_letter_bounds[b + 1];
                    let offs = &self.key_offsets;
                    let masks = &self.char_masks;
                    for i in self.first_letter_bounds[b]..bucket_end {
                        let len = (offs[i + 1] - offs[i]) as usize;
                        if (min_len..=max_len).contains(&len) {
                            let m = masks[i];
                            if (token_mask & !m).count_ones() <= max_distinct_diff
                                && (m & !token_mask).count_ones() <= max_distinct_diff
                            {
                                consider(Some(i));
                            }
                        }
                    }
                }
            }
        }

        if found.len() > 1 {
            // Mirror OpenJDK 17 HashMap<Int, Double> bucket iteration order before stable TimSort
            // in EnglishWordEngine.corrections() (Kotlin does not tie-break equal (cost, freq)).
            let mut cap = 16usize;
            while found.len() > (cap * 3) / 4 {
                cap <<= 1;
            }
            let mask = cap - 1;
            found.sort_by(|a, b| {
                a.cost
                    .total_cmp(&b.cost)
                    .then_with(|| self.freqs[b.index].cmp(&self.freqs[a.index]))
                    .then_with(|| {
                        let ha = (a.index ^ (a.index >> 16)) & mask;
                        let hb = (b.index ^ (b.index >> 16)) & mask;
                        ha.cmp(&hb)
                    })
            });
        }
        found
    }
}

impl EnglishLexiconStore for EnglishLexicon {
    fn size(&self) -> usize {
        self.word_count
    }

    fn is_known_word(&self, word: &str) -> bool {
        let w = word.trim();
        let Some(&first_b) = w.as_bytes().first() else {
            return false;
        };
        let Some(i) = self.index_of_trimmed_ci(w) else {
            return false;
        };
        self.has_lowercase_form[i] || first_b.is_ascii_uppercase()
    }

    fn frequency_of(&self, word: &str) -> u16 {
        self.index_of_trimmed_ci(word.trim())
            .map_or(0, |i| self.freqs[i])
    }

    fn is_possibly_offensive(&self, word: &str) -> bool {
        self.index_of_trimmed_ci(word.trim())
            .is_some_and(|i| (self.flag_bits[i] & u32::from(FLAG_POSSIBLY_OFFENSIVE)) != 0)
    }

    fn is_mixed_case_name(&self, token: &str) -> bool {
        self.names.contains(token)
    }

    fn bigram_weight(&self, previous: &str, next: &str) -> u16 {
        let prev_t = previous.trim();
        let next_t = next.trim();
        if prev_t.is_empty() || next_t.is_empty() {
            return 0;
        }
        if prev_t.is_ascii() && prev_t.len() <= 64 && next_t.is_ascii() && next_t.len() <= 64 {
            let mut pbuf = [0u8; 64];
            for (dst, &src) in pbuf.iter_mut().zip(prev_t.as_bytes()) {
                *dst = src.to_ascii_lowercase();
            }
            let prev_s = std::str::from_utf8(&pbuf[..prev_t.len()]).unwrap_or("");
            let Some(list) = self.bigrams_by_previous.get(prev_s) else {
                return 0;
            };
            let mut nbuf = [0u8; 64];
            for (dst, &src) in nbuf.iter_mut().zip(next_t.as_bytes()) {
                *dst = src.to_ascii_lowercase();
            }
            let next_s = std::str::from_utf8(&nbuf[..next_t.len()]).unwrap_or("");
            return list
                .iter()
                .find(|(w, _)| w == next_s)
                .map_or(0, |(_, wt)| *wt);
        }
        let prev = prev_t.to_lowercase();
        let nxt = next_t.to_lowercase();
        self.bigrams_by_previous
            .get(&prev)
            .and_then(|list| list.iter().find(|(w, _)| *w == nxt).map(|(_, wt)| *wt))
            .unwrap_or(0)
    }

    fn top_words(&self, limit: usize, allow_offensive: bool) -> Vec<(String, f64)> {
        if limit == 0 || self.word_count == 0 {
            return Vec::new();
        }
        let mut counts = [0usize; 1001];
        let mut total_valid = 0usize;
        for i in 0..self.word_count {
            if !self.is_top_word_candidate(i, allow_offensive) {
                continue;
            }
            let f = usize::from(self.freqs[i].clamp(1, 1000));
            counts[f] += 1;
            total_valid += 1;
        }
        if total_valid == 0 {
            return Vec::new();
        }
        let cap = limit.min(total_valid);
        let mut remaining = cap;
        let mut min_freq = 1000usize;
        while min_freq > 1 && remaining > counts[min_freq] {
            remaining -= counts[min_freq];
            min_freq -= 1;
        }
        let mut offsets = [0usize; 1001];
        let mut cursor = 0usize;
        for f in (min_freq..=1000).rev() {
            offsets[f] = cursor;
            cursor += if f > min_freq { counts[f] } else { remaining };
        }
        let mut selected = vec![0usize; cap];
        let mut ties_left = remaining;
        for i in 0..self.word_count {
            if !self.is_top_word_candidate(i, allow_offensive) {
                continue;
            }
            let f = usize::from(self.freqs[i].clamp(1, 1000));
            if f > min_freq {
                selected[offsets[f]] = i;
                offsets[f] += 1;
            } else if f == min_freq && ties_left > 0 {
                selected[offsets[f]] = i;
                offsets[f] += 1;
                ties_left -= 1;
            }
        }
        selected
            .into_iter()
            .map(|i| {
                let weight = (f64::from(self.freqs[i].clamp(1, 1000)) / 1000.0).clamp(0.05, 1.0);
                (self.key_str(i).to_owned(), weight)
            })
            .collect()
    }

    fn suggest(
        &self,
        composing: &str,
        previous: Option<&str>,
        max_candidates: usize,
        allow_offensive: bool,
        autocorrect_enabled: bool,
        overlay: Option<&dyn OverlayView>,
    ) -> CoreResult<Vec<Candidate>> {
        if max_candidates == 0 {
            return Ok(Vec::new());
        }
        let active_overlay = overlay.filter(|o| o.has_active_data());
        let token = composing.trim();
        let prev = previous.map(str::trim).filter(|s| !s.is_empty());
        if token.is_empty() {
            return Ok(match prev {
                Some(p) => {
                    self.predict_next_words(p, max_candidates, allow_offensive, active_overlay)
                }
                None => Vec::new(),
            });
        }

        let mut head: Vec<Candidate> = Vec::with_capacity(max_candidates.min(16));
        if let Some(expansion) = active_overlay.and_then(|o| o.expansion_for_ref(token)) {
            let raw_typed =
                if !composing.trim().is_empty() && !expansion.eq_ignore_ascii_case(composing) {
                    Some(composing.to_owned())
                } else {
                    None
                };
            head.push(Candidate {
                text: expansion.into_owned(),
                secondary_text: None,
                raw_typed_text: raw_typed,
                confidence: 1.0,
                kind: CandidateKind::Word,
                is_auto_commit: false,
                is_verbatim: false,
                is_eligible_for_user_removal: true,
            });
        }
        if !is_word_token(token) {
            head.push(Candidate {
                text: token.to_owned(),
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

        let lower = token.to_ascii_lowercase();
        let is_personal = active_overlay.is_some_and(|o| o.is_personal_word(token));
        let known = self.is_known_word(token) || is_personal;
        let mut scores: HashMap<String, f64> = HashMap::with_capacity(24);

        let prev_bigrams: Option<&Vec<(String, u16)>> = prev.and_then(|p| {
            let p_low = p.to_ascii_lowercase();
            self.bigrams_by_previous.get(&p_low)
        });
        let bigram_boost = |word_lower: &str| -> f64 {
            let Some(list) = prev_bigrams else {
                return 0.0;
            };
            let w = list
                .iter()
                .find(|(n, _)| n == word_lower)
                .map_or(0, |(_, wt)| *wt);
            if w > 0 {
                1.0 + f64::from(w) / 100.0
            } else {
                0.0
            }
        };

        let mut offer = |word: String, score: f64| {
            if word.eq_ignore_ascii_case(&lower) && word.is_ascii() {
                return;
            }
            if !word.is_ascii() && word.to_lowercase() == lower {
                return;
            }
            if active_overlay.is_some_and(|o| o.is_blocked(&word)) {
                return;
            }
            match scores.get_mut(&word) {
                None => {
                    scores.insert(word, score);
                }
                Some(old) => {
                    if score > *old {
                        *old = score;
                    }
                }
            }
        };

        for i in self.prefix_indices(&lower, PREFIX_POOL, allow_offensive, active_overlay) {
            let key_s = self.key_str(i);
            let w = apply_case(token, self.display_str(i));
            let usage_boost =
                active_overlay.map_or(0.0, |o| o.word_usage_boost(key_s).min(MAX_USAGE_BOOST));
            offer(
                w,
                1.0 + 1.5 * frequency_norm(self.freqs[i]) + bigram_boost(key_s) + usage_boost,
            );
        }

        if let Some(ov) = active_overlay {
            for p in ov.personal_words_with_prefix(token, PREFIX_POOL) {
                if !contains_devanagari(&p.word) {
                    let personal_boost = if p.is_explicit {
                        EXPLICIT_PERSONAL_BOOST
                    } else {
                        LEARNED_PERSONAL_BOOST
                    };
                    let usage_boost = ov.word_usage_boost(&p.word).min(MAX_USAGE_BOOST);
                    let total_personal_boost =
                        (personal_boost + usage_boost).min(MAX_TOTAL_PERSONAL_BOOST);
                    let p_low = p.word.to_ascii_lowercase();
                    let w = apply_case(token, &p.word);
                    offer(
                        w,
                        1.0 + 1.5 * frequency_norm(p.frequency)
                            + bigram_boost(&p_low)
                            + total_personal_boost,
                    );
                }
            }
        }

        let mut auto_correction: Option<String> = None;
        if !known && lower.len() >= 2 {
            let max_cost = if lower.len() >= 5 { 2.0 } else { 1.0 };
            let corr = self.corrections(&lower, max_cost, allow_offensive, active_overlay);
            let mut best_score = f64::NEG_INFINITY;
            let mut second_score = f64::NEG_INFINITY;
            let mut best: Option<EnglishCorrection> = None;

            for c in corr.into_iter().take(CORRECTION_POOL) {
                let key_s = self.key_str(c.index);
                let w = apply_case(token, self.display_str(c.index));
                let usage_boost =
                    active_overlay.map_or(0.0, |o| o.word_usage_boost(key_s).min(MAX_USAGE_BOOST));
                let mut s = 2.6 - 1.6 * c.cost
                    + 1.2 * frequency_norm(self.freqs[c.index])
                    + bigram_boost(key_s)
                    + usage_boost;
                if active_overlay.is_some_and(|o| o.is_correction_suppressed(token, &w)) {
                    s -= 0.8;
                }
                offer(w, s);
                if s > best_score {
                    second_score = best_score;
                    best_score = s;
                    best = Some(c);
                } else if s > second_score {
                    second_score = s;
                }
            }

            if let (Some(b), true) = (best, autocorrect_enabled) {
                let target = apply_case(token, self.display_str(b.index));
                let cost_ok = b.cost <= CHEAP_EDIT_COST || (lower.len() >= 5 && b.cost <= 1.0);
                let eligible = lower.len() >= MIN_AUTOCORRECT_LENGTH
                    && token == lower
                    && cost_ok
                    && self.freqs[b.index] >= MIN_AUTOCORRECT_FREQUENCY
                    && best_score - second_score >= MIN_AUTOCORRECT_MARGIN
                    && !self.is_proper_prefix_of_known_word(
                        &lower,
                        allow_offensive,
                        active_overlay,
                    )
                    && !active_overlay.is_some_and(|o| o.is_correction_suppressed(token, &target));
                if eligible {
                    auto_correction = Some(target);
                }
            }
        }

        let verbatim_score = if known {
            5.0 + frequency_norm(self.frequency_of(token))
        } else if auto_correction.is_some() {
            1.0
        } else {
            3.0
        };

        let mut ranked: Vec<(String, f64)> = scores.into_iter().collect();
        ranked.sort_by(|a, b| b.1.total_cmp(&a.1).then_with(|| utf16_cmp(&a.0, &b.0)));

        #[derive(Clone, Copy, PartialEq, Eq)]
        enum RowKind {
            Normal,
            Verbatim,
            Auto,
        }

        let mut ordered: Vec<(String, f64, RowKind)> = Vec::with_capacity(ranked.len() + 2);
        if let Some(auto) = auto_correction {
            let top_score = ranked.first().map_or(3.0, |r| r.1) + 1.0;
            ordered.push((auto.clone(), top_score, RowKind::Auto));
            ordered.push((token.to_owned(), verbatim_score, RowKind::Verbatim));
            for (w, s) in ranked {
                if w != auto {
                    ordered.push((w, s, RowKind::Normal));
                }
            }
        } else {
            ordered.push((token.to_owned(), verbatim_score, RowKind::Verbatim));
            for (w, s) in ranked {
                ordered.push((w, s, RowKind::Normal));
            }
        }

        let min_slots = usize::from(head.is_empty());
        let slots = max_candidates.saturating_sub(head.len()).max(min_slots);
        ordered.truncate(slots);
        let raw_scores: Vec<f64> = ordered.iter().map(|t| t.1).collect();
        let conf = softmax(&raw_scores);
        let composing_non_blank = !composing.trim().is_empty();
        for ((text, _, kind), c) in ordered.into_iter().zip(conf) {
            let is_verbatim = kind == RowKind::Verbatim;
            let raw_typed =
                if composing_non_blank && !is_verbatim && !text.eq_ignore_ascii_case(composing) {
                    Some(composing.to_owned())
                } else {
                    None
                };
            head.push(Candidate {
                text,
                secondary_text: None,
                raw_typed_text: raw_typed,
                confidence: c.clamp(0.0, 1.0),
                kind: CandidateKind::Word,
                is_auto_commit: kind == RowKind::Auto,
                is_verbatim,
                is_eligible_for_user_removal: !is_verbatim,
            });
        }
        head.truncate(max_candidates);
        Ok(head)
    }

    fn spell_check(
        &self,
        word: &str,
        previous: Option<&str>,
        max_suggestions: usize,
        allow_offensive: bool,
        overlay: Option<&dyn OverlayView>,
    ) -> CoreResult<Vec<String>> {
        if max_suggestions == 0 || word.trim().is_empty() {
            return Ok(Vec::new());
        }
        let active_overlay = overlay.filter(|o| o.has_active_data());
        if self.is_known_word(word) || active_overlay.is_some_and(|o| o.is_personal_word(word)) {
            return Ok(Vec::new());
        }
        let cap = max_suggestions.clamp(1, 5);
        let candidates = self.suggest(word, previous, cap + 1, allow_offensive, false, overlay)?;
        Ok(candidates
            .into_iter()
            .filter(|c| !c.is_verbatim && !c.text.eq_ignore_ascii_case(word))
            .map(|c| c.text)
            .take(cap)
            .collect())
    }
}

/// `true` for Latin word tokens with optional inner apostrophes or hyphens (`EnglishWordEngine.isWordToken`).
pub fn is_word_token(token: &str) -> bool {
    let bytes = token.as_bytes();
    let Some(&first) = bytes.first() else {
        return false;
    };
    if !first.is_ascii_alphabetic() {
        return false;
    }
    bytes
        .iter()
        .all(|&b| b.is_ascii_alphabetic() || b == b'\'' || b == b'-')
}

/// Applies the capitalization pattern of `typed` to `word` (`EnglishWordEngine.applyCase`).
pub(crate) fn apply_case(typed: &str, word: &str) -> String {
    if typed.is_ascii() && word.is_ascii() {
        let tb = typed.as_bytes();
        if tb.len() > 1
            && tb
                .iter()
                .all(|&b| !b.is_ascii_alphabetic() || b.is_ascii_uppercase())
        {
            return word.to_ascii_uppercase();
        }
        if tb.first().is_some_and(u8::is_ascii_uppercase) {
            let mut out = word.as_bytes().to_vec();
            if let Some(first) = out.first_mut() {
                *first = first.to_ascii_uppercase();
            }
            return String::from_utf8(out).unwrap_or_else(|_| word.to_owned());
        }
        return word.to_owned();
    }
    let typed_chars: Vec<char> = typed.chars().collect();
    if typed_chars.len() > 1
        && typed_chars
            .iter()
            .all(|c| !c.is_alphabetic() || c.is_uppercase())
    {
        return word.to_uppercase();
    }
    if typed_chars.first().is_some_and(|c| c.is_uppercase()) {
        let mut chars = word.chars();
        if let Some(first) = chars.next() {
            let mut out = String::with_capacity(word.len());
            for u in first.to_uppercase() {
                out.push(u);
            }
            out.push_str(chars.as_str());
            return out;
        }
    }
    word.to_owned()
}

#[inline]
fn qwerty_substitution_cost(a: u8, b: u8) -> f64 {
    if a.is_ascii_lowercase() && b.is_ascii_lowercase() {
        QWERTY_SUB_TABLE[(a - b'a') as usize * 26 + (b - b'a') as usize]
    } else {
        1.0
    }
}

fn cost_with_slices(
    typed: &[u8],
    word: &[u8],
    max_cost: f64,
    buf0: &mut [f64],
    buf1: &mut [f64],
    buf2: &mut [f64],
) -> f64 {
    weighted_edit_distance_slices(
        typed,
        word,
        max_cost,
        buf0,
        buf1,
        buf2,
        qwerty_substitution_cost,
        |c, prev| if prev != 0 && c == prev { 0.6 } else { 1.0 },
        |c, prev| if prev != 0 && c == prev { 0.6 } else { 1.0 },
        0.5,
    )
}

fn cost_with_scratch(
    typed: &[u8],
    word: &[u8],
    max_cost: f64,
    buf0: &mut Vec<f64>,
    buf1: &mut Vec<f64>,
    buf2: &mut Vec<f64>,
) -> f64 {
    weighted_edit_distance_bytes(
        typed,
        word,
        max_cost,
        buf0,
        buf1,
        buf2,
        qwerty_substitution_cost,
        |c, prev| if prev != 0 && c == prev { 0.6 } else { 1.0 },
        |c, prev| if prev != 0 && c == prev { 0.6 } else { 1.0 },
        0.5,
    )
}

#[inline]
fn ascii_char_mask_bytes(word: &[u8]) -> u32 {
    let mut mask = 0u32;
    for &b in word {
        if b.is_ascii_lowercase() {
            mask |= 1u32 << (b - b'a');
        }
    }
    mask
}

fn build_first_letter_bounds(arena: &[u8], offsets: &[u32], n: usize) -> [usize; 27] {
    let mut bounds = [0usize; 27];
    let mut i = 0usize;
    for (b, bound) in bounds.iter_mut().enumerate().take(26) {
        let ch = b'a' + b as u8;
        while i < n && offsets[i] < offsets[i + 1] && arena[offsets[i] as usize] < ch {
            i += 1;
        }
        *bound = i;
        while i < n && offsets[i] < offsets[i + 1] && arena[offsets[i] as usize] == ch {
            i += 1;
        }
    }
    bounds[26] = n;
    bounds
}

fn scale_parsed_freq(raw_signed_freq: i32, scale_max: u32, log_denom: f64) -> u16 {
    if raw_signed_freq < 0 {
        return (-raw_signed_freq).clamp(1, i32::from(MAX_FREQUENCY)) as u16;
    }
    let rf = raw_signed_freq as u32;
    if scale_max == AKSHAR_DICT_V1_SCALE_MAX {
        return if rf <= 255 {
            scale_255_table()[rf as usize]
        } else {
            MAX_FREQUENCY
        };
    }
    if scale_max > 0 {
        return ((f64::from(rf) * f64::from(MAX_FREQUENCY) / f64::from(scale_max)) + 0.5)
            .floor()
            .clamp(1.0, f64::from(MAX_FREQUENCY)) as u16;
    }
    if log_denom > 0.0 {
        return ((1.0 + f64::from(MAX_FREQUENCY - 1) * (1.0 + f64::from(rf)).ln() / log_denom) + 0.5)
            .floor()
            .clamp(1.0, f64::from(MAX_FREQUENCY)) as u16;
    }
    rf.clamp(1, u32::from(MAX_FREQUENCY)) as u16
}

fn is_word_column_title(col0: &str, col1: &str) -> bool {
    col0.eq_ignore_ascii_case("word")
        && (col1.eq_ignore_ascii_case("freq")
            || col1.eq_ignore_ascii_case("count")
            || col1.eq_ignore_ascii_case("frequency"))
}

fn starter_rows() -> Vec<DictionaryRow> {
    let mut rows = Vec::with_capacity(450);
    for &(freq, block) in ENGLISH_STARTER_TIERS {
        for w in block.split([' ', '\n']) {
            let t = w.trim();
            if !t.is_empty() {
                rows.push(DictionaryRow {
                    word: t.to_owned(),
                    frequency: freq,
                    flags: 0,
                });
            }
        }
    }
    rows
}

fn build_bigrams_map(extra: &[Bigram]) -> HashMap<String, Vec<(String, u16)>> {
    let mut bg: HashMap<String, Vec<(String, u16)>> = HashMap::new();
    for line in kotlin_lines(ENGLISH_STARTER_BIGRAMS) {
        let t = line.trim();
        if t.is_empty() {
            continue;
        }
        let parts: Vec<&str> = t.split(' ').collect();
        if parts.len() < 2 {
            continue;
        }
        let weight = parts
            .get(2)
            .and_then(|s| s.parse::<u16>().ok())
            .unwrap_or(50);
        insert_bigram(
            &mut bg,
            &parts[0].to_lowercase(),
            &parts[1].to_lowercase(),
            weight,
        );
    }
    for b in extra {
        insert_bigram(
            &mut bg,
            &b.previous.to_lowercase(),
            &b.next.to_lowercase(),
            b.weight,
        );
    }
    bg
}

fn insert_bigram(
    map: &mut HashMap<String, Vec<(String, u16)>>,
    prev: &str,
    next: &str,
    weight: u16,
) {
    let list = map.entry(prev.to_owned()).or_default();
    if let Some(existing) = list.iter_mut().find(|(n, _)| n == next) {
        existing.1 = existing.1.max(weight);
    } else {
        list.push((next.to_owned(), weight));
    }
}
