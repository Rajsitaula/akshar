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

//! Nepali phonetic keys, romanization, fine-grained phonetic fidelity, and weighted edit distance.
//!
//! Re-exports the canonical shared implementations from [`crate::text`].

pub use crate::text::{
    chat_xh_as_chh, levenshtein_utf16 as levenshtein, loose_key, loose_key_with_mode, loose_keys,
    phonetic_fidelity, precompute_fine_key, precompute_fine_key_v_bh, romanize, similarity,
    similarity_with_scratch, skeleton, unrequested_aspiration_count, weighted_edit_distance_utf16,
    PhoneticScratch, EDIT_DISTANCE_EXCEEDED, NO_PREV_CHAR,
};

/// Collapses pure Devanagari vowel-length markers (`aa`->`a`, `ii`->`i`, `uu`->`u`), returning an
/// owned `String` for compatibility with existing callers/tests.
pub fn single_vowel_roman(romanized: &str) -> String {
    crate::text::single_vowel_roman(romanized).into_owned()
}
