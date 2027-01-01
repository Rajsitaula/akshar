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

//! Statistical Nepali word n-gram language model (`AKLM` v1), mixture model,
//! LM text normalizer/tokenizer, and typing LM adapter.
//!
//! Mirrored from `lm/NgramTable.kt`, `lm/AksharNgramLanguageModel.kt`,
//! `lm/AksharMixtureLanguageModel.kt`, `lm/NepaliLmText.kt`, and
//! `lm/NepaliTypingLanguageModel.kt`.

use std::borrow::Cow;
use std::collections::HashMap;
use std::sync::atomic::{AtomicU32, Ordering};
use std::sync::OnceLock;

use crate::error::{CoreError, CoreResult};
use crate::text::{
    contains_devanagari, crc32, is_consonant, is_independent_vowel, is_joiner, normalize_deva_word,
    normalize_devanagari, utf16_cmp, DANDA, DOUBLE_DANDA, OM, ZWJ, ZWNJ,
};
use crate::traits::{LanguageModelStore, MorphologyAnalyzer, NepaliLexiconStore, OverlayView};
use crate::types::{Bytes, Candidate, CandidateKind, CandidateUse, LexiconFeature, LmPrediction};

// -----------------------------------------------------------------------------
// Constants
// -----------------------------------------------------------------------------

pub const UNKNOWN_ID: u32 = 0;
pub const BEGIN_ID: u32 = 1;
pub const END_ID: u32 = 2;
pub const NUMBER_ID: u32 = 3;
pub const FOREIGN_ID: u32 = 4;
pub const SPECIAL_COUNT: u32 = 5;

pub const FORMAT_VERSION: u16 = 1;
pub const LAYOUT_COLUMNS: u8 = 1;
pub const LAYOUT_BITS: u8 = 2;

const MAX_ORDER: usize = 4;
const NGRAM_HEADER_LENGTH: usize = 8 + 4 * 32;
const SLOT_BITS: u32 = 21;
const SLOT_MASK: u64 = (1u64 << SLOT_BITS) - 1;
pub const MAX_SYMBOLS: u32 = (1u32 << SLOT_BITS) - 2;

const AKLM_HEADER_LENGTH: usize = 28;
const MAX_KEY_LENGTH: usize = 256;
const CHAR_UNKNOWN: u32 = 0;
const CHAR_BEGIN: u32 = 1;
const CHAR_END: u32 = 2;
const CHAR_FIRST: u32 = 3;

const PROPOSAL_FACTOR: usize = 4;
const PROPOSAL_EXTRA: usize = 8;

// -----------------------------------------------------------------------------
// NepaliLmText (mirrors lm/NepaliLmText.kt)
// -----------------------------------------------------------------------------

pub const UNKNOWN_TOKEN: &str = "<unk>";
pub const NUMBER_TOKEN: &str = "<num>";
pub const FOREIGN_TOKEN: &str = "<foreign>";
pub const MAX_WORD_CHARS: usize = 32;

/// Turns running text into the token stream an `AKLM` language model was trained on
/// (`lm/NepaliLmText.kt`).
pub struct LmText;

impl LmText {
    /// Tokens of every non-empty sentence of `text`.
    pub fn sentences(text: &str) -> Vec<Vec<String>> {
        let mut out = Vec::new();
        let mut current = Vec::new();
        scan_lm_text(text, |tok| match tok {
            None => {
                if !current.is_empty() {
                    out.push(std::mem::take(&mut current));
                }
            }
            Some(t) => current.push(t),
        });
        if !current.is_empty() {
            out.push(current);
        }
        out
    }

    /// Tokens of `text` as one sequence, ignoring sentence boundaries.
    pub fn tokenize(text: &str) -> Vec<String> {
        let mut out = Vec::new();
        scan_lm_text(text, |tok| {
            if let Some(t) = tok {
                out.push(t);
            }
        });
        out
    }

    /// Tokens of the incomplete sentence at the end of `text_before_cursor`.
    pub fn context_tokens(text_before_cursor: &str) -> Vec<String> {
        let mut current = Vec::new();
        scan_lm_text(text_before_cursor, |tok| match tok {
            None => current.clear(),
            Some(t) => current.push(t),
        });
        current
    }

    /// Model lookup key for `word`: `word` with ZWJ and ZWNJ removed.
    pub fn word_key(word: &str) -> Cow<'_, str> {
        if !word.chars().any(is_joiner) {
            return Cow::Borrowed(word);
        }
        let mut out = String::with_capacity(word.len());
        for c in word.chars() {
            if !is_joiner(c) {
                out.push(c);
            }
        }
        Cow::Owned(out)
    }

    /// Repairs one Devanagari token; returns `<unk>` if the result cannot be a model word.
    pub fn normalize_token(raw: &str) -> String {
        let word = normalize_deva_word(raw);
        if Self::is_model_word(word.as_ref()) {
            word.into_owned()
        } else {
            String::from(UNKNOWN_TOKEN)
        }
    }

    /// `true` when `word` is a normalized token valid as a vocabulary word.
    pub fn is_model_word(word: &str) -> bool {
        let utf16_len = word.encode_utf16().count();
        if utf16_len == 0 || utf16_len > MAX_WORD_CHARS {
            return false;
        }
        let mut has_base = false;
        for c in word.chars() {
            if is_joiner(c) {
                continue;
            }
            if !is_lm_word_letter(c) {
                return false;
            }
            if is_consonant(c) || is_independent_vowel(c) || c == OM {
                has_base = true;
            }
        }
        has_base
    }

    /// State after feeding `tokens` starting from `model.start_state()`.
    pub fn state_after(model: &dyn LanguageModelStore, tokens: &[String]) -> u64 {
        let mut state = model.start_state();
        for tok in tokens {
            state = model.next_state(state, model.word_id(tok));
        }
        state
    }
}

#[inline]
const fn is_lm_digit(c: char) -> bool {
    matches!(c, '0'..='9' | '\u{0966}'..='\u{096F}')
}

#[inline]
const fn is_lm_number_separator(c: char) -> bool {
    matches!(c, '.' | ',' | ':' | '/' | '-')
}

#[inline]
const fn is_lm_foreign_letter(c: char) -> bool {
    c.is_ascii_alphabetic()
        || (matches!(c, '\u{00C0}'..='\u{024F}') && c != '\u{00D7}' && c != '\u{00F7}')
}

#[inline]
const fn is_lm_word_letter(c: char) -> bool {
    matches!(c, '\u{0900}'..='\u{0963}' | '\u{0971}'..='\u{097F}')
}

#[inline]
const fn is_lm_word_char(c: char) -> bool {
    is_lm_word_letter(c) || is_joiner(c)
}

#[inline]
const fn is_lm_sentence_end(c: char) -> bool {
    matches!(c, DANDA | DOUBLE_DANDA | '?' | '!' | '|' | '\n' | '\r')
}

fn scan_lm_text<F>(text: &str, mut emit: F)
where
    F: FnMut(Option<String>),
{
    #[derive(Clone, Copy, PartialEq, Eq)]
    enum LastKind {
        Other,
        Number,
        Foreign,
    }

    let chars: Vec<char> = text.chars().collect();
    let n = chars.len();
    let mut i = 0usize;
    let mut last = LastKind::Other;

    while i < n {
        let c = chars[i];
        if is_lm_sentence_end(c) {
            emit(None);
            last = LastKind::Other;
            i += 1;
        } else if is_lm_word_char(c) {
            let mut j = i + 1;
            let mut letters = usize::from(is_lm_word_letter(c));
            while j < n && is_lm_word_char(chars[j]) {
                if is_lm_word_letter(chars[j]) {
                    letters += 1;
                }
                j += 1;
            }
            if letters > 0 {
                let raw: String = chars[i..j].iter().collect();
                let token = LmText::normalize_token(&raw);
                emit(Some(token));
                last = LastKind::Other;
            }
            i = j;
        } else if is_lm_digit(c) {
            let mut j = i + 1;
            while j < n {
                if is_lm_digit(chars[j]) {
                    j += 1;
                } else if is_lm_number_separator(chars[j]) && j + 1 < n && is_lm_digit(chars[j + 1])
                {
                    j += 2;
                } else {
                    break;
                }
            }
            if last != LastKind::Number {
                emit(Some(String::from(NUMBER_TOKEN)));
            }
            last = LastKind::Number;
            i = j;
        } else if is_lm_foreign_letter(c) {
            let mut j = i + 1;
            while j < n {
                if is_lm_foreign_letter(chars[j]) {
                    j += 1;
                } else if chars[j] == '\'' && j + 1 < n && is_lm_foreign_letter(chars[j + 1]) {
                    j += 2;
                } else {
                    break;
                }
            }
            if last != LastKind::Foreign {
                emit(Some(String::from(FOREIGN_TOKEN)));
            }
            last = LastKind::Foreign;
            i = j;
        } else {
            i += 1;
        }
    }
}

