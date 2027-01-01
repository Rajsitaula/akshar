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

//! Devanagari script constants, character classifiers, canonical normalizer, and text repair.
//!
//! Re-exports the canonical shared implementations from [`crate::text`].

pub use crate::text::{
    contains_devanagari, drop_virama_after_matra, has_virama_after_matra, is_already_canonical,
    is_combining_mark, is_consonant, is_dependent_vowel, is_devanagari, is_independent_vowel,
    is_joiner, is_nepali_digit, is_nukta, is_vedic_mark, is_virama, is_vowel_modifier,
    normalize_devanagari, normalize_text, normalize_word, to_ascii_digits, to_nepali_digits,
    to_preferred_eyelash_ra, ANUSVARA, AVAGRAHA, BLOCK_END, BLOCK_START, CANDRABINDU, CHANDRABINDU,
    DANDA, DIGIT_NINE, DIGIT_ZERO, DOUBLE_DANDA, EXTENDED_BLOCK_END, EXTENDED_BLOCK_START,
    EYELASH_RA, EYELASH_RA_ALTERNATE, HALANTA, LETTER_HA, LETTER_KA, LETTER_RA, LETTER_RRA, NUKTA,
    OM, RAKAR, REPH, VIRAMA, VISARGA, VOWEL_SIGN_AA, VOWEL_SIGN_AI, VOWEL_SIGN_AU, VOWEL_SIGN_E,
    VOWEL_SIGN_I, VOWEL_SIGN_II, VOWEL_SIGN_O, VOWEL_SIGN_U, VOWEL_SIGN_UU, VOWEL_SIGN_VOCALIC_R,
    ZWJ, ZWNJ,
};
