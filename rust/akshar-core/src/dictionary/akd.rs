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

//! Compact, zero-materialization `AKD1` v1 binary lexicon reader and encoder,
//! mirrored from `AksharBinaryLexicon.kt`.

use std::collections::{BTreeMap, HashMap};
use std::sync::Arc;

use crate::dictionary::eligibility::{merge_flags, EligibilityTable};
use crate::dictionary::text::{
    crc32, loose_key, normalize_devanagari, romanize, skeleton, utf16_cmp,
};
use crate::error::{CoreError, CoreResult};
use crate::types::{
    Bytes, CandidateUse, EligibilityConfig, LexiconEntry, LexiconFeature, FLAG_EXTENDED_VOCABULARY,
};

pub const HEADER_SIZE: usize = 48;
pub const FORMAT_VERSION: u16 = 1;
pub const DEFAULT_BLOCK_SIZE: u16 = 16;

pub const HEADER_FLAG_ROMAN_INDEX: u32 = 1;
pub const HEADER_FLAG_SKELETON_INDEX: u32 = 2;
pub const HEADER_FLAG_MWE_TABLE: u32 = 4;
pub const HEADER_FLAG_DEVA_SKELETON_INDEX: u32 = 8;
pub const HEADER_FLAG_RECOGNITION_TAIL: u32 = 16;

/// Tier UNVERIFIED with extended bit (`(7 << 4) | 4`).
pub const RECOGNITION_TAIL_FLAGS: u8 = (7 << 4) | 4;

/// Weight assigned to a recognition-tail-only word.
pub const RECOGNITION_TAIL_WEIGHT: u16 = 1;

pub const MAX_FREQUENCY: u16 = 1000;

const TAIL_FINAL: u32 = 1 << 23;
const TAIL_LAST: u32 = 1 << 22;
const TAIL_TARGET_MASK: u32 = (1 << 22) - 1;
const TAIL_SECTION_HEADER: usize = 12;

/// One dictionary row used for TSV loading and `AKD1` encoding (`DictionaryRow`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DictionaryRow {
    pub word: String,
    pub frequency: u16,
    pub flags: u8,
}

impl DictionaryRow {
    pub const fn is_extended_vocabulary(&self) -> bool {
        (self.flags & FLAG_EXTENDED_VOCABULARY) != 0
    }
}

#[derive(Debug, Clone)]
struct TailSection {
    word_count: usize,
    transitions_start: usize,
    transition_count: usize,
    root: usize,
}

#[derive(Debug, Clone)]
struct BlockSection {
    key_count: usize,
    data_start: usize,
    block_offsets: Arc<[u32]>,
}

/// Zero-copy `AKD1` v1 binary lexicon reader backed by [`Bytes`].
#[derive(Debug, Clone)]
pub struct AkdLexicon {
    bytes: Bytes,
    word_count: usize,
    block_size: usize,
    word_data_start: usize,
    word_block_offsets: Arc<[u32]>,
    roman_section: Option<BlockSection>,
    skeleton_section: Option<BlockSection>,
    mwe_section: Option<BlockSection>,
    deva_skeleton_section: Option<BlockSection>,
    provenance: Arc<str>,
    elig_table: EligibilityTable,
    /// Compact O(1) `(freq << 8) | flags` metadata per word id, shared across clones.
    word_meta_table: Arc<[u32]>,
    recognition_tail: Option<TailSection>,
}

impl AkdLexicon {
    /// Parses and validates an `AKD1` v1 image without materializing per-word strings.
    pub fn from_bytes(bytes: Bytes, verify_checksum: bool) -> CoreResult<Self> {
        let slice = bytes.as_slice();
        if slice.len() < HEADER_SIZE {
            return Err(CoreError::InvalidFormat {
                format: "AKD1",
                detail: format!(
                    "payload too small: {} bytes (min {})",
                    slice.len(),
                    HEADER_SIZE
                ),
            });
        }
        if &slice[0..4] != b"AKD1" {
            return Err(CoreError::InvalidFormat {
                format: "AKD1",
                detail: String::from("invalid magic header"),
            });
        }
        let version = read_u16_be(slice, 4);
        if version != FORMAT_VERSION {
            return Err(CoreError::InvalidFormat {
                format: "AKD1",
                detail: format!("unsupported version: {version} (expected {FORMAT_VERSION})"),
            });
        }
        let block_size = usize::from(read_u16_be(slice, 6));
        if block_size < 1 {
            return Err(CoreError::InvalidFormat {
                format: "AKD1",
                detail: format!("invalid blockSize: {block_size}"),
            });
        }
        let header_flags = read_u32_be(slice, 8);
        let word_count = read_u32_checked(slice, 12, "wordCount")?;
        let word_section_offset = read_u32_checked(slice, 16, "wordSectionOffset")?;
        let roman_section_offset = read_u32_checked(slice, 20, "romanSectionOffset")?;
        let skeleton_section_offset = read_u32_checked(slice, 24, "skeletonSectionOffset")?;
        let mwe_section_offset = read_u32_checked(slice, 28, "mweSectionOffset")?;
        let deva_skeleton_section_offset =
            read_u32_checked(slice, 32, "devaSkeletonSectionOffset")?;
        let provenance_offset = read_u32_checked(slice, 36, "provenanceOffset")?;
        let expected_crc = read_u32_be(slice, 40);
        let tail_section_offset = read_u32_checked(slice, 44, "recognitionTailOffset")?;

        if verify_checksum {
            let actual_crc = crc32(&slice[HEADER_SIZE..]);
            if actual_crc != expected_crc {
                return Err(CoreError::ChecksumMismatch {
                    format: "AKD1",
                    expected: expected_crc,
                    actual: actual_crc,
                });
            }
        }

        // Section 1: Word table (mandatory).
        if word_section_offset < HEADER_SIZE || word_section_offset + 4 > slice.len() {
            return Err(CoreError::InvalidFormat {
                format: "AKD1",
                detail: format!("invalid wordSectionOffset: {word_section_offset}"),
            });
        }
        let word_block_count = read_u32_checked(slice, word_section_offset, "wordBlockCount")?;
        let expected_word_blocks = if word_count == 0 {
            0
        } else {
            word_count.div_ceil(block_size)
        };
        if word_block_count != expected_word_blocks {
            return Err(CoreError::InvalidFormat {
                format: "AKD1",
                detail: format!(
                    "wordBlockCount mismatch: {word_block_count} (expected {expected_word_blocks})"
                ),
            });
        }
        let table_bytes = word_block_count
            .checked_mul(4)
            .ok_or_else(|| invalid_fmt("wordBlockCount overflow"))?;
        let word_data_start = word_section_offset
            .checked_add(4)
            .and_then(|v| v.checked_add(table_bytes))
            .ok_or_else(|| invalid_fmt("wordDataStart overflow"))?;
        if word_data_start > slice.len() {
            return Err(invalid_fmt("word block offset table exceeds buffer"));
        }
        let word_block_offsets = read_block_offsets(
            slice,
            word_section_offset + 4,
            word_block_count,
            word_data_start,
        )?;

        let roman_section = parse_optional_section(
            slice,
            roman_section_offset,
            block_size,
            (header_flags & HEADER_FLAG_ROMAN_INDEX) != 0,
            "roman",
        )?;
        let skeleton_section = parse_optional_section(
            slice,
            skeleton_section_offset,
            block_size,
            (header_flags & HEADER_FLAG_SKELETON_INDEX) != 0,
            "skeleton",
        )?;
        let mwe_section = parse_optional_section(
            slice,
            mwe_section_offset,
            block_size,
            (header_flags & HEADER_FLAG_MWE_TABLE) != 0,
            "mwe",
        )?;
        let deva_skeleton_section = parse_optional_section(
            slice,
            deva_skeleton_section_offset,
            block_size,
            (header_flags & HEADER_FLAG_DEVA_SKELETON_INDEX) != 0,
            "devaSkeleton",
        )?;

        let provenance = if provenance_offset == 0 {
            Arc::from("")
        } else {
            if provenance_offset < HEADER_SIZE || provenance_offset + 2 > slice.len() {
                return Err(invalid_fmt(format!(
                    "invalid provenanceOffset: {provenance_offset}"
                )));
            }
            let prov_len = usize::from(read_u16_be(slice, provenance_offset));
            let prov_end = provenance_offset
                .checked_add(2)
                .and_then(|v| v.checked_add(prov_len))
                .ok_or_else(|| invalid_fmt("provenance overflow"))?;
            if prov_end > slice.len() {
                return Err(invalid_fmt("provenance exceeds buffer"));
            }
            let prov_str = std::str::from_utf8(&slice[provenance_offset + 2..prov_end])
                .map_err(|_| invalid_fmt("provenance is not valid UTF-8"))?;
            Arc::from(prov_str)
        };

        let has_tail = (header_flags & HEADER_FLAG_RECOGNITION_TAIL) != 0;
        if has_tail != (tail_section_offset != 0) {
            return Err(invalid_fmt("recognition tail flag and offset disagree"));
        }
        let recognition_tail = if has_tail {
            Some(parse_tail_section(slice, tail_section_offset)?)
        } else {
            None
        };

        // Build and validate word_meta_table in a single linear pass so corrupted word blocks
        // are caught at load time and lookups never need lazy initialization or locking.
        let word_meta_table = build_word_meta_table(
            slice,
            word_count,
            block_size,
            word_data_start,
            &word_block_offsets,
        )?;

        Ok(Self {
            bytes,
            word_count,
            block_size,
            word_data_start,
            word_block_offsets: Arc::from(word_block_offsets),
            roman_section,
            skeleton_section,
            mwe_section,
            deva_skeleton_section,
            provenance,
            elig_table: EligibilityTable::from_tiers_enabled(true),
            word_meta_table: Arc::from(word_meta_table),
            recognition_tail,
        })
    }