// -----------------------------------------------------------------------------
// NgramTable (mirrors lm/NgramTable.kt)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone)]
struct NgramTable {
    order: usize,
    layout: u8,
    symbols: u32,
    columns: bool,
    count: [usize; MAX_ORDER + 2],
    word_width: [usize; MAX_ORDER + 1],
    prob_width: [usize; MAX_ORDER + 1],
    bow_width: [usize; MAX_ORDER + 1],
    begin_width: [usize; MAX_ORDER + 1],
    off_words: [usize; MAX_ORDER + 1],
    off_probs: [usize; MAX_ORDER + 1],
    off_bows: [usize; MAX_ORDER + 1],
    off_begins: [usize; MAX_ORDER + 1],
    row_bits: [usize; MAX_ORDER + 1],
    prob_book: [Option<Box<[f32; 256]>>; MAX_ORDER + 1],
    bow_book: [Option<Box<[f32; 256]>>; MAX_ORDER + 1],
    prob_min: [f32; MAX_ORDER + 1],
    prob_step: [f32; MAX_ORDER + 1],
    bow_min: [f32; MAX_ORDER + 1],
    bow_step: [f32; MAX_ORDER + 1],
}

impl NgramTable {
    fn parse(data: &[u8], base: usize, length: usize) -> CoreResult<Self> {
        let end = base
            .checked_add(length)
            .ok_or_else(|| aklm_err("n-gram table overflow"))?;
        if length < NGRAM_HEADER_LENGTH || end > data.len() {
            return Err(aklm_err("n-gram table too short"));
        }
        let order = usize::from(data[base]);
        let layout = data[base + 1];
        if !(1..=MAX_ORDER).contains(&order) || (layout != LAYOUT_COLUMNS && layout != LAYOUT_BITS)
        {
            return Err(aklm_err("bad n-gram table header"));
        }
        let columns = layout == LAYOUT_COLUMNS;
        let symbols_i32 = read_i32_le(data, base + 4);
        if symbols_i32 <= 0 || symbols_i32 as u32 > MAX_SYMBOLS {
            return Err(aklm_err("bad symbol count"));
        }
        let symbols = symbols_i32 as u32;

        let mut table = Self {
            order,
            layout,
            symbols,
            columns,
            count: [0; MAX_ORDER + 2],
            word_width: [0; MAX_ORDER + 1],
            prob_width: [0; MAX_ORDER + 1],
            bow_width: [0; MAX_ORDER + 1],
            begin_width: [0; MAX_ORDER + 1],
            off_words: [0; MAX_ORDER + 1],
            off_probs: [0; MAX_ORDER + 1],
            off_bows: [0; MAX_ORDER + 1],
            off_begins: [0; MAX_ORDER + 1],
            row_bits: [0; MAX_ORDER + 1],
            prob_book: [const { None }; MAX_ORDER + 1],
            bow_book: [const { None }; MAX_ORDER + 1],
            prob_min: [0.0; MAX_ORDER + 1],
            prob_step: [0.0; MAX_ORDER + 1],
            bow_min: [0.0; MAX_ORDER + 1],
            bow_step: [0.0; MAX_ORDER + 1],
        };

        for k in 1..=order {
            let d = base + 8 + 32 * (k - 1);
            let cnt = read_nonneg_usize_le(data, d, "order count")?;
            table.count[k] = cnt;
            table.word_width[k] = usize::from(data[d + 4]);
            table.prob_width[k] = usize::from(data[d + 5]);
            table.bow_width[k] = usize::from(data[d + 6]);
            table.begin_width[k] = usize::from(data[d + 7]);

            table.off_words[k] = checked_base_plus_i32(base, read_i32_le(data, d + 8))?;
            table.off_probs[k] = checked_base_plus_i32(base, read_i32_le(data, d + 12))?;
            table.off_bows[k] = checked_base_plus_i32(base, read_i32_le(data, d + 16))?;
            table.off_begins[k] = checked_base_plus_i32(base, read_i32_le(data, d + 20))?;

            let prob_bits = if columns {
                table.prob_width[k] * 8
            } else {
                table.prob_width[k]
            };
            let bow_bits = if columns {
                table.bow_width[k] * 8
            } else {
                table.bow_width[k]
            };
            if prob_bits != 8 && prob_bits != 16 {
                return Err(aklm_err("bad order descriptor"));
            }
            let prob_book_off = checked_base_plus_i32(base, read_i32_le(data, d + 24))?;
            table.read_book(data, base, end, prob_book_off, prob_bits, k, true)?;
            if k < order {
                if bow_bits != 8 && bow_bits != 16 {
                    return Err(aklm_err("bad order descriptor"));
                }
                let bow_book_off = checked_base_plus_i32(base, read_i32_le(data, d + 28))?;
                table.read_book(data, base, end, bow_book_off, bow_bits, k, false)?;
            }
            table.row_bits[k] = table.word_width[k]
                + table.prob_width[k]
                + table.bow_width[k]
                + table.begin_width[k];
            table.check_extent(k, base, end)?;
        }

        if table.count[1] != symbols as usize {
            return Err(aklm_err("bad symbol count"));
        }
        for k in 1..order {
            if table.begin(data, k, 0) != 0
                || table.begin(data, k, table.count[k]) != table.count[k + 1]
            {
                return Err(aklm_err("child ranges do not match the counts"));
            }
            // Verify monotonicity and upper bound so runtime binary searches can never index OOB.
            let mut prev_b = 0usize;
            for i in 1..=table.count[k] {
                let b = table.begin(data, k, i);
                if b < prev_b || b > table.count[k + 1] {
                    return Err(aklm_err("non-monotonic child range"));
                }
                prev_b = b;
            }
        }

        Ok(table)
    }

    #[allow(clippy::too_many_arguments)]
    fn read_book(
        &mut self,
        data: &[u8],
        base: usize,
        end: usize,
        offset: usize,
        bits: usize,
        k: usize,
        prob: bool,
    ) -> CoreResult<()> {
        let size = if bits == 8 { 256 * 4 } else { 8 };
        if offset < base || offset.checked_add(size).is_none_or(|e| e > end) {
            return Err(aklm_err("decode table out of range"));
        }
        if bits == 8 {
            let mut book = Box::new([0.0f32; 256]);
            for (i, slot) in book.iter_mut().enumerate() {
                *slot = f32::from_bits(read_u32_le(data, offset + 4 * i));
            }
            if prob {
                self.prob_book[k] = Some(book);
            } else {
                self.bow_book[k] = Some(book);
            }
        } else {
            let minimum = f32::from_bits(read_u32_le(data, offset));
            let step = f32::from_bits(read_u32_le(data, offset + 4));
            if prob {
                self.prob_min[k] = minimum;
                self.prob_step[k] = step;
            } else {
                self.bow_min[k] = minimum;
                self.bow_step[k] = step;
            }
        }
        Ok(())
    }

    fn check_extent(&self, k: usize, base: usize, end: usize) -> CoreResult<()> {
        let n = self.count[k] as u64;
        let children = k < self.order;
        let end_u64 = end as u64;
        if self.columns {
            if self.off_words[k] < base
                || self.off_probs[k] < base
                || self.off_bows[k] < base
                || self.off_begins[k] < base
            {
                return Err(aklm_err("offset"));
            }
            if k >= 2
                && (!(1..=3).contains(&self.word_width[k])
                    || (self.off_words[k] as u64) + n * (self.word_width[k] as u64) > end_u64)
            {
                return Err(aklm_err("word column"));
            }
            if (self.off_probs[k] as u64) + n * (self.prob_width[k] as u64) > end_u64 {
                return Err(aklm_err("probability column"));
            }
            if children {
                if !(1..=4).contains(&self.begin_width[k]) {
                    return Err(aklm_err("child column"));
                }
                if (self.off_bows[k] as u64) + n * (self.bow_width[k] as u64) > end_u64
                    || (self.off_begins[k] as u64) + (n + 1) * (self.begin_width[k] as u64)
                        > end_u64
                {
                    return Err(aklm_err("backoff or child column"));
                }
            }
        } else {
            if self.word_width[k] > 31 || self.begin_width[k] > 31 {
                return Err(aklm_err("field width"));
            }
            let rows = if children { n + 1 } else { n };
            let byte_span = rows.saturating_mul(self.row_bits[k] as u64).div_ceil(8);
            if self.off_words[k] < base
                || (self.off_words[k] as u64)
                    .checked_add(byte_span)
                    .and_then(|v| v.checked_add(8))
                    .is_none_or(|v| v > end_u64)
            {
                return Err(aklm_err("rows"));
            }
        }
        Ok(())
    }

