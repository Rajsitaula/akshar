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

//! Direct Devanagari hardware key mapping tables ported verbatim from Kotlin:
//! - `core/nepali-linguistics/.../NepaliHardwareKeyMapper.kt`
//! - `core/nepali-linguistics/.../BakamanKeyMapper.kt`
//! - `core/nepali-linguistics/.../PreetiHalfShiftKeyMapper.kt`
//!
//! Real-time Devanagari composition and script-aware Backspace deletion are
//! delegated to `akshar_core::traits::UnicodeProcessor`.

use std::borrow::Cow;
use std::sync::Arc;

use akshar_core::traits::UnicodeProcessor;
use akshar_core::{AksharEngine, ComposeAction, CoreError, CoreResult, DeletionPlan};

use crate::keys::PhysicalKey;

/// Internal Preeti right-side hook sentinel (`PreetiHalfShiftKeyMapper.HOOK_CHAR`).
///
/// Consumed by `UnicodeProcessor::compose` in `preeti_full_mode` and never allowed
/// to enter editor text even if composition falls back on `CoreError::Unsupported`.
pub const PREETI_HOOK_CHAR: char = '\u{E000}';
pub const PREETI_HOOK_STR: &str = "\u{E000}";

/// Number of physical keys covered by Traditional Bakaman and Preeti Half-Shift.
pub const BAKAMAN_KEY_COUNT: usize = 47;

/// Akshar's four direct Devanagari hardware keyboard layouts.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum DirectLayout {
    /// Traditional Nepali Bakaman (MPP / LTK Unicode, `nepali_bakaman`).
    TraditionalBakaman,
    /// Authentic Preeti Half-Shift (`nepali_bakaman_preeti`).
    PreetiHalfShift,
    /// Direct Nepali Unicode Phonetic (`nepali_unicode_phonetic`).
    UnicodePhonetic,
    /// Direct Nepali Alphabet (`nepali_alphabet`, Varnamala 4-row).
    NepaliAlphabet,
}

/// Variant of the Bakaman hardware table mirroring `BakamanKeyMapper.Variant`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum BakamanVariant {
    /// MPP/LTK traditional Unicode layout with conjunct shift keys (`S` -> `ङ्क`).
    MppTraditional,
    /// Same layout with 11 Preeti-style half-consonant shift overrides (`S` -> `क्`).
    PreetiHalfConsonant,
}

/// Full hardware layout identifier mirroring `NepaliHardwareKeyMapper.Layout`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum HardwareLayout {
    BakamanTraditional,
    BakamanPreeti,
    UnicodePhonetic,
    DirectAlphabet,
    Romanized,
    Passthrough,
}

impl HardwareLayout {
    /// Mirrors `NepaliHardwareKeyMapper.layoutForCharactersId`.
    pub fn from_characters_id(characters_layout_id: &str) -> Self {
        match characters_layout_id {
            "nepali_bakaman" => Self::BakamanTraditional,
            "nepali_bakaman_preeti" => Self::BakamanPreeti,
            "nepali_unicode_phonetic" => Self::UnicodePhonetic,
            "nepali_alphabet" => Self::DirectAlphabet,
            "nepali_romanized" => Self::Romanized,
            _ => Self::Passthrough,
        }
    }

    /// Mirrors `NepaliHardwareKeyMapper.isDirectDevanagariLayout`.
    pub const fn is_direct_devanagari(self) -> bool {
        matches!(
            self,
            Self::BakamanTraditional
                | Self::BakamanPreeti
                | Self::UnicodePhonetic
                | Self::DirectAlphabet
        )
    }

    /// Converts direct variants to [`DirectLayout`].
    pub const fn as_direct(self) -> Option<DirectLayout> {
        match self {
            Self::BakamanTraditional => Some(DirectLayout::TraditionalBakaman),
            Self::BakamanPreeti => Some(DirectLayout::PreetiHalfShift),
            Self::UnicodePhonetic => Some(DirectLayout::UnicodePhonetic),
            Self::DirectAlphabet => Some(DirectLayout::NepaliAlphabet),
            Self::Romanized | Self::Passthrough => None,
        }
    }
}

