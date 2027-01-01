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

//! One-consonant Romanized misspelling recovery index, mirrored from `MisspellingIndex.kt`.

use std::collections::HashMap;

use crate::dictionary::text::{
    skeleton, utf16_cmp, weighted_edit_distance_bytes, weighted_edit_distance_slices,
};
use crate::types::{LexiconEntry, MisspellingMatch};

pub const MIN_FREQUENCY: u16 = 200;
const MIN_CONSONANTS: usize = 3;
const MIN_TYPED_LENGTH: usize = 4;
const MAX_MATCHES: usize = 2;
const MAX_DISTANCE: f64 = 1.4;
const VOWEL_COST: f64 = 0.4;
const SCHWA_COST: f64 = 0.2;
const CONFUSED_COST: f64 = 0.6;
const CONFIDENT_FREQUENCY: u16 = 250;
const CONFIDENT_CONSONANTS: usize = 4;
const RIVAL_DISTANCE: f64 = 0.2;
const UNLIKE_COST: f64 = 1.5;

const CONFUSED_PAIRS: &[[u8; 2]] = &[
    *b"sc", *b"ck", *b"kg", *b"td", *b"pb", *b"bv", *b"vw", *b"jz", *b"jg", *b"yi", *b"rl", *b"pf",
    *b"kq",
];

#[derive(Debug, Clone)]
struct Slot {
    entry_idx: usize,
    key: String,
    key_skeleton: String,
    ordinal: usize,
}

#[derive(Debug)]
pub(crate) struct MisspellingIndex {
    slots: HashMap<String, Vec<Slot>>,
}

impl MisspellingIndex {
    /// Builds the consonant-deletion index from `(entry_idx, entry, loose_keys)`.
    pub(crate) fn build(entries: &[LexiconEntry], loose_keys_by_idx: &[Vec<String>]) -> Self {
        let mut slots: HashMap<String, Vec<Slot>> = HashMap::new();
        for (entry_idx, entry) in entries.iter().enumerate() {
            if entry.frequency < MIN_FREQUENCY || entry.is_secondary_variant() {
                continue;
            }
            for key in &loose_keys_by_idx[entry_idx] {
                let consonants = skeleton(key);
                if consonants.len() < MIN_CONSONANTS || consonants == *key {
                    continue;
                }
                let cb = consonants.as_bytes();
                for i in 0..cb.len() {
                    let mut deleted = String::with_capacity(cb.len() - 1);
                    deleted.push_str(&consonants[..i]);
                    deleted.push_str(&consonants[i + 1..]);
                    slots.entry(deleted).or_default().push(Slot {
                        entry_idx,
                        key: key.clone(),
                        key_skeleton: consonants.clone(),
                        ordinal: i,
                    });
                }
            }
        }
        Self { slots }
    }

