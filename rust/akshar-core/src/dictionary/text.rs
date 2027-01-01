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

//! Internal text, Devanagari normalization, phonetic key, weighted edit distance,
//! UTF-16 comparison, and CRC-32 helpers mirrored from Kotlin so the `dictionary`
//! subsystem stays self-contained and exact against the Kotlin reference.

use std::borrow::Cow;
use std::cmp::Ordering;

// -----------------------------------------------------------------------------
// IEEE 802.3 CRC-32 (slicing-by-8, shared by AKD1 and AKLM)
// -----------------------------------------------------------------------------

const CRC32_TABLES: [[u32; 256]; 8] = {
    let mut tables = [[0u32; 256]; 8];
    let mut i = 0usize;
    while i < 256 {
        let mut c = i as u32;
        let mut k = 0;
        while k < 8 {
            if (c & 1) != 0 {
                c = (c >> 1) ^ 0xEDB8_8320;
            } else {
                c >>= 1;
            }
            k += 1;
        }
        tables[0][i] = c;
        i += 1;
    }
    let mut t = 1usize;
    while t < 8 {
        let mut j = 0usize;
        while j < 256 {
            let prev = tables[t - 1][j];
            tables[t][j] = (prev >> 8) ^ tables[0][(prev & 0xFF) as usize];
            j += 1;
        }
        t += 1;
    }
    tables
};

/// Computes IEEE 802.3 CRC-32 over `data`, matching `AksharBinaryLexicon.crc32` and `lm.Crc32`.
pub(crate) fn crc32(data: &[u8]) -> u32 {
    let mut crc = 0xFFFF_FFFFu32;
    let (chunks, remainder) = data.as_chunks::<8>();
    for chunk in chunks {
        let lo = u32::from_le_bytes([chunk[0], chunk[1], chunk[2], chunk[3]]) ^ crc;
        let hi = u32::from_le_bytes([chunk[4], chunk[5], chunk[6], chunk[7]]);
        crc = CRC32_TABLES[7][(lo & 0xFF) as usize]
            ^ CRC32_TABLES[6][((lo >> 8) & 0xFF) as usize]
            ^ CRC32_TABLES[5][((lo >> 16) & 0xFF) as usize]
            ^ CRC32_TABLES[4][(lo >> 24) as usize]
            ^ CRC32_TABLES[3][(hi & 0xFF) as usize]
            ^ CRC32_TABLES[2][((hi >> 8) & 0xFF) as usize]
            ^ CRC32_TABLES[1][((hi >> 16) & 0xFF) as usize]
            ^ CRC32_TABLES[0][(hi >> 24) as usize];
    }
    for &b in remainder {
        crc = (crc >> 8) ^ CRC32_TABLES[0][((crc ^ u32::from(b)) & 0xFF) as usize];
    }
    !crc
}

// -----------------------------------------------------------------------------
// UTF-16 ordering and Kotlin-compatible line splitting
// -----------------------------------------------------------------------------

/// Compares two UTF-8 strings in Kotlin `String.compareTo` (UTF-16 code unit) order.
///
/// Fast path: compares raw bytes when the first differing byte is below `0xEE`
/// (true for all ASCII, Latin, and Devanagari BMP code points).
#[inline]
pub(crate) fn utf16_cmp(a: &str, b: &str) -> Ordering {
    let ab = a.as_bytes();
    let bb = b.as_bytes();
    let min_len = ab.len().min(bb.len());
    let mut i = 0;
    while i < min_len && ab[i] == bb[i] {
        i += 1;
    }
    if i == min_len {
        return ab.len().cmp(&bb.len());
    }
    if ab[i] < 0xEE && bb[i] < 0xEE {
        return ab[i].cmp(&bb[i]);
    }
    // Step back to char boundary (at most 3 bytes) if needed, then compare UTF-16 units.
    while i > 0 && !a.is_char_boundary(i) {
        i -= 1;
    }
    a[i..].encode_utf16().cmp(b[i..].encode_utf16())
}

/// Splits `s` into lines matching Kotlin's `String.lineSequence()` (`\r\n`, `\n`, and bare `\r`).
pub(crate) struct KotlinLines<'a> {
    rest: Option<&'a str>,
}

pub(crate) fn kotlin_lines(s: &str) -> KotlinLines<'_> {
    KotlinLines { rest: Some(s) }
}

impl<'a> Iterator for KotlinLines<'a> {
    type Item = &'a str;

    fn next(&mut self) -> Option<Self::Item> {
        let s = self.rest?;
        let bytes = s.as_bytes();
        for (i, &b) in bytes.iter().enumerate() {
            if b == b'\n' {
                self.rest = Some(&s[i + 1..]);
                return Some(&s[..i]);
            }
            if b == b'\r' {
                let next_start = if i + 1 < bytes.len() && bytes[i + 1] == b'\n' {
                    i + 2
                } else {
                    i + 1
                };
                self.rest = Some(&s[next_start..]);
                return Some(&s[..i]);
            }
        }
        self.rest = None;
        Some(s)
    }
}