impl DirectLayout {
    /// Composition flags `(preeti_ikar_reorder, preeti_full_mode)` matching
    /// `NepaliHardwareKeyMapper.simulateDirectTyping`.
    pub const fn composer_flags(self, bakaman_preeti_ikar_reorder: bool) -> (bool, bool) {
        match self {
            Self::PreetiHalfShift => (true, true),
            Self::TraditionalBakaman => (bakaman_preeti_ikar_reorder, false),
            Self::UnicodePhonetic | Self::NepaliAlphabet => (false, false),
        }
    }
}

/// Maps a physical key position and Shift state on a direct Devanagari layout.
///
/// Caps Lock is ignored by design: direct layouts select their Shift layer only
/// when Shift is physically held.
pub const fn map_physical_direct_key(
    layout: DirectLayout,
    physical: PhysicalKey,
    shift: bool,
) -> Option<&'static str> {
    let Some(ascii) = physical.to_us_qwerty(shift) else {
        return None;
    };
    map_direct_ascii_key(layout, ascii)
}

/// Mirrors `NepaliHardwareKeyMapper.mapDirectKey` for all six layouts.
pub const fn map_hardware_ascii_key(
    layout: HardwareLayout,
    ascii_key: char,
) -> Option<&'static str> {
    match layout.as_direct() {
        Some(direct) => map_direct_ascii_key(direct, ascii_key),
        None => None,
    }
}

/// Maps a US-QWERTY ASCII keycap (normal or shifted) on a [`DirectLayout`].
pub const fn map_direct_ascii_key(layout: DirectLayout, ascii_key: char) -> Option<&'static str> {
    match layout {
        DirectLayout::TraditionalBakaman => {
            map_bakaman_ascii_key(ascii_key, BakamanVariant::MppTraditional)
        }
        DirectLayout::PreetiHalfShift => map_preeti_half_shift_ascii_key(ascii_key),
        DirectLayout::UnicodePhonetic => map_unicode_phonetic_ascii_key(ascii_key),
        DirectLayout::NepaliAlphabet => map_direct_alphabet_ascii_key(ascii_key),
    }
}