    #[inline]
    fn column(data: &[u8], offset: usize, width: usize) -> u32 {
        match width {
            1 => u32::from(data[offset]),
            2 => u32::from(data[offset]) | (u32::from(data[offset + 1]) << 8),
            3 => {
                u32::from(data[offset])
                    | (u32::from(data[offset + 1]) << 8)
                    | (u32::from(data[offset + 2]) << 16)
            }
            _ => read_u32_le(data, offset),
        }
    }

    #[inline]
    fn bits(&self, data: &[u8], k: usize, bit: u64, width: usize) -> u32 {
        if width == 0 {
            return 0;
        }
        let start = self.off_words[k] + (bit >> 3) as usize;
        let shift = (bit & 7) as usize;
        // `check_extent` guarantees 8 readable padding bytes past the end of the bit-packed table.
        let value = u64::from_le_bytes([
            data[start],
            data[start + 1],
            data[start + 2],
            data[start + 3],
            data[start + 4],
            data[start + 5],
            data[start + 6],
            data[start + 7],
        ]);
        ((value >> shift) & ((1u64 << width) - 1)) as u32
    }

    #[inline]
    fn word(&self, data: &[u8], k: usize, index: usize) -> u32 {
        if self.columns {
            Self::column(
                data,
                self.off_words[k] + index * self.word_width[k],
                self.word_width[k],
            )
        } else {
            self.bits(
                data,
                k,
                (index as u64) * (self.row_bits[k] as u64),
                self.word_width[k],
            )
        }
    }

    #[inline]
    fn log_prob_at(&self, data: &[u8], k: usize, index: usize) -> f32 {
        let code = if self.columns {
            Self::column(
                data,
                self.off_probs[k] + index * self.prob_width[k],
                self.prob_width[k],
            )
        } else {
            self.bits(
                data,
                k,
                (index as u64) * (self.row_bits[k] as u64) + (self.word_width[k] as u64),
                self.prob_width[k],
            )
        };
        if let Some(book) = &self.prob_book[k] {
            book[code as usize]
        } else {
            self.prob_min[k] + (code as f32) * self.prob_step[k]
        }
    }

    #[inline]
    fn log_bow_at(&self, data: &[u8], k: usize, index: usize) -> f32 {
        let code = if self.columns {
            Self::column(
                data,
                self.off_bows[k] + index * self.bow_width[k],
                self.bow_width[k],
            )
        } else {
            self.bits(
                data,
                k,
                (index as u64) * (self.row_bits[k] as u64)
                    + (self.word_width[k] + self.prob_width[k]) as u64,
                self.bow_width[k],
            )
        };
        if let Some(book) = &self.bow_book[k] {
            book[code as usize]
        } else {
            self.bow_min[k] + (code as f32) * self.bow_step[k]
        }
    }

    #[inline]
    fn begin(&self, data: &[u8], k: usize, index: usize) -> usize {
        let v = if self.columns {
            Self::column(
                data,
                self.off_begins[k] + index * self.begin_width[k],
                self.begin_width[k],
            )
        } else {
            self.bits(
                data,
                k,
                (index as u64) * (self.row_bits[k] as u64)
                    + (self.word_width[k] + self.prob_width[k] + self.bow_width[k]) as u64,
                self.begin_width[k],
            )
        };
        v as usize
    }

    fn find_child(&self, data: &[u8], k: usize, parent: usize, symbol: u32) -> Option<usize> {
        let mut low = self.begin(data, k - 1, parent);
        let high_excl = self.begin(data, k - 1, parent + 1);
        if low >= high_excl {
            return None;
        }
        let mut high = high_excl - 1;
        if self.columns {
            let width = self.word_width[k];
            let offset = self.off_words[k];
            while low <= high {
                let mid = low + ((high - low) >> 1);
                let value = Self::column(data, offset + mid * width, width);
                if value < symbol {
                    low = mid + 1;
                } else if value > symbol {
                    if mid == 0 {
                        return None;
                    }
                    high = mid - 1;
                } else {
                    return Some(mid);
                }
            }
        } else {
            while low <= high {
                let mid = low + ((high - low) >> 1);
                let value = self.word(data, k, mid);
                if value < symbol {
                    low = mid + 1;
                } else if value > symbol {
                    if mid == 0 {
                        return None;
                    }
                    high = mid - 1;
                } else {
                    return Some(mid);
                }
            }
        }
        None
    }

    fn find_node(&self, data: &[u8], history: u64, size: usize) -> Option<usize> {
        let first_slot = ((history >> (SLOT_BITS * (size as u32 - 1))) & SLOT_MASK) as u32;
        if first_slot == 0 {
            return None;
        }
        let mut node = (first_slot - 1) as usize;
        if node >= self.symbols as usize {
            return None;
        }
        let mut k = 2usize;
        let mut slot = size as isize - 2;
        while slot >= 0 {
            let raw = ((history >> (SLOT_BITS * slot as u32)) & SLOT_MASK) as u32;
            if raw == 0 {
                return None;
            }
            node = self.find_child(data, k, node, raw - 1)?;
            k += 1;
            slot -= 1;
        }
        Some(node)
    }

    #[inline]
    fn has_children(&self, data: &[u8], k: usize, node: usize) -> bool {
        k < self.order && self.begin(data, k, node + 1) > self.begin(data, k, node)
    }

    fn log_prob(&self, data: &[u8], history: u64, symbol: u32) -> f32 {
        let mut backoff = 0.0f32;
        let mut size = history_size(history).min(self.order.saturating_sub(1));
        while size > 0 {
            if let Some(node) = self.find_node(data, history, size) {
                if let Some(entry) = self.find_child(data, size + 1, node, symbol) {
                    return backoff + self.log_prob_at(data, size + 1, entry);
                }
                backoff += self.log_bow_at(data, size, node);
            }
            size -= 1;
        }
        backoff + self.log_prob_at(data, 1, symbol as usize)
    }

    #[inline]
    fn push(&self, history: u64, symbol: u32) -> u64 {
        if self.order <= 1 {
            return 0;
        }
        let mask = (1u64 << (SLOT_BITS * (self.order as u32 - 1))) - 1;
        ((history << SLOT_BITS) | u64::from(symbol + 1)) & mask
    }

    fn trim(&self, data: &[u8], history: u64) -> u64 {
        let mut size = history_size(history);
        while size > 0 {
            if let Some(node) = self.find_node(data, history, size) {
                if self.has_children(data, size, node) {
                    break;
                }
            }
            size -= 1;
        }
        if size == 0 {
            0
        } else {
            history & ((1u64 << (SLOT_BITS * size as u32)) - 1)
        }
    }
}

#[inline]
const fn history_size(history: u64) -> usize {
    if history == 0 {
        0
    } else if (history >> SLOT_BITS) == 0 {
        1
    } else if (history >> (2 * SLOT_BITS)) == 0 {
        2
    } else {
        3
    }
}

// -----------------------------------------------------------------------------
// AklmModel (mirrors lm/AksharNgramLanguageModel.kt)
// -----------------------------------------------------------------------------

/// Zero-copy `AKLM` v1 statistical word n-gram language model backed by [`Bytes`].
#[derive(Debug, Clone)]
pub struct AklmModel {
    data: Bytes,
    table: NgramTable,
    chars: Option<NgramTable>,
    vocab_end: usize,
    top_base: usize,
    meta_offset: usize,
    meta_length: usize,
    mixture_weight: f32,
    start_state: u64,
    word_count: usize,
    block_size: usize,
    block_count: usize,
    block_table: usize,
    pool: usize,
    pool_end: usize,
    form_count: usize,
    form_ids: usize,
    form_offsets: usize,
    form_data: usize,
    top_count: usize,
}