    /// Returns a cheap clone sharing bytes and metadata under another eligibility configuration.
    pub fn with_eligibility(&self, config: &EligibilityConfig) -> Self {
        let mut cloned = self.clone();
        cloned.elig_table = EligibilityTable::new(config);
        cloned
    }

    pub fn word_count(&self) -> usize {
        self.word_count
    }

    pub fn recognition_tail_count(&self) -> usize {
        self.recognition_tail.as_ref().map_or(0, |t| t.word_count)
    }

    pub fn roman_key_count(&self) -> usize {
        self.roman_section.as_ref().map_or(0, |s| s.key_count)
    }

    pub fn skeleton_key_count(&self) -> usize {
        self.skeleton_section.as_ref().map_or(0, |s| s.key_count)
    }

    pub fn mwe_key_count(&self) -> usize {
        self.mwe_section.as_ref().map_or(0, |s| s.key_count)
    }

    pub fn deva_skeleton_key_count(&self) -> usize {
        self.deva_skeleton_section
            .as_ref()
            .map_or(0, |s| s.key_count)
    }

    pub fn byte_size(&self) -> usize {
        self.bytes.len()
    }

    pub fn provenance(&self) -> &str {
        &self.provenance
    }

    /// `true` when `word` is in the word table or in the recognition tail.
    pub fn contains(&self, word: &str) -> bool {
        self.word_id(word).is_some() || self.in_recognition_tail(word)
    }

    /// `true` when the word table holds a record (weight and flags) for `word`.
    pub fn has_record(&self, word: &str) -> bool {
        self.word_id(word).is_some()
    }

    /// `true` when `word` is in the recognition tail automaton.
    pub fn in_recognition_tail(&self, word: &str) -> bool {
        let Some(tail) = &self.recognition_tail else {
            return false;
        };
        if word.is_empty() {
            return false;
        }
        let canonical = normalize_devanagari(word);
        self.tail_contains(tail, canonical.as_ref())
    }

    fn tail_contains(&self, tail: &TailSection, word: &str) -> bool {
        let slice = self.bytes.as_slice();
        let mut state = tail.root;
        let mut ends = false;
        for ch in word.chars() {
            let Some(label) = tail_label(ch) else {
                return false;
            };
            if state == 0 {
                return false;
            }
            let mut at = state;
            loop {
                if at >= tail.transition_count {
                    return false;
                }
                let offset = tail.transitions_start + 4 * at;
                if offset + 4 > slice.len() {
                    return false;
                }
                let transition = read_u32_be(slice, offset);
                if (transition >> 24) == u32::from(label) {
                    ends = (transition & TAIL_FINAL) != 0;
                    state = (transition & TAIL_TARGET_MASK) as usize;
                    break;
                }
                if (transition & TAIL_LAST) != 0 {
                    return false;
                }
                at += 1;
            }
        }
        ends
    }

    /// Returns the 0-based word id of `word`, or `None` if absent.
    pub fn word_id(&self, word: &str) -> Option<u32> {
        if word.is_empty() || self.word_count == 0 {
            return None;
        }
        let canonical = normalize_devanagari(word);
        self.find_word_id_utf8(canonical.as_bytes())
    }

    /// Returns `(flags, is_record)` in one lookup (`true` = word table, `false` = recognition tail).
    pub(crate) fn flags_with_record_flag(&self, word: &str) -> Option<(u8, bool)> {
        if word.is_empty() {
            return None;
        }
        let canonical = normalize_devanagari(word);
        if self.word_count > 0 {
            if let Some(id) = self.find_word_id_utf8(canonical.as_bytes()) {
                return Some(((self.word_meta_table[id as usize] & 0xFF) as u8, true));
            }
        }
        if let Some(tail) = &self.recognition_tail {
            if self.tail_contains(tail, canonical.as_ref()) {
                return Some((RECOGNITION_TAIL_FLAGS, false));
            }
        }
        None
    }

    /// Returns the flags byte of `word` (including recognition tail), or `None` when absent.
    pub fn flags_of(&self, word: &str) -> Option<u8> {
        self.flags_with_record_flag(word).map(|(f, _)| f)
    }

    /// Returns `(entry, is_record)` in one lookup (`true` = word table, `false` = recognition tail).
    pub(crate) fn entry_with_record_flag(&self, word: &str) -> Option<(LexiconEntry, bool)> {
        if word.is_empty() || (self.word_count == 0 && self.recognition_tail.is_none()) {
            return None;
        }
        let canonical = normalize_devanagari(word);
        if self.word_count > 0 {
            if let Some(id) = self.find_word_id_utf8(canonical.as_bytes()) {
                let meta = self.word_meta_table[id as usize];
                return Some((
                    LexiconEntry {
                        word: canonical.into_owned(),
                        frequency: (meta >> 8) as u16,
                        aliases: Vec::new(),
                        flags: (meta & 0xFF) as u8,
                    },
                    true,
                ));
            }
        }
        if let Some(tail) = &self.recognition_tail {
            if self.tail_contains(tail, canonical.as_ref()) {
                return Some((
                    LexiconEntry {
                        word: canonical.into_owned(),
                        frequency: RECOGNITION_TAIL_WEIGHT,
                        aliases: Vec::new(),
                        flags: RECOGNITION_TAIL_FLAGS,
                    },
                    false,
                ));
            }
        }
        None
    }

    /// Returns the decoded [`LexiconEntry`] for `word`, or `None` if absent.
    pub fn entry(&self, word: &str) -> Option<LexiconEntry> {
        self.entry_with_record_flag(word).map(|(e, _)| e)
    }

    /// Decodes and returns the [`LexiconEntry`] at `word_id`, or `None` if out of bounds or corrupt.
    pub fn entry_at(&self, word_id: u32) -> Option<LexiconEntry> {
        let idx = word_id as usize;
        if idx >= self.word_count {
            return None;
        }
        let mut stack = [0u8; 256];
        let mut heap = Vec::new();
        self.decode_entry_fast(idx, &mut stack, &mut heap)
    }

    /// Up to `limit` entries that `GlideTyping` may produce, ordinary first by weight, then penalized.
    pub fn top_entries(&self, limit: usize, allow_offensive: bool) -> Vec<LexiconEntry> {
        let max_freq = usize::from(MAX_FREQUENCY);
        let mut offsets = [-1i32; 256];
        for (flags, slot) in offsets.iter_mut().enumerate() {
            *slot = match self
                .elig_table
                .of(LexiconFeature::GlideTyping, flags as u8, allow_offensive)
                .candidate_use
            {
                CandidateUse::Normal => max_freq as i32,
                CandidateUse::Penalized => 0,
                CandidateUse::ExactOnly | CandidateUse::Never => -1,
            };
        }
        self.select_by_score(limit, max_freq * 2, |freq, flags| {
            let off = offsets[usize::from(flags)];
            if off < 0 {
                None
            } else {
                Some(usize::from(freq) + off as usize)
            }
        })
    }

    /// Entries swipe typing can decode with weight `>= min_frequency`, ordered by weight then class.
    pub fn swipe_entries(
        &self,
        limit: usize,
        min_frequency: u16,
        allow_offensive: bool,
    ) -> Vec<LexiconEntry> {
        let mut bits = [-1i8; 256];
        for (flags, slot) in bits.iter_mut().enumerate() {
            *slot = match self
                .elig_table
                .of(LexiconFeature::GlideTyping, flags as u8, allow_offensive)
                .candidate_use
            {
                CandidateUse::Normal => 1,
                CandidateUse::Penalized => 0,
                CandidateUse::ExactOnly | CandidateUse::Never => -1,
            };
        }
        self.select_by_score(limit, usize::from(MAX_FREQUENCY) * 2 + 1, |freq, flags| {
            let bit = bits[usize::from(flags)];
            if bit < 0 || freq < min_frequency {
                None
            } else {
                Some(usize::from(freq) * 2 + bit as usize)
            }
        })
    }