/// Mirrors `BakamanKeyMapper.mapAsciiKey` (47 normal + 47 shift + 11 Preeti overrides).
pub const fn map_bakaman_ascii_key(key: char, variant: BakamanVariant) -> Option<&'static str> {
    if matches!(variant, BakamanVariant::PreetiHalfConsonant) {
        if let Some(override_str) = map_bakaman_preeti_override(key) {
            return Some(override_str);
        }
    }
    match key {
        // Normal (47 keys)
        '`' => Some("\u{091E}"),                 // ञ
        '1' => Some("\u{0967}"),                 // १
        '2' => Some("\u{0968}"),                 // २
        '3' => Some("\u{0969}"),                 // ३
        '4' => Some("\u{096A}"),                 // ४
        '5' => Some("\u{096B}"),                 // ५
        '6' => Some("\u{096C}"),                 // ६
        '7' => Some("\u{096D}"),                 // ७
        '8' => Some("\u{096E}"),                 // ८
        '9' => Some("\u{096F}"),                 // ९
        '0' => Some("\u{0966}"),                 // ०
        '-' => Some("\u{0914}"),                 // औ
        '=' => Some("\u{200D}"),                 // ZWJ
        'q' => Some("\u{0924}\u{094D}\u{0930}"), // त्र
        'w' => Some("\u{0927}"),                 // ध
        'e' => Some("\u{092D}"),                 // भ
        'r' => Some("\u{091A}"),                 // च
        't' => Some("\u{0924}"),                 // त
        'y' => Some("\u{0925}"),                 // थ
        'u' => Some("\u{0917}"),                 // ग
        'i' => Some("\u{0937}"),                 // ष
        'o' => Some("\u{092F}"),                 // य
        'p' => Some("\u{0909}"),                 // उ
        '[' => Some("\u{0930}\u{094D}"),         // र्
        ']' => Some("\u{0947}"),                 // े
        '\\' => Some("\u{094D}"),                // ्
        'a' => Some("\u{092C}"),                 // ब
        's' => Some("\u{0915}"),                 // क
        'd' => Some("\u{092E}"),                 // म
        'f' => Some("\u{093E}"),                 // ा
        'g' => Some("\u{0928}"),                 // न
        'h' => Some("\u{091C}"),                 // ज
        'j' => Some("\u{0935}"),                 // व
        'k' => Some("\u{092A}"),                 // प
        'l' => Some("\u{093F}"),                 // ि
        ';' => Some("\u{0938}"),                 // स
        '\'' => Some("\u{0941}"),                // ु
        'z' => Some("\u{0936}"),                 // श
        'x' => Some("\u{0939}"),                 // ह
        'c' => Some("\u{0905}"),                 // अ
        'v' => Some("\u{0916}"),                 // ख
        'b' => Some("\u{0926}"),                 // द
        'n' => Some("\u{0932}"),                 // ल
        'm' => Some("\u{0903}"),                 // ः
        ',' => Some("\u{093D}"),                 // ऽ
        '.' => Some("\u{0964}"),                 // ।
        '/' => Some("\u{0930}"),                 // र

        // Shift (47 keys)
        '~' => Some("\u{0965}"),                 // ॥
        '!' => Some("\u{091C}\u{094D}\u{091E}"), // ज्ञ
        '@' => Some("\u{0908}"),                 // ई
        '#' => Some("\u{0918}"),                 // घ
        '$' => Some("\u{0926}\u{094D}\u{0927}"), // द्ध
        '%' => Some("\u{091B}"),                 // छ
        '^' => Some("\u{091F}"),                 // ट
        '&' => Some("\u{0920}"),                 // ठ
        '*' => Some("\u{0921}"),                 // ड
        '(' => Some("\u{0922}"),                 // ढ
        ')' => Some("\u{0923}"),                 // ण
        '_' => Some("\u{0913}"),                 // ओ
        '+' => Some("\u{200C}"),                 // ZWNJ
        'Q' => Some("\u{0924}\u{094D}\u{0924}"), // त्त
        'W' => Some("\u{0921}\u{094D}\u{0922}"), // ड्ढ
        'E' => Some("\u{0910}"),                 // ऐ
        'R' => Some("\u{0926}\u{094D}\u{0935}"), // द्व
        'T' => Some("\u{091F}\u{094D}\u{091F}"), // ट्ट
        'Y' => Some("\u{0920}\u{094D}\u{0920}"), // ठ्ठ
        'U' => Some("\u{090A}"),                 // ऊ
        'I' => Some("\u{0915}\u{094D}\u{0937}"), // क्ष
        'O' => Some("\u{0907}"),                 // इ
        'P' => Some("\u{090F}"),                 // ए
        '{' => Some("\u{0943}"),                 // ृ
        '}' => Some("\u{0948}"),                 // ै
        '|' => Some("\u{0902}"),                 // ं
        'A' => Some("\u{0906}"),                 // आ
        'S' => Some("\u{0919}\u{094D}\u{0915}"), // ङ्क
        'D' => Some("\u{0919}\u{094D}\u{0917}"), // ङ्ग
        'F' => Some("\u{0901}"),                 // ँ
        'G' => Some("\u{0926}\u{094D}\u{0926}"), // द्द
        'H' => Some("\u{091D}"),                 // झ
        'J' => Some("\u{094B}"),                 // ो
        'K' => Some("\u{092B}"),                 // फ
        'L' => Some("\u{0940}"),                 // ी
        ':' => Some("\u{091F}\u{094D}\u{0920}"), // ट्ठ
        '"' => Some("\u{0942}"),                 // ू
        'Z' => Some("\u{0915}\u{094D}\u{0915}"), // क्क
        'X' => Some("\u{0939}\u{094D}\u{092E}"), // ह्म
        'C' => Some("\u{090B}"),                 // ऋ
        'V' => Some("\u{0950}"),                 // ॐ
        'B' => Some("\u{094C}"),                 // ौ
        'N' => Some("\u{0926}\u{094D}\u{092F}"), // द्य
        'M' => Some("\u{0921}\u{094D}\u{0921}"), // ड्ड
        '<' => Some("\u{0919}"),                 // ङ
        '>' => Some("\u{0936}\u{094D}\u{0930}"), // श्र
        '?' => Some("\u{0930}\u{0941}"),         // रु
        _ => None,
    }
}