impl AklmModel {
    /// Parses and validates an `AKLM` v1 model in place without copying bytes.
    pub fn load(bytes: Bytes, verify_checksum: bool) -> CoreResult<Self> {
        let slice = bytes.as_slice();
        if slice.len() < AKLM_HEADER_LENGTH {
            return Err(aklm_err("file too short"));
        }
        if &slice[0..4] != b"AKLM" {
            return Err(aklm_err("not an AKLM file"));
        }
        let version = read_u16_le(slice, 4);
        if version != FORMAT_VERSION {
            return Err(aklm_err(format!("unsupported AKLM version {version}")));
        }
        let declared_len = read_nonneg_usize_le(slice, 8, "length")?;
        if declared_len != slice.len() {
            return Err(aklm_err("length field does not match the file"));
        }
        let expected_crc = read_u32_le(slice, 12);
        if verify_checksum {
            let actual_crc = crc32(&slice[16..]);
            if actual_crc != expected_crc {
                return Err(CoreError::ChecksumMismatch {
                    format: "AKLM",
                    expected: expected_crc,
                    actual: actual_crc,
                });
            }
        }
        let layout = slice[6];
        let order = usize::from(slice[7]);
        let vocabulary_size = read_nonneg_usize_le(slice, 16, "vocabularySize")?;
        let section_count = read_nonneg_usize_le(slice, 24, "sectionCount")?;
        if section_count > 64 || AKLM_HEADER_LENGTH + 12 * section_count > slice.len() {
            return Err(aklm_err("bad section table"));
        }

        let mut vocab: Option<(usize, usize)> = None;
        let mut ngram: Option<(usize, usize)> = None;
        let mut char_sec: Option<(usize, usize)> = None;
        let mut top: Option<(usize, usize)> = None;
        let mut meta_offset = 0usize;
        let mut meta_length = 0usize;
        let mut mixture_weight = 1.0f32;

        for i in 0..section_count {
            let entry = AKLM_HEADER_LENGTH + 12 * i;
            let tag = &slice[entry..entry + 4];
            let offset = read_nonneg_usize_le(slice, entry + 4, "section offset")?;
            let length = read_nonneg_usize_le(slice, entry + 8, "section length")?;
            if offset.checked_add(length).is_none_or(|e| e > slice.len()) {
                return Err(aklm_err("section runs past the file"));
            }
            match tag {
                b"VOCB" => vocab = Some((offset, length)),
                b"NGRM" => ngram = Some((offset, length)),
                b"CHRM" => char_sec = Some((offset, length)),
                b"TOPU" => top = Some((offset, length)),
                b"META" => {
                    meta_offset = offset;
                    meta_length = length;
                }
                b"MIXW" => {
                    if length != 4 {
                        return Err(aklm_err("bad mixture weight section"));
                    }
                    mixture_weight = f32::from_bits(read_u32_le(slice, offset));
                    if !mixture_weight.is_finite() || mixture_weight <= 0.0 {
                        return Err(aklm_err("bad mixture weight"));
                    }
                }
                _ => {}
            }
        }

        let (vocab_base, vocab_length) = vocab.ok_or_else(|| aklm_err("missing VOCB section"))?;
        let (ngram_base, ngram_length) = ngram.ok_or_else(|| aklm_err("missing NGRM section"))?;
        let (top_base, top_length) = top.ok_or_else(|| aklm_err("missing TOPU section"))?;

        let table = NgramTable::parse(slice, ngram_base, ngram_length)?;
        if table.order != order
            || table.layout != layout
            || table.symbols as usize != vocabulary_size
        {
            return Err(aklm_err("header and n-gram table disagree"));
        }
        let chars = match char_sec {
            Some((off, len)) => Some(NgramTable::parse(slice, off, len)?),
            None => None,
        };

        if vocab_length < 20 || top_length < 4 {
            return Err(aklm_err("section too short"));
        }
        let word_count = read_nonneg_usize_le(slice, vocab_base, "wordCount")?;
        let block_size = read_nonneg_usize_le(slice, vocab_base + 4, "blockSize")?;
        let block_count = read_nonneg_usize_le(slice, vocab_base + 8, "blockCount")?;
        let pool_length = read_nonneg_usize_le(slice, vocab_base + 12, "poolLength")?;
        let form_count = read_nonneg_usize_le(slice, vocab_base + 16, "formCount")?;

        let expected_blocks = if word_count == 0 {
            0
        } else {
            word_count.div_ceil(block_size.max(1))
        };
        let min_vocab_bytes =
            20u64 + 4u64 * (block_count as u64) + (pool_length as u64) + 7u64 * (form_count as u64);
        if word_count.checked_add(SPECIAL_COUNT as usize) != Some(vocabulary_size)
            || !(1..=256).contains(&block_size)
            || block_count != expected_blocks
            || min_vocab_bytes > vocab_length as u64
        {
            return Err(aklm_err("bad vocabulary section"));
        }

        let top_count = read_nonneg_usize_le(slice, top_base, "topCount")?;
        if 4u64 + 3u64 * (top_count as u64) > top_length as u64 {
            return Err(aklm_err("bad unigram list"));
        }
        // Validate top unigram ids are valid vocabulary ids.
        for i in 0..top_count {
            let wid = read_u24_le(slice, top_base + 4 + 3 * i) as usize;
            if wid >= vocabulary_size {
                return Err(aklm_err("top unigram id out of vocabulary range"));
            }
        }

        let block_table = vocab_base + 20;
        let pool = block_table + 4 * block_count;
        let pool_end = pool + pool_length;
        let form_ids = pool_end;
        let form_offsets = form_ids + 3 * form_count;
        let form_data = form_offsets + 4 * form_count;
        let vocab_end = vocab_base + vocab_length;

        // Validate block table offsets and form offsets to guarantee panic-free lookups.
        for b in 0..block_count {
            let rel = read_nonneg_usize_le(slice, block_table + 4 * b, "vocab block offset")?;
            if rel >= pool_length {
                return Err(aklm_err("vocab block offset out of range"));
            }
        }
        for f in 0..form_count {
            let rel = read_nonneg_usize_le(slice, form_offsets + 4 * f, "form offset")?;
            let pos = form_data
                .checked_add(rel)
                .ok_or_else(|| aklm_err("form offset overflow"))?;
            if pos >= vocab_end {
                return Err(aklm_err("form offset out of range"));
            }
            let sz = usize::from(slice[pos]);
            if pos + 1 + sz > vocab_end {
                return Err(aklm_err("form entry exceeds vocab section"));
            }
        }

        let start_state = if table.order > 1 {
            table.trim(slice, u64::from(BEGIN_ID + 1))
        } else {
            0
        };

        Ok(Self {
            data: bytes,
            table,
            chars,
            vocab_end,
            top_base,
            meta_offset,
            meta_length,
            mixture_weight,
            start_state,
            word_count,
            block_size,
            block_count,
            block_table,
            pool,
            pool_end,
            form_count,
            form_ids,
            form_offsets,
            form_data,
            top_count,
        })
    }

    pub fn ngram_count(&self, k: usize) -> usize {
        if (1..=self.table.order).contains(&k) {
            self.table.count[k]
        } else {
            0
        }
    }

    pub fn layout(&self) -> u8 {
        self.table.layout
    }

    pub fn character_order(&self) -> u8 {
        self.chars.as_ref().map_or(0, |c| c.order as u8)
    }

    pub fn mixture_weight(&self) -> f32 {
        self.mixture_weight
    }

    pub fn metadata_json(&self) -> String {
        String::from_utf8_lossy(&self.data[self.meta_offset..self.meta_offset + self.meta_length])
            .into_owned()
    }

    /// `ln P(end of sentence | state)` (`NepaliLanguageModel.logProbEnd`).
    pub fn log_prob_end(&self, state: u64) -> f32 {
        self.table.log_prob(self.data.as_slice(), state, END_ID)
    }

    /// `ln P(spelling of word | <unk>)` (`AksharNgramLanguageModel.spellingLogProb`).
    pub fn spelling_log_prob(&self, word: &str) -> f32 {
        let Some(model) = &self.chars else {
            return 0.0;
        };
        let slice = self.data.as_slice();
        let mut history = u64::from(CHAR_BEGIN + 1);
        let mut total = 0.0f32;
        for c in word.chars() {
            if c == ZWJ || c == ZWNJ {
                continue;
            }
            let mut symbol = if matches!(c, '\u{0900}'..='\u{097F}') {
                CHAR_FIRST + (c as u32 - 0x0900)
            } else {
                CHAR_UNKNOWN
            };
            if symbol >= model.symbols {
                symbol = CHAR_UNKNOWN;
            }
            total += model.log_prob(slice, history, symbol);
            history = model.push(history, symbol);
        }
        total + model.log_prob(slice, history, CHAR_END)
    }