/// Lowercase mapping of a single `char` matching Kotlin's `Char.lowercaseChar()` for BMP chars.
#[inline]
pub(crate) fn kotlin_lowercase_char(c: char) -> char {
    if c.is_ascii_uppercase() {
        return (c as u8 + 32) as char;
    }
    if c == '\u{0130}' {
        return 'i';
    }
    let mut it = c.to_lowercase();
    match (it.next(), it.next()) {
        (Some(lc), None) => lc,
        _ => c,
    }
}

// -----------------------------------------------------------------------------
// DevanagariScript constants & predicates (mirrors DevanagariScript.kt)
// -----------------------------------------------------------------------------

pub(crate) const CANDRABINDU: char = '\u{0901}';
pub(crate) const ANUSVARA: char = '\u{0902}';
pub(crate) const NUKTA: char = '\u{093C}';
pub(crate) const VIRAMA: char = '\u{094D}';
pub(crate) const OM: char = '\u{0950}';
pub(crate) const DANDA: char = '\u{0964}';
pub(crate) const DOUBLE_DANDA: char = '\u{0965}';
pub(crate) const DIGIT_ZERO: char = '\u{0966}';
pub(crate) const DIGIT_NINE: char = '\u{096F}';
pub(crate) const LETTER_RA: char = '\u{0930}';
pub(crate) const LETTER_RRA: char = '\u{0931}';
pub(crate) const ZWNJ: char = '\u{200C}';
pub(crate) const ZWJ: char = '\u{200D}';
pub(crate) const EYELASH_RA: &str = "\u{0930}\u{094D}\u{200D}";
pub(crate) const EYELASH_RA_ALTERNATE: &str = "\u{0931}\u{094D}";

#[inline]
pub(crate) const fn is_devanagari(c: char) -> bool {
    matches!(c, '\u{0900}'..='\u{097F}' | '\u{A8E0}'..='\u{A8FF}')
}

#[inline]
pub(crate) const fn is_consonant(c: char) -> bool {
    matches!(c, '\u{0915}'..='\u{0939}' | '\u{0958}'..='\u{095F}' | '\u{0979}'..='\u{097F}')
}

#[inline]
pub(crate) const fn is_independent_vowel(c: char) -> bool {
    matches!(
        c,
        '\u{0904}'..='\u{0914}' | '\u{0960}' | '\u{0961}' | '\u{0972}'..='\u{0977}'
    )
}

#[inline]
pub(crate) const fn is_dependent_vowel(c: char) -> bool {
    matches!(
        c,
        '\u{093A}'
            | '\u{093B}'
            | '\u{093E}'..='\u{094C}'
            | '\u{094E}'
            | '\u{094F}'
            | '\u{0955}'..='\u{0957}'
            | '\u{0962}'
            | '\u{0963}'
    )
}

#[inline]
pub(crate) const fn is_vowel_modifier(c: char) -> bool {
    matches!(c, '\u{0900}'..='\u{0903}')
}

#[inline]
pub(crate) const fn is_vedic_mark(c: char) -> bool {
    matches!(c, '\u{0951}'..='\u{0954}' | '\u{A8E0}'..='\u{A8F1}')
}

#[inline]
pub(crate) const fn is_combining_mark(c: char) -> bool {
    is_vowel_modifier(c) || c == NUKTA || is_dependent_vowel(c) || c == VIRAMA || is_vedic_mark(c)
}

#[inline]
pub(crate) const fn is_nepali_digit(c: char) -> bool {
    matches!(c, DIGIT_ZERO..=DIGIT_NINE)
}

#[inline]
pub(crate) const fn is_joiner(c: char) -> bool {
    c == ZWJ || c == ZWNJ
}

pub(crate) fn contains_devanagari(text: &str) -> bool {
    text.chars().any(is_devanagari)
}

// -----------------------------------------------------------------------------
// DevanagariUnicodeComposer.normalizeDevanagari & toPreferredEyelashRa
// -----------------------------------------------------------------------------

#[inline]
const fn devanagari_block_mark_rank(c: char) -> i8 {
    match c {
        '\u{0904}'..='\u{0939}' => -1,
        '\u{093E}'..='\u{094F}' => 1,
        NUKTA => 0,
        '\u{0900}'..='\u{0903}' => 2,
        '\u{0951}'..='\u{0954}' => 3,
        '\u{0955}'..='\u{0957}' | '\u{093A}' | '\u{093B}' | '\u{0962}' | '\u{0963}' => 1,
        _ => -1,
    }
}

#[inline]
const fn is_composable_nukta_base(c: char) -> bool {
    matches!(c, '\u{0928}' | '\u{0930}' | '\u{0933}')
}

