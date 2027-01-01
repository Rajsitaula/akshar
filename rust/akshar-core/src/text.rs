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

//! Single shared helper module for `akshar-core` (Devanagari script utilities,
//! canonical normalization, phonetics, weighted edit distance, Levenshtein,
//! Kotlin-compatible UTF-16/whitespace/line helpers, CRC-32, scoring math, and
//! insertion-ordered `OrderedMap`).
//!
//! Consolidates the former duplicate copies in `dictionary/text.rs`,
//! `intelligence/helpers.rs`, `intelligence/edit_distance.rs`, and `translit/*`.

use std::borrow::Cow;
use std::cmp::Ordering;
use std::collections::HashMap;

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
pub fn crc32(data: &[u8]) -> u32 {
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

/// Exact JVM `String.hashCode()` over UTF-16 code units (for `RecognitionCache` slot parity).
#[inline]
pub fn java_string_hash_code(s: &str) -> i32 {
    let mut h: i32 = 0;
    for u in s.encode_utf16() {
        h = h.wrapping_mul(31).wrapping_add(i32::from(u));
    }
    h
}

// -----------------------------------------------------------------------------
// Kotlin-compatible UTF-16 ordering, lengths, whitespace, lines, and case helpers
// -----------------------------------------------------------------------------

/// Compares two UTF-8 strings in Kotlin `String.compareTo` (UTF-16 code unit) order.
///
/// Fast path: compares raw bytes when the first differing byte is below `0xEE`
/// (exact for all ASCII, Latin, and Devanagari BMP code points below `U+E000`).
#[inline]
pub fn utf16_cmp(a: &str, b: &str) -> Ordering {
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
    while i > 0 && !a.is_char_boundary(i) {
        i -= 1;
    }
    a[i..].encode_utf16().cmp(b[i..].encode_utf16())
}

/// Alias for [`utf16_cmp`].
#[inline]
pub fn cmp_utf16(a: &str, b: &str) -> Ordering {
    utf16_cmp(a, b)
}

/// Counts UTF-16 code units in `s` with an ASCII O(1) fast path.
#[inline]
pub fn utf16_len(s: &str) -> usize {
    if s.is_ascii() {
        return s.len();
    }
    s.encode_utf16().count()
}

/// Counts Unicode scalar values (equals UTF-16 length for BMP Devanagari strings).
#[inline]
pub fn char_len(s: &str) -> usize {
    s.chars().count()
}

/// Strips the last `n` chars (Unicode scalar values) from `s`.
#[inline]
pub fn drop_last_chars(s: &str, n: usize) -> &str {
    let mut it = s.char_indices().rev();
    let mut cut = s.len();
    for _ in 0..n {
        if let Some((idx, _)) = it.next() {
            cut = idx;
        } else {
            return "";
        }
    }
    &s[..cut]
}

/// Returns the last `n` chars slice of `s`.
#[inline]
pub fn last_n_chars(s: &str, n: usize) -> &str {
    let mut it = s.char_indices().rev();
    let mut cut = s.len();
    for _ in 0..n {
        if let Some((idx, _)) = it.next() {
            cut = idx;
        } else {
            return s;
        }
    }
    &s[cut..]
}

/// Lower bound in a UTF-16-sorted slice of strings (`lowerBound` in `NepaliCoreLexicon.kt`).
pub fn lower_bound_utf16(slice: &[String], key: &str) -> usize {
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

/// Exact JVM Kotlin `Char.isWhitespace()` (`Character.isWhitespace || Character.isSpaceChar`).
#[inline]
pub const fn is_kotlin_whitespace(c: char) -> bool {
    matches!(
        c,
        '\t'..='\r'
            | '\u{001C}'..='\u{0020}'
            | '\u{00A0}'
            | '\u{1680}'
            | '\u{2000}'..='\u{200A}'
            | '\u{2028}'
            | '\u{2029}'
            | '\u{202F}'
            | '\u{205F}'
            | '\u{3000}'
    )
}

#[inline]
pub fn kotlin_trim(s: &str) -> &str {
    s.trim_matches(is_kotlin_whitespace)
}

#[inline]
pub fn kotlin_trim_start(s: &str) -> &str {
    s.trim_start_matches(is_kotlin_whitespace)
}

#[inline]
pub fn kotlin_is_blank(s: &str) -> bool {
    s.chars().all(is_kotlin_whitespace)
}

/// Splits `s` into lines matching Kotlin's `String.lineSequence()` (`\r\n`, `\n`, and bare `\r`).
pub struct KotlinLines<'a> {
    rest: Option<&'a str>,
}

impl<'a> KotlinLines<'a> {
    pub fn new(s: &'a str) -> Self {
        Self { rest: Some(s) }
    }
}

pub fn kotlin_lines(s: &str) -> KotlinLines<'_> {
    KotlinLines::new(s)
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

/// Matches JVM `Character.isLetter(char)` on BMP characters: Unicode letters (`Lu/Ll/Lt/Lm/Lo`)
/// excluding letter numbers (`Nl`, such as Roman numerals `U+2160..U+2188`).
#[inline]
pub fn is_unicode_letter_bmp(c: char) -> bool {
    if c.is_ascii_alphabetic() {
        return true;
    }
    if !c.is_alphabetic() {
        return false;
    }
    !matches!(
        c,
        '\u{16EE}'..='\u{16F0}'
            | '\u{2160}'..='\u{2182}'
            | '\u{2185}'..='\u{2188}'
            | '\u{3007}'
            | '\u{3021}'..='\u{3029}'
            | '\u{3038}'..='\u{303A}'
            | '\u{A6E6}'..='\u{A6EF}'
    )
}

/// Lowercase mapping of a single `char` matching JVM Kotlin `Char.lowercaseChar()` on BMP chars.
#[inline]
pub fn kotlin_lowercase_char(c: char) -> char {
    if c.is_ascii_uppercase() {
        return (c as u8 + 32) as char;
    }
    if c.is_ascii() {
        return c;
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

/// Kotlin JVM `String.lowercase()` (using `Locale.ROOT`).
#[inline]
pub fn kotlin_lowercase(s: &str) -> String {
    if s.is_ascii() {
        return s.to_ascii_lowercase();
    }
    s.to_lowercase()
}

// -----------------------------------------------------------------------------
// DevanagariScript constants, predicates, and normalizers
// -----------------------------------------------------------------------------

pub const BLOCK_START: char = '\u{0900}';
pub const BLOCK_END: char = '\u{097F}';
pub const EXTENDED_BLOCK_START: char = '\u{A8E0}';
pub const EXTENDED_BLOCK_END: char = '\u{A8FF}';

pub const CANDRABINDU: char = '\u{0901}';
pub const CHANDRABINDU: char = CANDRABINDU;
pub const ANUSVARA: char = '\u{0902}';
pub const VISARGA: char = '\u{0903}';
pub const NUKTA: char = '\u{093C}';
pub const AVAGRAHA: char = '\u{093D}';
pub const VOWEL_SIGN_AA: char = '\u{093E}';
pub const VOWEL_SIGN_I: char = '\u{093F}';
pub const VOWEL_SIGN_II: char = '\u{0940}';
pub const VOWEL_SIGN_U: char = '\u{0941}';
pub const VOWEL_SIGN_UU: char = '\u{0942}';
pub const VOWEL_SIGN_VOCALIC_R: char = '\u{0943}';
pub const VOWEL_SIGN_E: char = '\u{0947}';
pub const VOWEL_SIGN_AI: char = '\u{0948}';
pub const VOWEL_SIGN_O: char = '\u{094B}';
pub const VOWEL_SIGN_AU: char = '\u{094C}';
pub const VIRAMA: char = '\u{094D}';
pub const HALANTA: char = VIRAMA;
pub const OM: char = '\u{0950}';
pub const DANDA: char = '\u{0964}';
pub const DOUBLE_DANDA: char = '\u{0965}';
pub const DIGIT_ZERO: char = '\u{0966}';
pub const DIGIT_NINE: char = '\u{096F}';

pub const LETTER_KA: char = '\u{0915}';
pub const LETTER_HA: char = '\u{0939}';
pub const LETTER_RA: char = '\u{0930}';
pub const LETTER_RRA: char = '\u{0931}';

pub const ZWJ: char = '\u{200D}';
pub const ZWNJ: char = '\u{200C}';

pub const REPH: &str = "\u{0930}\u{094D}";
pub const RAKAR: &str = "\u{094D}\u{0930}";
pub const EYELASH_RA: &str = "\u{0930}\u{094D}\u{200D}";
pub const EYELASH_RA_ALTERNATE: &str = "\u{0931}\u{094D}";

#[inline]
pub const fn is_devanagari(c: char) -> bool {
    matches!(c, BLOCK_START..=BLOCK_END | EXTENDED_BLOCK_START..=EXTENDED_BLOCK_END)
}

#[inline]
pub const fn is_consonant(c: char) -> bool {
    matches!(c, '\u{0915}'..='\u{0939}' | '\u{0958}'..='\u{095F}' | '\u{0979}'..='\u{097F}')
}

#[inline]
pub const fn is_independent_vowel(c: char) -> bool {
    matches!(
        c,
        '\u{0904}'..='\u{0914}' | '\u{0960}' | '\u{0961}' | '\u{0972}'..='\u{0977}'
    )
}

#[inline]
pub const fn is_dependent_vowel(c: char) -> bool {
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
pub const fn is_vowel_modifier(c: char) -> bool {
    matches!(c, '\u{0900}'..='\u{0903}')
}

#[inline]
pub const fn is_vedic_mark(c: char) -> bool {
    matches!(c, '\u{0951}'..='\u{0954}' | '\u{A8E0}'..='\u{A8F1}')
}

#[inline]
pub const fn is_combining_mark(c: char) -> bool {
    is_vowel_modifier(c) || c == NUKTA || is_dependent_vowel(c) || c == VIRAMA || is_vedic_mark(c)
}

#[inline]
pub const fn is_virama(c: char) -> bool {
    c == VIRAMA
}

#[inline]
pub const fn is_nukta(c: char) -> bool {
    c == NUKTA
}

#[inline]
pub const fn is_nepali_digit(c: char) -> bool {
    matches!(c, DIGIT_ZERO..=DIGIT_NINE)
}

#[inline]
pub const fn is_joiner(c: char) -> bool {
    c == ZWJ || c == ZWNJ
}

#[inline]
pub fn contains_devanagari(text: &str) -> bool {
    text.chars().any(is_devanagari)
}

/// Replaces ASCII digits `0`-`9` with Nepali digits `०`-`९`; every other character is kept.
pub fn to_nepali_digits(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for c in text.chars() {
        if c.is_ascii_digit() {
            let offset = (c as u32) - ('0' as u32);
            if let Some(d) = char::from_u32((DIGIT_ZERO as u32) + offset) {
                out.push(d);
            }
        } else {
            out.push(c);
        }
    }
    out
}

/// Replaces Nepali digits `०`-`९` with ASCII digits `0`-`9`; every other character is kept.
pub fn to_ascii_digits(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for c in text.chars() {
        if is_nepali_digit(c) {
            let offset = (c as u32) - (DIGIT_ZERO as u32);
            out.push((b'0' + (offset as u8)) as char);
        } else {
            out.push(c);
        }
    }
    out
}

/// Rewrites alternate eyelash-ra (`U+0931 U+094D`) to preferred Nepali `U+0930 U+094D U+200D`.
pub fn to_preferred_eyelash_ra(text: &str) -> Cow<'_, str> {
    if !text.contains(LETTER_RRA) || !text.contains(EYELASH_RA_ALTERNATE) {
        return Cow::Borrowed(text);
    }
    Cow::Owned(text.replace(EYELASH_RA_ALTERNATE, EYELASH_RA))
}

#[inline]
pub const fn devanagari_block_mark_rank(c: char) -> i8 {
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
pub const fn is_composable_nukta_base(c: char) -> bool {
    matches!(c, '\u{0928}' | '\u{0930}' | '\u{0933}')
}

/// Single-pass allocation-free check matching `DevanagariUnicodeComposer.isAlreadyCanonical`.
pub fn is_already_canonical(text: &str) -> bool {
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

fn sort_mark_run(run: &mut [char]) {
    for i in 1..run.len() {
        let c = run[i];
        let rank = mark_rank(c);
        let mut j = i;
        while j > 0 && mark_rank(run[j - 1]) > rank {
            run[j] = run[j - 1];
            j -= 1;
        }
        run[j] = c;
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

/// Canonicalizes Devanagari combining marks and nukta forms (`DevanagariUnicodeComposer.normalizeDevanagari`).
pub fn normalize_devanagari(text: &str) -> Cow<'_, str> {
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
    let mut out = String::with_capacity(text.len() + 4);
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
pub fn canonical_word(raw: &str) -> Cow<'_, str> {
    if raw.contains('~') {
        let replaced = raw.replace('~', "\u{200D}");
        Cow::Owned(normalize_devanagari(&replaced).into_owned())
    } else {
        normalize_devanagari(raw)
    }
}

/// Repairs ill-formed Devanagari code-point sequences (`DevanagariTextNormalizer.normalizeWord`).
pub fn normalize_word(word: &str) -> String {
    normalize_word_impl(word, false)
}

/// Zero-allocation fast path when `word` is empty or contains no Devanagari.
pub fn normalize_deva_word(word: &str) -> Cow<'_, str> {
    if word.is_empty() || !contains_devanagari(word) {
        return Cow::Borrowed(word);
    }
    Cow::Owned(normalize_word_impl(word, false))
}

/// Like [`normalize_word`], keeping the matra when followed by a virama.
pub fn drop_virama_after_matra(word: &str) -> String {
    normalize_word_impl(word, true)
}

/// Returns `true` when `word` contains a vowel sign directly followed by a virama.
pub fn has_virama_after_matra(word: &str) -> bool {
    let mut prev: Option<char> = None;
    for c in word.chars() {
        if c == VIRAMA {
            if let Some(p) = prev {
                if is_dependent_vowel(p) {
                    return true;
                }
            }
        }
        prev = Some(c);
    }
    false
}

/// Normalizes every token of `text`, collapsing spaces and preserving `\n`.
pub fn normalize_text(text: &str) -> String {
    if text.is_empty() {
        return String::new();
    }
    let chars: Vec<char> = text.chars().collect();
    let n = chars.len();
    let mut out = String::with_capacity(text.len());
    let mut i = 0;
    let mut pending_space = false;
    while i < n {
        let c = chars[i];
        if c == '\n' {
            out.push('\n');
            pending_space = false;
            i += 1;
            continue;
        }
        if is_text_space(c) {
            pending_space = !out.is_empty() && !out.ends_with('\n');
            i += 1;
            continue;
        }
        let mut j = i;
        while j < n && !is_text_space(chars[j]) && chars[j] != '\n' {
            j += 1;
        }
        if pending_space {
            out.push(' ');
        }
        pending_space = false;
        let token: String = chars[i..j].iter().collect();
        out.push_str(&normalize_word(&token));
        i = j;
    }
    out
}

#[inline]
const fn is_text_space(c: char) -> bool {
    matches!(
        c,
        ' ' | '\t' | '\r' | '\u{00A0}' | '\u{2009}' | '\u{202F}' | '\u{3000}'
    )
}

fn normalize_word_impl(word: &str, keep_matra_before_virama: bool) -> String {
    if word.is_empty() || !contains_devanagari(word) {
        return word.to_owned();
    }
    let src_cow = to_preferred_eyelash_ra(word);
    let src: Vec<char> = src_cow.chars().collect();
    let mut out: Vec<char> = Vec::with_capacity(src.len());
    for (index, &raw) in src.iter().enumerate() {
        let c = if raw == LETTER_RRA { LETTER_RA } else { raw };
        let last = out.last().copied();
        if c == ZWJ || c == ZWNJ {
            if last == Some(VIRAMA) {
                out.push(c);
            }
        } else if c == VIRAMA {
            match last {
                Some(VIRAMA) => {}
                Some(l) if is_consonant(l) || l == NUKTA => out.push(c),
                Some(l)
                    if is_dependent_vowel(l)
                        && has_consonant_before(&out, out.len() - 1)
                        && !keep_matra_before_virama
                        && consonant_follows(&src, index + 1) =>
                {
                    out.pop();
                    out.push(c);
                }
                _ => {}
            }
        } else if is_dependent_vowel(c) {
            append_matra(&mut out, c, last);
        } else if is_vowel_modifier(c) {
            match last {
                Some(l) if l == c => {}
                Some(l) if is_vowel_modifier(l) && is_nasal_sign(l) && is_nasal_sign(c) => {}
                None => {}
                Some(l) if !is_devanagari(l) || l == VIRAMA => {}
                _ => out.push(c),
            }
        } else if c == NUKTA {
            if let Some(l) = last {
                if is_consonant(l) {
                    out.push(c);
                }
            }
        } else {
            out.push(c);
        }
    }
    while matches!(out.last(), Some(&ZWJ | &ZWNJ)) {
        out.pop();
    }
    let joined: String = out.into_iter().collect();
    normalize_devanagari(&joined).into_owned()
}

fn append_matra(out: &mut Vec<char>, c: char, last: Option<char>) {
    match last {
        None => {
            if let Some(v) = independent_vowel_of_matra(c) {
                out.push(v);
            }
        }
        Some(l) if !is_devanagari(l) && l != ZWJ && l != ZWNJ => {
            if let Some(v) = independent_vowel_of_matra(c) {
                out.push(v);
            }
        }
        Some(VIRAMA) => {
            out.pop();
            out.push(c);
        }
        Some(ZWJ | ZWNJ) => {
            out.pop();
            if out.last() == Some(&VIRAMA) {
                out.pop();
            }
            out.push(c);
        }
        Some(l) if is_dependent_vowel(l) => {
            if let Some(fused) = fuse_matras(l, c) {
                out.pop();
                out.push(fused);
            }
        }
        Some(l) if is_independent_vowel(l) => {
            if let Some(fused) = fuse_vowel_and_matra(l, c) {
                out.pop();
                out.push(fused);
            }
        }
        Some(l) if is_vowel_modifier(l) => {
            if out.len() >= 2 && is_consonant(out[out.len() - 2]) {
                let idx = out.len() - 1;
                out.insert(idx, c);
            }
        }
        Some(l) if is_consonant(l) || l == NUKTA => {
            out.push(c);
        }
        Some(_) => {
            if let Some(v) = independent_vowel_of_matra(c) {
                out.push(v);
            }
        }
    }
}

fn consonant_follows(src: &[char], from: usize) -> bool {
    let mut i = from;
    while i < src.len() && matches!(src[i], ZWJ | ZWNJ | VIRAMA) {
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

/// Devanagari phonetic skeleton matching `AksharBinaryLexicon.devanagariSkeleton`.
pub fn devanagari_skeleton(word: &str) -> String {
    if word.is_empty() {
        return String::new();
    }
    let normalized = normalize_devanagari(word);
    let mut out = String::with_capacity(normalized.len());
    let mut last_pushed: Option<char> = None;
    for c in normalized.chars() {
        let code = c as u32;
        if code == 0x093C
            || code == 0x094D
            || (0x0900..=0x0903).contains(&code)
            || (0x093E..=0x094C).contains(&code)
            || code == 0x094E
            || code == 0x094F
            || (0x0955..=0x0957).contains(&code)
            || code == 0x0962
            || code == 0x0963
            || code == 0x200C
            || code == 0x200D
            || c == '-'
        {
            continue;
        }
        let folded = match c {
            '\u{0936}' | '\u{0937}' => '\u{0938}',
            '\u{0935}' => '\u{092C}',
            '\u{0923}' | '\u{091E}' | '\u{0919}' | '\u{0929}' => '\u{0928}',
            '\u{091F}' => '\u{0924}',
            '\u{0920}' => '\u{0925}',
            '\u{0921}' => '\u{0926}',
            '\u{0922}' => '\u{0927}',
            '\u{0908}' => '\u{0907}',
            '\u{090A}' => '\u{0909}',
            '\u{0910}' => '\u{090F}',
            '\u{0914}' => '\u{0913}',
            '\u{0906}' => '\u{0905}',
            '\u{0933}' | '\u{0934}' => '\u{0932}',
            '\u{0931}' => '\u{0930}',
            other => other,
        };
        let f_code = folded as u32;
        let keep = (0x0904..=0x0939).contains(&f_code)
            || f_code == 0x0950
            || (0x0958..=0x0961).contains(&f_code);
        if !keep {
            continue;
        }
        if last_pushed != Some(folded) {
            out.push(folded);
            last_pushed = Some(folded);
        }
    }
    out
}

// -----------------------------------------------------------------------------
// Weighted edit distance and Levenshtein (mirrors WeightedEditDistance.kt)
// -----------------------------------------------------------------------------

/// Sentinel returned when the weighted edit distance exceeds `max_cost`.
pub const EDIT_DISTANCE_EXCEEDED: f64 = f64::MAX;

/// Sentinel passed as `previous` to insertion/deletion callbacks at index 0.
pub const NO_PREV_CHAR: u16 = 0;

/// Reusable scratch buffers for zero-allocation repeated UTF-16 edit distance calls.
#[derive(Debug, Default)]
pub struct EditDistanceScratch {
    pub buf0: Vec<f64>,
    pub buf1: Vec<f64>,
    pub buf2: Vec<f64>,
    pub a_utf16: Vec<u16>,
    pub b_utf16: Vec<u16>,
}

impl EditDistanceScratch {
    pub fn with_capacity(max_len: usize) -> Self {
        let cap = max_len + 1;
        Self {
            buf0: vec![0.0; cap],
            buf1: vec![0.0; cap],
            buf2: vec![0.0; cap],
            a_utf16: Vec::with_capacity(max_len),
            b_utf16: Vec::with_capacity(max_len),
        }
    }

    pub fn ensure_row_len(&mut self, needed: usize) {
        if self.buf0.len() < needed {
            self.buf0.resize(needed, 0.0);
        }
        if self.buf1.len() < needed {
            self.buf1.resize(needed, 0.0);
        }
        if self.buf2.len() < needed {
            self.buf2.resize(needed, 0.0);
        }
    }
}

/// Reusable scratch buffers for phonetic similarity and weighted edit distance calls.
#[derive(Debug, Default)]
pub struct PhoneticScratch {
    pub lev_prev: Vec<usize>,
    pub lev_cur: Vec<usize>,
    pub wed_buf0: Vec<f64>,
    pub wed_buf1: Vec<f64>,
    pub wed_buf2: Vec<f64>,
}

impl PhoneticScratch {
    pub fn with_capacity(cap: usize) -> Self {
        Self {
            lev_prev: vec![0; cap],
            lev_cur: vec![0; cap],
            wed_buf0: vec![0.0; cap],
            wed_buf1: vec![0.0; cap],
            wed_buf2: vec![0.0; cap],
        }
    }
}

/// Weighted Damerau-Levenshtein distance on UTF-16 slices reusing caller row buffers.
#[allow(clippy::too_many_arguments)]
pub fn distance_utf16_with_bufs<FS, FI, FD>(
    a: &[u16],
    b: &[u16],
    max_cost: f64,
    buf0: &mut [f64],
    buf1: &mut [f64],
    buf2: &mut [f64],
    mut substitution: FS,
    mut insertion: FI,
    mut deletion: FD,
    transposition: f64,
) -> f64
where
    FS: FnMut(u16, u16) -> f64,
    FI: FnMut(u16, u16) -> f64,
    FD: FnMut(u16, u16) -> f64,
{
    let n = a.len();
    let m = b.len();

    let mut prev_prev = buf0;
    let mut prev = buf1;
    let mut cur = buf2;

    prev[0] = 0.0;
    for j in 1..=m {
        let prev_b = if j >= 2 { b[j - 2] } else { NO_PREV_CHAR };
        prev[j] = prev[j - 1] + insertion(b[j - 1], prev_b);
    }

    for i in 1..=n {
        let ca = a[i - 1];
        let prev_a = if i >= 2 { a[i - 2] } else { NO_PREV_CHAR };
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
            let prev_b = if j >= 2 { b[j - 2] } else { NO_PREV_CHAR };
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
            return EDIT_DISTANCE_EXCEEDED;
        }
        let tmp = prev_prev;
        prev_prev = prev;
        prev = cur;
        cur = tmp;
    }

    let d = prev[m];
    if d > max_cost {
        EDIT_DISTANCE_EXCEEDED
    } else {
        d
    }
}

/// Weighted Damerau-Levenshtein distance on UTF-16 slices backed by growable `Vec<f64>` buffers.
#[allow(clippy::too_many_arguments)]
pub fn weighted_edit_distance_utf16<Sub, Ins, Del>(
    a: &[u16],
    b: &[u16],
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
    Sub: FnMut(u16, u16) -> f64,
    Ins: FnMut(u16, u16) -> f64,
    Del: FnMut(u16, u16) -> f64,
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
    distance_utf16_with_bufs(
        a,
        b,
        max_cost,
        &mut buf0[..needed],
        &mut buf1[..needed],
        &mut buf2[..needed],
        substitution,
        insertion,
        deletion,
        transposition,
    )
}

/// Weighted Damerau-Levenshtein on strings using caller scratch buffers.
#[allow(clippy::too_many_arguments)]
pub fn distance_with_scratch<FS, FI, FD>(
    a: &str,
    b: &str,
    max_cost: f64,
    scratch: &mut EditDistanceScratch,
    substitution: FS,
    insertion: FI,
    deletion: FD,
    transposition: f64,
) -> f64
where
    FS: FnMut(u16, u16) -> f64,
    FI: FnMut(u16, u16) -> f64,
    FD: FnMut(u16, u16) -> f64,
{
    scratch.a_utf16.clear();
    scratch.a_utf16.extend(a.encode_utf16());
    scratch.b_utf16.clear();
    scratch.b_utf16.extend(b.encode_utf16());
    let needed = scratch.b_utf16.len() + 1;
    scratch.ensure_row_len(needed);
    distance_utf16_with_bufs(
        &scratch.a_utf16,
        &scratch.b_utf16,
        max_cost,
        &mut scratch.buf0,
        &mut scratch.buf1,
        &mut scratch.buf2,
        substitution,
        insertion,
        deletion,
        transposition,
    )
}

/// Zero-allocation stack-buffered weighted Damerau-Levenshtein for short words (< 64 UTF-16 units).
#[allow(clippy::too_many_arguments)]
pub fn distance<FS, FI, FD>(
    a: &str,
    b: &str,
    max_cost: f64,
    substitution: FS,
    insertion: FI,
    deletion: FD,
    transposition: f64,
) -> f64
where
    FS: FnMut(u16, u16) -> f64,
    FI: FnMut(u16, u16) -> f64,
    FD: FnMut(u16, u16) -> f64,
{
    const STACK_CAP: usize = 64;
    let mut a_stack = [0u16; STACK_CAP];
    let mut b_stack = [0u16; STACK_CAP];
    let mut a_len = 0usize;
    let mut b_len = 0usize;
    let mut fits = true;
    for u in a.encode_utf16() {
        if a_len < STACK_CAP {
            a_stack[a_len] = u;
            a_len += 1;
        } else {
            fits = false;
            break;
        }
    }
    if fits {
        for u in b.encode_utf16() {
            if b_len < STACK_CAP - 1 {
                b_stack[b_len] = u;
                b_len += 1;
            } else {
                fits = false;
                break;
            }
        }
    }
    if fits {
        let mut b0 = [0.0f64; STACK_CAP];
        let mut b1 = [0.0f64; STACK_CAP];
        let mut b2 = [0.0f64; STACK_CAP];
        return distance_utf16_with_bufs(
            &a_stack[..a_len],
            &b_stack[..b_len],
            max_cost,
            &mut b0[..=b_len],
            &mut b1[..=b_len],
            &mut b2[..=b_len],
            substitution,
            insertion,
            deletion,
            transposition,
        );
    }
    let a_u16: Vec<u16> = a.encode_utf16().collect();
    let b_u16: Vec<u16> = b.encode_utf16().collect();
    let needed = b_u16.len() + 1;
    let mut b0 = vec![0.0; needed];
    let mut b1 = vec![0.0; needed];
    let mut b2 = vec![0.0; needed];
    distance_utf16_with_bufs(
        &a_u16,
        &b_u16,
        max_cost,
        &mut b0,
        &mut b1,
        &mut b2,
        substitution,
        insertion,
        deletion,
        transposition,
    )
}

/// Weighted Damerau-Levenshtein over byte slices using caller-provided slice rows.
#[allow(clippy::too_many_arguments)]
pub fn weighted_edit_distance_slices<'a, Sub, Ins, Del>(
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
            return EDIT_DISTANCE_EXCEEDED;
        }
        std::mem::swap(&mut prev_prev, &mut prev);
        std::mem::swap(&mut prev, &mut cur);
    }
    let d = prev[m];
    if d > max_cost {
        EDIT_DISTANCE_EXCEEDED
    } else {
        d
    }
}

/// Weighted Damerau-Levenshtein over byte slices backed by growable `Vec<f64>` scratch buffers.
#[allow(clippy::too_many_arguments)]
pub fn weighted_edit_distance_bytes<Sub, Ins, Del>(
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
        &mut buf0[..needed],
        &mut buf1[..needed],
        &mut buf2[..needed],
        substitution,
        insertion,
        deletion,
        transposition,
    )
}

/// Unweighted Levenshtein distance on UTF-16 code units with a stack-buffered fast path.
pub fn levenshtein_utf16(a: &str, b: &str) -> usize {
    if a.is_empty() {
        return utf16_len(b);
    }
    if b.is_empty() {
        return utf16_len(a);
    }
    const STACK_CAP: usize = 64;
    if a.is_ascii() && b.is_ascii() {
        let ab = a.as_bytes();
        let bb = b.as_bytes();
        let m = bb.len();
        if m < STACK_CAP {
            let mut prev = [0usize; STACK_CAP];
            let mut cur = [0usize; STACK_CAP];
            for (j, slot) in prev.iter_mut().enumerate().take(m + 1) {
                *slot = j;
            }
            for (i, &ca) in ab.iter().enumerate() {
                cur[0] = i + 1;
                for j in 1..=m {
                    let cost = usize::from(ca != bb[j - 1]);
                    let best_del_ins = cur[j - 1].min(prev[j]) + 1;
                    let sub = prev[j - 1] + cost;
                    cur[j] = best_del_ins.min(sub);
                }
                prev[..=m].copy_from_slice(&cur[..=m]);
            }
            return prev[m];
        }
        let mut prev: Vec<usize> = (0..=m).collect();
        let mut cur = vec![0usize; m + 1];
        for (i, &ca) in ab.iter().enumerate() {
            cur[0] = i + 1;
            for j in 1..=m {
                let cost = usize::from(ca != bb[j - 1]);
                let best_del_ins = cur[j - 1].min(prev[j]) + 1;
                let sub = prev[j - 1] + cost;
                cur[j] = best_del_ins.min(sub);
            }
            std::mem::swap(&mut prev, &mut cur);
        }
        return prev[m];
    }
    let a_u16: Vec<u16> = a.encode_utf16().collect();
    let b_u16: Vec<u16> = b.encode_utf16().collect();
    let m = b_u16.len();
    let mut prev: Vec<usize> = (0..=m).collect();
    let mut cur = vec![0usize; m + 1];
    for (i, &ca) in a_u16.iter().enumerate() {
        cur[0] = i + 1;
        for j in 1..=m {
            let cost = usize::from(ca != b_u16[j - 1]);
            let best_del_ins = cur[j - 1].min(prev[j]) + 1;
            let sub = prev[j - 1] + cost;
            cur[j] = best_del_ins.min(sub);
        }
        std::mem::swap(&mut prev, &mut cur);
    }
    prev[m]
}

/// Unweighted Levenshtein distance reusing caller-provided `Vec<usize>` buffers.
pub fn levenshtein_slice<T: PartialEq>(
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

/// Normalized Levenshtein similarity in `[0.0, 1.0]` on UTF-16 code units.
pub fn similarity(a: &str, b: &str) -> f64 {
    if a == b {
        return 1.0;
    }
    let max_len = if a.is_ascii() && b.is_ascii() {
        a.len().max(b.len())
    } else {
        utf16_len(a).max(utf16_len(b))
    };
    if max_len == 0 {
        return 1.0;
    }
    1.0 - (levenshtein_utf16(a, b) as f64) / (max_len as f64)
}

/// Normalized Levenshtein similarity reusing caller-provided scratch rows.
pub fn similarity_with_bufs(
    a: &str,
    b: &str,
    prev_buf: &mut Vec<usize>,
    cur_buf: &mut Vec<usize>,
) -> f64 {
    if a == b {
        return 1.0;
    }
    if a.is_ascii() && b.is_ascii() {
        let ab = a.as_bytes();
        let bb = b.as_bytes();
        let max_len = ab.len().max(bb.len());
        if max_len == 0 {
            return 1.0;
        }
        return 1.0 - (levenshtein_slice(ab, bb, prev_buf, cur_buf) as f64) / (max_len as f64);
    }
    let au: Vec<u16> = a.encode_utf16().collect();
    let bu: Vec<u16> = b.encode_utf16().collect();
    let max_len = au.len().max(bu.len());
    if max_len == 0 {
        return 1.0;
    }
    1.0 - (levenshtein_slice(&au, &bu, prev_buf, cur_buf) as f64) / (max_len as f64)
}

/// Normalized Levenshtein similarity reusing a [`PhoneticScratch`].
pub fn similarity_with_scratch(a: &str, b: &str, scratch: &mut PhoneticScratch) -> f64 {
    similarity_with_bufs(a, b, &mut scratch.lev_prev, &mut scratch.lev_cur)
}

// -----------------------------------------------------------------------------
// NepaliPhonetics (mirrors NepaliPhonetics.kt)
// -----------------------------------------------------------------------------

/// Plain ITRANS-like lowercase romanization (`NepaliPhonetics.romanize`).
pub fn romanize(devanagari: &str) -> String {
    if devanagari.is_empty() {
        return String::new();
    }
    let mut out = String::with_capacity(devanagari.len());
    let mut chars = devanagari.chars().peekable();
    while let Some(c) = chars.next() {
        if is_consonant(c) {
            if c == '\u{091C}' && chars.peek() == Some(&VIRAMA) {
                let mut lookahead = chars.clone();
                lookahead.next();
                if lookahead.next() == Some('\u{091E}') {
                    out.push_str("gy");
                    chars = lookahead;
                } else {
                    out.push_str(consonant_roman(c));
                }
            } else {
                let mut roman = consonant_roman(c);
                if chars.peek() == Some(&NUKTA) {
                    chars.next();
                    if let Some(nr) = nukta_roman(c) {
                        roman = nr;
                    }
                }
                out.push_str(roman);
            }
            match chars.peek().copied() {
                Some(VIRAMA) => {
                    chars.next();
                    while chars.peek().copied().is_some_and(is_joiner) {
                        chars.next();
                    }
                }
                Some(next_c) if is_dependent_vowel(next_c) => {
                    chars.next();
                    out.push_str(matra_roman(next_c));
                }
                _ => out.push('a'),
            }
            continue;
        }
        if c == ANUSVARA || c == CANDRABINDU {
            out.push('n');
        } else if c == VISARGA {
            out.push('h');
        } else if is_dependent_vowel(c) {
            out.push_str(matra_roman(c));
        } else if c == NUKTA || c == VIRAMA || is_joiner(c) {
            // ignored
        } else if is_nepali_digit(c) {
            let offset = (c as u32) - (DIGIT_ZERO as u32);
            out.push((b'0' + (offset as u8)) as char);
        } else if let Some(v) = independent_vowel_roman(c) {
            out.push_str(v);
        } else if is_unicode_letter_bmp(c) {
            out.push(kotlin_lowercase_char(c));
        }
    }
    out
}

/// `xh` in chat spelling maps to `chh` except English `exh*` (`NepaliPhonetics.chatXhAsChh`).
pub fn chat_xh_as_chh(lower_roman: &str) -> String {
    if !lower_roman.contains("xh") || lower_roman.starts_with("exh") {
        lower_roman.to_owned()
    } else {
        lower_roman.replace("xh", "chh")
    }
}

/// Coarse phonetic loose key (`NepaliPhonetics.looseKey`).
pub fn loose_key(latin: &str) -> String {
    fold_loose_key(latin, false)
}

/// Coarse phonetic loose key with optional Sanskrit `x -> ksh` folding.
pub fn loose_key_with_mode(latin: &str, x_as_ksh: bool) -> String {
    fold_loose_key(latin, x_as_ksh)
}

/// All candidate loose keys for `latin` (`NepaliPhonetics.looseKeys`).
pub fn loose_keys(latin: &str) -> Vec<String> {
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
        out.push(chat.clone());
    }
    if !sanskrit.is_empty() && sanskrit != chat {
        out.push(sanskrit);
    }
    out
}

fn fold_loose_key(latin: &str, x_as_ksh: bool) -> String {
    if latin.is_empty() {
        return String::new();
    }
    let bytes = latin.as_bytes();
    let all_lower_ascii = bytes.iter().all(|b| b.is_ascii_lowercase());
    let filtered_owned: Vec<u8>;
    let src: &[u8] = if all_lower_ascii {
        bytes
    } else {
        let mut tmp = Vec::with_capacity(latin.len());
        for ch in latin.chars() {
            let c = kotlin_lowercase_char(ch);
            if c.is_ascii_lowercase() {
                tmp.push(c as u8);
            }
        }
        if tmp.is_empty() {
            return String::new();
        }
        filtered_owned = tmp;
        &filtered_owned
    };

    let n = src.len();
    let mut out: Vec<u8> = Vec::with_capacity(if x_as_ksh { n * 2 } else { n });

    #[inline]
    fn push_dedup(out: &mut Vec<u8>, b: u8) {
        if out.last().copied() != Some(b) {
            out.push(b);
        }
    }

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
    String::from_utf8(out).unwrap_or_default()
}

/// Strips ASCII vowels from `loose_key_str`, falling back to itself if vowel-only.
pub fn skeleton(loose_key_str: &str) -> String {
    let mut out = String::with_capacity(loose_key_str.len());
    for c in loose_key_str.chars() {
        if !matches!(c, 'a' | 'e' | 'i' | 'o' | 'u') {
            out.push(c);
        }
    }
    if out.is_empty() {
        loose_key_str.to_owned()
    } else {
        out
    }
}

/// Collapses doubled vowel-length markers (`aa`->`a`, `ii`->`i`, `uu`->`u`) with zero-alloc fast path.
pub fn single_vowel_roman(romanized: &str) -> Cow<'_, str> {
    if romanized.is_ascii() {
        let bytes = romanized.as_bytes();
        let len = bytes.len();
        let mut has_double = false;
        for i in 0..len.saturating_sub(1) {
            let b = bytes[i];
            if matches!(b, b'a' | b'i' | b'u') && bytes[i + 1] == b {
                has_double = true;
                break;
            }
        }
        if !has_double {
            return Cow::Borrowed(romanized);
        }
        let mut out = Vec::with_capacity(len);
        let mut i = 0;
        while i < len {
            let b = bytes[i];
            if i + 1 < len && bytes[i + 1] == b && matches!(b, b'a' | b'i' | b'u') {
                out.push(b);
                i += 2;
            } else {
                out.push(b);
                i += 1;
            }
        }
        return Cow::Owned(String::from_utf8(out).unwrap_or_default());
    }
    let chars: Vec<char> = romanized.chars().collect();
    let len = chars.len();
    let mut has_double = false;
    for i in 0..len.saturating_sub(1) {
        let c = chars[i];
        if matches!(c, 'a' | 'i' | 'u') && chars[i + 1] == c {
            has_double = true;
            break;
        }
    }
    if !has_double {
        return Cow::Borrowed(romanized);
    }
    let mut out = String::with_capacity(romanized.len());
    let mut i = 0;
    while i < len {
        let c = chars[i];
        if i + 1 < len && chars[i + 1] == c && matches!(c, 'a' | 'i' | 'u') {
            out.push(c);
            i += 2;
        } else {
            out.push(c);
            i += 1;
        }
    }
    Cow::Owned(out)
}

pub fn precompute_fine_key(lower_latin: &str, x_as_ksh: bool) -> String {
    fine_key(lower_latin, false, x_as_ksh)
}

pub fn precompute_fine_key_v_bh(lower_latin: &str) -> Option<String> {
    if lower_latin.chars().any(|c| c == 'v' || c == 'w') {
        Some(fine_key(lower_latin, true, false))
    } else {
        None
    }
}

/// Fine-grained phonetic fidelity in `[0.0, 1.0]` (`NepaliPhonetics.phoneticFidelity`).
#[allow(clippy::too_many_arguments)]
pub fn phonetic_fidelity(
    lower_latin: &str,
    devanagari_word: &str,
    romanized_word: Option<&str>,
    strict_aspiration: bool,
    precomputed_query_no_ksha: Option<&str>,
    precomputed_query_v_bh_no_ksha: Option<&str>,
    precomputed_target_no_ksha: Option<&str>,
    scratch: &mut PhoneticScratch,
) -> f64 {
    let has_ksha = devanagari_word.contains("\u{0915}\u{094D}\u{0937}");
    let owned_rom;
    let rom = match romanized_word {
        Some(r) => r,
        None => {
            owned_rom = romanize(devanagari_word);
            &owned_rom
        }
    };
    let target_owned;
    let target_key: &str = if !has_ksha {
        if let Some(pre) = precomputed_target_no_ksha {
            pre
        } else {
            target_owned = fine_key(rom, false, false);
            &target_owned
        }
    } else {
        target_owned = fine_key(rom, false, true);
        &target_owned
    };
    if target_key.is_empty() {
        return 0.0;
    }

    let query_owned;
    let query_standard: &str = if !has_ksha {
        if let Some(pre) = precomputed_query_no_ksha {
            pre
        } else {
            query_owned = fine_key(lower_latin, false, false);
            &query_owned
        }
    } else {
        query_owned = fine_key(lower_latin, false, true);
        &query_owned
    };
    if query_standard.is_empty() {
        return 0.0;
    }

    let mut best = fine_similarity(query_standard, target_key, strict_aspiration, scratch);
    if lower_latin.chars().any(|c| c == 'v' || c == 'w') && devanagari_word.contains('\u{092D}') {
        let query_v_bh_owned;
        let query_v_bh: &str = if !has_ksha {
            if let Some(pre) = precomputed_query_v_bh_no_ksha {
                pre
            } else {
                query_v_bh_owned = fine_key(lower_latin, true, false);
                &query_v_bh_owned
            }
        } else {
            query_v_bh_owned = fine_key(lower_latin, true, true);
            &query_v_bh_owned
        };
        let v_bh_sim =
            (fine_similarity(query_v_bh, target_key, strict_aspiration, scratch) - 0.03).max(0.0);
        if v_bh_sim > best {
            best = v_bh_sim;
        }
    }
    best
}

pub fn unrequested_aspiration_count(
    lower_latin: &str,
    romanized_word: &str,
    precomputed_query_no_ksha: Option<&str>,
    precomputed_target_no_ksha: Option<&str>,
) -> usize {
    let q_owned;
    let q = match precomputed_query_no_ksha {
        Some(s) => s,
        None => {
            q_owned = fine_key(lower_latin, false, false);
            &q_owned
        }
    };
    let t_owned;
    let t = match precomputed_target_no_ksha {
        Some(s) => s,
        None => {
            t_owned = fine_key(romanized_word, false, false);
            &t_owned
        }
    };
    unrequested_aspiration_count_from_keys(q.as_bytes(), t.as_bytes())
}

fn unrequested_aspiration_count_from_keys(q: &[u8], t: &[u8]) -> usize {
    if q.len() != t.len() || q.is_empty() {
        return 0;
    }
    let mut flips = 0usize;
    for (&a, &b) in q.iter().zip(t.iter()) {
        if a == b {
            continue;
        }
        if is_aspiration_pair(a, b) && b.is_ascii_uppercase() {
            flips += 1;
        } else if !is_aspiration_pair(a, b) {
            return 0;
        }
    }
    flips
}

fn fine_key(latin: &str, v_as_bh: bool, x_as_ksh: bool) -> String {
    let chars: Vec<char> = latin.chars().collect();
    let n = chars.len();
    let mut out: Vec<u8> = Vec::with_capacity(n);

    #[inline]
    fn push_vowel(out: &mut Vec<u8>, v: u8) {
        if out.last().copied() != Some(v) {
            out.push(v);
        }
    }

    let mut i = 0;
    while i < n {
        let c = kotlin_lowercase_char(chars[i]);
        if !c.is_ascii_lowercase() {
            i += 1;
            continue;
        }
        let next = if i + 1 < n {
            kotlin_lowercase_char(chars[i + 1])
        } else {
            '\0'
        };
        let next2 = if i + 2 < n {
            kotlin_lowercase_char(chars[i + 2])
        } else {
            '\0'
        };
        match (c, next, next2) {
            ('k', 's', 'h') => {
                out.push(b'X');
                i += 3;
            }
            ('c', 'h', 'h') => {
                out.push(b'C');
                i += 3;
            }
            ('c', 'h', _) => {
                out.push(b'c');
                i += 2;
            }
            ('k', 'h', _) => {
                out.push(b'K');
                i += 2;
            }
            ('g', 'h', _) => {
                out.push(b'G');
                i += 2;
            }
            ('j', 'h', _) => {
                out.push(b'J');
                i += 2;
            }
            ('t', 'h', _) => {
                out.push(b'T');
                i += 2;
            }
            ('d', 'h', _) => {
                out.push(b'D');
                i += 2;
            }
            ('p', 'h', _) => {
                out.push(b'P');
                i += 2;
            }
            ('b', 'h', _) => {
                out.push(b'B');
                i += 2;
            }
            ('s', 'h', _) => {
                out.push(b'S');
                i += 2;
            }
            ('g', 'y', _) | ('j', 'n', _) => {
                out.push(b'Q');
                i += 2;
            }
            ('e', 'e', _) | ('i', 'i', _) => {
                push_vowel(&mut out, b'i');
                i += 2;
            }
            ('o', 'o', _) | ('u', 'u', _) => {
                push_vowel(&mut out, b'u');
                i += 2;
            }
            ('a', 'a', _) => {
                push_vowel(&mut out, b'a');
                i += 2;
            }
            ('o', 'u', _) => {
                push_vowel(&mut out, b'a');
                push_vowel(&mut out, b'u');
                i += 2;
            }
            ('x', _, _) => {
                out.push(if x_as_ksh { b'X' } else { b'C' });
                i += 1;
            }
            ('f', _, _) => {
                out.push(b'P');
                i += 1;
            }
            ('v' | 'w', _, _) => {
                out.push(if v_as_bh { b'B' } else { b'v' });
                i += 1;
            }
            ('q', _, _) => {
                out.push(b'k');
                i += 1;
            }
            ('z', _, _) => {
                out.push(b'j');
                i += 1;
            }
            ('a' | 'e' | 'i' | 'o' | 'u', _, _) => {
                push_vowel(&mut out, c as u8);
                i += 1;
            }
            _ => {
                out.push(c as u8);
                i += 1;
            }
        }
    }
    if out.len() > 1 && out.last() == Some(&b'a') {
        out.pop();
    }
    String::from_utf8(out).unwrap_or_default()
}

fn fine_similarity(
    a: &str,
    b: &str,
    strict_aspiration: bool,
    scratch: &mut PhoneticScratch,
) -> f64 {
    if a == b {
        return 1.0;
    }
    let ab = a.as_bytes();
    let bb = b.as_bytes();
    let max_len = ab.len().max(bb.len());
    if max_len == 0 {
        return 1.0;
    }
    let d = if strict_aspiration {
        weighted_edit_distance_bytes(
            ab,
            bb,
            max_len as f64,
            &mut scratch.wed_buf0,
            &mut scratch.wed_buf1,
            &mut scratch.wed_buf2,
            fine_sub_cost_strict,
            |c, _| fine_ins_del_cost_strict(c),
            |c, _| fine_ins_del_cost_strict(c),
            0.85,
        )
    } else {
        weighted_edit_distance_bytes(
            ab,
            bb,
            max_len as f64,
            &mut scratch.wed_buf0,
            &mut scratch.wed_buf1,
            &mut scratch.wed_buf2,
            fine_sub_cost,
            |c, _| fine_ins_del_cost(c),
            |c, _| fine_ins_del_cost(c),
            0.85,
        )
    };
    if d == EDIT_DISTANCE_EXCEEDED {
        return 0.0;
    }
    (1.0 - d / (max_len as f64)).clamp(0.0, 1.0)
}

#[inline]
const fn fine_ins_del_cost(c: u8) -> f64 {
    match c {
        b'a' | b'n' | b'y' => 0.35,
        _ => 1.0,
    }
}

#[inline]
const fn fine_ins_del_cost_strict(c: u8) -> f64 {
    match c {
        b'n' | b'y' => 0.35,
        b'a' => 0.55,
        _ => 1.0,
    }
}

#[inline]
const fn fine_sub_cost(x: u8, y: u8) -> f64 {
    if x == y {
        0.0
    } else if matches!((x, y), (b'c', b'C') | (b'C', b'c')) {
        0.25
    } else if matches!(
        (x, y),
        (b's', b'S') | (b'S', b's') | (b'b', b'v') | (b'v', b'b')
    ) {
        0.30
    } else {
        1.0
    }
}

#[inline]
const fn fine_sub_cost_strict(x: u8, y: u8) -> f64 {
    if x == y {
        0.0
    } else if matches!((x, y), (b'c', b'C') | (b'C', b'c')) {
        0.25
    } else if matches!(
        (x, y),
        (b's', b'S') | (b'S', b's') | (b'b', b'v') | (b'v', b'b')
    ) {
        0.30
    } else if is_aspiration_pair(x, y) {
        1.35
    } else {
        1.0
    }
}

#[inline]
const fn is_aspiration_pair(x: u8, y: u8) -> bool {
    matches!(
        (x, y),
        (b'k', b'K')
            | (b'K', b'k')
            | (b'g', b'G')
            | (b'G', b'g')
            | (b't', b'T')
            | (b'T', b't')
            | (b'd', b'D')
            | (b'D', b'd')
            | (b'p', b'P')
            | (b'P', b'p')
            | (b'b', b'B')
            | (b'B', b'b')
            | (b'j', b'J')
            | (b'J', b'j')
    )
}

#[inline]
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

#[inline]
const fn nukta_roman(c: char) -> Option<&'static str> {
    match c {
        '\u{0921}' => Some("r"),
        '\u{0922}' => Some("rh"),
        '\u{092B}' => Some("f"),
        '\u{091C}' => Some("z"),
        _ => None,
    }
}