const fn map_bakaman_preeti_override(key: char) -> Option<&'static str> {
    match key {
        'W' => Some("\u{0927}\u{094D}"), // ध्
        'R' => Some("\u{091A}\u{094D}"), // च्
        'T' => Some("\u{0924}\u{094D}"), // त्
        'Y' => Some("\u{0925}\u{094D}"), // थ्
        'S' => Some("\u{0915}\u{094D}"), // क्
        'D' => Some("\u{092E}\u{094D}"), // म्
        'G' => Some("\u{0928}\u{094D}"), // न्
        ':' => Some("\u{0938}\u{094D}"), // स्
        'Z' => Some("\u{0936}\u{094D}"), // श्
        'X' => Some("\u{0939}\u{094D}"), // ह्
        'N' => Some("\u{0932}\u{094D}"), // ल्
        _ => None,
    }
}

/// Mirrors `PreetiHalfShiftKeyMapper.mapAsciiKey` (47 normal + 47 shift).
pub const fn map_preeti_half_shift_ascii_key(key: char) -> Option<&'static str> {
    match key {
        // Normal (47 keys)
        '`' => Some("\u{091E}"),                 // ञ
        '1' => Some("\u{091C}\u{094D}\u{091E}"), // ज्ञ
        '2' => Some("\u{0926}\u{094D}\u{0926}"), // द्द
        '3' => Some("\u{0918}"),                 // घ
        '4' => Some("\u{0926}\u{094D}\u{0927}"), // द्ध
        '5' => Some("\u{091B}"),                 // छ
        '6' => Some("\u{091F}"),                 // ट
        '7' => Some("\u{0920}"),                 // ठ
        '8' => Some("\u{0921}"),                 // ड
        '9' => Some("\u{0922}"),                 // ढ
        '0' => Some("\u{0923}\u{094D}"),         // ण्
        '-' => Some("("),
        '=' => Some("."),

        'q' => Some("\u{0924}\u{094D}\u{0930}"), // त्र
        'w' => Some("\u{0927}"),                 // ध
        'e' => Some("\u{092D}"),                 // भ
        'r' => Some("\u{091A}"),                 // च
        't' => Some("\u{0924}"),                 // त
        'y' => Some("\u{0925}"),                 // थ
        'u' => Some("\u{0917}"),                 // ग
        'i' => Some("\u{0937}\u{094D}"),         // ष्
        'o' => Some("\u{092F}"),                 // य
        'p' => Some("\u{0909}"),                 // उ
        '[' => Some("\u{0943}"),                 // ृ
        ']' => Some("\u{0947}"),                 // े
        '\\' => Some("\u{094D}"),                // ्

        'a' => Some("\u{092C}"),  // ब
        's' => Some("\u{0915}"),  // क
        'd' => Some("\u{092E}"),  // म
        'f' => Some("\u{093E}"),  // ा
        'g' => Some("\u{0928}"),  // न
        'h' => Some("\u{091C}"),  // ज
        'j' => Some("\u{0935}"),  // व
        'k' => Some("\u{092A}"),  // प
        'l' => Some("\u{093F}"),  // ि
        ';' => Some("\u{0938}"),  // स
        '\'' => Some("\u{0941}"), // ु

        'z' => Some("\u{0936}"),      // श
        'x' => Some("\u{0939}"),      // ह
        'c' => Some("\u{0905}"),      // अ
        'v' => Some("\u{0916}"),      // ख
        'b' => Some("\u{0926}"),      // द
        'n' => Some("\u{0932}"),      // ल
        'm' => Some(PREETI_HOOK_STR), // Preeti right-side hook sentinel
        ',' => Some(","),
        '.' => Some("\u{0964}"), // ।
        '/' => Some("\u{0930}"), // र

        // Shift (47 keys)
        '~' => Some("\u{091E}\u{094D}"), // ञ्
        '!' => Some("\u{0967}"),         // १
        '@' => Some("\u{0968}"),         // २
        '#' => Some("\u{0969}"),         // ३
        '$' => Some("\u{096A}"),         // ४
        '%' => Some("\u{096B}"),         // ५
        '^' => Some("\u{096C}"),         // ६
        '&' => Some("\u{096D}"),         // ७
        '*' => Some("\u{096E}"),         // ८
        '(' => Some("\u{096F}"),         // ९
        ')' => Some("\u{0966}"),         // ०
        '_' => Some(")"),
        '+' => Some("\u{0902}"), // ं

        'Q' => Some("\u{0924}\u{094D}\u{0924}"), // त्त
        'W' => Some("\u{0927}\u{094D}"),         // ध्
        'E' => Some("\u{092D}\u{094D}"),         // भ्
        'R' => Some("\u{091A}\u{094D}"),         // च्
        'T' => Some("\u{0924}\u{094D}"),         // त्
        'Y' => Some("\u{0925}\u{094D}"),         // थ्
        'U' => Some("\u{0917}\u{094D}"),         // ग्
        'I' => Some("\u{0915}\u{094D}\u{0937}\u{094D}"), // क्ष्
        'O' => Some("\u{0907}"),                 // इ
        'P' => Some("\u{090F}"),                 // ए
        '{' => Some("\u{0930}\u{094D}"),         // र् (post-base reph in preeti_full_mode)
        '}' => Some("\u{0948}"),                 // ै
        '|' => Some("\u{094D}\u{0930}"),         // ्र (paden)

        'A' => Some("\u{092C}\u{094D}"), // ब्
        'S' => Some("\u{0915}\u{094D}"), // क्
        'D' => Some("\u{092E}\u{094D}"), // म्
        'F' => Some("\u{0901}"),         // ँ
        'G' => Some("\u{0928}\u{094D}"), // न्
        'H' => Some("\u{091C}\u{094D}"), // ज्
        'J' => Some("\u{0935}\u{094D}"), // व्
        'K' => Some("\u{092A}\u{094D}"), // प्
        'L' => Some("\u{0940}"),         // ी
        ':' => Some("\u{0938}\u{094D}"), // स्
        '"' => Some("\u{0942}"),         // ू

        'Z' => Some("\u{0936}\u{094D}"),         // श्
        'X' => Some("\u{0939}\u{094D}"),         // ह्
        'C' => Some("\u{090B}"),                 // ऋ
        'V' => Some("\u{0916}\u{094D}"),         // ख्
        'B' => Some("\u{0926}\u{094D}\u{092F}"), // द्य
        'N' => Some("\u{0932}\u{094D}"),         // ल्
        'M' => Some("\u{0903}"),                 // ः
        '<' => Some("?"),
        '>' => Some("\u{0936}\u{094D}\u{0930}"), // श्र
        '?' => Some("\u{0930}\u{0941}"),         // रु
        _ => None,
    }
}

