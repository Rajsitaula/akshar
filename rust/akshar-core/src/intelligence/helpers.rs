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

//! Internal helpers shared across the `intelligence` subsystem:
//! - Devanagari script constants, classifiers, canonicalizer, and text normalizer
//! - Kotlin-compatible UTF-16 string ordering, trimming, and line splitting
//! - Nepali phonetic romanization, loose keys, skeletons, and edit similarity
//! - Insertion-ordered string map (`OrderedMap`) matching Kotlin `LinkedHashMap` iteration order

use std::borrow::Cow;
use std::cmp::Ordering;
use std::collections::HashMap;

use crate::intelligence::edit_distance::{distance, EXCEEDED};

// -----------------------------------------------------------------------------
// Devanagari script constants & classifiers (mirrors DevanagariScript.kt)
// -----------------------------------------------------------------------------

pub const BLOCK_START: char = '\u{0900}';
pub const BLOCK_END: char = '\u{097F}';
pub const EXTENDED_BLOCK_START: char = '\u{A8E0}';
pub const EXTENDED_BLOCK_END: char = '\u{A8FF}';

pub const CANDRABINDU: char = '\u{0901}';
pub const ANUSVARA: char = '\u{0902}';
pub const NUKTA: char = '\u{093C}';
pub const AVAGRAHA: char = '\u{093D}';
pub const VOWEL_SIGN_I: char = '\u{093F}';
pub const VOWEL_SIGN_E: char = '\u{0947}';
pub const VOWEL_SIGN_AU: char = '\u{094C}';
pub const VIRAMA: char = '\u{094D}';
pub const OM: char = '\u{0950}';
pub const DIGIT_ZERO: char = '\u{0966}';
pub const DIGIT_NINE: char = '\u{096F}';

pub const LETTER_RA: char = '\u{0930}';
pub const LETTER_RRA: char = '\u{0931}';

pub const ZWJ: char = '\u{200D}';
pub const ZWNJ: char = '\u{200C}';

pub const EYELASH_RA: &str = "\u{0930}\u{094D}\u{200D}";
pub const EYELASH_RA_ALTERNATE: &str = "\u{0931}\u{094D}";

#[inline]
pub const fn is_devanagari(c: char) -> bool {
    (c >= BLOCK_START && c <= BLOCK_END) || (c >= EXTENDED_BLOCK_START && c <= EXTENDED_BLOCK_END)
}

#[inline]
pub const fn is_consonant(c: char) -> bool {
    (c >= '\u{0915}' && c <= '\u{0939}')
        || (c >= '\u{0958}' && c <= '\u{095F}')
        || (c >= '\u{0979}' && c <= '\u{097F}')
}

#[inline]
pub const fn is_independent_vowel(c: char) -> bool {
    (c >= '\u{0904}' && c <= '\u{0914}')
        || c == '\u{0960}'
        || c == '\u{0961}'
        || (c >= '\u{0972}' && c <= '\u{0977}')
}

#[inline]
pub const fn is_dependent_vowel(c: char) -> bool {
    c == '\u{093A}'
        || c == '\u{093B}'
        || (c >= '\u{093E}' && c <= '\u{094C}')
        || c == '\u{094E}'
        || c == '\u{094F}'
        || (c >= '\u{0955}' && c <= '\u{0957}')
        || c == '\u{0962}'
        || c == '\u{0963}'
}

#[inline]
pub const fn is_vowel_modifier(c: char) -> bool {
    c >= '\u{0900}' && c <= '\u{0903}'
}

#[inline]
pub const fn is_vedic_mark(c: char) -> bool {
    (c >= '\u{0951}' && c <= '\u{0954}') || (c >= '\u{A8E0}' && c <= '\u{A8F1}')
}

#[inline]
pub const fn is_combining_mark(c: char) -> bool {
    is_vowel_modifier(c) || c == NUKTA || is_dependent_vowel(c) || c == VIRAMA || is_vedic_mark(c)
}