#[inline]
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

#[inline]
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

// -----------------------------------------------------------------------------
// Scoring math (mirrors NepaliCoreLexicon.kt)
// -----------------------------------------------------------------------------

/// Logarithmic frequency normalization `ln(1 + freq) / ln(1001)`.
#[inline]
pub fn frequency_norm(frequency: u16) -> f64 {
    (1.0 + f64::from(frequency)).ln() / 1001.0_f64.ln()
}

/// Stable softmax over `scores`, matching Kotlin `softmax`.
pub fn softmax(scores: &[f64]) -> Vec<f64> {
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

// -----------------------------------------------------------------------------
// Insertion-ordered string map (mirrors Kotlin LinkedHashMap semantics)
// -----------------------------------------------------------------------------

/// Compact insertion-ordered `String -> V` map preserving exact Kotlin `LinkedHashMap`
/// iteration and FIFO/LRU eviction semantics with O(1) lookups.
#[derive(Debug, Clone)]
pub struct OrderedMap<V> {
    entries: Vec<(String, V)>,
    index: HashMap<String, usize>,
}

impl<V> Default for OrderedMap<V> {
    fn default() -> Self {
        Self::new()
    }
}

impl<V> OrderedMap<V> {
    pub fn new() -> Self {
        Self {
            entries: Vec::new(),
            index: HashMap::new(),
        }
    }

    pub fn with_capacity(cap: usize) -> Self {
        Self {
            entries: Vec::with_capacity(cap),
            index: HashMap::with_capacity(cap),
        }
    }

    #[inline]
    pub fn len(&self) -> usize {
        self.entries.len()
    }

    #[inline]
    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    #[inline]
    pub fn contains_key(&self, key: &str) -> bool {
        self.index.contains_key(key)
    }

    #[inline]
    pub fn get(&self, key: &str) -> Option<&V> {
        self.index.get(key).map(|&idx| &self.entries[idx].1)
    }

    /// Inserts or replaces in place (keeping existing insertion position, matching `LinkedHashMap`).
    pub fn insert(&mut self, key: String, value: V) -> Option<V> {
        if let Some(&idx) = self.index.get(&key) {
            Some(std::mem::replace(&mut self.entries[idx].1, value))
        } else {
            let idx = self.entries.len();
            self.index.insert(key.clone(), idx);
            self.entries.push((key, value));
            None
        }
    }

    /// Inserts or moves `key` to the back (LRU update).
    pub fn insert_move_to_back(&mut self, key: String, value: V) {
        if self.index.contains_key(&key) {
            self.remove(&key);
        }
        let idx = self.entries.len();
        self.index.insert(key.clone(), idx);
        self.entries.push((key, value));
    }

    /// Removes `key`, preserving the relative order of all remaining entries.
    pub fn remove(&mut self, key: &str) -> Option<V> {
        let idx = self.index.remove(key)?;
        let (_, val) = self.entries.remove(idx);
        for (i, (k, _)) in self.entries.iter().enumerate().skip(idx) {
            if let Some(slot) = self.index.get_mut(k) {
                *slot = i;
            }
        }
        Some(val)
    }

    /// Evicts oldest entries from the front until `self.len() <= cap`.
    pub fn truncate_front_to(&mut self, cap: usize) {
        if self.entries.len() <= cap {
            return;
        }
        let drop_count = self.entries.len() - cap;
        for (k, _) in self.entries.drain(0..drop_count) {
            self.index.remove(&k);
        }
        for (i, (k, _)) in self.entries.iter().enumerate() {
            if let Some(slot) = self.index.get_mut(k) {
                *slot = i;
            }
        }
    }

    pub fn iter(&self) -> impl Iterator<Item = (&str, &V)> {
        self.entries.iter().map(|(k, v)| (k.as_str(), v))
    }

    pub fn keys(&self) -> impl Iterator<Item = &str> {
        self.entries.iter().map(|(k, _)| k.as_str())
    }

    pub fn values(&self) -> impl Iterator<Item = &V> {
        self.entries.iter().map(|(_, v)| v)
    }

    pub fn same_keys(&self, other: &Self) -> bool {
        if self.len() != other.len() {
            return false;
        }
        self.index.keys().all(|k| other.index.contains_key(k))
    }
}