/// Single-pass zero-allocation check matching `DevanagariUnicodeComposer.isAlreadyCanonical`.
pub(crate) fn is_already_canonical(text: &str) -> bool {
    if text.is_ascii() {
        return true;
    }
    let mut prev_rank: i8 = -1;
    let mut prev_char: char = '\0';
    let mut has_prev = false;
    for c in text.chars() {
        if c < '\u{0900}' {
            prev_rank = -1;
        } else if c <= '\u{097F}' {
            if matches!(c, '\u{0958}'..='\u{095F}') {
                return false;
            }
            let rank = devanagari_block_mark_rank(c);
            if rank < 0 {
                prev_rank = -1;
            } else {
                if rank < prev_rank {
                    return false;
                }
                if rank == 0 && prev_rank < 0 && has_prev && is_composable_nukta_base(prev_char) {
                    return false;
                }
                prev_rank = rank;
            }
        } else if matches!(c, '\u{A8E0}'..='\u{A8F1}') {
            prev_rank = 3;
        } else {
            prev_rank = -1;
        }
        prev_char = c;
        has_prev = true;
    }
    true
}

#[inline]
const fn mark_rank(c: char) -> u8 {
    if c == NUKTA {
        0
    } else if c == VIRAMA || is_dependent_vowel(c) {
        1
    } else if is_vowel_modifier(c) {
        2
    } else if is_vedic_mark(c) {
        3
    } else {
        1
    }
}

#[inline]
const fn nukta_decomposition(c: char) -> Option<char> {
    match c {
        '\u{0929}' => Some('\u{0928}'),
        '\u{0931}' => Some('\u{0930}'),
        '\u{0934}' => Some('\u{0933}'),
        '\u{0958}' => Some('\u{0915}'),
        '\u{0959}' => Some('\u{0916}'),
        '\u{095A}' => Some('\u{0917}'),
        '\u{095B}' => Some('\u{091C}'),
        '\u{095C}' => Some('\u{0921}'),
        '\u{095D}' => Some('\u{0922}'),
        '\u{095E}' => Some('\u{092B}'),
        '\u{095F}' => Some('\u{092F}'),
        _ => None,
    }
}

#[inline]
const fn nukta_composition(c: char) -> Option<char> {
    match c {
        '\u{0928}' => Some('\u{0929}'),
        '\u{0930}' => Some('\u{0931}'),
        '\u{0933}' => Some('\u{0934}'),
        _ => None,
    }
}

fn sort_mark_run(chars: &mut [char]) {
    for i in 1..chars.len() {
        let c = chars[i];
        let rank = mark_rank(c);
        let mut j = i;
        while j > 0 && mark_rank(chars[j - 1]) > rank {
            chars[j] = chars[j - 1];
            j -= 1;
        }
        chars[j] = c;
    }
}

/// Canonicalizes Devanagari text matching `DevanagariUnicodeComposer.normalizeDevanagari`.
pub(crate) fn normalize_devanagari(text: &str) -> Cow<'_, str> {
    if is_already_canonical(text) {
        return Cow::Borrowed(text);
    }
    let mut chars: Vec<char> = Vec::with_capacity(text.chars().count() + 4);
    for c in text.chars() {
        if let Some(base) = nukta_decomposition(c) {
            chars.push(base);
            chars.push(NUKTA);
        } else {
            chars.push(c);
        }
    }
    let mut i = 0;
    while i < chars.len() {
        if is_combining_mark(chars[i]) {
            let mut j = i;
            while j < chars.len() && is_combining_mark(chars[j]) {
                j += 1;
            }
            if j - i > 1 {
                sort_mark_run(&mut chars[i..j]);
            }
            i = j;
        } else {
            i += 1;
        }
    }
    let mut out = String::with_capacity(text.len());
    let mut k = 0;
    while k < chars.len() {
        let c = chars[k];
        if k + 1 < chars.len() && chars[k + 1] == NUKTA {
            if let Some(composed) = nukta_composition(c) {
                out.push(composed);
                k += 2;
                continue;
            }
        }
        out.push(c);
        k += 1;
    }
    Cow::Owned(out)
}

/// Canonical word form used by `NepaliCoreLexicon.canonicalWord`: `~` -> ZWJ + `normalize_devanagari`.
pub(crate) fn canonical_word(raw: &str) -> Cow<'_, str> {
    if raw.contains('~') {
        let replaced = raw.replace('~', "\u{200D}");
        Cow::Owned(normalize_devanagari(&replaced).into_owned())
    } else {
        normalize_devanagari(raw)
    }
}

/// Rewrites alternate eyelash-ra (`U+0931 U+094D`) to preferred Nepali (`U+0930 U+094D U+200D`).
pub(crate) fn to_preferred_eyelash_ra(text: &str) -> Cow<'_, str> {
    if !text.contains(LETTER_RRA) {
        return Cow::Borrowed(text);
    }
    Cow::Owned(text.replace(EYELASH_RA_ALTERNATE, EYELASH_RA))
}

// -----------------------------------------------------------------------------
// DevanagariTextNormalizer.normalizeWord (used by NepaliLmText)
// -----------------------------------------------------------------------------

