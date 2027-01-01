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
//! Mirrors `DevanagariScript.kt`, `DevanagariTextNormalizer.kt`, and the normalization methods of
//! `DevanagariUnicodeComposer.kt`.

use std::borrow::Cow;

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

/// ZERO WIDTH JOINER: requests a half form / eyelash-ra after a virama.
pub const ZWJ: char = '\u{200D}';
/// ZERO WIDTH NON-JOINER: forces a visible halanta after a virama.
pub const ZWNJ: char = '\u{200C}';

/// Reph (`र्`) as typed in logical order before the consonant it sits on.
pub const REPH: &str = "\u{0930}\u{094D}";
/// Rakar (`्र`) as typed after the consonant it attaches to.
pub const RAKAR: &str = "\u{094D}\u{0930}";
/// Preferred Nepali eyelash-ra: RA + VIRAMA + ZWJ.
pub const EYELASH_RA: &str = "\u{0930}\u{094D}\u{200D}";
/// Alternate eyelash-ra encoding: RRA + VIRAMA.
pub const EYELASH_RA_ALTERNATE: &str = "\u{0931}\u{094D}";

#[inline]
pub const fn is_devanagari(c: char) -> bool {
    matches!(c, BLOCK_START..=BLOCK_END | EXTENDED_BLOCK_START..=EXTENDED_BLOCK_END)
}

/// Consonant letters including precomposed nukta forms and Sindhi/Kashmiri additions.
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

/// Dependent vowel signs (matras), excluding the virama.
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

/// Candrabindu, anusvara, visarga (and the inverted candrabindu U+0900).
#[inline]
pub const fn is_vowel_modifier(c: char) -> bool {
    matches!(c, '\u{0900}'..='\u{0903}')
}

/// Vedic tone marks and stress signs that may trail a syllable.
#[inline]
pub const fn is_vedic_mark(c: char) -> bool {
    matches!(c, '\u{0951}'..='\u{0954}' | '\u{A8E0}'..='\u{A8F1}')
}

/// Any combining (non-spacing or spacing) mark that attaches to a preceding base character.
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
    if !text.contains(LETTER_RRA) {
        return Cow::Borrowed(text);
    }
    if !text.contains(EYELASH_RA_ALTERNATE) {
        return Cow::Borrowed(text);
    }
    Cow::Owned(text.replace(EYELASH_RA_ALTERNATE, EYELASH_RA))
}

/// Single-pass allocation-free check for whether [`normalize_devanagari`] would return `text`
/// unchanged.
pub fn is_already_canonical(text: &str) -> bool {
    let mut prev_rank: i8 = -1;
    let mut prev_char: Option<char> = None;
    for c in text.chars() {
        if c < '\u{0900}' {
            prev_rank = -1;
            prev_char = Some(c);
            continue;
        }
        if c <= '\u{097F}' {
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
                if rank == 0 && prev_rank < 0 {
                    if let Some(prev) = prev_char {
                        if is_composable_nukta_base(prev) {
                            return false;
                        }
                    }
                }
                prev_rank = rank;
            }
        } else if matches!(c, '\u{A8E0}'..='\u{A8F1}') {
            prev_rank = 3;
        } else {
            prev_rank = -1;
        }
        prev_char = Some(c);
    }
    true
}

/// Canonicalizes Devanagari combining marks and nukta composition exclusions with a zero-alloc
/// fast path when already canonical.
pub fn normalize_devanagari(text: &str) -> Cow<'_, str> {
    if is_already_canonical(text) {
        return Cow::Borrowed(text);
    }
    Cow::Owned(normalize_devanagari_slow(text))
}

fn normalize_devanagari_slow(text: &str) -> String {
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
    out
}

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

/// Stable insertion sort of a combining-mark run by `mark_rank`.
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

// -----------------------------------------------------------------------------
// DevanagariTextNormalizer (mirrors DevanagariTextNormalizer.kt)
// -----------------------------------------------------------------------------

/// Repairs ill-formed Devanagari code-point sequences in one whitespace-free token.
pub fn normalize_word(word: &str) -> String {
    normalize_word_impl(word, false)
}

/// Like [`normalize_word`], but resolves `matra + virama` by keeping the matra and dropping the
/// virama (`गरि्यो` -> `गरियो` instead of `गर्यो`).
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

/// Normalizes every token of `text`, normalizes Unicode spaces to ASCII space, collapses runs of
/// spaces, trims both ends, and preserves `\n`.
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
            if let Some(v) = independent_vowel(c) {
                out.push(v);
            }
        }
        Some(l) if !is_devanagari(l) && l != ZWJ && l != ZWNJ => {
            if let Some(v) = independent_vowel(c) {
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
            if let Some(v) = independent_vowel(c) {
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
        ('ा', 'े') | ('े', 'ा') => Some('ो'),
        ('ा', 'ै') | ('ै', 'ा') => Some('ौ'),
        _ => None,
    }
}

#[inline]
const fn fuse_vowel_and_matra(vowel: char, matra: char) -> Option<char> {
    match (vowel, matra) {
        ('अ', 'ा') => Some('आ'),
        ('अ', 'ो') => Some('ओ'),
        ('अ', 'ौ') => Some('औ'),
        ('आ', 'े') => Some('ओ'),
        ('आ', 'ै') => Some('औ'),
        ('ए', 'े') => Some('ऐ'),
        _ => None,
    }
}

#[inline]
const fn independent_vowel(matra: char) -> Option<char> {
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