    fn compare_head(&self, block: usize, key: &[i32]) -> i32 {
        let slice = self.data.as_slice();
        let pos = self.pool + read_u32_le(slice, self.block_table + 4 * block) as usize;
        if pos >= self.pool_end {
            return 1;
        }
        let head_len = usize::from(slice[pos]);
        if pos + 1 + head_len > self.pool_end {
            return 1;
        }
        let common = head_len.min(key.len());
        for i in 0..common {
            let diff = i32::from(slice[pos + 1 + i] as i8) - key[i];
            if diff != 0 {
                return diff;
            }
        }
        (head_len as i32) - (key.len() as i32)
    }

    fn word_id_codes(&self, key_codes: &[i32]) -> u32 {
        let size = key_codes.len();
        if size == 0 || self.block_count == 0 {
            return UNKNOWN_ID;
        }

        let mut low = 0usize;
        let mut high = self.block_count - 1;
        while low < high {
            let mid = (low + high + 1) >> 1;
            if self.compare_head(mid, key_codes) <= 0 {
                low = mid;
            } else {
                high = mid - 1;
            }
        }

        let slice = self.data.as_slice();
        let mut pos = self.pool + read_u32_le(slice, self.block_table + 4 * low) as usize;
        if pos >= self.pool_end {
            return UNKNOWN_ID;
        }
        let head_len = usize::from(slice[pos]);
        if pos + 1 + head_len > self.pool_end {
            return UNKNOWN_ID;
        }
        let mut matched = 0usize;
        while matched < head_len
            && matched < size
            && i32::from(slice[pos + 1 + matched] as i8) == key_codes[matched]
        {
            matched += 1;
        }
        if matched == head_len && matched == size {
            return SPECIAL_COUNT + (low * self.block_size) as u32;
        }
        if matched < head_len
            && (matched == size || i32::from(slice[pos + 1 + matched] as i8) > key_codes[matched])
        {
            return UNKNOWN_ID;
        }
        pos += 1 + head_len;
        let entries = self.block_size.min(self.word_count - low * self.block_size);
        for i in 1..entries {
            if pos + 2 > self.pool_end {
                return UNKNOWN_ID;
            }
            let shared = usize::from(slice[pos]);
            let suf_len = usize::from(slice[pos + 1]);
            let suffix = pos + 2;
            if suffix + suf_len > self.pool_end {
                return UNKNOWN_ID;
            }
            pos = suffix + suf_len;
            if shared > matched {
                continue;
            }
            if shared < matched {
                return UNKNOWN_ID;
            }
            let mut j = 0usize;
            let mut q = matched;
            while j < suf_len && q < size && i32::from(slice[suffix + j] as i8) == key_codes[q] {
                j += 1;
                q += 1;
            }
            if j == suf_len {
                if q == size {
                    return SPECIAL_COUNT + (low * self.block_size + i) as u32;
                }
                matched = q;
                continue;
            }
            if q == size || i32::from(slice[suffix + j] as i8) > key_codes[q] {
                return UNKNOWN_ID;
            }
            matched = q;
        }
        UNKNOWN_ID
    }

    fn predict_into(&self, state: u64, ids: &mut [u32], scores: &mut [f32]) -> Vec<LmPrediction> {
        let limit = ids.len();
        let slice = self.data.as_slice();
        let mut found = 0usize;

        let mut seen_order = [0usize; MAX_ORDER];
        let mut seen_low = [0usize; MAX_ORDER];
        let mut seen_high = [0usize; MAX_ORDER];
        let mut seen = 0usize;

        let mut backoff = 0.0f32;
        let mut size = history_size(state).min(self.table.order.saturating_sub(1));
        while size > 0 {
            if let Some(node) = self.table.find_node(slice, state, size) {
                let k = size + 1;
                let low = self.table.begin(slice, size, node);
                let high = self.table.begin(slice, size, node + 1);
                for entry in low..high {
                    let score = backoff + self.table.log_prob_at(slice, k, entry);
                    if found == limit && score < scores[limit - 1] {
                        continue;
                    }
                    let word = self.table.word(slice, k, entry);
                    if word < SPECIAL_COUNT
                        || self.is_seen_in_ranges(word, seen, &seen_order, &seen_low, &seen_high)
                    {
                        continue;
                    }
                    found = insert_prediction(ids, scores, found, limit, word, score);
                }
                if high > low {
                    seen_order[seen] = k;
                    seen_low[seen] = low;
                    seen_high[seen] = high;
                    seen += 1;
                }
                backoff += self.table.log_bow_at(slice, size, node);
            }
            size -= 1;
        }

        // Unigrams from sorted TOPU list.
        let mut exhausted = true;
        for i in 0..self.top_count {
            let word = read_u24_le(slice, self.top_base + 4 + 3 * i);
            let score = backoff + self.table.log_prob_at(slice, 1, word as usize);
            if found == limit && score < scores[limit - 1] {
                exhausted = false;
                break;
            }
            if self.is_seen_in_ranges(word, seen, &seen_order, &seen_low, &seen_high) {
                continue;
            }
            found = insert_prediction(ids, scores, found, limit, word, score);
        }

        if exhausted && self.top_count < self.word_count {
            for word in SPECIAL_COUNT..self.table.symbols {
                let score = backoff + self.table.log_prob_at(slice, 1, word as usize);
                if found == limit && score < scores[limit - 1] {
                    continue;
                }
                if self.is_seen_in_ranges(word, seen, &seen_order, &seen_low, &seen_high)
                    || ids[..found].contains(&word)
                {
                    continue;
                }
                found = insert_prediction(ids, scores, found, limit, word, score);
            }
        }

        let mut out = Vec::with_capacity(found);
        for i in 0..found {
            if let Some(word) = self.word_of(ids[i]) {
                out.push(LmPrediction {
                    word_id: ids[i],
                    word,
                    log_prob: scores[i],
                });
            }
        }
        out
    }

    fn is_seen_in_ranges(
        &self,
        word: u32,
        seen: usize,
        orders: &[usize; MAX_ORDER],
        lows: &[usize; MAX_ORDER],
        highs: &[usize; MAX_ORDER],
    ) -> bool {
        let slice = self.data.as_slice();
        for s in 0..seen {
            let k = orders[s];
            let mut low = lows[s];
            let high_excl = highs[s];
            if low >= high_excl {
                continue;
            }
            let mut high = high_excl - 1;
            while low <= high {
                let mid = low + ((high - low) >> 1);
                let value = self.table.word(slice, k, mid);
                if value < word {
                    low = mid + 1;
                } else if value > word {
                    if mid == 0 {
                        break;
                    }
                    high = mid - 1;
                } else {
                    return true;
                }
            }
        }
        false
    }
}

impl LanguageModelStore for AklmModel {
    fn order(&self) -> u8 {
        self.table.order as u8
    }

    fn vocabulary_size(&self) -> usize {
        self.table.symbols as usize
    }

    fn start_state(&self) -> u64 {
        self.start_state
    }

    fn size_bytes(&self) -> usize {
        self.data.len()
    }

    fn word_id(&self, word: &str) -> u32 {
        let Some(first) = word.chars().next() else {
            return UNKNOWN_ID;
        };
        if !is_lm_word_letter(first) && first != ZWJ && first != ZWNJ {
            return class_id(word);
        }
        let mut stack_codes = [0i32; 64];
        let mut len = 0usize;
        let mut heap_codes: Option<Vec<i32>> = None;
        let mut saw_joiner = false;
        for c in word.chars() {
            if c == ZWJ || c == ZWNJ {
                saw_joiner = true;
                continue;
            }
            if !saw_joiner && !matches!(c, '\u{0900}'..='\u{097F}') {
                return UNKNOWN_ID;
            }
            let code = (c as i32) - 0x0900;
            if let Some(vec) = &mut heap_codes {
                vec.push(code);
            } else if len < stack_codes.len() {
                stack_codes[len] = code;
                len += 1;
            } else {
                let mut vec = Vec::with_capacity(len + 16);
                vec.extend_from_slice(&stack_codes);
                vec.push(code);
                heap_codes = Some(vec);
            }
        }
        match &heap_codes {
            Some(vec) => self.word_id_codes(vec),
            None => self.word_id_codes(&stack_codes[..len]),
        }
    }