    /// Finds common words one consonant away from the phonetic key `typed` (`MisspellingIndex.find`).
    pub(crate) fn find(&self, typed: &str, entries: &[LexiconEntry]) -> Vec<MisspellingMatch> {
        let consonants = skeleton(typed);
        if typed.len() < MIN_TYPED_LENGTH
            || consonants.len() < MIN_CONSONANTS - 1
            || consonants == typed
        {
            return Vec::new();
        }

        // Preserve insertion order for stability when building best per word.
        let mut best_map: HashMap<usize, (usize, &Slot, f64)> = HashMap::new();
        let mut best_order: Vec<usize> = Vec::new();
        let mut stack0 = [0.0f64; 64];
        let mut stack1 = [0.0f64; 64];
        let mut stack2 = [0.0f64; 64];
        let mut buf0 = Vec::new();
        let mut buf1 = Vec::new();
        let mut buf2 = Vec::new();

        let mut probe = |skel: &str, ordinal: Option<usize>| {
            let Some(slot_list) = self.slots.get(skel) else {
                return;
            };
            for slot in slot_list {
                if let Some(ord) = ordinal {
                    if slot.ordinal != ord {
                        continue;
                    }
                }
                if slot.key_skeleton == consonants {
                    continue;
                }
                let d = edit_distance(
                    typed,
                    &slot.key,
                    &mut stack0,
                    &mut stack1,
                    &mut stack2,
                    &mut buf0,
                    &mut buf1,
                    &mut buf2,
                );
                if d > MAX_DISTANCE {
                    continue;
                }
                match best_map.get_mut(&slot.entry_idx) {
                    None => {
                        let order_idx = best_order.len();
                        best_order.push(slot.entry_idx);
                        best_map.insert(slot.entry_idx, (order_idx, slot, d));
                    }
                    Some(existing) => {
                        if d < existing.2 {
                            existing.1 = slot;
                            existing.2 = d;
                        }
                    }
                }
            }
        };

        probe(&consonants, None);
        if consonants.len() >= MIN_CONSONANTS {
            let mut deleted = String::with_capacity(consonants.len() - 1);
            for i in 0..consonants.len() {
                deleted.clear();
                deleted.push_str(&consonants[..i]);
                deleted.push_str(&consonants[i + 1..]);
                probe(&deleted, Some(i));
            }
        }

        let mut found: Vec<(&Slot, f64)> = best_order
            .into_iter()
            .map(|entry_idx| {
                let (_, slot, dist) = best_map[&entry_idx];
                (slot, dist)
            })
            .collect();

        found.sort_by(|a, b| {
            a.1.total_cmp(&b.1)
                .then_with(|| {
                    entries[b.0.entry_idx]
                        .frequency
                        .cmp(&entries[a.0.entry_idx].frequency)
                })
                .then_with(|| utf16_cmp(&entries[a.0.entry_idx].word, &entries[b.0.entry_idx].word))
        });

        let rival_dist = found.get(1).map(|r| r.1);
        found
            .into_iter()
            .take(MAX_MATCHES)
            .enumerate()
            .map(|(i, (slot, dist))| {
                let is_alone = i == 0 && rival_dist.is_none_or(|rd| rd - dist >= RIVAL_DISTANCE);
                let entry = &entries[slot.entry_idx];
                let confident = is_alone && is_confident(typed, &consonants, slot, dist, entry);
                MisspellingMatch {
                    entry: entry.clone(),
                    distance: dist,
                    is_confident: confident,
                }
            })
            .collect()
    }
}

fn is_confident(
    typed: &str,
    consonants: &str,
    slot: &Slot,
    distance: f64,
    entry: &LexiconEntry,
) -> bool {
    let sounds_of_word = slot.key_skeleton.len();
    if typed.as_bytes().first() != slot.key.as_bytes().first()
        || entry.frequency < CONFIDENT_FREQUENCY
    {
        return false;
    }
    if consonants.len() < sounds_of_word {
        sounds_of_word >= CONFIDENT_CONSONANTS && distance <= 1.0 + SCHWA_COST
    } else {
        distance <= CONFUSED_COST
    }
}

#[inline]
const fn is_vowel(b: u8) -> bool {
    matches!(b, b'a' | b'e' | b'i' | b'o' | b'u')
}

#[inline]
const fn vowel_cost_or(b: u8) -> f64 {
    if b == b'a' {
        SCHWA_COST
    } else if is_vowel(b) {
        VOWEL_COST
    } else {
        1.0
    }
}

#[inline]
fn are_confused(a: u8, b: u8) -> bool {
    CONFUSED_PAIRS
        .iter()
        .any(|&[x, y]| (a == x && b == y) || (a == y && b == x))
}

#[allow(clippy::too_many_arguments)]
fn edit_distance(
    typed: &str,
    key: &str,
    stack0: &mut [f64; 64],
    stack1: &mut [f64; 64],
    stack2: &mut [f64; 64],
    buf0: &mut Vec<f64>,
    buf1: &mut Vec<f64>,
    buf2: &mut Vec<f64>,
) -> f64 {
    let sub = |x, y| {
        if is_vowel(x) && is_vowel(y) {
            VOWEL_COST
        } else if is_vowel(x) || is_vowel(y) {
            UNLIKE_COST
        } else if are_confused(x, y) {
            CONFUSED_COST
        } else {
            1.0
        }
    };
    let ins = |c, _| vowel_cost_or(c);
    let del = |c, _| vowel_cost_or(c);
    if key.len() < stack0.len() {
        weighted_edit_distance_slices(
            typed.as_bytes(),
            key.as_bytes(),
            MAX_DISTANCE,
            stack0,
            stack1,
            stack2,
            sub,
            ins,
            del,
            1.0,
        )
    } else {
        weighted_edit_distance_bytes(
            typed.as_bytes(),
            key.as_bytes(),
            MAX_DISTANCE,
            buf0,
            buf1,
            buf2,
            sub,
            ins,
            del,
            1.0,
        )
    }
}