#[inline]
pub const fn is_nepali_digit(c: char) -> bool {
    c >= DIGIT_ZERO && c <= DIGIT_NINE
}

#[inline]
pub const fn is_joiner(c: char) -> bool {
    c == ZWJ || c == ZWNJ
}

#[inline]
pub fn contains_devanagari(text: &str) -> bool {
    text.chars().any(is_devanagari)
}

#[inline]
pub const fn devanagari_block_mark_rank(c: char) -> i32 {
    if c >= '\u{0904}' && c <= '\u{0939}' {
        -1
    } else if c >= '\u{093E}' && c <= '\u{094F}' {
        1
    } else if c == NUKTA {
        0
    } else if c <= '\u{0903}' {
        2
    } else if c >= '\u{0951}' && c <= '\u{0954}' {
        3
    } else if (c >= '\u{0955}' && c <= '\u{0957}')
        || c == '\u{093A}'
        || c == '\u{093B}'
        || c == '\u{0962}'
        || c == '\u{0963}'
    {
        1
    } else {
        -1
    }
}

#[inline]
pub const fn is_composable_nukta_base(c: char) -> bool {
    c == '\u{0928}' || c == '\u{0930}' || c == '\u{0933}'
}

/// Allocation-free check matching `DevanagariUnicodeComposer.isAlreadyCanonical`.
pub fn is_already_canonical(text: &str) -> bool {
    let mut prev_rank: i32 = -1;
    let mut prev_char: Option<char> = None;
    for c in text.chars() {
        if c < '\u{0900}' {
            prev_rank = -1;
            prev_char = Some(c);
            continue;
        }
        if c <= '\u{097F}' {
            if ('\u{0958}'..='\u{095F}').contains(&c) {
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
        } else if ('\u{A8E0}'..='\u{A8F1}').contains(&c) {
            prev_rank = 3;
        } else {
            prev_rank = -1;
        }
        prev_char = Some(c);
    }
    true
}

fn mark_rank(c: char) -> i32 {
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

fn sort_mark_run(chars: &mut [char], from: usize, to: usize) {
    for i in (from + 1)..to {
        let c = chars[i];
        let rank = mark_rank(c);
        let mut j = i;
        while j > from && mark_rank(chars[j - 1]) > rank {
            chars[j] = chars[j - 1];
            j -= 1;
        }
        chars[j] = c;
    }
}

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

const fn nukta_composition(c: char) -> Option<char> {
    match c {
        '\u{0928}' => Some('\u{0929}'),
        '\u{0930}' => Some('\u{0931}'),
        '\u{0933}' => Some('\u{0934}'),
        _ => None,
    }
}

/// Canonicalizes Devanagari combining marks and nukta forms (`DevanagariUnicodeComposer.normalizeDevanagari`).
pub fn normalize_devanagari<'a>(text: &'a str) -> Cow<'a, str> {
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
                sort_mark_run(&mut chars, i, j);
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

/// Rewrites alternate eyelash-ra (`ऱ्`) to preferred Nepali (`र्‍`).
pub fn to_preferred_eyelash_ra<'a>(text: &'a str) -> Cow<'a, str> {
    if !text.contains(LETTER_RRA) {
        return Cow::Borrowed(text);
    }
    Cow::Owned(text.replace(EYELASH_RA_ALTERNATE, EYELASH_RA))
}

/// Repairs ill-formed Devanagari code-point sequences (`DevanagariTextNormalizer.normalizeWord`).
pub fn normalize_word_text(word: &str) -> String {
    normalize_word_text_impl(word, false)
}