    fn word_of(&self, id: u32) -> Option<String> {
        if id < SPECIAL_COUNT || (id as usize) >= self.vocabulary_size() {
            return None;
        }
        let slice = self.data.as_slice();
        if self.form_count > 0 {
            let mut low = 0usize;
            let mut high = self.form_count - 1;
            while low <= high {
                let mid = low + ((high - low) >> 1);
                let value = read_u24_le(slice, self.form_ids + 3 * mid);
                if value < id {
                    low = mid + 1;
                } else if value > id {
                    if mid == 0 {
                        break;
                    }
                    high = mid - 1;
                } else {
                    let pos =
                        self.form_data + read_u32_le(slice, self.form_offsets + 4 * mid) as usize;
                    if pos >= self.vocab_end {
                        return None;
                    }
                    let sz = usize::from(slice[pos]);
                    if pos + 1 + sz > self.vocab_end {
                        return None;
                    }
                    let mut out = String::with_capacity(sz * 3);
                    for i in 0..sz {
                        out.push(decode_aklm_char(slice[pos + 1 + i])?);
                    }
                    return Some(out);
                }
            }
        }

        let index = (id - SPECIAL_COUNT) as usize;
        let block = index / self.block_size;
        if block >= self.block_count {
            return None;
        }
        let mut pos = self.pool + read_u32_le(slice, self.block_table + 4 * block) as usize;
        if pos >= self.pool_end {
            return None;
        }
        let mut buf = [0u8; MAX_KEY_LENGTH];
        let mut size = usize::from(slice[pos]);
        if size > MAX_KEY_LENGTH || pos + 1 + size > self.pool_end {
            return None;
        }
        buf[..size].copy_from_slice(&slice[pos + 1..pos + 1 + size]);
        pos += 1 + size;

        for _ in 0..(index % self.block_size) {
            if pos + 2 > self.pool_end {
                return None;
            }
            let shared = usize::from(slice[pos]);
            let suf_len = usize::from(slice[pos + 1]);
            if shared > size
                || shared + suf_len > MAX_KEY_LENGTH
                || pos + 2 + suf_len > self.pool_end
            {
                return None;
            }
            buf[shared..shared + suf_len].copy_from_slice(&slice[pos + 2..pos + 2 + suf_len]);
            size = shared + suf_len;
            pos += 2 + suf_len;
        }

        let mut out = String::with_capacity(size * 3);
        for &code in &buf[..size] {
            out.push(decode_aklm_char(code)?);
        }
        Some(out)
    }

    fn next_state(&self, state: u64, word_id: u32) -> u64 {
        if self.table.order <= 1 {
            return 0;
        }
        let id = if (word_id as usize) >= self.vocabulary_size() {
            UNKNOWN_ID
        } else {
            word_id
        };
        let pushed = self.table.push(state, id);
        self.table.trim(self.data.as_slice(), pushed)
    }

    fn log_prob(&self, state: u64, word_id: u32) -> f32 {
        let id = if (word_id as usize) >= self.vocabulary_size() {
            UNKNOWN_ID
        } else {
            word_id
        };
        self.table.log_prob(self.data.as_slice(), state, id)
    }

    fn log_prob_end(&self, state: u64) -> f32 {
        AklmModel::log_prob_end(self, state)
    }

    fn unknown_word_log_prob(&self, state: u64, word: &str) -> f32 {
        self.table.log_prob(self.data.as_slice(), state, UNKNOWN_ID) + self.spelling_log_prob(word)
    }

    fn predict(&self, state: u64, limit: usize) -> Vec<LmPrediction> {
        if limit == 0 {
            return Vec::new();
        }
        if limit <= 64 {
            let mut ids = [0u32; 64];
            let mut scores = [0.0f32; 64];
            return self.predict_into(state, &mut ids[..limit], &mut scores[..limit]);
        }
        let mut ids = vec![0u32; limit];
        let mut scores = vec![0.0f32; limit];
        self.predict_into(state, &mut ids, &mut scores)
    }
}

fn class_id(word: &str) -> u32 {
    if word.starts_with('<') {
        return match word {
            NUMBER_TOKEN => NUMBER_ID,
            FOREIGN_TOKEN => FOREIGN_ID,
            _ => UNKNOWN_ID,
        };
    }
    let mut digits = 0usize;
    let mut letters = 0usize;
    for c in word.chars() {
        if is_lm_digit(c) {
            digits += 1;
        } else if is_lm_number_separator(c) && digits > 0 {
            // ok
        } else if is_lm_foreign_letter(c) {
            letters += 1;
        } else if c == '\'' && letters > 0 {
            // ok
        } else {
            return UNKNOWN_ID;
        }
    }
    if digits > 0 && letters == 0 {
        NUMBER_ID
    } else if letters > 0 && digits == 0 {
        FOREIGN_ID
    } else {
        UNKNOWN_ID
    }
}

#[inline]
fn decode_aklm_char(code: u8) -> Option<char> {
    match code {
        0x80 => Some(ZWNJ),
        0x81 => Some(ZWJ),
        c if c < 0x80 => char::from_u32(0x0900 + u32::from(c)),
        _ => None,
    }
}

fn insert_prediction(
    ids: &mut [u32],
    scores: &mut [f32],
    found: usize,
    limit: usize,
    word: u32,
    score: f32,
) -> usize {
    let mut pos = found;
    while pos > 0 && (scores[pos - 1] < score || (scores[pos - 1] == score && ids[pos - 1] > word))
    {
        pos -= 1;
    }
    if pos >= limit {
        return found;
    }
    let last = if found < limit { found } else { limit - 1 };
    for i in (pos + 1..=last).rev() {
        ids[i] = ids[i - 1];
        scores[i] = scores[i - 1];
    }
    ids[pos] = word;
    scores[pos] = score;
    if found < limit {
        found + 1
    } else {
        found
    }
}

// -----------------------------------------------------------------------------
// MixtureLanguageModel (mirrors lm/AksharMixtureLanguageModel.kt)
// -----------------------------------------------------------------------------

/// Weighted probability mixture of multiple [`AklmModel`] instances
/// (`lm/AksharMixtureLanguageModel.kt`).
pub struct MixtureLanguageModel {
    models: Vec<AklmModel>,
    log_weights: Vec<f32>,
    to_model: Vec<Vec<u32>>,
    to_union: Vec<Vec<u32>>,
    vocabulary_size: usize,
    order: u8,
    start_state: u64,
    history_mask: u64,
    size_bytes: usize,
    spelling: Vec<OnceLock<Vec<AtomicU32>>>,
}

impl MixtureLanguageModel {
    /// Builds a mixture model over `models` with optional custom positive `weights`.
    pub fn of(models: Vec<AklmModel>, weights: Option<&[f32]>) -> CoreResult<Self> {
        if models.is_empty() {
            return Err(CoreError::InvalidArgument(
                "a mixture needs at least one model",
            ));
        }
        if let Some(w) = weights {
            if w.len() != models.len() {
                return Err(CoreError::InvalidArgument("one weight per model is needed"));
            }
        }
        let raw: Vec<f32> = (0..models.len())
            .map(|i| weights.map_or_else(|| models[i].mixture_weight(), |w| w[i]))
            .collect();
        let mut sum = 0.0f64;
        for &v in &raw {
            if !v.is_finite() || v <= 0.0 {
                return Err(CoreError::InvalidArgument(
                    "weights must be finite positive numbers",
                ));
            }
            sum += f64::from(v);
        }
        let log_weights: Vec<f32> = raw
            .iter()
            .map(|&v| (f64::from(v) / sum).ln() as f32)
            .collect();

        let count = models.len();
        let mut next = vec![SPECIAL_COUNT; count];
        let mut keys: Vec<Option<String>> =
            (0..count).map(|m| key_at(&models[m], next[m])).collect();
        let mut to_union: Vec<Vec<u32>> = (0..count)
            .map(|m| {
                let vs = models[m].vocabulary_size();
                (0..vs as u32)
                    .map(|id| if id < SPECIAL_COUNT { id } else { 0 })
                    .collect()
            })
            .collect();
        let mut chunks: Vec<Vec<u32>> = Vec::new();
        let mut union = SPECIAL_COUNT;

        loop {
            let mut smallest: Option<&str> = None;
            for key_opt in &keys {
                let Some(key) = key_opt.as_deref() else {
                    continue;
                };
                if smallest.is_none_or(|s| utf16_cmp(key, s) == std::cmp::Ordering::Less) {
                    smallest = Some(key);
                }
            }
            let Some(smallest_str) = smallest.map(str::to_owned) else {
                break;
            };
            if union > MAX_SYMBOLS {
                return Err(CoreError::CapacityExceeded(
                    "the union vocabulary is too large",
                ));
            }
            let mut row = vec![0u32; count];
            for m in 0..count {
                if keys[m].as_deref() == Some(smallest_str.as_str()) {
                    row[m] = next[m];
                    to_union[m][next[m] as usize] = union;
                    next[m] += 1;
                    keys[m] = key_at(&models[m], next[m]);
                }
            }
            chunks.push(row);
            union += 1;
        }

        let union_usize = union as usize;
        let to_model: Vec<Vec<u32>> = (0..count)
            .map(|m| {
                (0..union_usize)
                    .map(|id| {
                        if (id as u32) < SPECIAL_COUNT {
                            id as u32
                        } else {
                            chunks[id - SPECIAL_COUNT as usize][m]
                        }
                    })
                    .collect()
            })
            .collect();

        let order = models
            .iter()
            .map(LanguageModelStore::order)
            .max()
            .unwrap_or(0);
        let start_state = if models.iter().any(|m| m.start_state() != 0) {
            u64::from(BEGIN_ID + 1)
        } else {
            0
        };
        let history_mask = if order > 1 {
            (1u64 << (SLOT_BITS * (u32::from(order) - 1))) - 1
        } else {
            0
        };
        let size_bytes = models.iter().map(LanguageModelStore::size_bytes).sum();
        let spelling = (0..count).map(|_| OnceLock::new()).collect();

        Ok(Self {
            models,
            log_weights,
            to_model,
            to_union,
            vocabulary_size: union_usize,
            order,
            start_state,
            history_mask,
            size_bytes,
            spelling,
        })
    }