    fn select_by_score<F>(&self, limit: usize, max_score: usize, score: F) -> Vec<LexiconEntry>
    where
        F: Fn(u16, u8) -> Option<usize>,
    {
        if limit == 0 || self.word_count == 0 {
            return Vec::new();
        }
        let meta = &*self.word_meta_table;
        let cap = limit.min(self.word_count);
        let mut stack_counts = [0usize; 2002];
        let mut stack_offsets = [0usize; 2002];
        let mut heap_counts = Vec::new();
        let mut heap_offsets = Vec::new();
        let (counts, offsets): (&mut [usize], &mut [usize]) = if max_score < stack_counts.len() {
            (
                &mut stack_counts[..=max_score],
                &mut stack_offsets[..=max_score],
            )
        } else {
            heap_counts.resize(max_score + 1, 0);
            heap_offsets.resize(max_score + 1, 0);
            (heap_counts.as_mut_slice(), heap_offsets.as_mut_slice())
        };
        let mut total_matching = 0usize;
        for &packed in meta {
            let freq = ((packed >> 8) as u16).clamp(1, MAX_FREQUENCY);
            let flags = (packed & 0xFF) as u8;
            if let Some(s) = score(freq, flags) {
                counts[s] += 1;
                total_matching += 1;
            }
        }
        if total_matching == 0 {
            return Vec::new();
        }
        let take = cap.min(total_matching);
        let mut remaining = take;
        let mut min_score = max_score;
        while min_score > 0 && remaining > counts[min_score] {
            remaining -= counts[min_score];
            min_score -= 1;
        }
        let mut cursor = 0usize;
        for s in (min_score..=max_score).rev() {
            offsets[s] = cursor;
            cursor += if s > min_score { counts[s] } else { remaining };
        }
        let mut selected_ids = vec![0usize; take];
        let mut ties_allowed = remaining;
        for (id, &packed) in meta.iter().enumerate() {
            let freq = ((packed >> 8) as u16).clamp(1, MAX_FREQUENCY);
            let flags = (packed & 0xFF) as u8;
            let Some(s) = score(freq, flags) else {
                continue;
            };
            if s > min_score {
                selected_ids[offsets[s]] = id;
                offsets[s] += 1;
            } else if s == min_score && ties_allowed > 0 {
                selected_ids[offsets[s]] = id;
                offsets[s] += 1;
                ties_allowed -= 1;
            }
        }
        let mut out = Vec::with_capacity(take);
        let mut stack = [0u8; 256];
        let mut heap = Vec::new();
        for id in selected_ids {
            if let Some(entry) = self.decode_entry_fast(id, &mut stack, &mut heap) {
                out.push(entry);
            }
        }
        out
    }

    /// Up to `limit` entries starting with `prefix`, ranked by rank class, weight, and word.
    pub fn words_with_prefix(&self, prefix: &str, limit: usize) -> Vec<LexiconEntry> {
        if prefix.is_empty() || limit == 0 || self.word_count == 0 {
            return Vec::new();
        }
        let canonical = normalize_devanagari(prefix);
        let p_bytes = canonical.as_bytes();
        let p_len = p_bytes.len();
        let slice = self.bytes.as_slice();
        let start_block =
            self.find_first_prefix_block(self.word_data_start, &self.word_block_offsets, p_bytes);
        let cap = limit.min(self.word_count);
        let mut best_meta = RankedTopK::new(cap);
        let mut worst_packed = u64::MAX;
        let block_count = self.word_block_offsets.len();

        'outer: for b in start_block..block_count {
            let mut pos = self.word_data_start + self.word_block_offsets[b] as usize;
            let entries_in_block = self.block_size.min(self.word_count - b * self.block_size);
            let base_word_id = b * self.block_size;
            let mut match_len = 0usize;

            for j in 0..entries_in_block {
                let matched = if j == 0 {
                    let Some((len, next_pos)) = read_uvarint(slice, pos) else {
                        break 'outer;
                    };
                    pos = next_pos;
                    if len > slice.len().saturating_sub(pos) {
                        break 'outer;
                    }
                    let mut m = 0usize;
                    let min_len = len.min(p_len);
                    while m < min_len && slice[pos + m] == p_bytes[m] {
                        m += 1;
                    }
                    match_len = m;
                    let is_match = if m == p_len {
                        true
                    } else if m < min_len && slice[pos + m] > p_bytes[m] {
                        break 'outer;
                    } else {
                        false
                    };
                    pos += len;
                    is_match
                } else {
                    let Some((shared, p1)) = read_uvarint(slice, pos) else {
                        break 'outer;
                    };
                    let Some((suf_len, p2)) = read_uvarint(slice, p1) else {
                        break 'outer;
                    };
                    pos = p2;
                    if suf_len > slice.len().saturating_sub(pos) {
                        break 'outer;
                    }
                    let is_match = if match_len == p_len {
                        if shared >= p_len {
                            true
                        } else {
                            break 'outer;
                        }
                    } else if shared > match_len {
                        false
                    } else if shared < match_len {
                        break 'outer;
                    } else {
                        let mut k = 0usize;
                        let rem_p = p_len - shared;
                        let min_rem = suf_len.min(rem_p);
                        while k < min_rem && slice[pos + k] == p_bytes[shared + k] {
                            k += 1;
                        }
                        match_len = shared + k;
                        if match_len == p_len {
                            true
                        } else if k < min_rem && slice[pos + k] > p_bytes[shared + k] {
                            break 'outer;
                        } else {
                            false
                        }
                    };
                    pos += suf_len;
                    is_match
                };

                if slice.len().saturating_sub(pos) < 3 {
                    break 'outer;
                }
                if matched {
                    let freq = read_u16_be(slice, pos).clamp(1, MAX_FREQUENCY);
                    let flags = slice[pos + 2];
                    let packed = pack_ranked_meta(
                        self.elig_table.rank_class(flags),
                        freq,
                        (base_word_id + j) as u32,
                    );
                    if packed < worst_packed {
                        best_meta.insert(packed);
                        worst_packed = best_meta.worst();
                    }
                }
                pos += 3;
            }
        }