pub(crate) fn normalize_deva_word(word: &str) -> Cow<'_, str> {
    if word.is_empty() || !contains_devanagari(word) {
        return Cow::Borrowed(word);
    }
    let src_cow = to_preferred_eyelash_ra(word);
    let src: Vec<char> = src_cow.chars().collect();
    let mut out: Vec<char> = Vec::with_capacity(src.len());

    for (index, &raw) in src.iter().enumerate() {
        let c = if raw == LETTER_RRA { LETTER_RA } else { raw };
        let last = out.last().copied().unwrap_or('\0');
        if c == ZWJ || c == ZWNJ {
            if last == VIRAMA {
                out.push(c);
            }
        } else if c == VIRAMA {
            if last == VIRAMA {
                // skip
            } else if is_consonant(last) || last == NUKTA {
                out.push(c);
            } else if is_dependent_vowel(last)
                && has_consonant_before(&out, out.len() - 1)
                && consonant_follows(&src, index + 1)
            {
                out.pop();
                out.push(c);
            }
        } else if is_dependent_vowel(c) {
            append_matra(&mut out, c, last);
        } else if is_vowel_modifier(c) {
            if last == c
                || (is_vowel_modifier(last) && is_nasal_sign(last) && is_nasal_sign(c))
                || last == '\0'
                || !is_devanagari(last)
                || last == VIRAMA
            {
                // skip
            } else {
                out.push(c);
            }
        } else if c == NUKTA {
            if is_consonant(last) {
                out.push(c);
            }
        } else {
            out.push(c);
        }
    }

    while matches!(out.last(), Some(&ZWJ | &ZWNJ)) {
        out.pop();
    }

    let s: String = out.into_iter().collect();
    Cow::Owned(normalize_devanagari(&s).into_owned())
}

fn append_matra(out: &mut Vec<char>, c: char, last: char) {
    if last == '\0' || (!is_devanagari(last) && last != ZWJ && last != ZWNJ) {
        if let Some(v) = independent_vowel_of_matra(c) {
            out.push(v);
        }
    } else if last == VIRAMA {
        out.pop();
        out.push(c);
    } else if last == ZWJ || last == ZWNJ {
        out.pop();
        if out.last() == Some(&VIRAMA) {
            out.pop();
        }
        out.push(c);
    } else if is_dependent_vowel(last) {
        if let Some(fused) = fuse_matras(last, c) {
            out.pop();
            out.push(fused);
        }
    } else if is_independent_vowel(last) {
        if let Some(fused) = fuse_vowel_and_matra(last, c) {
            out.pop();
            out.push(fused);
        }
    } else if is_vowel_modifier(last) {
        if out.len() >= 2 && is_consonant(out[out.len() - 2]) {
            let pos = out.len() - 1;
            out.insert(pos, c);
        }
    } else if is_consonant(last) || last == NUKTA {
        out.push(c);
    } else if let Some(v) = independent_vowel_of_matra(c) {
        out.push(v);
    }
}

fn consonant_follows(src: &[char], mut i: usize) -> bool {
    while i < src.len() && (src[i] == ZWJ || src[i] == ZWNJ || src[i] == VIRAMA) {
        i += 1;
    }
    i < src.len() && is_consonant(src[i])
}

fn has_consonant_before(out: &[char], matra_index: usize) -> bool {
    if matra_index < 1 {
        return false;
    }
    let before = out[matra_index - 1];
    is_consonant(before) || before == NUKTA
}

#[inline]
const fn is_nasal_sign(c: char) -> bool {
    c == CANDRABINDU || c == ANUSVARA
}

#[inline]
const fn fuse_matras(first: char, second: char) -> Option<char> {
    if first == second {
        return Some(first);
    }
    match (first, second) {
        ('\u{093E}', '\u{0947}') | ('\u{0947}', '\u{093E}') => Some('\u{094B}'),
        ('\u{093E}', '\u{0948}') | ('\u{0948}', '\u{093E}') => Some('\u{094C}'),
        _ => None,
    }
}

#[inline]
const fn fuse_vowel_and_matra(vowel: char, matra: char) -> Option<char> {
    match (vowel, matra) {
        ('\u{0905}', '\u{093E}') => Some('\u{0906}'),
        ('\u{0905}', '\u{094B}') | ('\u{0906}', '\u{0947}') => Some('\u{0913}'),
        ('\u{0905}', '\u{094C}') | ('\u{0906}', '\u{0948}') => Some('\u{0914}'),
        ('\u{090F}', '\u{0947}') => Some('\u{0910}'),
        _ => None,
    }
}

#[inline]
const fn independent_vowel_of_matra(matra: char) -> Option<char> {
    match matra {
        '\u{093E}' => Some('\u{0906}'),
        '\u{093F}' => Some('\u{0907}'),
        '\u{0940}' => Some('\u{0908}'),
        '\u{0941}' => Some('\u{0909}'),
        '\u{0942}' => Some('\u{090A}'),
        '\u{0943}' => Some('\u{090B}'),
        '\u{0947}' => Some('\u{090F}'),
        '\u{0948}' => Some('\u{0910}'),
        '\u{094B}' => Some('\u{0913}'),
        '\u{094C}' => Some('\u{0914}'),
        _ => None,
    }
}