/// Mirrors `NepaliHardwareKeyMapper.UNICODE_PHONETIC_MAP`.
pub const fn map_unicode_phonetic_ascii_key(key: char) -> Option<&'static str> {
    match key {
        // Digits and joiners
        '1' => Some("\u{0967}"), // १
        '2' => Some("\u{0968}"), // २
        '3' => Some("\u{0969}"), // ३
        '4' => Some("\u{096A}"), // ४
        '5' => Some("\u{096B}"), // ५
        '6' => Some("\u{096C}"), // ६
        '7' => Some("\u{096D}"), // ७
        '8' => Some("\u{096E}"), // ८
        '9' => Some("\u{096F}"), // ९
        '0' => Some("\u{0966}"), // ०
        '=' => Some("\u{200D}"), // ZWJ
        '+' => Some("\u{200C}"), // ZWNJ

        // Row 1 normal
        'q' => Some("\u{091F}"), // ट
        'w' => Some("\u{094C}"), // ौ
        'e' => Some("\u{0947}"), // े
        'r' => Some("\u{0930}"), // र
        't' => Some("\u{0924}"), // त
        'y' => Some("\u{092F}"), // य
        'u' => Some("\u{0941}"), // ु
        'i' => Some("\u{093F}"), // ि
        'o' => Some("\u{094B}"), // ो
        'p' => Some("\u{092A}"), // प
        '[' => Some("\u{0907}"), // इ

        // Row 1 shift
        'Q' => Some("\u{0920}"), // ठ
        'W' => Some("\u{0914}"), // औ
        'E' => Some("\u{0948}"), // ै
        'R' => Some("\u{0943}"), // ृ
        'T' => Some("\u{0925}"), // थ
        'Y' => Some("\u{091E}"), // ञ
        'U' => Some("\u{0942}"), // ू
        'I' => Some("\u{0940}"), // ी
        'O' => Some("\u{0913}"), // ओ
        'P' => Some("\u{092B}"), // फ
        '{' => Some("\u{0908}"), // ई

        // Row 2 normal
        'a' => Some("\u{093E}"),  // ा
        's' => Some("\u{0938}"),  // स
        'd' => Some("\u{0926}"),  // द
        'f' => Some("\u{0909}"),  // उ
        'g' => Some("\u{0917}"),  // ग
        'h' => Some("\u{0939}"),  // ह
        'j' => Some("\u{091C}"),  // ज
        'k' => Some("\u{0915}"),  // क
        'l' => Some("\u{0932}"),  // ल
        ';' => Some("\u{090F}"),  // ए
        '\'' => Some("\u{0950}"), // ॐ

        // Row 2 shift
        'A' => Some("\u{0906}"), // आ
        'S' => Some("\u{0936}"), // श
        'D' => Some("\u{0927}"), // ध
        'F' => Some("\u{090A}"), // ऊ
        'G' => Some("\u{0918}"), // घ
        'H' => Some("\u{0905}"), // अ
        'J' => Some("\u{091D}"), // झ
        'K' => Some("\u{0916}"), // ख
        'L' => Some("\u{0965}"), // ॥
        ':' => Some("\u{0910}"), // ऐ
        '"' => Some("\u{0903}"), // ः

        // Row 3 normal
        'z' => Some("\u{0937}"),  // ष
        'x' => Some("\u{0921}"),  // ड
        'c' => Some("\u{091A}"),  // च
        'v' => Some("\u{0935}"),  // व
        'b' => Some("\u{092C}"),  // ब
        'n' => Some("\u{0928}"),  // न
        'm' => Some("\u{092E}"),  // म
        '/' => Some("\u{094D}"),  // ्
        '\\' => Some("\u{094D}"), // ्
        '.' => Some("\u{0964}"),  // ।

        // Row 3 shift
        'Z' => Some("\u{090B}"), // ऋ
        'X' => Some("\u{0922}"), // ढ
        'C' => Some("\u{091B}"), // छ
        'V' => Some("\u{0901}"), // ँ
        'B' => Some("\u{092D}"), // भ
        'N' => Some("\u{0923}"), // ण
        'M' => Some("\u{0902}"), // ं
        '|' => Some("\u{0919}"), // ङ
        '<' => Some("\u{0919}"), // ङ
        '>' => Some("\u{0965}"), // ॥
        _ => None,
    }
}