        self.decode_ranked_list(best_meta.as_slice())
    }

    /// Exact lookup in the Romanized loose-key posting index.
    pub fn lookup_roman_loose_key(&self, loose_key: &str, limit: usize) -> Vec<LexiconEntry> {
        let Some(sec) = &self.roman_section else {
            return Vec::new();
        };
        self.lookup_posting_section(sec, loose_key, limit)
    }

    /// Exact lookup in the Romanized consonant-skeleton posting index.
    pub fn lookup_roman_skeleton(&self, skeleton: &str, limit: usize) -> Vec<LexiconEntry> {
        let Some(sec) = &self.skeleton_section else {
            return Vec::new();
        };
        self.lookup_posting_section(sec, skeleton, limit)
    }

    /// Prefix lookup over Romanized loose keys (`romanPrefixEntriesInternal`).
    pub fn roman_prefix_entries(
        &self,
        loose_key_prefix: &str,
        limit: usize,
        strictly_longer: bool,
    ) -> Vec<LexiconEntry> {
        let Some(sec) = &self.roman_section else {
            return Vec::new();
        };
        if loose_key_prefix.is_empty() || limit == 0 || sec.key_count == 0 || self.word_count == 0 {
            return Vec::new();
        }
        let p_bytes = loose_key_prefix.as_bytes();
        let p_len = p_bytes.len();
        let slice = self.bytes.as_slice();
        let start_block = self.find_first_prefix_block(sec.data_start, &sec.block_offsets, p_bytes);
        let cap = limit.min(self.word_count);
        let mut best_meta = RankedTopK::new(cap);
        let mut worst_packed = u64::MAX;
        let block_count = sec.block_offsets.len();

        'outer: for b in start_block..block_count {
            let mut pos = sec.data_start + sec.block_offsets[b] as usize;
            let entries_in_block = self.block_size.min(sec.key_count - b * self.block_size);
            let mut match_len = 0usize;

            for j in 0..entries_in_block {
                let (cur_len, matched) = if j == 0 {
                    let Some((len, next_pos)) = read_uvarint(slice, pos) else {
                        break 'outer;
                    };
                    pos = next_pos;
                    if len > slice.len().saturating_sub(pos) {
                        break 'outer;
                    }
                    let mut m = 0usize;
                    let min_len = len.min(p_len);
                    while m < min_len && slice[pos + m] == p_bytes[m] {
                        m += 1;
                    }
                    match_len = m;
                    let is_match = if m == p_len {
                        true
                    } else if m < min_len && slice[pos + m] > p_bytes[m] {
                        break 'outer;
                    } else {
                        false
                    };
                    pos += len;
                    (len, is_match)
                } else {
                    let Some((shared, p1)) = read_uvarint(slice, pos) else {
                        break 'outer;
                    };
                    let Some((suf_len, p2)) = read_uvarint(slice, p1) else {
                        break 'outer;
                    };
                    pos = p2;
                    if suf_len > slice.len().saturating_sub(pos) {
                        break 'outer;
                    }
                    let is_match = if match_len == p_len {
                        if shared >= p_len {
                            true
                        } else {
                            break 'outer;
                        }
                    } else if shared > match_len {
                        false
                    } else if shared < match_len {
                        break 'outer;
                    } else {
                        let mut k = 0usize;
                        let rem_p = p_len - shared;
                        let min_rem = suf_len.min(rem_p);
                        while k < min_rem && slice[pos + k] == p_bytes[shared + k] {
                            k += 1;
                        }
                        match_len = shared + k;
                        if match_len == p_len {
                            true
                        } else if k < min_rem && slice[pos + k] > p_bytes[shared + k] {
                            break 'outer;
                        } else {
                            false
                        }
                    };
                    pos += suf_len;
                    (shared.saturating_add(suf_len), is_match)
                };

                let Some((posting_count, next_pos)) = read_uvarint(slice, pos) else {
                    break 'outer;
                };
                pos = next_pos;

                if !matched || (strictly_longer && cur_len <= p_len) {
                    let Some(skipped) = skip_uvarints(slice, pos, posting_count) else {
                        break 'outer;
                    };
                    pos = skipped;
                    continue;
                }

                let mut word_id = 0usize;
                for p_idx in 0..posting_count {
                    let Some((delta, next_p)) = read_uvarint(slice, pos) else {
                        break 'outer;
                    };
                    pos = next_p;
                    word_id = if p_idx == 0 {
                        delta
                    } else {
                        word_id.saturating_add(delta)
                    };
                    if word_id < self.word_count {
                        let packed_word = self.word_meta_table[word_id];
                        let freq = (packed_word >> 8) as u16;
                        let flags = (packed_word & 0xFF) as u8;
                        let ranked = pack_ranked_meta(
                            self.elig_table.rank_class(flags),
                            freq,
                            word_id as u32,
                        );
                        if ranked >= worst_packed {
                            continue;
                        }
                        if !best_meta.contains_word_id(word_id) {
                            best_meta.insert(ranked);
                            worst_packed = best_meta.worst();
                        }
                    }
                }
            }
        }

        self.decode_ranked_list(best_meta.as_slice())
    }

    /// Exact lookup in the Devanagari phonetic-skeleton posting index.
    pub fn lookup_devanagari_skeleton(&self, skeleton: &str, limit: usize) -> Vec<LexiconEntry> {
        let Some(sec) = &self.deva_skeleton_section else {
            return Vec::new();
        };
        self.lookup_posting_section(sec, skeleton, limit)
    }

    /// Multi-word expression continuations following `first_word`, strongest first.
    pub fn mwe_next_words(&self, first_word: &str, limit: usize) -> Vec<(String, u16)> {
        let Some(sec) = &self.mwe_section else {
            return Vec::new();
        };
        if first_word.is_empty() || limit == 0 || sec.key_count == 0 {
            return Vec::new();
        }
        let canonical = normalize_devanagari(first_word);
        let q_bytes = canonical.as_bytes();
        let q_len = q_bytes.len();
        let Some(block_idx) =
            self.find_candidate_block(sec.data_start, &sec.block_offsets, q_bytes)
        else {
            return Vec::new();
        };
        let slice = self.bytes.as_slice();
        let mut pos = sec.data_start + sec.block_offsets[block_idx] as usize;
        let entries_in_block = self
            .block_size
            .min(sec.key_count - block_idx * self.block_size);
        let mut match_len = 0usize;

        for j in 0..entries_in_block {
            let cmp = if j == 0 {
                let Some((len, next_pos)) = read_uvarint(slice, pos) else {
                    return Vec::new();
                };
                pos = next_pos;
                if len > slice.len().saturating_sub(pos) {
                    return Vec::new();
                }
                let mut m = 0usize;
                let min_len = len.min(q_len);
                while m < min_len && slice[pos + m] == q_bytes[m] {
                    m += 1;
                }
                match_len = m;
                let c = if m == len && m == q_len {
                    0
                } else if m == q_len || (m < min_len && slice[pos + m] > q_bytes[m]) {
                    1
                } else {
                    -1
                };
                pos += len;
                c
            } else {
                let Some((shared, p1)) = read_uvarint(slice, pos) else {
                    return Vec::new();
                };
                let Some((suf_len, p2)) = read_uvarint(slice, p1) else {
                    return Vec::new();
                };
                pos = p2;
                if suf_len > slice.len().saturating_sub(pos) {
                    return Vec::new();
                }
                let c = if shared > match_len {
                    -1
                } else if shared < match_len {
                    1
                } else {
                    let mut k = 0usize;
                    let rem_q = q_len - shared;
                    let min_rem = suf_len.min(rem_q);
                    while k < min_rem && slice[pos + k] == q_bytes[shared + k] {
                        k += 1;
                    }
                    match_len = shared + k;
                    if k == suf_len && k == rem_q {
                        0
                    } else if k == rem_q || (k < min_rem && slice[pos + k] > q_bytes[shared + k]) {
                        1
                    } else {
                        -1
                    }
                };
                pos += suf_len;
                c
            };

            let Some((target_count, next_pos)) = read_uvarint(slice, pos) else {
                return Vec::new();
            };
            pos = next_pos;

            if cmp == 0 {
                let mut targets = Vec::with_capacity(target_count.min(64));
                for _ in 0..target_count {
                    let Some((t_len, p1)) = read_uvarint(slice, pos) else {
                        return Vec::new();
                    };
                    if t_len >= slice.len().saturating_sub(p1) {
                        return Vec::new();
                    }
                    let target_word = String::from_utf8_lossy(&slice[p1..p1 + t_len]).into_owned();
                    let weight = u16::from(slice[p1 + t_len]);
                    pos = p1 + t_len + 1;
                    targets.push((target_word, weight));
                }
                targets.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| utf16_cmp(&a.0, &b.0)));
                targets.truncate(limit);
                return targets;
            }
            if cmp > 0 {
                return Vec::new();
            }
            for _ in 0..target_count {
                let Some((t_len, p1)) = read_uvarint(slice, pos) else {
                    return Vec::new();
                };
                let Some(next_p) = p1.checked_add(t_len).and_then(|v| v.checked_add(1)) else {
                    return Vec::new();
                };
                if next_p > slice.len() {
                    return Vec::new();
                }
                pos = next_p;
            }
        }
        Vec::new()
    }

    // -------------------------------------------------------------------------
    // Internal search & decoding primitives
    // -------------------------------------------------------------------------

    fn find_word_id_utf8(&self, query: &[u8]) -> Option<u32> {
        let block_count = self.word_block_offsets.len();
        if block_count == 0 {
            return None;
        }
        let mut lo = 0usize;
        let mut hi = block_count - 1;
        let mut block_idx: Option<usize> = None;
        while lo <= hi {
            let mid = lo + ((hi - lo) >> 1);
            let cmp = self.compare_block_anchor(
                self.word_data_start + self.word_block_offsets[mid] as usize,
                query,
            )?;
            if cmp == 0 {
                return Some((mid * self.block_size) as u32);
            }
            if cmp < 0 {
                block_idx = Some(mid);
                lo = mid + 1;
            } else if mid == 0 {
                break;
            } else {
                hi = mid - 1;
            }
        }
        let block_idx = block_idx?;
        let slice = self.bytes.as_slice();
        let mut pos = self.word_data_start + self.word_block_offsets[block_idx] as usize;
        let entries_in_block = self
            .block_size
            .min(self.word_count - block_idx * self.block_size);
        let q_len = query.len();
        let mut match_len = 0usize;

        for j in 0..entries_in_block {
            if j == 0 {
                let (len, p1) = read_uvarint(slice, pos)?;
                if len > slice.len().saturating_sub(p1).saturating_sub(3) {
                    return None;
                }
                let mut m = 0usize;
                let min_len = len.min(q_len);
                while m < min_len && slice[p1 + m] == query[m] {
                    m += 1;
                }
                match_len = m;
                pos = p1 + len + 3;
            } else {
                let (shared, p1) = read_uvarint(slice, pos)?;
                let (suf_len, p2) = read_uvarint(slice, p1)?;
                if suf_len > slice.len().saturating_sub(p2).saturating_sub(3) {
                    return None;
                }
                if shared < match_len {
                    return None;
                }
                if shared == match_len {
                    let mut k = 0usize;
                    let rem_q = q_len - shared;
                    let min_rem = suf_len.min(rem_q);
                    while k < min_rem && slice[p2 + k] == query[shared + k] {
                        k += 1;
                    }
                    match_len = shared + k;
                    if k == suf_len && k == rem_q {
                        return Some((block_idx * self.block_size + j) as u32);
                    }
                    if k == rem_q || (k < min_rem && slice[p2 + k] > query[shared + k]) {
                        return None;
                    }
                }
                pos = p2 + suf_len + 3;
            }
        }
        None
    }

    fn lookup_posting_section(
        &self,
        sec: &BlockSection,
        query_key: &str,
        limit: usize,
    ) -> Vec<LexiconEntry> {
        if query_key.is_empty() || limit == 0 || sec.key_count == 0 || self.word_count == 0 {
            return Vec::new();
        }
        let q_bytes = query_key.as_bytes();
        let q_len = q_bytes.len();
        let Some(block_idx) =
            self.find_candidate_block(sec.data_start, &sec.block_offsets, q_bytes)
        else {
            return Vec::new();
        };
        let slice = self.bytes.as_slice();
        let mut pos = sec.data_start + sec.block_offsets[block_idx] as usize;
        let entries_in_block = self
            .block_size
            .min(sec.key_count - block_idx * self.block_size);
        let mut match_len = 0usize;

        for j in 0..entries_in_block {
            let cmp = if j == 0 {
                let Some((len, p1)) = read_uvarint(slice, pos) else {
                    return Vec::new();
                };
                if len > slice.len().saturating_sub(p1) {
                    return Vec::new();
                }
                let mut m = 0usize;
                let min_len = len.min(q_len);
                while m < min_len && slice[p1 + m] == q_bytes[m] {
                    m += 1;
                }
                match_len = m;
                let c = if m == len && m == q_len {
                    0
                } else if m == q_len || (m < min_len && slice[p1 + m] > q_bytes[m]) {
                    1
                } else {
                    -1
                };
                pos = p1 + len;
                c
            } else {
                let Some((shared, p1)) = read_uvarint(slice, pos) else {
                    return Vec::new();
                };
                let Some((suf_len, p2)) = read_uvarint(slice, p1) else {
                    return Vec::new();
                };
                if suf_len > slice.len().saturating_sub(p2) {
                    return Vec::new();
                }
                let c = if shared > match_len {
                    -1
                } else if shared < match_len {
                    1
                } else {
                    let mut k = 0usize;
                    let rem_q = q_len - shared;
                    let min_rem = suf_len.min(rem_q);
                    while k < min_rem && slice[p2 + k] == q_bytes[shared + k] {
                        k += 1;
                    }
                    match_len = shared + k;
                    if k == suf_len && k == rem_q {
                        0
                    } else if k == rem_q || (k < min_rem && slice[p2 + k] > q_bytes[shared + k]) {
                        1
                    } else {
                        -1
                    }
                };
                pos = p2 + suf_len;
                c
            };

            let Some((posting_count, next_pos)) = read_uvarint(slice, pos) else {
                return Vec::new();
            };
            pos = next_pos;

            if cmp == 0 {
                if posting_count == 0 {
                    return Vec::new();
                }
                if posting_count == 1 {
                    let Some((word_id, _)) = read_uvarint(slice, pos) else {
                        return Vec::new();
                    };
                    if word_id < self.word_count {
                        let mut stack = [0u8; 256];
                        let mut heap = Vec::new();
                        if let Some(e) = self.decode_entry_fast(word_id, &mut stack, &mut heap) {
                            return vec![e];
                        }
                    }
                    return Vec::new();
                }
                let cap = posting_count.min(limit);
                let mut best_meta = RankedTopK::new(cap);
                let mut worst_packed = u64::MAX;
                let mut word_id = 0usize;
                for p_idx in 0..posting_count {
                    let Some((delta, next_p)) = read_uvarint(slice, pos) else {
                        break;
                    };
                    pos = next_p;
                    word_id = if p_idx == 0 {
                        delta
                    } else {
                        word_id.saturating_add(delta)
                    };
                    if word_id < self.word_count {
                        let packed_word = self.word_meta_table[word_id];
                        let freq = (packed_word >> 8) as u16;
                        let flags = (packed_word & 0xFF) as u8;
                        let ranked = pack_ranked_meta(
                            self.elig_table.rank_class(flags),
                            freq,
                            word_id as u32,
                        );
                        if ranked < worst_packed {
                            best_meta.insert(ranked);
                            worst_packed = best_meta.worst();
                        }
                    }
                }
                return self.decode_ranked_list(best_meta.as_slice());
            }
            if cmp > 0 {
                return Vec::new();
            }
            let Some(skipped) = skip_uvarints(slice, pos, posting_count) else {
                return Vec::new();
            };
            pos = skipped;
        }
        Vec::new()
    }

    fn decode_ranked_list(&self, best_meta: &[u64]) -> Vec<LexiconEntry> {
        if best_meta.is_empty() {
            return Vec::new();
        }
        let mut out = Vec::with_capacity(best_meta.len());
        let mut stack = [0u8; 256];
        let mut heap = Vec::new();
        for &packed in best_meta {
            let word_id = (packed & 0xFFFF_FFFF) as usize;
            if let Some(entry) = self.decode_entry_fast(word_id, &mut stack, &mut heap) {
                out.push(entry);
            }
        }
        out
    }

    fn decode_entry_fast(
        &self,
        word_id: usize,
        stack: &mut [u8; 256],
        heap: &mut Vec<u8>,
    ) -> Option<LexiconEntry> {
        let slice = self.bytes.as_slice();
        let block_idx = word_id / self.block_size;
        let target_j = word_id % self.block_size;
        let mut pos = self.word_data_start + (*self.word_block_offsets.get(block_idx)?) as usize;

        if target_j == 0 {
            let (len, p1) = read_uvarint(slice, pos)?;
            let meta_pos = p1.checked_add(len)?;
            if slice.len().saturating_sub(meta_pos) < 3 {
                return None;
            }
            let freq = read_u16_be(slice, meta_pos).clamp(1, MAX_FREQUENCY);
            let flags = slice[meta_pos + 2];
            let word = String::from_utf8_lossy(&slice[p1..meta_pos]).into_owned();
            return Some(LexiconEntry {
                word,
                frequency: freq,
                aliases: Vec::new(),
                flags,
            });
        }

        let mut len_cur = 0usize;
        let mut use_heap = false;
        for j in 0..=target_j {
            if j == 0 {
                let (len, p1) = read_uvarint(slice, pos)?;
                if len > slice.len().saturating_sub(p1) {
                    return None;
                }
                if len <= stack.len() {
                    stack[..len].copy_from_slice(&slice[p1..p1 + len]);
                    len_cur = len;
                } else {
                    heap.clear();
                    heap.extend_from_slice(&slice[p1..p1 + len]);
                    use_heap = true;
                }
                pos = p1 + len;
            } else {
                let (shared, p1) = read_uvarint(slice, pos)?;
                let (suf_len, p2) = read_uvarint(slice, p1)?;
                if suf_len > slice.len().saturating_sub(p2) {
                    return None;
                }
                if !use_heap {
                    if shared > len_cur {
                        return None;
                    }
                    let new_len = shared.checked_add(suf_len)?;
                    if new_len <= stack.len() {
                        stack[shared..new_len].copy_from_slice(&slice[p2..p2 + suf_len]);
                        len_cur = new_len;
                    } else {
                        heap.clear();
                        heap.extend_from_slice(&stack[..shared]);
                        heap.extend_from_slice(&slice[p2..p2 + suf_len]);
                        use_heap = true;
                    }
                } else {
                    if shared > heap.len() {
                        return None;
                    }
                    heap.truncate(shared);
                    heap.extend_from_slice(&slice[p2..p2 + suf_len]);
                }
                pos = p2 + suf_len;
            }
            if slice.len().saturating_sub(pos) < 3 {
                return None;
            }
            if j == target_j {
                let freq = read_u16_be(slice, pos).clamp(1, MAX_FREQUENCY);
                let flags = slice[pos + 2];
                let raw = if use_heap {
                    heap.as_slice()
                } else {
                    &stack[..len_cur]
                };
                let word = String::from_utf8_lossy(raw).into_owned();
                return Some(LexiconEntry {
                    word,
                    frequency: freq,
                    aliases: Vec::new(),
                    flags,
                });
            }
            pos += 3;
        }
        None
    }

    fn find_candidate_block(
        &self,
        data_start: usize,
        block_offsets: &[u32],
        query: &[u8],
    ) -> Option<usize> {
        if block_offsets.is_empty() {
            return None;
        }
        let mut lo = 0usize;
        let mut hi = block_offsets.len() - 1;
        let mut best: Option<usize> = None;
        while lo <= hi {
            let mid = lo + ((hi - lo) >> 1);
            let cmp = self.compare_block_anchor(data_start + block_offsets[mid] as usize, query)?;
            if cmp <= 0 {
                best = Some(mid);
                lo = mid + 1;
            } else if mid == 0 {
                break;
            } else {
                hi = mid - 1;
            }
        }
        best
    }

    fn find_first_prefix_block(
        &self,
        data_start: usize,
        block_offsets: &[u32],
        prefix: &[u8],
    ) -> usize {
        if block_offsets.is_empty() {
            return 0;
        }
        let mut lo = 0usize;
        let mut hi = block_offsets.len() - 1;
        let mut start_block = 0usize;
        while lo <= hi {
            let mid = lo + ((hi - lo) >> 1);
            let Some(cmp) =
                self.compare_block_anchor(data_start + block_offsets[mid] as usize, prefix)
            else {
                break;
            };
            if cmp < 0 {
                start_block = mid;
                lo = mid + 1;
            } else if cmp == 0 {
                start_block = mid;
                break;
            } else if mid == 0 {
                break;
            } else {
                hi = mid - 1;
            }
        }
        start_block
    }

    #[inline]
    fn compare_block_anchor(&self, entry_start: usize, query: &[u8]) -> Option<i32> {
        let slice = self.bytes.as_slice();
        let (len, str_start) = read_uvarint(slice, entry_start)?;
        if str_start.checked_add(len)? > slice.len() {
            return None;
        }
        let anchor = &slice[str_start..str_start + len];
        Some(match anchor.cmp(query) {
            std::cmp::Ordering::Less => -1,
            std::cmp::Ordering::Equal => 0,
            std::cmp::Ordering::Greater => 1,
        })
    }
}