// -----------------------------------------------------------------------------
// NepaliPhonetics helpers (mirrors NepaliPhonetics.kt)
// -----------------------------------------------------------------------------

/// Plain ITRANS-like lowercase romanization matching `NepaliPhonetics.romanize`.
pub(crate) fn romanize(devanagari: &str) -> String {
    let chars: Vec<char> = devanagari.chars().collect();
    let mut out = String::with_capacity(chars.len() * 2);
    let mut i = 0;
    while i < chars.len() {
        let c = chars[i];
        if is_consonant(c) {
            if c == '\u{091C}'
                && i + 2 < chars.len()
                && chars[i + 1] == VIRAMA
                && chars[i + 2] == '\u{091E}'
            {
                out.push_str("gy");
                i += 3;
            } else {
                let mut roman = consonant_roman(c);
                i += 1;
                if i < chars.len() && chars[i] == NUKTA {
                    if let Some(nr) = nukta_roman(c) {
                        roman = nr;
                    }
                    i += 1;
                }
                out.push_str(roman);
            }
            if i < chars.len() && chars[i] == VIRAMA {
                i += 1;
                while i < chars.len() && is_joiner(chars[i]) {
                    i += 1;
                }
            } else if i < chars.len() && is_dependent_vowel(chars[i]) {
                out.push_str(matra_roman(chars[i]));
                i += 1;
            } else {
                out.push('a');
            }
            continue;
        }
        if c == ANUSVARA || c == CANDRABINDU {
            out.push('n');
        } else if c == '\u{0903}' {
            out.push('h');
        } else if is_dependent_vowel(c) {
            out.push_str(matra_roman(c));
        } else if c == NUKTA || c == VIRAMA || is_joiner(c) {
            // ignore
        } else if is_nepali_digit(c) {
            out.push((b'0' + (c as u32 - DIGIT_ZERO as u32) as u8) as char);
        } else if let Some(v) = independent_vowel_roman(c) {
            out.push_str(v);
        } else if c.is_alphabetic() {
            out.push(kotlin_lowercase_char(c));
        }
        i += 1;
    }
    out
}

const fn consonant_roman(c: char) -> &'static str {
    match c {
        '\u{0915}' | '\u{0958}' => "k",
        '\u{0916}' | '\u{0959}' => "kh",
        '\u{0917}' | '\u{095A}' => "g",
        '\u{0918}' => "gh",
        '\u{0919}' => "ng",
        '\u{091A}' => "ch",
        '\u{091B}' => "chh",
        '\u{091C}' => "j",
        '\u{091D}' => "jh",
        '\u{091E}' | '\u{0923}' | '\u{0928}' | '\u{0929}' => "n",
        '\u{091F}' | '\u{0924}' => "t",
        '\u{0920}' | '\u{0925}' => "th",
        '\u{0921}' | '\u{0926}' => "d",
        '\u{0922}' | '\u{0927}' => "dh",
        '\u{092A}' => "p",
        '\u{092B}' => "ph",
        '\u{092C}' => "b",
        '\u{092D}' => "bh",
        '\u{092E}' => "m",
        '\u{092F}' | '\u{095F}' => "y",
        '\u{0930}' | '\u{0931}' | '\u{095C}' => "r",
        '\u{0932}' | '\u{0933}' | '\u{0934}' => "l",
        '\u{0935}' => "w",
        '\u{0936}' | '\u{0937}' => "sh",
        '\u{0938}' => "s",
        '\u{0939}' => "h",
        '\u{095B}' => "z",
        '\u{095D}' => "rh",
        '\u{095E}' => "f",
        _ => "",
    }
}

const fn nukta_roman(c: char) -> Option<&'static str> {
    match c {
        '\u{0921}' => Some("r"),
        '\u{0922}' => Some("rh"),
        '\u{092B}' => Some("f"),
        '\u{091C}' => Some("z"),
        _ => None,
    }
}

const fn matra_roman(c: char) -> &'static str {
    match c {
        '\u{093E}' => "aa",
        '\u{093F}' => "i",
        '\u{0940}' => "ii",
        '\u{0941}' => "u",
        '\u{0942}' => "uu",
        '\u{0943}' => "ri",
        '\u{0944}' => "rii",
        '\u{0945}' | '\u{0946}' | '\u{0947}' => "e",
        '\u{0948}' => "ai",
        '\u{0949}' | '\u{094A}' | '\u{094B}' => "o",
        '\u{094C}' => "au",
        _ => "",
    }
}