fn normalize_word_text_impl(word: &str, keep_matra_before_virama: bool) -> String {
    if word.is_empty() || !contains_devanagari(word) {
        return word.to_owned();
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
                && !keep_matra_before_virama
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
    let raw_out: String = out.into_iter().collect();
    normalize_devanagari(&raw_out).into_owned()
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

fn consonant_follows(src: &[char], from: usize) -> bool {
    let mut i = from;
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

const fn is_nasal_sign(c: char) -> bool {
    c == CANDRABINDU || c == ANUSVARA
}

const fn fuse_matras(first: char, second: char) -> Option<char> {
    if first == second {
        return Some(first);
    }
    match (first, second) {
        ('ा', 'े') | ('े', 'ा') => Some('ो'),
        ('ा', 'ै') | ('ै', 'ा') => Some('ौ'),
        _ => None,
    }
}

const fn fuse_vowel_and_matra(vowel: char, matra: char) -> Option<char> {
    match (vowel, matra) {
        ('अ', 'ा') => Some('आ'),
        ('अ', 'ो') | ('आ', 'े') => Some('ओ'),
        ('अ', 'ौ') | ('आ', 'ै') => Some('औ'),
        ('ए', 'े') => Some('ऐ'),
        _ => None,
    }
}

const fn independent_vowel_of_matra(matra: char) -> Option<char> {
    match matra {
        'ा' => Some('आ'),
        'ि' => Some('इ'),
        'ी' => Some('ई'),
        'ु' => Some('उ'),
        'ू' => Some('ऊ'),
        'ृ' => Some('ऋ'),
        'े' => Some('ए'),
        'ै' => Some('ऐ'),
        'ो' => Some('ओ'),
        'ौ' => Some('औ'),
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
            _ => c,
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

/// Collapses doubled vowel-length markers (`aa->a`, `ii->i`, `uu->u`) (`NepaliPhonetics.singleVowelRoman`).
pub fn single_vowel_roman<'a>(romanized: &'a str) -> Cow<'a, str> {
    let bytes = romanized.as_bytes();
    let len = bytes.len();
    let mut has_double = false;
    let mut i = 0;
    while i + 1 < len {
        let c = bytes[i];
        if (c == b'a' || c == b'i' || c == b'u') && bytes[i + 1] == c {
            has_double = true;
            break;
        }
        i += 1;
    }
    if !has_double {
        return Cow::Borrowed(romanized);
    }
    let mut out = String::with_capacity(len);
    let chars: Vec<char> = romanized.chars().collect();
    let mut k = 0;
    while k < chars.len() {
        let c = chars[k];
        if k + 1 < chars.len() && chars[k + 1] == c && matches!(c, 'a' | 'i' | 'u') {
            out.push(c);
            k += 2;
        } else {
            out.push(c);
            k += 1;
        }
    }
    Cow::Owned(out)
}

/// Exact Kotlin `frequencyNorm`: `ln(1.0 + frequency.coerceAtLeast(0)) / ln(1001.0)`.
#[inline]
pub fn frequency_norm(frequency: u16) -> f64 {
    (1.0 + f64::from(frequency)).ln() / 1001.0_f64.ln()
}

/// Exact Kotlin `softmax`.
pub fn softmax(scores: &[f64]) -> Vec<f64> {
    let n = scores.len();
    if n == 0 {
        return Vec::new();
    }
    let mut max = scores[0];
    for &v in &scores[1..] {
        if v > max {
            max = v;
        }
    }
    let mut exps = Vec::with_capacity(n);
    let mut sum = 0.0f64;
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

/// Standard IEEE CRC-32 matching `lm/NgramTable.kt` `Crc32.of`.
pub fn crc32(data: &[u8]) -> u32 {
    let mut crc = 0xFFFF_FFFFu32;
    for &b in data {
        crc ^= u32::from(b);
        for _ in 0..8 {
            if (crc & 1) != 0 {
                crc = (crc >> 1) ^ 0xEDB8_8320;
            } else {
                crc >>= 1;
            }
        }
    }
    !crc
}

/// Exact JVM `String.hashCode()` over UTF-16 code units (for `RecognitionCache` slot parity).
pub fn java_string_hash_code(s: &str) -> i32 {
    let mut h: i32 = 0;
    for u in s.encode_utf16() {
        h = h.wrapping_mul(31).wrapping_add(i32::from(u));
    }
    h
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

// -----------------------------------------------------------------------------
// Kotlin-compatible UTF-16 & whitespace helpers
// -----------------------------------------------------------------------------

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

#[inline]
pub fn utf16_len(s: &str) -> usize {
    if s.is_ascii() {
        return s.len();
    }
    s.encode_utf16().count()
}

/// Exact Kotlin/JVM `String.compareTo` ordering (UTF-16 code units).
///
/// Fast-paths when both strings contain no code points >= `U+E000` (all ASCII, Latin, Devanagari
/// U+0900..U+097F, Devanagari Extended U+A8E0..U+A8FF, ZWJ/ZWNJ are below U+D800, where UTF-8
/// byte order is identical to UTF-16 order).
pub fn cmp_utf16(a: &str, b: &str) -> Ordering {
    let mut a_it = a.encode_utf16();
    let mut b_it = b.encode_utf16();
    loop {
        match (a_it.next(), b_it.next()) {
            (Some(ca), Some(cb)) => {
                if ca != cb {
                    return ca.cmp(&cb);
                }
            }
            (None, Some(_)) => return Ordering::Less,
            (Some(_), None) => return Ordering::Greater,
            (None, None) => return Ordering::Equal,
        }
    }
}

/// Lower bound in a UTF-16-sorted slice of strings (`lowerBound` in `NepaliCoreLexicon.kt`).
pub fn lower_bound_utf16(slice: &[String], key: &str) -> usize {
    let mut lo = 0usize;
    let mut hi = slice.len();
    while lo < hi {
        let mid = lo + ((hi - lo) >> 1);
        if cmp_utf16(&slice[mid], key) == Ordering::Less {
            lo = mid + 1;
        } else {
            hi = mid;
        }
    }
    lo
}

/// Exact Kotlin `String.lineSequence()` iterator (splits on `\r\n`, `\n`, or `\r`).
pub struct KotlinLines<'a> {
    bytes: &'a [u8],
    pos: usize,
    done: bool,
}

impl<'a> KotlinLines<'a> {
    pub fn new(s: &'a str) -> Self {
        Self {
            bytes: s.as_bytes(),
            pos: 0,
            done: false,
        }
    }
}

impl<'a> Iterator for KotlinLines<'a> {
    type Item = &'a str;

    fn next(&mut self) -> Option<&'a str> {
        if self.done {
            return None;
        }
        let start = self.pos;
        let len = self.bytes.len();
        while self.pos < len {
            let b = self.bytes[self.pos];
            if b == b'\n' {
                let line = std::str::from_utf8(&self.bytes[start..self.pos]).unwrap_or("");
                self.pos += 1;
                return Some(line);
            } else if b == b'\r' {
                let line = std::str::from_utf8(&self.bytes[start..self.pos]).unwrap_or("");
                self.pos += 1;
                if self.pos < len && self.bytes[self.pos] == b'\n' {
                    self.pos += 1;
                }
                return Some(line);
            }
            self.pos += 1;
        }
        self.done = true;
        let line = std::str::from_utf8(&self.bytes[start..len]).unwrap_or("");
        Some(line)
    }
}

/// Lowercases a single `char` matching JVM `Char.lowercaseChar()`.
#[inline]
pub fn kotlin_lowercase_char(c: char) -> char {
    if c.is_ascii_uppercase() {
        (c as u8 + 32) as char
    } else if c.is_ascii() {
        c
    } else {
        c.to_lowercase().next().unwrap_or(c)
    }
}

/// Kotlin JVM `String.lowercase()` (using `Locale.ROOT`).
pub fn kotlin_lowercase(s: &str) -> String {
    if s.is_ascii() {
        return s.to_ascii_lowercase();
    }
    s.to_lowercase()
}

// -----------------------------------------------------------------------------
// NepaliPhonetics helpers (mirrors NepaliPhonetics.kt)
// -----------------------------------------------------------------------------

pub fn romanize_devanagari(devanagari: &str) -> String {
    let chars: Vec<char> = devanagari.chars().collect();
    let n = chars.len();
    let mut sb = String::with_capacity(devanagari.len());
    let mut i = 0;
    while i < n {
        let c = chars[i];
        if is_consonant(c) {
            if c == '\u{091C}' && i + 2 < n && chars[i + 1] == VIRAMA && chars[i + 2] == '\u{091E}'
            {
                sb.push_str("gy");
                i += 3;
            } else {
                let mut roman = consonant_roman(c);
                i += 1;
                if i < n && chars[i] == NUKTA {
                    if let Some(nr) = nukta_roman(c) {
                        roman = nr;
                    }
                    i += 1;
                }
                sb.push_str(roman);
            }
            if i < n && chars[i] == VIRAMA {
                i += 1;
                while i < n && is_joiner(chars[i]) {
                    i += 1;
                }
            } else if i < n && is_dependent_vowel(chars[i]) {
                sb.push_str(matra_roman(chars[i]));
                i += 1;
            } else {
                sb.push('a');
            }
            continue;
        }
        if c == '\u{0902}' || c == '\u{0901}' {
            sb.push('n');
        } else if c == '\u{0903}' {
            sb.push('h');
        } else if is_dependent_vowel(c) {
            sb.push_str(matra_roman(c));
        } else if c == NUKTA || c == VIRAMA || is_joiner(c) {
            // skipped
        } else if is_nepali_digit(c) {
            let d = (c as u32 - DIGIT_ZERO as u32) as u8;
            sb.push((b'0' + d) as char);
        } else if let Some(v) = independent_vowel_roman(c) {
            sb.push_str(v);
        } else if c.is_alphabetic() {
            sb.push(kotlin_lowercase_char(c));
        }
        i += 1;
    }
    sb
}

pub fn loose_key(latin: &str) -> String {
    fold_loose_key(latin, false)
}

pub fn loose_key_mode(latin: &str, x_as_ksh: bool) -> String {
    fold_loose_key(latin, x_as_ksh)
}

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
    let all_lower_ascii = latin.bytes().all(|b| b.is_ascii_lowercase());
    let filtered_buf: Vec<u8>;
    let src: &[u8] = if all_lower_ascii {
        latin.as_bytes()
    } else {
        let mut buf = Vec::with_capacity(latin.len());
        for ch in latin.chars() {
            let c = if ch.is_ascii_uppercase() {
                (ch as u8 + 32) as char
            } else {
                kotlin_lowercase_char(ch)
            };
            if c.is_ascii_lowercase() {
                buf.push(c as u8);
            }
        }
        if buf.is_empty() {
            return String::new();
        }
        filtered_buf = buf;
        &filtered_buf
    };

    let n = src.len();
    let mut out: Vec<u8> = Vec::with_capacity(if x_as_ksh { n * 2 } else { n });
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
    if out.len() > 1 && out[out.len() - 1] == b'a' {
        out.pop();
    }
    // `out` contains only ASCII lowercase letters.
    String::from_utf8(out).unwrap_or_default()
}

#[inline]
fn push_dedup(out: &mut Vec<u8>, b: u8) {
    if out.last().copied() != Some(b) {
        out.push(b);
    }
}

pub fn skeleton(loose: &str) -> String {
    let mut sb = String::with_capacity(loose.len());
    for c in loose.chars() {
        if !matches!(c, 'a' | 'e' | 'i' | 'o' | 'u') {
            sb.push(c);
        }
    }
    if sb.is_empty() {
        loose.to_owned()
    } else {
        sb
    }
}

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

pub fn phonetic_fidelity(
    lower_latin: &str,
    devanagari_word: &str,
    romanized_word: Option<&str>,
    strict_aspiration: bool,
) -> f64 {
    let owned_roman;
    let roman = match romanized_word {
        Some(r) => r,
        None => {
            owned_roman = romanize_devanagari(devanagari_word);
            &owned_roman
        }
    };
    let has_ksha = devanagari_word.contains("\u{0915}\u{094D}\u{0937}");
    let target_key = fine_key(roman, false, has_ksha);
    if target_key.is_empty() {
        return 0.0;
    }
    let query_standard = fine_key(lower_latin, false, has_ksha);
    if query_standard.is_empty() {
        return 0.0;
    }
    let mut best = fine_similarity(&query_standard, &target_key, strict_aspiration);
    if lower_latin.chars().any(|c| c == 'v' || c == 'w') && devanagari_word.contains('\u{092D}') {
        let query_v_bh = fine_key(lower_latin, true, has_ksha);
        let v_bh_sim =
            (fine_similarity(&query_v_bh, &target_key, strict_aspiration) - 0.03).max(0.0);
        if v_bh_sim > best {
            best = v_bh_sim;
        }
    }
    best
}

fn fine_key(latin: &str, v_as_bh: bool, x_as_ksh: bool) -> String {
    let chars: Vec<char> = latin.chars().collect();
    let n = chars.len();
    let mut sb = String::with_capacity(n);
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
                sb.push('X');
                i += 3;
            }
            ('c', 'h', 'h') => {
                sb.push('C');
                i += 3;
            }
            ('c', 'h', _) => {
                sb.push('c');
                i += 2;
            }
            ('k', 'h', _) => {
                sb.push('K');
                i += 2;
            }
            ('g', 'h', _) => {
                sb.push('G');
                i += 2;
            }
            ('j', 'h', _) => {
                sb.push('J');
                i += 2;
            }
            ('t', 'h', _) => {
                sb.push('T');
                i += 2;
            }
            ('d', 'h', _) => {
                sb.push('D');
                i += 2;
            }
            ('p', 'h', _) => {
                sb.push('P');
                i += 2;
            }
            ('b', 'h', _) => {
                sb.push('B');
                i += 2;
            }
            ('s', 'h', _) => {
                sb.push('S');
                i += 2;
            }
            ('g', 'y', _) | ('j', 'n', _) => {
                sb.push('Q');
                i += 2;
            }
            ('e', 'e', _) | ('i', 'i', _) => {
                append_vowel(&mut sb, 'i');
                i += 2;
            }
            ('o', 'o', _) | ('u', 'u', _) => {
                append_vowel(&mut sb, 'u');
                i += 2;
            }
            ('a', 'a', _) => {
                append_vowel(&mut sb, 'a');
                i += 2;
            }
            ('o', 'u', _) => {
                append_vowel(&mut sb, 'a');
                append_vowel(&mut sb, 'u');
                i += 2;
            }
            ('x', _, _) => {
                sb.push(if x_as_ksh { 'X' } else { 'C' });
                i += 1;
            }
            ('f', _, _) => {
                sb.push('P');
                i += 1;
            }
            ('v' | 'w', _, _) => {
                sb.push(if v_as_bh { 'B' } else { 'v' });
                i += 1;
            }
            ('q', _, _) => {
                sb.push('k');
                i += 1;
            }
            ('z', _, _) => {
                sb.push('j');
                i += 1;
            }
            ('a' | 'e' | 'i' | 'o' | 'u', _, _) => {
                append_vowel(&mut sb, c);
                i += 1;
            }
            _ => {
                sb.push(c);
                i += 1;
            }
        }
    }
    if sb.len() > 1 && sb.ends_with('a') {
        sb.pop();
    }
    sb
}