/// Label of `ch` in the recognition tail automaton (`AksharBinaryLexicon.tailLabel`).
#[inline]
pub fn tail_label(ch: char) -> Option<u8> {
    let code = ch as u32;
    match code {
        0x0900..=0x097F => Some((code - 0x0900) as u8),
        0x200C => Some(0x80),
        0x200D => Some(0x81),
        _ => None,
    }
}

/// Canonical Devanagari phonetic skeleton (`AksharBinaryLexicon.devanagariSkeleton`).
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

/// Pure-Rust `AKD1` v1 encoder for deterministic round-trip tests (`AksharBinaryLexicon.encode`).
pub fn encode_akd(
    entries: &[DictionaryRow],
    mwes: &[(String, Vec<(String, u8)>)],
    provenance: &str,
    block_size: u16,
) -> CoreResult<Vec<u8>> {
    if block_size == 0 {
        return Err(CoreError::InvalidArgument("block_size must be >= 1"));
    }
    let bs = usize::from(block_size);

    let mut dedup: HashMap<String, DictionaryRow> = HashMap::with_capacity(entries.len() * 2 + 16);
    for r in entries {
        let w = normalize_devanagari(r.word.trim()).into_owned();
        if w.is_empty() {
            continue;
        }
        let freq = r.frequency.clamp(1, MAX_FREQUENCY);
        let flags = r.flags;
        match dedup.get_mut(&w) {
            None => {
                dedup.insert(
                    w.clone(),
                    DictionaryRow {
                        word: w,
                        frequency: freq,
                        flags,
                    },
                );
            }
            Some(old) => {
                let both_ext =
                    old.is_extended_vocabulary() && (flags & FLAG_EXTENDED_VOCABULARY) != 0;
                old.frequency = old.frequency.max(freq);
                old.flags = merge_flags(old.flags, flags, both_ext);
            }
        }
    }

    let mut sorted_words: Vec<DictionaryRow> = dedup.into_values().collect();
    sorted_words.sort_by(|a, b| a.word.as_bytes().cmp(b.word.as_bytes()));

    let mut roman_map: BTreeMap<String, Vec<usize>> = BTreeMap::new();
    let mut skeleton_map: BTreeMap<String, Vec<usize>> = BTreeMap::new();
    let mut deva_skeleton_map: BTreeMap<String, Vec<usize>> = BTreeMap::new();

    for (word_id, item) in sorted_words.iter().enumerate() {
        let roman = romanize(&item.word);
        let loose = loose_key(&roman);
        if !loose.is_empty() {
            roman_map.entry(loose.clone()).or_default().push(word_id);
            let sk = skeleton(&loose);
            if !sk.is_empty() {
                let list = skeleton_map.entry(sk).or_default();
                if list.last() != Some(&word_id) {
                    list.push(word_id);
                }
            }
        }
        let dsk = devanagari_skeleton(&item.word);
        if !dsk.is_empty() {
            let list = deva_skeleton_map.entry(dsk).or_default();
            if list.last() != Some(&word_id) {
                list.push(word_id);
            }
        }
    }

    let mut mwe_map: BTreeMap<String, BTreeMap<String, u8>> = BTreeMap::new();
    for (raw_first, raw_targets) in mwes {
        let first = normalize_devanagari(raw_first.trim()).into_owned();
        if first.is_empty() {
            continue;
        }
        for (raw_target, raw_weight) in raw_targets {
            let target = normalize_devanagari(raw_target.trim()).into_owned();
            if target.is_empty() {
                continue;
            }
            let w = (*raw_weight).max(1);
            let entry = mwe_map
                .entry(first.clone())
                .or_default()
                .entry(target)
                .or_insert(0);
            *entry = (*entry).max(w);
        }
    }

    let mut payload = Vec::with_capacity(256.max(sorted_words.len() * 24));
    let mut header_flags = 0u32;

    let word_section_offset = HEADER_SIZE as u32;
    write_word_section(&mut payload, &sorted_words, bs);

    let roman_section_offset = if !roman_map.is_empty() {
        header_flags |= HEADER_FLAG_ROMAN_INDEX;
        let off = (HEADER_SIZE + payload.len()) as u32;
        write_posting_section(&mut payload, &roman_map, bs);
        off
    } else {
        0
    };

    let skeleton_section_offset = if !skeleton_map.is_empty() {
        header_flags |= HEADER_FLAG_SKELETON_INDEX;
        let off = (HEADER_SIZE + payload.len()) as u32;
        write_posting_section(&mut payload, &skeleton_map, bs);
        off
    } else {
        0
    };

    let mwe_section_offset = if !mwe_map.is_empty() {
        header_flags |= HEADER_FLAG_MWE_TABLE;
        let off = (HEADER_SIZE + payload.len()) as u32;
        write_mwe_section(&mut payload, &mwe_map, bs);
        off
    } else {
        0
    };

    let deva_skeleton_section_offset = if !deva_skeleton_map.is_empty() {
        header_flags |= HEADER_FLAG_DEVA_SKELETON_INDEX;
        let off = (HEADER_SIZE + payload.len()) as u32;
        write_posting_section(&mut payload, &deva_skeleton_map, bs);
        off
    } else {
        0
    };

    let provenance_offset = if !provenance.is_empty() {
        let prov_bytes = provenance.as_bytes();
        if prov_bytes.len() > usize::from(u16::MAX) {
            return Err(CoreError::CapacityExceeded(
                "provenance exceeds 65535 bytes",
            ));
        }
        let off = (HEADER_SIZE + payload.len()) as u32;
        payload.extend_from_slice(&(prov_bytes.len() as u16).to_be_bytes());
        payload.extend_from_slice(prov_bytes);
        off
    } else {
        0
    };

    let payload_crc = crc32(&payload);
    let mut out = Vec::with_capacity(HEADER_SIZE + payload.len());
    out.extend_from_slice(b"AKD1");
    out.extend_from_slice(&FORMAT_VERSION.to_be_bytes());
    out.extend_from_slice(&block_size.to_be_bytes());
    out.extend_from_slice(&header_flags.to_be_bytes());
    out.extend_from_slice(&(sorted_words.len() as u32).to_be_bytes());
    out.extend_from_slice(&word_section_offset.to_be_bytes());
    out.extend_from_slice(&roman_section_offset.to_be_bytes());
    out.extend_from_slice(&skeleton_section_offset.to_be_bytes());
    out.extend_from_slice(&mwe_section_offset.to_be_bytes());
    out.extend_from_slice(&deva_skeleton_section_offset.to_be_bytes());
    out.extend_from_slice(&provenance_offset.to_be_bytes());
    out.extend_from_slice(&payload_crc.to_be_bytes());
    out.extend_from_slice(&0u32.to_be_bytes());
    out.extend_from_slice(&payload);
    Ok(out)
}