const fn independent_vowel_roman(c: char) -> Option<&'static str> {
    match c {
        '\u{0905}' => Some("a"),
        '\u{0906}' => Some("aa"),
        '\u{0907}' => Some("i"),
        '\u{0908}' => Some("ii"),
        '\u{0909}' => Some("u"),
        '\u{090A}' => Some("uu"),
        '\u{090B}' => Some("ri"),
        '\u{090D}' | '\u{090E}' | '\u{090F}' => Some("e"),
        '\u{0910}' => Some("ai"),
        '\u{0911}' | '\u{0912}' | '\u{0913}' => Some("o"),
        '\u{0914}' => Some("au"),
        '\u{0950}' => Some("om"),
        _ => None,
    }
}

/// Folds a Latin string into its coarse phonetic loose key (`NepaliPhonetics.looseKey`).
pub(crate) fn loose_key(latin: &str) -> String {
    fold_loose_key(latin, false)
}

pub(crate) fn loose_key_opts(latin: &str, x_as_ksh: bool) -> String {
    fold_loose_key(latin, x_as_ksh)
}

/// Generates all candidate loose keys for `latin` (`NepaliPhonetics.looseKeys`).
pub(crate) fn loose_keys(latin: &str) -> Vec<String> {
    let has_x = latin.as_bytes().iter().any(|&b| b == b'x' || b == b'X');
    let chat = fold_loose_key(latin, false);
    if !has_x {
        return if chat.is_empty() {
            Vec::new()
        } else {
            vec![chat]
        };
    }
    let sanskrit = fold_loose_key(latin, true);
    let mut out = Vec::with_capacity(2);
    if !chat.is_empty() {
        out.push(chat);
    }
    if !sanskrit.is_empty() && out.first().map(String::as_str) != Some(sanskrit.as_str()) {
        out.push(sanskrit);
    }
    out
}

fn fold_loose_key(latin: &str, x_as_ksh: bool) -> String {
    if latin.is_empty() {
        return String::new();
    }
    let all_lower_ascii = latin.as_bytes().iter().all(|b| b.is_ascii_lowercase());
    let filtered_buf: Vec<u8>;
    let src: &[u8] = if all_lower_ascii {
        latin.as_bytes()
    } else {
        filtered_buf = latin
            .chars()
            .filter_map(|ch| {
                let lc = kotlin_lowercase_char(ch);
                if lc.is_ascii_lowercase() {
                    Some(lc as u8)
                } else {
                    None
                }
            })
            .collect();
        if filtered_buf.is_empty() {
            return String::new();
        }
        &filtered_buf
    };

    let n = src.len();
    let mut out: Vec<u8> = Vec::with_capacity(if x_as_ksh { n * 2 } else { n });
    let push_dedup = |buf: &mut Vec<u8>, b: u8| {
        if buf.last() != Some(&b) {
            buf.push(b);
        }
    };

    let mut i = 0;
    while i < n {
        let c = src[i];
        let next = if i + 1 < n { src[i + 1] } else { 0 };
        let next2 = if i + 2 < n { src[i + 2] } else { 0 };
        let next3 = if i + 3 < n { src[i + 3] } else { 0 };
        match c {
            b'c' => {
                push_dedup(&mut out, b'c');
                i += if next == b'h' {
                    if next2 == b'h' {
                        if next3 == b'h' {
                            4
                        } else {
                            3
                        }
                    } else {
                        2
                    }
                } else {
                    1
                };
            }
            b'k' => {
                if next == b's' && next2 == b'h' {
                    push_dedup(&mut out, b'k');
                    push_dedup(&mut out, b's');
                    i += if next3 == b'h' { 4 } else { 3 };
                } else {
                    push_dedup(&mut out, b'k');
                    i += if next == b'h' { 2 } else { 1 };
                }
            }
            b'x' => {
                if x_as_ksh {
                    push_dedup(&mut out, b'k');
                    push_dedup(&mut out, b's');
                    i += if next == b'h' { 2 } else { 1 };
                } else {
                    push_dedup(&mut out, b'c');
                    i += 1;
                }
            }
            b's' | b'p' | b'g' | b't' | b'd' | b'b' | b'r' => {
                push_dedup(&mut out, c);
                i += if next == b'h' { 2 } else { 1 };
            }
            b'f' => {
                push_dedup(&mut out, b'p');
                i += 1;
            }
            b'j' => {
                if next == b'h' {
                    if next2 == b'n' {
                        push_dedup(&mut out, b'g');
                        push_dedup(&mut out, b'y');
                        i += 3;
                    } else {
                        push_dedup(&mut out, b'j');
                        i += 2;
                    }
                } else if next == b'n' {
                    push_dedup(&mut out, b'g');
                    push_dedup(&mut out, b'y');
                    i += 2;
                } else {
                    push_dedup(&mut out, b'j');
                    i += 1;
                }
            }
            b'z' => {
                if next == b'n' {
                    push_dedup(&mut out, b'g');
                    push_dedup(&mut out, b'y');
                    i += 2;
                } else {
                    push_dedup(&mut out, b'j');
                    i += 1;
                }
            }
            b'w' | b'v' => {
                push_dedup(&mut out, b'b');
                i += 1;
            }
            b'q' => {
                push_dedup(&mut out, b'k');
                i += 1;
            }
            b'e' => {
                if next == b'e' {
                    push_dedup(&mut out, b'i');
                    i += 2;
                } else {
                    push_dedup(&mut out, b'e');
                    i += 1;
                }
            }
            b'o' => {
                if next == b'o' {
                    push_dedup(&mut out, b'u');
                    i += 2;
                } else if next == b'u' {
                    push_dedup(&mut out, b'a');
                    push_dedup(&mut out, b'u');
                    i += 2;
                } else {
                    push_dedup(&mut out, b'o');
                    i += 1;
                }
            }
            _ => {
                push_dedup(&mut out, c);
                i += 1;
            }
        }
    }
    if out.len() > 1 && out.last() == Some(&b'a') {
        out.pop();
    }
    // `out` contains only ASCII lowercase bytes.
    String::from_utf8(out).unwrap_or_default()
}