    pub fn model_count(&self) -> usize {
        self.models.len()
    }

    pub fn weight(&self, index: usize) -> f32 {
        self.log_weights[index].exp()
    }

    pub fn log_prob_end(&self, state: u64) -> f32 {
        self.log_prob(state, END_ID)
    }

    fn state_of(&self, m: usize, state: u64) -> u64 {
        if state == 0 {
            return 0;
        }
        let map = &self.to_model[m];
        let mut out = 0u64;
        let mut shift = 0u32;
        let mut rest = state;
        while rest != 0 {
            let slot = (rest & SLOT_MASK) as u32;
            let own = if slot == 0 {
                0
            } else {
                let id = slot - 1;
                if id < SPECIAL_COUNT {
                    id
                } else if (id as usize) < self.vocabulary_size {
                    map[id as usize]
                } else {
                    0
                }
            };
            out |= u64::from(own + 1) << shift;
            shift += SLOT_BITS;
            rest >>= SLOT_BITS;
        }
        out
    }

    fn spelling_of(&self, m: usize, id: usize) -> f32 {
        let cache = self.spelling[m].get_or_init(|| {
            (0..self.vocabulary_size)
                .map(|_| AtomicU32::new(0))
                .collect()
        });
        let raw = cache[id].load(Ordering::Relaxed);
        if raw != 0 {
            return f32::from_bits(raw);
        }
        let word = self.word_of(id as u32).unwrap_or_default();
        let value = self.models[m].spelling_log_prob(&word);
        if value != 0.0 {
            cache[id].store(value.to_bits(), Ordering::Relaxed);
        }
        value
    }
}

impl LanguageModelStore for MixtureLanguageModel {
    fn order(&self) -> u8 {
        self.order
    }

    fn vocabulary_size(&self) -> usize {
        self.vocabulary_size
    }

    fn start_state(&self) -> u64 {
        self.start_state
    }

    fn size_bytes(&self) -> usize {
        self.size_bytes
    }

    fn word_id(&self, word: &str) -> u32 {
        for (m, model) in self.models.iter().enumerate() {
            let id = model.word_id(word);
            if id >= SPECIAL_COUNT {
                return self.to_union[m][id as usize];
            }
            if id != UNKNOWN_ID {
                return id;
            }
        }
        UNKNOWN_ID
    }

    fn word_of(&self, id: u32) -> Option<String> {
        if id < SPECIAL_COUNT || (id as usize) >= self.vocabulary_size {
            return None;
        }
        for (m, model) in self.models.iter().enumerate() {
            let own = self.to_model[m][id as usize];
            if own != 0 {
                return model.word_of(own);
            }
        }
        None
    }

    fn next_state(&self, state: u64, word_id: u32) -> u64 {
        if self.order <= 1 {
            return 0;
        }
        let id = if (word_id as usize) >= self.vocabulary_size {
            UNKNOWN_ID
        } else {
            word_id
        };
        let mut keep = 0usize;
        for (m, model) in self.models.iter().enumerate() {
            let own = if id < SPECIAL_COUNT {
                id
            } else {
                self.to_model[m][id as usize]
            };
            let ns = model.next_state(self.state_of(m, state), own);
            let sz = history_size(ns);
            if sz > keep {
                keep = sz;
            }
        }
        if keep == 0 {
            return 0;
        }
        let pushed = ((state << SLOT_BITS) | u64::from(id + 1)) & self.history_mask;
        pushed & ((1u64 << (SLOT_BITS * keep as u32)) - 1)
    }

    fn log_prob(&self, state: u64, word_id: u32) -> f32 {
        let id = if (word_id as usize) >= self.vocabulary_size {
            UNKNOWN_ID
        } else {
            word_id
        };
        let mut total = f32::NEG_INFINITY;
        for (m, model) in self.models.iter().enumerate() {
            let history = self.state_of(m, state);
            let score = if id < SPECIAL_COUNT {
                model.log_prob(history, id)
            } else {
                let own = self.to_model[m][id as usize];
                if own != 0 {
                    model.log_prob(history, own)
                } else {
                    model.log_prob(history, UNKNOWN_ID) + self.spelling_of(m, id as usize)
                }
            };
            total = log_add(total, self.log_weights[m] + score);
        }
        total
    }

    fn log_prob_end(&self, state: u64) -> f32 {
        MixtureLanguageModel::log_prob_end(self, state)
    }

    fn unknown_word_log_prob(&self, state: u64, word: &str) -> f32 {
        let mut total = f32::NEG_INFINITY;
        for (m, model) in self.models.iter().enumerate() {
            let history = self.state_of(m, state);
            total = log_add(
                total,
                self.log_weights[m] + model.unknown_word_log_prob(history, word),
            );
        }
        total
    }

    fn predict(&self, state: u64, limit: usize) -> Vec<LmPrediction> {
        if limit == 0 {
            return Vec::new();
        }
        let wanted = if self.models.len() == 1 {
            limit
        } else {
            limit * PROPOSAL_FACTOR + PROPOSAL_EXTRA
        };
        let mut ids: Vec<u32> = Vec::with_capacity(wanted * self.models.len());
        for (m, model) in self.models.iter().enumerate() {
            for proposal in model.predict(self.state_of(m, state), wanted) {
                let id = self.to_union[m][proposal.word_id as usize];
                if !ids.contains(&id) {
                    ids.push(id);
                }
            }
        }
        let found = ids.len();
        let scores: Vec<f32> = ids.iter().map(|&id| self.log_prob(state, id)).collect();
        let mut out = Vec::with_capacity(limit.min(found));
        let mut used = vec![false; found];
        for _ in 0..found {
            if out.len() == limit {
                break;
            }
            let mut best: Option<usize> = None;
            for i in 0..found {
                if used[i] {
                    continue;
                }
                let better = match best {
                    None => true,
                    Some(b) => scores[i] > scores[b] || (scores[i] == scores[b] && ids[i] < ids[b]),
                };
                if better {
                    best = Some(i);
                }
            }
            let Some(b) = best else {
                break;
            };
            used[b] = true;
            if let Some(word) = self.word_of(ids[b]) {
                out.push(LmPrediction {
                    word_id: ids[b],
                    word,
                    log_prob: scores[b],
                });
            }
        }
        out
    }
}

fn key_at(model: &AklmModel, id: u32) -> Option<String> {
    if (id as usize) >= model.vocabulary_size() {
        None
    } else {
        model.word_of(id).map(|w| LmText::word_key(&w).into_owned())
    }
}

/// `ln(exp(a) + exp(b))` matching `AksharMixtureLanguageModel.logAdd`.
#[inline]
pub(crate) fn log_add(a: f32, b: f32) -> f32 {
    if a == f32::NEG_INFINITY {
        return b;
    }
    if b == f32::NEG_INFINITY {
        return a;
    }
    let (high, low) = if a > b { (a, b) } else { (b, a) };
    high + (1.0f64 + f64::from(low - high).exp()).ln() as f32
}