/// Appends a minimal acyclic automaton recognition tail to an `AKD1` image without one
/// (`AksharBinaryLexicon.withRecognitionTail`).
pub fn with_recognition_tail(image: &[u8], words: &[&str]) -> CoreResult<Vec<u8>> {
    let base = AkdLexicon::from_bytes(Bytes::from_vec(image.to_vec()), true)?;
    if base.recognition_tail.is_some() {
        return Err(CoreError::InvalidArgument(
            "image already has a recognition tail",
        ));
    }
    let mut sorted: Vec<Vec<u8>> = Vec::new();
    for &raw in words {
        let w = normalize_devanagari(raw.trim());
        if w.is_empty() || base.word_id(w.as_ref()).is_some() {
            continue;
        }
        let mut labels = Vec::with_capacity(w.chars().count());
        let mut ok = true;
        for ch in w.chars() {
            match tail_label(ch) {
                Some(l) => labels.push(l),
                None => {
                    ok = false;
                    break;
                }
            }
        }
        if ok {
            sorted.push(labels);
        }
    }
    sorted.sort();
    sorted.dedup();
    if sorted.is_empty() {
        return Ok(image.to_vec());
    }

    let mut transitions: Vec<u32> = Vec::with_capacity(sorted.len() + 1);
    transitions.push(0);
    let mut known: HashMap<Vec<u32>, u32> = HashMap::new();

    fn build_state(
        sorted: &[Vec<u8>],
        from: usize,
        to: usize,
        depth: usize,
        transitions: &mut Vec<u32>,
        known: &mut HashMap<Vec<u32>, u32>,
    ) -> u32 {
        let mut lo = from;
        if lo < to && sorted[lo].len() == depth {
            lo += 1;
        }
        if lo >= to {
            return 0;
        }
        let mut out = Vec::new();
        let mut i = lo;
        while i < to {
            let label = sorted[i][depth];
            let mut j = i + 1;
            while j < to && sorted[j][depth] == label {
                j += 1;
            }
            let ends = if sorted[i].len() == depth + 1 {
                TAIL_FINAL
            } else {
                0
            };
            let target = build_state(sorted, i, j, depth + 1, transitions, known);
            out.push((u32::from(label) << 24) | ends | target);
            i = j;
        }
        if let Some(last) = out.last_mut() {
            *last |= TAIL_LAST;
        }
        if let Some(&existing) = known.get(&out) {
            existing
        } else {
            let at = transitions.len() as u32;
            transitions.extend_from_slice(&out);
            known.insert(out, at);
            at
        }
    }

    let root = build_state(&sorted, 0, sorted.len(), 0, &mut transitions, &mut known);
    if transitions.len() > TAIL_TARGET_MASK as usize {
        return Err(CoreError::CapacityExceeded("recognition tail too large"));
    }

    let mut out = Vec::with_capacity(image.len() + TAIL_SECTION_HEADER + transitions.len() * 4);
    out.extend_from_slice(image);
    let tail_offset = image.len() as u32;
    out.extend_from_slice(&(sorted.len() as u32).to_be_bytes());
    out.extend_from_slice(&(transitions.len() as u32).to_be_bytes());
    out.extend_from_slice(&root.to_be_bytes());
    for t in transitions {
        out.extend_from_slice(&t.to_be_bytes());
    }

    let new_flags = read_u32_be(image, 8) | HEADER_FLAG_RECOGNITION_TAIL;
    out[8..12].copy_from_slice(&new_flags.to_be_bytes());
    out[44..48].copy_from_slice(&tail_offset.to_be_bytes());
    let new_crc = crc32(&out[HEADER_SIZE..]);
    out[40..44].copy_from_slice(&new_crc.to_be_bytes());
    Ok(out)
}