/// Strips ASCII vowels from `loose_key`, falling back to `loose_key` if vowel-only (`NepaliPhonetics.skeleton`).
pub(crate) fn skeleton(loose_key: &str) -> String {
    let mut out = String::with_capacity(loose_key.len());
    for c in loose_key.chars() {
        if !matches!(c, 'a' | 'e' | 'i' | 'o' | 'u') {
            out.push(c);
        }
    }
    if out.is_empty() {
        loose_key.to_owned()
    } else {
        out
    }
}

/// Collapses `aa`->`a`, `ii`->`i`, `uu`->`u` (`NepaliPhonetics.singleVowelRoman`).
pub(crate) fn single_vowel_roman(romanized: &str) -> Cow<'_, str> {
    let bytes = romanized.as_bytes();
    let len = bytes.len();
    let mut has_double = false;
    if len >= 2 {
        for i in 0..len - 1 {
            let b = bytes[i];
            if (b == b'a' || b == b'i' || b == b'u') && bytes[i + 1] == b {
                has_double = true;
                break;
            }
        }
    }
    if !has_double {
        return Cow::Borrowed(romanized);
    }
    let mut out = String::with_capacity(len);
    let chars: Vec<char> = romanized.chars().collect();
    let mut i = 0;
    while i < chars.len() {
        let c = chars[i];
        if i + 1 < chars.len() && chars[i + 1] == c && matches!(c, 'a' | 'i' | 'u') {
            out.push(c);
            i += 2;
        } else {
            out.push(c);
            i += 1;
        }
    }
    Cow::Owned(out)
}

/// Normalized Levenshtein similarity in `[0, 1]` reusing caller scratch rows (`NepaliPhonetics.similarity`).
pub(crate) fn similarity_with_scratch(
    a: &str,
    b: &str,
    prev_buf: &mut Vec<usize>,
    cur_buf: &mut Vec<usize>,
) -> f64 {
    if a == b {
        return 1.0;
    }
    // Keys here are ASCII lowercase strings, so bytes == UTF-16 code units.
    if a.is_ascii() && b.is_ascii() {
        let ab = a.as_bytes();
        let bb = b.as_bytes();
        let max_len = ab.len().max(bb.len());
        if max_len == 0 {
            return 1.0;
        }
        let d = levenshtein_slice(ab, bb, prev_buf, cur_buf);
        return 1.0 - (d as f64) / (max_len as f64);
    }
    let au: Vec<u16> = a.encode_utf16().collect();
    let bu: Vec<u16> = b.encode_utf16().collect();
    let max_len = au.len().max(bu.len());
    if max_len == 0 {
        return 1.0;
    }
    let d = levenshtein_slice(&au, &bu, prev_buf, cur_buf);
    1.0 - (d as f64) / (max_len as f64)
}

fn levenshtein_slice<T: PartialEq>(
    a: &[T],
    b: &[T],
    prev_buf: &mut Vec<usize>,
    cur_buf: &mut Vec<usize>,
) -> usize {
    if a.is_empty() {
        return b.len();
    }
    if b.is_empty() {
        return a.len();
    }
    let m = b.len();
    let needed = m + 1;
    if prev_buf.len() < needed {
        prev_buf.resize(needed, 0);
    }
    if cur_buf.len() < needed {
        cur_buf.resize(needed, 0);
    }
    for (j, slot) in prev_buf.iter_mut().take(needed).enumerate() {
        *slot = j;
    }
    for (i, ca) in a.iter().enumerate() {
        cur_buf[0] = i + 1;
        for (j, cb) in b.iter().enumerate() {
            let cost = usize::from(ca != cb);
            let del_ins = cur_buf[j].min(prev_buf[j + 1]) + 1;
            let sub = prev_buf[j] + cost;
            cur_buf[j + 1] = del_ins.min(sub);
        }
        std::mem::swap(prev_buf, cur_buf);
    }
    prev_buf[m]
}