fn append_vowel(sb: &mut String, v: char) {
    if !sb.ends_with(v) {
        sb.push(v);
    }
}

fn fine_similarity(a: &str, b: &str, strict_aspiration: bool) -> f64 {
    if a == b {
        return 1.0;
    }
    let max_len = a.len().max(b.len());
    if max_len == 0 {
        return 1.0;
    }
    let d = if strict_aspiration {
        distance(
            a,
            b,
            max_len as f64,
            fine_sub_cost_strict,
            |c, _| fine_ins_del_cost_strict(c),
            |c, _| fine_ins_del_cost_strict(c),
            0.85,
        )
    } else {
        distance(
            a,
            b,
            max_len as f64,
            fine_sub_cost,
            |c, _| fine_ins_del_cost(c),
            |c, _| fine_ins_del_cost(c),
            0.85,
        )
    };
    if d == EXCEEDED {
        0.0
    } else {
        (1.0 - d / (max_len as f64)).clamp(0.0, 1.0)
    }
}

const fn fine_ins_del_cost(c: u16) -> f64 {
    match c as u8 {
        b'a' | b'n' | b'y' => 0.35,
        _ => 1.0,
    }
}

const fn fine_ins_del_cost_strict(c: u16) -> f64 {
    match c as u8 {
        b'n' | b'y' => 0.35,
        b'a' => 0.55,
        _ => 1.0,
    }
}

