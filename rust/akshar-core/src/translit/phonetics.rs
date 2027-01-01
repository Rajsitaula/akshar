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
//! Mirrors `NepaliPhonetics.kt` and `WeightedEditDistance.kt`.

use crate::translit::unicode::{
    is_consonant, is_dependent_vowel, is_joiner, is_nepali_digit, DIGIT_ZERO, NUKTA, VIRAMA,
};

/// Sentinel returned by [`weighted_edit_distance_bytes`] when the distance exceeds `max_cost`.
pub const EDIT_DISTANCE_EXCEEDED: f64 = f64::MAX;

/// Sentinel passed as `previous` to insertion/deletion callbacks at index 0.
pub const NO_PREV_CHAR: u16 = 0;

/// Reusable scratch buffers for phonetic similarity and Levenshtein calls.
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

/// Weighted Damerau-Levenshtein distance (optimal string alignment) on UTF-16 code units,
/// matching `WeightedEditDistance.kt` verbatim.
#[allow(clippy::too_many_arguments)]
pub fn weighted_edit_distance_utf16<Sub, Ins, Del>(
    a: &[u16],
    b: &[u16],
    max_cost: f64,
    buf0: &mut Vec<f64>,
    buf1: &mut Vec<f64>,
    buf2: &mut Vec<f64>,
    mut substitution: Sub,
    mut insertion: Ins,
    mut deletion: Del,
    transposition: f64,
) -> f64
where
    Sub: FnMut(u16, u16) -> f64,
    Ins: FnMut(u16, u16) -> f64,
    Del: FnMut(u16, u16) -> f64,
{
    let n = a.len();
    let m = b.len();
    let needed = m + 1;
    if buf0.len() < needed {
        buf0.resize(needed, 0.0);
    }
    if buf1.len() < needed {
        buf1.resize(needed, 0.0);
    }
    if buf2.len() < needed {
        buf2.resize(needed, 0.0);
    }

    let mut prev_prev = &mut buf0[..needed];
    let mut prev = &mut buf1[..needed];
    let mut cur = &mut buf2[..needed];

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

/// ASCII specialization of [`weighted_edit_distance_utf16`] for pure-ASCII phonetic keys.
#[allow(clippy::too_many_arguments)]
fn weighted_edit_distance_ascii<Sub, Ins, Del>(
    a: &[u8],
    b: &[u8],
    max_cost: f64,
    buf0: &mut Vec<f64>,
    buf1: &mut Vec<f64>,
    buf2: &mut Vec<f64>,
    mut substitution: Sub,
    mut insertion: Ins,
    mut deletion: Del,
    transposition: f64,
) -> f64
where
    Sub: FnMut(u8, u8) -> f64,
    Ins: FnMut(u8) -> f64,
    Del: FnMut(u8) -> f64,
{
    let n = a.len();
    let m = b.len();
    let needed = m + 1;
    if buf0.len() < needed {
        buf0.resize(needed, 0.0);
    }
    if buf1.len() < needed {
        buf1.resize(needed, 0.0);
    }
    if buf2.len() < needed {
        buf2.resize(needed, 0.0);
    }

    let mut prev_prev = &mut buf0[..needed];
    let mut prev = &mut buf1[..needed];
    let mut cur = &mut buf2[..needed];

    prev[0] = 0.0;
    for j in 1..=m {
        prev[j] = prev[j - 1] + insertion(b[j - 1]);
    }

    for i in 1..=n {
        let ca = a[i - 1];
        let del_cost = deletion(ca);
        cur[0] = prev[0] + del_cost;
        let mut row_min = cur[0];
        for j in 1..=m {
            let cb = b[j - 1];
            let mut best = prev[j - 1] + if ca == cb { 0.0 } else { substitution(ca, cb) };
            let del = prev[j] + del_cost;
            if del < best {
                best = del;
            }
            let ins = cur[j - 1] + insertion(cb);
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

/// Turns a Devanagari word into a plain, ITRANS-like lowercase romanization
/// (`नमस्ते` -> `namaste`, `काठमाडौं` -> `kaathamaadaun`).
pub fn romanize(devanagari: &str) -> String {
    if devanagari.is_empty() {
        return String::new();
    }
    let mut out = String::with_capacity(devanagari.len());
    let mut chars = devanagari.chars().peekable();
    while let Some(c) = chars.next() {
        if is_consonant(c) {
            // ज्ञ is pronounced "gy" in Nepali.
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
            // Vowel part of the syllable.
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
        if c == '\u{0902}' || c == '\u{0901}' {
            out.push('n');
        } else if c == '\u{0903}' {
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
            out.push(single_char_lowercase(c));
        }
    }
    out
}

/// Approximates JVM `Character.isLetter(char)` on BMP characters: Unicode letters (`Lu/Ll/Lt/Lm/Lo`)
/// without letter numbers (`Nl`).
#[inline]
fn is_unicode_letter_bmp(c: char) -> bool {
    if c.is_ascii_alphabetic() {
        return true;
    }
    if !c.is_alphabetic() {
        return false;
    }
    // Exclude Roman numerals / letter-numbers (Nl) that Rust `is_alphabetic` includes.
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

#[inline]
fn single_char_lowercase(c: char) -> char {
    if c.is_ascii_uppercase() {
        c.to_ascii_lowercase()
    } else if c == '\u{0130}' {
        // JVM Character.toLowerCase('\u0130') returns 'i' (single char).
        'i'
    } else {
        c.to_lowercase().next().unwrap_or(c)
    }
}

/// `xh` in chat spelling is `छ` like `x` alone (`hunxha`, `gareko xha`). English words with these
/// letters nearly all begin with `exh` (`exhibition`) and are left as they are.
pub fn chat_xh_as_chh(lower_roman: &str) -> String {
    if !lower_roman.contains("xh") || lower_roman.starts_with("exh") {
        lower_roman.to_owned()
    } else {
        lower_roman.replace("xh", "chh")
    }
}

pub fn loose_key(latin: &str) -> String {
    fold_loose_key(latin, false)
}

pub fn loose_key_with_mode(latin: &str, x_as_ksh: bool) -> String {
    fold_loose_key(latin, x_as_ksh)
}

/// Generates all candidate loose keys for `latin` (1 key normally, up to 2 when `latin` contains
/// `'x'`/`'X'`).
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

/// Single-pass equivalent of the ordered loose-key replacement rules in `NepaliPhonetics.kt`.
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
            let c = if ch.is_ascii_uppercase() {
                ch.to_ascii_lowercase()
            } else {
                single_char_lowercase(ch)
            };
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
    // SAFETY invariant: `out` only contains ASCII lowercase bytes (`a..=z`), guaranteed valid UTF-8.
    String::from_utf8(out).unwrap_or_default()
}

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

/// `1 - levenshtein(a, b) / max(len)`, in `[0, 1]`, measured on UTF-16 code units.
pub fn similarity(a: &str, b: &str) -> f64 {
    let mut scratch = PhoneticScratch::default();
    similarity_with_scratch(a, b, &mut scratch)
}

pub fn similarity_with_scratch(a: &str, b: &str, scratch: &mut PhoneticScratch) -> f64 {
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
        return 1.0
            - (levenshtein_slice(ab, bb, &mut scratch.lev_prev, &mut scratch.lev_cur) as f64)
                / (max_len as f64);
    }
    let au: Vec<u16> = a.encode_utf16().collect();
    let bu: Vec<u16> = b.encode_utf16().collect();
    let max_len = au.len().max(bu.len());
    if max_len == 0 {
        return 1.0;
    }
    1.0 - (levenshtein_slice(&au, &bu, &mut scratch.lev_prev, &mut scratch.lev_cur) as f64)
        / (max_len as f64)
}

pub fn levenshtein(a: &str, b: &str) -> usize {
    let mut scratch = PhoneticScratch::default();
    if a.is_ascii() && b.is_ascii() {
        levenshtein_slice(
            a.as_bytes(),
            b.as_bytes(),
            &mut scratch.lev_prev,
            &mut scratch.lev_cur,
        )
    } else {
        let au: Vec<u16> = a.encode_utf16().collect();
        let bu: Vec<u16> = b.encode_utf16().collect();
        levenshtein_slice(&au, &bu, &mut scratch.lev_prev, &mut scratch.lev_cur)
    }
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
    let mut prev = &mut prev_buf[..needed];
    let mut cur = &mut cur_buf[..needed];
    for (j, slot) in prev.iter_mut().enumerate().take(m + 1) {
        *slot = j;
    }
    for (i_zero, ca) in a.iter().enumerate() {
        let i = i_zero + 1;
        cur[0] = i;
        for (j_zero, cb) in b.iter().enumerate() {
            let j = j_zero + 1;
            let cost = usize::from(ca != cb);
            let best_del_ins = if cur[j - 1] < prev[j] {
                cur[j - 1] + 1
            } else {
                prev[j] + 1
            };
            let sub = prev[j - 1] + cost;
            cur[j] = best_del_ins.min(sub);
        }
        std::mem::swap(&mut prev, &mut cur);
    }
    prev[m]
}

/// Collapses pure Devanagari vowel-length markers (`aa`->`a`, `ii`->`i`, `uu`->`u`) in an
/// internal `romanize` string.
pub fn single_vowel_roman(romanized: &str) -> String {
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
            return romanized.to_owned();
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
        return String::from_utf8(out).unwrap_or_default();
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
        return romanized.to_owned();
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
    out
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

/// Fine-grained phonetic fidelity in `[0.0, 1.0]` comparing raw lowercase Romanized `lower_latin`
/// against `devanagari_word` (via its romanization `romanized_word`).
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
    // Match Kotlin's char-by-char lowercasing and lookahead on the original string indices.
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
        let c = single_char_lowercase(chars[i]);
        if !c.is_ascii_lowercase() {
            i += 1;
            continue;
        }
        let next = if i + 1 < n {
            single_char_lowercase(chars[i + 1])
        } else {
            '\0'
        };
        let next2 = if i + 2 < n {
            single_char_lowercase(chars[i + 2])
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
        weighted_edit_distance_ascii(
            ab,
            bb,
            max_len as f64,
            &mut scratch.wed_buf0,
            &mut scratch.wed_buf1,
            &mut scratch.wed_buf2,
            fine_sub_cost_strict,
            fine_ins_del_cost_strict,
            fine_ins_del_cost_strict,
            0.85,
        )
    } else {
        weighted_edit_distance_ascii(
            ab,
            bb,
            max_len as f64,
            &mut scratch.wed_buf0,
            &mut scratch.wed_buf1,
            &mut scratch.wed_buf2,
            fine_sub_cost,
            fine_ins_del_cost,
            fine_ins_del_cost,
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