// -----------------------------------------------------------------------------
// WeightedEditDistance (mirrors WeightedEditDistance.kt)
// -----------------------------------------------------------------------------

pub(crate) const EDIT_EXCEEDED: f64 = f64::MAX;

/// Weighted Damerau-Levenshtein over byte slices using caller-provided slice rows
/// (allows stack-allocated `[f64; 64]` scratch with zero heap allocation).
#[allow(clippy::too_many_arguments)]
pub(crate) fn weighted_edit_distance_slices<'a, Sub, Ins, Del>(
    a: &[u8],
    b: &[u8],
    max_cost: f64,
    mut prev_prev: &'a mut [f64],
    mut prev: &'a mut [f64],
    mut cur: &'a mut [f64],
    mut substitution: Sub,
    mut insertion: Ins,
    mut deletion: Del,
    transposition: f64,
) -> f64
where
    Sub: FnMut(u8, u8) -> f64,
    Ins: FnMut(u8, u8) -> f64,
    Del: FnMut(u8, u8) -> f64,
{
    let n = a.len();
    let m = b.len();

    prev[0] = 0.0;
    for j in 1..=m {
        let prev_b = if j >= 2 { b[j - 2] } else { 0 };
        prev[j] = prev[j - 1] + insertion(b[j - 1], prev_b);
    }
    for i in 1..=n {
        let ca = a[i - 1];
        let prev_a = if i >= 2 { a[i - 2] } else { 0 };
        let del_cost = deletion(ca, prev_a);
        cur[0] = prev[0] + del_cost;
        let mut row_min = cur[0];
        for j in 1..=m {
            let cb = b[j - 1];
            let mut best = prev[j - 1] + if ca == cb { 0.0 } else { substitution(ca, cb) };
            let del = prev[j] + del_cost;
            if del < best {
                best = del;
            }
            let prev_b = if j >= 2 { b[j - 2] } else { 0 };
            let ins = cur[j - 1] + insertion(cb, prev_b);
            if ins < best {
                best = ins;
            }
            if i >= 2 && j >= 2 && ca == b[j - 2] && a[i - 2] == cb && ca != cb {
                let t = prev_prev[j - 2] + transposition;
                if t < best {
                    best = t;
                }
            }
            cur[j] = best;
            if best < row_min {
                row_min = best;
            }
        }
        if row_min > max_cost {
            return EDIT_EXCEEDED;
        }
        std::mem::swap(&mut prev_prev, &mut prev);
        std::mem::swap(&mut prev, &mut cur);
    }
    let d = prev[m];
    if d > max_cost {
        EDIT_EXCEEDED
    } else {
        d
    }
}

/// Weighted Damerau-Levenshtein (optimal string alignment) over byte slices (ASCII fast path),
/// reusing caller-provided scratch rows (`WeightedEditDistance.distance`).
#[allow(clippy::too_many_arguments)]
pub(crate) fn weighted_edit_distance_bytes<Sub, Ins, Del>(
    a: &[u8],
    b: &[u8],
    max_cost: f64,
    buf0: &mut Vec<f64>,
    buf1: &mut Vec<f64>,
    buf2: &mut Vec<f64>,
    substitution: Sub,
    insertion: Ins,
    deletion: Del,
    transposition: f64,
) -> f64
where
    Sub: FnMut(u8, u8) -> f64,
    Ins: FnMut(u8, u8) -> f64,
    Del: FnMut(u8, u8) -> f64,
{
    let needed = b.len() + 1;
    if buf0.len() < needed {
        buf0.resize(needed, 0.0);
    }
    if buf1.len() < needed {
        buf1.resize(needed, 0.0);
    }
    if buf2.len() < needed {
        buf2.resize(needed, 0.0);
    }
    weighted_edit_distance_slices(
        a,
        b,
        max_cost,
        buf0.as_mut_slice(),
        buf1.as_mut_slice(),
        buf2.as_mut_slice(),
        substitution,
        insertion,
        deletion,
        transposition,
    )
}

// -----------------------------------------------------------------------------
// Scoring math (mirrors NepaliCoreLexicon.kt)
// -----------------------------------------------------------------------------

/// Logarithmic frequency normalization `ln(1 + freq) / ln(1001)`.
#[inline]
pub(crate) fn frequency_norm(frequency: u16) -> f64 {
    (1.0 + f64::from(frequency)).ln() / 1001.0_f64.ln()
}

/// Stable softmax over `scores`, matching Kotlin `softmax`.
pub(crate) fn softmax(scores: &[f64]) -> Vec<f64> {
    if scores.is_empty() {
        return Vec::new();
    }
    let mut max = scores[0];
    for &v in &scores[1..] {
        if v > max {
            max = v;
        }
    }
    let mut exps = Vec::with_capacity(scores.len());
    let mut sum = 0.0;
    for &v in scores {
        let e = (v - max).exp();
        exps.push(e);
        sum += e;
    }
    for e in &mut exps {
        *e /= sum;
    }
    exps
}