const fn fine_sub_cost(x: u16, y: u16) -> f64 {
    if x == y {
        0.0
    } else if matches!((x as u8, y as u8), (b'c', b'C') | (b'C', b'c')) {
        0.25
    } else if matches!(
        (x as u8, y as u8),
        (b's', b'S') | (b'S', b's') | (b'b', b'v') | (b'v', b'b')
    ) {
        0.30
    } else {
        1.0
    }
}

const fn is_aspiration_pair(x: u16, y: u16) -> bool {
    matches!(
        (x as u8, y as u8),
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

const fn fine_sub_cost_strict(x: u16, y: u16) -> f64 {
    if x == y {
        0.0
    } else if matches!((x as u8, y as u8), (b'c', b'C') | (b'C', b'c')) {
        0.25
    } else if matches!(
        (x as u8, y as u8),
        (b's', b'S') | (b'S', b's') | (b'b', b'v') | (b'v', b'b')
    ) {
        0.30
    } else if is_aspiration_pair(x, y) {
        1.35
    } else {
        1.0
    }
}

const fn consonant_roman(c: char) -> &'static str {
    match c {
        '\u{0915}' => "k",
        '\u{0916}' => "kh",
        '\u{0917}' => "g",
        '\u{0918}' => "gh",
        '\u{0919}' => "ng",
        '\u{091A}' => "ch",
        '\u{091B}' => "chh",
        '\u{091C}' => "j",
        '\u{091D}' => "jh",
        '\u{091E}' => "n",
        '\u{091F}' => "t",
        '\u{0920}' => "th",
        '\u{0921}' => "d",
        '\u{0922}' => "dh",
        '\u{0923}' => "n",
        '\u{0924}' => "t",
        '\u{0925}' => "th",
        '\u{0926}' => "d",
        '\u{0927}' => "dh",
        '\u{0928}' | '\u{0929}' => "n",
        '\u{092A}' => "p",
        '\u{092B}' => "ph",
        '\u{092C}' => "b",
        '\u{092D}' => "bh",
        '\u{092E}' => "m",
        '\u{092F}' => "y",
        '\u{0930}' | '\u{0931}' => "r",
        '\u{0932}' | '\u{0933}' | '\u{0934}' => "l",
        '\u{0935}' => "w",
        '\u{0936}' | '\u{0937}' => "sh",
        '\u{0938}' => "s",
        '\u{0939}' => "h",
        '\u{0958}' => "k",
        '\u{0959}' => "kh",
        '\u{095A}' => "g",
        '\u{095B}' => "z",
        '\u{095C}' => "r",
        '\u{095D}' => "rh",
        '\u{095E}' => "f",
        '\u{095F}' => "y",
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