/// Mirrors `NepaliHardwareKeyMapper.DIRECT_ALPHABET_MAP`.
pub const fn map_direct_alphabet_ascii_key(key: char) -> Option<&'static str> {
    match key {
        // Row 0
        '1' => Some("\u{0915}"), // क
        '2' => Some("\u{0916}"), // ख
        '3' => Some("\u{0917}"), // ग
        '4' => Some("\u{0918}"), // घ
        '5' => Some("\u{0919}"), // ङ
        '6' => Some("\u{091A}"), // च
        '7' => Some("\u{091B}"), // छ
        '8' => Some("\u{091C}"), // ज
        '9' => Some("\u{091D}"), // झ
        '0' => Some("\u{091E}"), // ञ
        '!' => Some("\u{093E}"), // ा
        '@' => Some("\u{093F}"), // ि
        '#' => Some("\u{0940}"), // ी
        '$' => Some("\u{0941}"), // ु
        '%' => Some("\u{0942}"), // ू
        '^' => Some("\u{0943}"), // ृ
        '&' => Some("\u{0947}"), // े
        '*' => Some("\u{0948}"), // ै
        '(' => Some("\u{094B}"), // ो
        ')' => Some("\u{094C}"), // ौ
        '=' => Some("\u{200D}"), // ZWJ
        '+' => Some("\u{200C}"), // ZWNJ

        // Row 1
        'q' => Some("\u{091F}"), // ट
        'w' => Some("\u{0920}"), // ठ
        'e' => Some("\u{0921}"), // ड
        'r' => Some("\u{0922}"), // ढ
        't' => Some("\u{0923}"), // ण
        'y' => Some("\u{0924}"), // त
        'u' => Some("\u{0925}"), // थ
        'i' => Some("\u{0926}"), // द
        'o' => Some("\u{0927}"), // ध
        'p' => Some("\u{0928}"), // न
        'Q' => Some("\u{0905}"), // अ
        'W' => Some("\u{0906}"), // आ
        'E' => Some("\u{0907}"), // इ
        'R' => Some("\u{0908}"), // ई
        'T' => Some("\u{0909}"), // उ
        'Y' => Some("\u{090A}"), // ऊ
        'U' => Some("\u{090F}"), // ए
        'I' => Some("\u{0910}"), // ऐ
        'O' => Some("\u{0913}"), // ओ
        'P' => Some("\u{0914}"), // औ

        // Row 2
        'a' => Some("\u{092A}"),                 // प
        's' => Some("\u{092B}"),                 // फ
        'd' => Some("\u{092C}"),                 // ब
        'f' => Some("\u{092D}"),                 // भ
        'g' => Some("\u{092E}"),                 // म
        'h' => Some("\u{092F}"),                 // य
        'j' => Some("\u{0930}"),                 // र
        'k' => Some("\u{0932}"),                 // ल
        'l' => Some("\u{0935}"),                 // व
        'A' => Some("\u{090B}"),                 // ऋ
        'S' => Some("\u{0902}"),                 // ं
        'D' => Some("\u{0901}"),                 // ँ
        'F' => Some("\u{0903}"),                 // ः
        'G' => Some("\u{0930}\u{094D}"),         // र्
        'H' => Some("\u{094D}\u{0930}"),         // ्र
        'J' => Some("\u{0936}\u{094D}\u{0930}"), // श्र
        'K' => Some("\u{0950}"),                 // ॐ
        'L' => Some("\u{093D}"),                 // ऽ

        // Row 3
        'z' => Some("\u{0936}"),                 // श
        'x' => Some("\u{0937}"),                 // ष
        'c' => Some("\u{0938}"),                 // स
        'v' => Some("\u{0939}"),                 // ह
        'b' => Some("\u{0915}\u{094D}\u{0937}"), // क्ष
        'n' => Some("\u{0924}\u{094D}\u{0930}"), // त्र
        'm' => Some("\u{091C}\u{094D}\u{091E}"), // ज्ञ
        ',' => Some("\u{094D}"),                 // ्
        'Z' => Some("\u{0926}\u{094D}\u{092F}"), // द्य
        'X' => Some("\u{0926}\u{094D}\u{0935}"), // द्व
        'C' => Some("\u{0926}\u{094D}\u{0927}"), // द्ध
        'V' => Some("\u{0924}\u{094D}\u{0924}"), // त्त
        'B' => Some("\u{0930}\u{0941}"),         // रु
        'N' => Some("\u{0930}\u{0942}"),         // रू
        'M' => Some("\u{0930}\u{094D}\u{200D}"), // र्‍
        '<' => Some("\u{0965}"),                 // ॥

        // Helpers
        '\\' => Some("\u{094D}"), // ्
        '.' => Some("\u{0964}"),  // ।
        '>' => Some("\u{0965}"),  // ॥
        _ => None,
    }
}