// -----------------------------------------------------------------------------
// NepaliTypingLanguageModel (mirrors lm/NepaliTypingLanguageModel.kt)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ModelNextWordRule {
    LexiconWords,
    AnyModelWord,
}

#[derive(Debug, Clone, PartialEq)]
pub struct TypingLanguageModelConfig {
    pub fill_next_words: bool,
    pub next_word_rule: ModelNextWordRule,
    pub next_word_needs_seen_context: bool,
    pub next_word_scan: usize,
    pub roman_context_weight: f64,
    pub roman_context_cap: f64,
    pub roman_context_candidates: usize,
    pub replacement_margin: f64,
}

impl Default for TypingLanguageModelConfig {
    fn default() -> Self {
        Self {
            fill_next_words: true,
            next_word_rule: ModelNextWordRule::LexiconWords,
            next_word_needs_seen_context: true,
            next_word_scan: 48,
            roman_context_weight: 0.0,
            roman_context_cap: 4.0,
            roman_context_candidates: 16,
            replacement_margin: 0.0,
        }
    }
}

/// Typing-side wrapper around a [`LanguageModelStore`] (`NepaliTypingLanguageModel.kt`).
pub struct TypingLanguageModel<'a> {
    pub model: &'a dyn LanguageModelStore,
    pub config: TypingLanguageModelConfig,
}

impl<'a> TypingLanguageModel<'a> {
    pub const NO_HISTORY: u64 = 0;

    pub fn new(model: &'a dyn LanguageModelStore, config: TypingLanguageModelConfig) -> Self {
        Self { model, config }
    }

    pub fn state_after(&self, previous_previous: Option<&str>, previous: Option<&str>) -> u64 {
        let mut state = Self::NO_HISTORY;
        let Some(prev) = previous else {
            return state;
        };
        if let Some(pp) = previous_previous {
            state = self.model.next_state(state, self.id_of(pp));
        }
        self.model.next_state(state, self.id_of(prev))
    }

    fn id_of(&self, word: &str) -> u32 {
        let norm = normalize_devanagari(word.trim());
        self.model.word_id(norm.as_ref())
    }

    pub fn context_evidence(&self, state: u64, word: &str) -> f64 {
        if state == Self::NO_HISTORY {
            return 0.0;
        }
        let id = self.model.word_id(word);
        if id == UNKNOWN_ID {
            return 0.0;
        }
        let lift = self.model.log_prob(state, id) - self.model.log_prob(Self::NO_HISTORY, id);
        if lift > 0.0 {
            f64::from(lift)
        } else {
            0.0
        }
    }

    pub fn add_context_evidence(
        &self,
        scores: &mut HashMap<String, f64>,
        previous: Option<&str>,
        previous_previous: Option<&str>,
    ) {
        let weight = self.config.roman_context_weight;
        if weight <= 0.0 || previous.is_none() || scores.len() < 2 {
            return;
        }
        let state = self.state_after(previous_previous, previous);
        if state == Self::NO_HISTORY {
            return;
        }
        let cap = self.config.roman_context_cap;
        let mut ranked: Vec<(String, f64)> = scores.iter().map(|(k, &v)| (k.clone(), v)).collect();
        ranked.sort_by(|a, b| b.1.total_cmp(&a.1).then_with(|| utf16_cmp(&a.0, &b.0)));
        for (word, _) in ranked
            .into_iter()
            .take(self.config.roman_context_candidates)
        {
            if !contains_devanagari(&word) {
                continue;
            }
            let evidence = self.context_evidence(state, &word).min(cap);
            if evidence > 0.0 {
                if let Some(entry) = scores.get_mut(&word) {
                    *entry += weight * evidence;
                }
            }
        }
    }

    pub fn replacement_stands(
        &self,
        typed: &str,
        replacement: &str,
        previous: Option<&str>,
        previous_previous: Option<&str>,
    ) -> bool {
        let state = self.state_after(previous_previous, previous);
        let gain = self.log_prob_of(state, replacement) - self.log_prob_of(state, typed);
        f64::from(gain) >= self.config.replacement_margin
    }

    #[allow(clippy::too_many_arguments)]
    pub fn fill_next_words(
        &self,
        offered: &[Candidate],
        max_candidates: usize,
        previous: &str,
        previous_previous: Option<&str>,
        lexicon: &dyn NepaliLexiconStore,
        morphology: &dyn MorphologyAnalyzer,
        overlay: Option<&dyn OverlayView>,
        allow_offensive: bool,
    ) -> Vec<Candidate> {
        if !self.config.fill_next_words || offered.len() >= max_candidates {
            return offered.to_vec();
        }
        let state = self.state_after(previous_previous, Some(previous));
        if self.config.next_word_needs_seen_context && state == Self::NO_HISTORY {
            return offered.to_vec();
        }
        let mut out: Option<Vec<Candidate>> = None;
        let mut ceiling = offered.last().map_or(1.0, |c| c.confidence);
        for pred in self.model.predict(state, self.config.next_word_scan) {
            let word = &pred.word;
            if !LmText::is_model_word(word) {
                continue;
            }
            if offered.iter().any(|c| c.text == *word)
                || out
                    .as_ref()
                    .is_some_and(|v| v.iter().any(|c| c.text == *word))
            {
                continue;
            }
            if overlay.is_some_and(|o| o.is_blocked(word)) {
                continue;
            }
            let rec = morphology.recognise(word, lexicon, overlay, false, false);
            let use_opt = morphology.candidate_use_of(
                &rec,
                lexicon,
                LexiconFeature::NextWordPrediction,
                allow_offensive,
            );
            match use_opt {
                None => {
                    if self.config.next_word_rule != ModelNextWordRule::AnyModelWord {
                        continue;
                    }
                }
                Some(u) if u < CandidateUse::Penalized => continue,
                Some(_) => {}
            }
            ceiling = ceiling.min(f64::from(pred.log_prob).exp());
            let filled = out.get_or_insert_with(|| offered.to_vec());
            filled.push(Candidate {
                text: pred.word,
                secondary_text: None,
                raw_typed_text: None,
                confidence: ceiling,
                kind: CandidateKind::Word,
                is_auto_commit: false,
                is_verbatim: false,
                is_eligible_for_user_removal: true,
            });
            if filled.len() >= max_candidates {
                break;
            }
        }
        out.unwrap_or_else(|| offered.to_vec())
    }

    fn log_prob_of(&self, state: u64, word: &str) -> f32 {
        let id = self.model.word_id(word);
        if id == UNKNOWN_ID {
            self.model.unknown_word_log_prob(state, word)
        } else {
            self.model.log_prob(state, id)
        }
    }
}

// -----------------------------------------------------------------------------
// Low-level LE readers & error helpers
// -----------------------------------------------------------------------------

fn aklm_err(detail: impl Into<String>) -> CoreError {
    CoreError::InvalidFormat {
        format: "AKLM",
        detail: detail.into(),
    }
}

#[inline]
fn read_u16_le(buf: &[u8], off: usize) -> u16 {
    u16::from_le_bytes([buf[off], buf[off + 1]])
}

#[inline]
fn read_u24_le(buf: &[u8], off: usize) -> u32 {
    u32::from(buf[off]) | (u32::from(buf[off + 1]) << 8) | (u32::from(buf[off + 2]) << 16)
}

#[inline]
fn read_u32_le(buf: &[u8], off: usize) -> u32 {
    u32::from_le_bytes([buf[off], buf[off + 1], buf[off + 2], buf[off + 3]])
}

#[inline]
fn read_i32_le(buf: &[u8], off: usize) -> i32 {
    i32::from_le_bytes([buf[off], buf[off + 1], buf[off + 2], buf[off + 3]])
}

fn read_nonneg_usize_le(buf: &[u8], off: usize, field: &str) -> CoreResult<usize> {
    let v = read_i32_le(buf, off);
    if v < 0 {
        return Err(aklm_err(format!("negative {field}: {v}")));
    }
    usize::try_from(v as u32).map_err(|_| aklm_err(format!("{field} exceeds platform usize")))
}

fn checked_base_plus_i32(base: usize, delta: i32) -> CoreResult<usize> {
    if delta < 0 {
        return Err(aklm_err("negative section-relative offset"));
    }
    let d = usize::try_from(delta as u32).map_err(|_| aklm_err("offset exceeds platform usize"))?;
    base.checked_add(d)
        .ok_or_else(|| aklm_err("section offset overflow"))
}