// -----------------------------------------------------------------------------
// Section parsing, validation, and encoding helpers
// -----------------------------------------------------------------------------

fn invalid_fmt(detail: impl Into<String>) -> CoreError {
    CoreError::InvalidFormat {
        format: "AKD1",
        detail: detail.into(),
    }
}

#[inline]
fn read_u16_be(buf: &[u8], offset: usize) -> u16 {
    u16::from_be_bytes([buf[offset], buf[offset + 1]])
}

#[inline]
fn read_u32_be(buf: &[u8], offset: usize) -> u32 {
    u32::from_be_bytes([
        buf[offset],
        buf[offset + 1],
        buf[offset + 2],
        buf[offset + 3],
    ])
}

fn read_u32_checked(buf: &[u8], offset: usize, field: &str) -> CoreResult<usize> {
    let v = read_u32_be(buf, offset);
    if v > i32::MAX as u32 {
        return Err(invalid_fmt(format!(
            "{field} exceeds signed 32-bit range: {v}"
        )));
    }
    usize::try_from(v).map_err(|_| invalid_fmt(format!("{field} exceeds platform usize")))
}

fn parse_optional_section(
    bytes: &[u8],
    offset: usize,
    block_size: usize,
    flag_set: bool,
    name: &str,
) -> CoreResult<Option<BlockSection>> {
    if offset == 0 {
        if flag_set {
            return Err(invalid_fmt(format!(
                "header flag set for {name} section but offset is 0"
            )));
        }
        return Ok(None);
    }
    if offset < HEADER_SIZE || offset + 8 > bytes.len() {
        return Err(invalid_fmt(format!(
            "invalid {name} section offset: {offset}"
        )));
    }
    let key_count = read_u32_checked(bytes, offset, "keyCount")?;
    let block_count = read_u32_checked(bytes, offset + 4, "blockCount")?;
    let expected_blocks = if key_count == 0 {
        0
    } else {
        key_count.div_ceil(block_size)
    };
    if block_count != expected_blocks {
        return Err(invalid_fmt(format!(
            "{name} blockCount mismatch: {block_count} (expected {expected_blocks})"
        )));
    }
    let table_bytes = block_count
        .checked_mul(4)
        .ok_or_else(|| invalid_fmt(format!("{name} blockCount overflow")))?;
    let data_start = offset
        .checked_add(8)
        .and_then(|v| v.checked_add(table_bytes))
        .ok_or_else(|| invalid_fmt(format!("{name} dataStart overflow")))?;
    if data_start > bytes.len() {
        return Err(invalid_fmt(format!(
            "{name} block offset table exceeds buffer"
        )));
    }
    let offsets = read_block_offsets(bytes, offset + 8, block_count, data_start)?;
    Ok(Some(BlockSection {
        key_count,
        data_start,
        block_offsets: Arc::from(offsets),
    }))
}

fn read_block_offsets(
    bytes: &[u8],
    table_start: usize,
    block_count: usize,
    data_start: usize,
) -> CoreResult<Vec<u32>> {
    let max_rel = bytes.len() - data_start;
    let mut offsets = Vec::with_capacity(block_count);
    let mut prev: Option<usize> = None;
    for i in 0..block_count {
        let rel = read_u32_checked(bytes, table_start + i * 4, "blockOffset")?;
        if rel > max_rel || prev.is_some_and(|p| rel < p) {
            return Err(invalid_fmt(format!(
                "invalid blockOffset[{i}]={rel} (maxRel={max_rel})"
            )));
        }
        offsets.push(rel as u32);
        prev = Some(rel);
    }
    Ok(offsets)
}

fn parse_tail_section(bytes: &[u8], offset: usize) -> CoreResult<TailSection> {
    if offset < HEADER_SIZE || offset + TAIL_SECTION_HEADER > bytes.len() {
        return Err(invalid_fmt(format!(
            "invalid recognitionTailOffset: {offset}"
        )));
    }
    let count = read_u32_checked(bytes, offset, "recognitionTailWordCount")?;
    let transitions = read_u32_checked(bytes, offset + 4, "recognitionTailTransitionCount")?;
    let root = read_u32_checked(bytes, offset + 8, "recognitionTailRoot")?;
    let start = offset + TAIL_SECTION_HEADER;
    if transitions > TAIL_TARGET_MASK as usize || transitions > (bytes.len() - start) / 4 {
        return Err(invalid_fmt("recognition tail exceeds buffer"));
    }
    if count == 0 || root == 0 || root >= transitions {
        return Err(invalid_fmt(format!(
            "recognition tail invalid: {count} words, root {root} of {transitions}"
        )));
    }
    Ok(TailSection {
        word_count: count,
        transitions_start: start,
        transition_count: transitions,
        root,
    })
}

fn build_word_meta_table(
    bytes: &[u8],
    word_count: usize,
    block_size: usize,
    word_data_start: usize,
    word_block_offsets: &[u32],
) -> CoreResult<Vec<u32>> {
    let mut table = Vec::with_capacity(word_count);
    let block_count = word_block_offsets.len();
    for (b, &rel_off) in word_block_offsets.iter().enumerate().take(block_count) {
        let mut pos = word_data_start + rel_off as usize;
        let entries_in_block = block_size.min(word_count - b * block_size);
        let mut cur_len = 0usize;
        for j in 0..entries_in_block {
            if j == 0 {
                let (len, p1) =
                    read_uvarint(bytes, pos).ok_or_else(|| invalid_fmt("truncated word length"))?;
                pos = p1
                    .checked_add(len)
                    .ok_or_else(|| invalid_fmt("word length overflow"))?;
                if pos > bytes.len() {
                    return Err(invalid_fmt("word entry exceeds buffer"));
                }
                cur_len = len;
            } else {
                let (shared, p1) = read_uvarint(bytes, pos)
                    .ok_or_else(|| invalid_fmt("truncated shared prefix varint"))?;
                let (suf_len, p2) = read_uvarint(bytes, p1)
                    .ok_or_else(|| invalid_fmt("truncated suffix length varint"))?;
                if shared > cur_len {
                    return Err(invalid_fmt(
                        "front-coded shared prefix exceeds previous word",
                    ));
                }
                pos = p2
                    .checked_add(suf_len)
                    .ok_or_else(|| invalid_fmt("suffix length overflow"))?;
                if pos > bytes.len() {
                    return Err(invalid_fmt("word suffix exceeds buffer"));
                }
                cur_len = shared
                    .checked_add(suf_len)
                    .ok_or_else(|| invalid_fmt("decoded word length overflow"))?;
            }
            if pos + 3 > bytes.len() {
                return Err(invalid_fmt("truncated word metadata"));
            }
            let freq = read_u16_be(bytes, pos).clamp(1, MAX_FREQUENCY);
            let flags = bytes[pos + 2];
            pos += 3;
            table.push((u32::from(freq) << 8) | u32::from(flags));
        }
    }
    Ok(table)
}