/// Converts an ASCII digit `'0'..='9'` to its Devanagari digit `'०'..='९'`.
pub const fn ascii_digit_to_devanagari(ch: char) -> Option<char> {
    match ch {
        '0' => Some('\u{0966}'),
        '1' => Some('\u{0967}'),
        '2' => Some('\u{0968}'),
        '3' => Some('\u{0969}'),
        '4' => Some('\u{096A}'),
        '5' => Some('\u{096B}'),
        '6' => Some('\u{096C}'),
        '7' => Some('\u{096D}'),
        '8' => Some('\u{096E}'),
        '9' => Some('\u{096F}'),
        _ => None,
    }
}

/// Thin adapter allowing an [`AksharEngine`] to be passed wherever a
/// [`UnicodeProcessor`] is expected by [`crate::Session`].
///
/// Only `compose` and `chars_to_delete_before_cursor` are exposed by the frozen
/// `AksharEngine` API; boundary helpers return `CoreError::Unsupported`.
pub struct EngineUnicodeAdapter {
    engine: Arc<AksharEngine>,
}

impl EngineUnicodeAdapter {
    pub fn new(engine: Arc<AksharEngine>) -> Self {
        Self { engine }
    }
}

impl std::fmt::Debug for EngineUnicodeAdapter {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("EngineUnicodeAdapter").finish()
    }
}

impl UnicodeProcessor for EngineUnicodeAdapter {
    fn normalize_devanagari<'a>(&self, text: &'a str) -> Cow<'a, str> {
        Cow::Borrowed(text)
    }

    fn to_preferred_eyelash_ra<'a>(&self, text: &'a str) -> Cow<'a, str> {
        Cow::Borrowed(text)
    }

    fn compose(
        &self,
        preceding: &str,
        to_insert: &str,
        preeti_ikar_reorder: bool,
        preeti_full_mode: bool,
    ) -> CoreResult<ComposeAction> {
        self.engine
            .compose(preceding, to_insert, preeti_ikar_reorder, preeti_full_mode)
    }

    fn chars_to_delete_before_cursor(&self, text_before: &str) -> CoreResult<DeletionPlan> {
        self.engine.delete_before_cursor(text_before)
    }

    fn previous_akshara_boundary(&self, _text: &str, _cursor_utf16: u32) -> CoreResult<u32> {
        Err(CoreError::unsupported(
            "session",
            "previous_akshara_boundary",
        ))
    }

    fn next_akshara_boundary(&self, _text: &str, _cursor_utf16: u32) -> CoreResult<u32> {
        Err(CoreError::unsupported("session", "next_akshara_boundary"))
    }
}
