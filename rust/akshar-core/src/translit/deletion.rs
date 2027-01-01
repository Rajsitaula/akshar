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

//! Script-aware Devanagari Backspace deletion and akshara boundary navigation.
//!
//! Mirrors `DevanagariDeletionEngine.kt`, counting all offsets and delete widths in UTF-16 code
//! units to match Kotlin/JVM/Android/iOS/JS editors exactly.

use crate::translit::unicode::{
    is_combining_mark, is_consonant, is_devanagari, is_joiner, NUKTA, VIRAMA, VOWEL_SIGN_I, ZWNJ,
};
use crate::types::DeletionPlan;

/// Computes UTF-16 code units to delete before the cursor on single-tap Backspace.
/// Returns `DeletionPlan { delete_utf16_before_cursor: None }` to delegate to platform ICU
/// grapheme-cluster deletion for non-Devanagari text (emoji, Latin, etc.).
pub fn chars_to_delete_before_cursor(text_before: &str) -> DeletionPlan {
    let mut rev = text_before.chars().rev();
    let Some(last) = rev.next() else {
        return DeletionPlan {
            delete_utf16_before_cursor: Some(0),
        };
    };
    if is_joiner(last) {
        // virama + ZWJ/ZWNJ is deleted as a pair so that no orphan joiner is left behind.
        let units = if rev.next() == Some(VIRAMA) {
            Some(2)
        } else {
            None
        };
        return DeletionPlan {
            delete_utf16_before_cursor: units,
        };
    }
    if !is_devanagari(last) {
        return DeletionPlan {
            delete_utf16_before_cursor: None,
        };
    }
    // A pending Preeti ikar (ZWNJ + ि right after a consonant) is removed together with its marker.
    if last == VOWEL_SIGN_I {
        if let (Some(prev), Some(prev2)) = (rev.next(), rev.next()) {
            if prev == ZWNJ && prev2 != VIRAMA {
                return DeletionPlan {
                    delete_utf16_before_cursor: Some(2),
                };
            }
        }
    }
    DeletionPlan {
        delete_utf16_before_cursor: Some(1),
    }
}

/// Start UTF-16 offset of the akshara (or other text unit) that ends at or contains
/// `cursor_utf16 - 1`.
pub fn previous_akshara_boundary(text: &str, cursor_utf16: u32) -> u32 {
    let mut stack = [0u16; 128];
    let mut heap: Vec<u16> = Vec::new();
    let units: &[u16] = encode_utf16_buf(text, &mut stack, &mut heap);
    let cursor = (cursor_utf16 as usize).min(units.len());
    if cursor == 0 {
        return 0;
    }
    let mut unit_start = run_start(units, cursor);
    loop {
        let end = unit_end(units, unit_start);
        if end >= cursor {
            return u32::try_from(unit_start).unwrap_or(u32::MAX);
        }
        unit_start = end;
    }
}

/// End UTF-16 offset of the akshara (or other text unit) that starts at or contains
/// `cursor_utf16`.
pub fn next_akshara_boundary(text: &str, cursor_utf16: u32) -> u32 {
    let mut stack = [0u16; 128];
    let mut heap: Vec<u16> = Vec::new();
    let units: &[u16] = encode_utf16_buf(text, &mut stack, &mut heap);
    let cursor = (cursor_utf16 as usize).min(units.len());
    if cursor >= units.len() {
        return u32::try_from(units.len()).unwrap_or(u32::MAX);
    }
    let mut unit_start = run_start(units, cursor);
    loop {
        let end = unit_end(units, unit_start);
        if end > cursor {
            return u32::try_from(end).unwrap_or(u32::MAX);
        }
        unit_start = end;
    }
}

#[inline]
fn encode_utf16_buf<'a>(
    text: &str,
    stack: &'a mut [u16; 128],
    heap: &'a mut Vec<u16>,
) -> &'a [u16] {
    if text.len() <= stack.len() {
        // Every UTF-8 byte produces at most 1 UTF-16 code unit (1-3 byte BMP chars -> 1 unit;
        // 4-byte non-BMP chars -> 2 units). So `text.len() <= 128` always fits in `[u16; 128]`.
        let mut n = 0usize;
        for u in text.encode_utf16() {
            stack[n] = u;
            n += 1;
        }
        &stack[..n]
    } else {
        heap.extend(text.encode_utf16());
        heap.as_slice()
    }
}

#[inline]
fn is_high_surrogate(u: u16) -> bool {
    (0xD800..=0xDBFF).contains(&u)
}

#[inline]
fn is_low_surrogate(u: u16) -> bool {
    (0xDC00..=0xDFFF).contains(&u)
}

#[inline]
fn u16_is_devanagari(u: u16) -> bool {
    char::from_u32(u32::from(u)).is_some_and(is_devanagari)
}

#[inline]
fn u16_is_joiner(u: u16) -> bool {
    u == (crate::translit::unicode::ZWJ as u16) || u == (ZWNJ as u16)
}

#[inline]
fn u16_is_consonant(u: u16) -> bool {
    char::from_u32(u32::from(u)).is_some_and(is_consonant)
}

#[inline]
fn u16_is_combining_mark(u: u16) -> bool {
    char::from_u32(u32::from(u)).is_some_and(is_combining_mark)
}

fn run_start(units: &[u16], cursor: usize) -> usize {
    let mut i = cursor;
    while i > 0 && (u16_is_devanagari(units[i - 1]) || u16_is_joiner(units[i - 1])) {
        i -= 1;
    }
    if i == cursor
        && i > 0
        && is_low_surrogate(units[i - 1])
        && i >= 2
        && is_high_surrogate(units[i - 2])
    {
        return i - 2;
    }
    if i == cursor && i > 0 {
        return i - 1;
    }
    i
}

fn unit_end(units: &[u16], start: usize) -> usize {
    let n = units.len();
    if start >= n {
        return n;
    }
    let c = units[start];
    if is_high_surrogate(c) && start + 1 < n && is_low_surrogate(units[start + 1]) {
        return start + 2;
    }
    if !u16_is_devanagari(c) {
        return start + 1;
    }
    let mut i = start + 1;
    if u16_is_consonant(c) {
        if i < n && units[i] == (NUKTA as u16) {
            i += 1;
        }
        while i < n && units[i] == (VIRAMA as u16) {
            i += 1;
            if i < n && u16_is_joiner(units[i]) {
                i += 1;
            }
            if i < n && u16_is_consonant(units[i]) {
                i += 1;
                if i < n && units[i] == (NUKTA as u16) {
                    i += 1;
                }
            } else {
                return i;
            }
        }
    }
    while i < n && u16_is_combining_mark(units[i]) {
        i += 1;
    }
    i
}