#[inline]
fn read_uvarint(buf: &[u8], offset: usize) -> Option<(usize, usize)> {
    let b0 = *buf.get(offset)?;
    if b0 < 0x80 {
        return Some((usize::from(b0), offset + 1));
    }
    let mut pos = offset;
    let mut result = 0u32;
    let mut shift = 0u32;
    loop {
        let b = *buf.get(pos)?;
        pos += 1;
        let low = u32::from(b & 0x7F);
        if shift == 28 && low > 0x07 {
            return None;
        }
        result |= low << shift;
        if (b & 0x80) == 0 {
            return usize::try_from(result).ok().map(|v| (v, pos));
        }
        shift += 7;
        if shift >= 35 {
            return None;
        }
    }
}

#[inline]
fn skip_uvarints(buf: &[u8], mut pos: usize, mut remaining: usize) -> Option<usize> {
    while remaining > 0 {
        let b = *buf.get(pos)?;
        pos += 1;
        if (b & 0x80) == 0 {
            remaining -= 1;
        }
    }
    Some(pos)
}

#[inline]
const fn pack_ranked_meta(rank: u8, freq: u16, word_id: u32) -> u64 {
    (((rank as u64) & 0x7FFF) << 48)
        | (((0xFFFFu64 - freq as u64) & 0xFFFF) << 32)
        | (word_id as u64)
}

struct RankedTopK {
    inline: [u64; 64],
    len: usize,
    heap: Vec<u64>,
    cap: usize,
}

impl RankedTopK {
    #[inline]
    fn new(cap: usize) -> Self {
        Self {
            inline: [0u64; 64],
            len: 0,
            heap: if cap > 64 {
                Vec::with_capacity(cap.min(256))
            } else {
                Vec::new()
            },
            cap,
        }
    }

    #[inline]
    fn as_slice(&self) -> &[u64] {
        if self.cap <= 64 {
            &self.inline[..self.len]
        } else {
            self.heap.as_slice()
        }
    }

    #[inline]
    fn worst(&self) -> u64 {
        let s = self.as_slice();
        if s.len() == self.cap && self.cap > 0 {
            s[self.cap - 1]
        } else {
            u64::MAX
        }
    }

    #[inline]
    fn contains_word_id(&self, word_id: usize) -> bool {
        self.as_slice()
            .iter()
            .any(|&m| (m & 0xFFFF_FFFF) as usize == word_id)
    }

    #[inline]
    fn insert(&mut self, packed: u64) {
        let limit = self.cap;
        if limit == 0 {
            return;
        }
        if limit <= 64 {
            if self.len >= limit && packed >= self.inline[limit - 1] {
                return;
            }
            let mut pos = if self.len < limit {
                let p = self.len;
                self.len += 1;
                p
            } else {
                limit - 1
            };
            while pos > 0 && packed < self.inline[pos - 1] {
                self.inline[pos] = self.inline[pos - 1];
                pos -= 1;
            }
            self.inline[pos] = packed;
        } else {
            if self.heap.len() >= limit && packed >= self.heap[limit - 1] {
                return;
            }
            let mut pos = self.heap.len();
            if pos < limit {
                self.heap.push(packed);
            } else {
                pos = limit - 1;
                self.heap[pos] = packed;
            }
            while pos > 0 && packed < self.heap[pos - 1] {
                self.heap[pos] = self.heap[pos - 1];
                pos -= 1;
            }
            self.heap[pos] = packed;
        }
    }
}

fn write_uvarint(out: &mut Vec<u8>, mut x: usize) {
    while x >= 0x80 {
        out.push(((x & 0x7F) as u8) | 0x80);
        x >>= 7;
    }
    out.push((x & 0x7F) as u8);
}

fn common_prefix_bytes(a: &[u8], b: &[u8]) -> usize {
    a.iter().zip(b.iter()).take_while(|(x, y)| x == y).count()
}

fn write_word_section(out: &mut Vec<u8>, items: &[DictionaryRow], block_size: usize) {
    let block_count = if items.is_empty() {
        0
    } else {
        items.len().div_ceil(block_size)
    };
    let mut block_offsets = Vec::with_capacity(block_count);
    let mut data = Vec::with_capacity(64.max(items.len() * 12));

    for b in 0..block_count {
        block_offsets.push(data.len() as u32);
        let start = b * block_size;
        let end = items.len().min(start + block_size);
        let mut prev: Option<&[u8]> = None;
        for item in &items[start..end] {
            let utf8 = item.word.as_bytes();
            match prev {
                None => {
                    write_uvarint(&mut data, utf8.len());
                    data.extend_from_slice(utf8);
                }
                Some(p) => {
                    let shared = common_prefix_bytes(p, utf8);
                    let suf = &utf8[shared..];
                    write_uvarint(&mut data, shared);
                    write_uvarint(&mut data, suf.len());
                    data.extend_from_slice(suf);
                }
            }
            data.extend_from_slice(&item.frequency.to_be_bytes());
            data.push(item.flags);
            prev = Some(utf8);
        }
    }
    out.extend_from_slice(&(block_count as u32).to_be_bytes());
    for off in block_offsets {
        out.extend_from_slice(&off.to_be_bytes());
    }
    out.extend_from_slice(&data);
}

fn write_posting_section(out: &mut Vec<u8>, map: &BTreeMap<String, Vec<usize>>, block_size: usize) {
    let items: Vec<(&[u8], &[usize])> = map
        .iter()
        .map(|(k, v)| (k.as_bytes(), v.as_slice()))
        .collect();
    let block_count = if items.is_empty() {
        0
    } else {
        items.len().div_ceil(block_size)
    };
    let mut block_offsets = Vec::with_capacity(block_count);
    let mut data = Vec::with_capacity(64.max(items.len() * 12));

    for b in 0..block_count {
        block_offsets.push(data.len() as u32);
        let start = b * block_size;
        let end = items.len().min(start + block_size);
        let mut prev: Option<&[u8]> = None;
        for &(utf8, postings) in &items[start..end] {
            match prev {
                None => {
                    write_uvarint(&mut data, utf8.len());
                    data.extend_from_slice(utf8);
                }
                Some(p) => {
                    let shared = common_prefix_bytes(p, utf8);
                    let suf = &utf8[shared..];
                    write_uvarint(&mut data, shared);
                    write_uvarint(&mut data, suf.len());
                    data.extend_from_slice(suf);
                }
            }
            write_uvarint(&mut data, postings.len());
            let mut prev_id = 0usize;
            for (p_idx, &id) in postings.iter().enumerate() {
                let delta = if p_idx == 0 { id } else { id - prev_id };
                write_uvarint(&mut data, delta);
                prev_id = id;
            }
            prev = Some(utf8);
        }
    }
    out.extend_from_slice(&(items.len() as u32).to_be_bytes());
    out.extend_from_slice(&(block_count as u32).to_be_bytes());
    for off in block_offsets {
        out.extend_from_slice(&off.to_be_bytes());
    }
    out.extend_from_slice(&data);
}

fn write_mwe_section(
    out: &mut Vec<u8>,
    map: &BTreeMap<String, BTreeMap<String, u8>>,
    block_size: usize,
) {
    type MweItem<'a> = (&'a [u8], Vec<(&'a [u8], u8)>);
    let mut items: Vec<MweItem<'_>> = Vec::with_capacity(map.len());
    for (k, targets) in map {
        let mut tvec: Vec<(&[u8], u8)> = targets.iter().map(|(t, &w)| (t.as_bytes(), w)).collect();
        tvec.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(b.0)));
        items.push((k.as_bytes(), tvec));
    }
    let block_count = if items.is_empty() {
        0
    } else {
        items.len().div_ceil(block_size)
    };
    let mut block_offsets = Vec::with_capacity(block_count);
    let mut data = Vec::with_capacity(64.max(items.len() * 24));

    for b in 0..block_count {
        block_offsets.push(data.len() as u32);
        let start = b * block_size;
        let end = items.len().min(start + block_size);
        let mut prev: Option<&[u8]> = None;
        for (utf8, targets) in &items[start..end] {
            match prev {
                None => {
                    write_uvarint(&mut data, utf8.len());
                    data.extend_from_slice(utf8);
                }
                Some(p) => {
                    let shared = common_prefix_bytes(p, utf8);
                    let suf = &utf8[shared..];
                    write_uvarint(&mut data, shared);
                    write_uvarint(&mut data, suf.len());
                    data.extend_from_slice(suf);
                }
            }
            write_uvarint(&mut data, targets.len());
            for &(t_utf8, weight) in targets {
                write_uvarint(&mut data, t_utf8.len());
                data.extend_from_slice(t_utf8);
                data.push(weight);
            }
            prev = Some(utf8);
        }
    }
    out.extend_from_slice(&(items.len() as u32).to_be_bytes());
    out.extend_from_slice(&(block_count as u32).to_be_bytes());
    for off in block_offsets {
        out.extend_from_slice(&off.to_be_bytes());
    }
    out.extend_from_slice(&data);
}
