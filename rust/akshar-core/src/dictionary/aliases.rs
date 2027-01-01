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

//! Sorted line-oriented lookup table (`SortedLines.kt`) and correction alias + Roman
//! spelling table (`LexiconAliases.kt`).

use std::collections::HashMap;

use crate::dictionary::text::{canonical_word, kotlin_lines, normalize_devanagari, utf16_cmp};
use crate::types::{LexiconAlias, LexiconAliasKind};

/// A text file of sorted lines searched in place by binary search (`SortedLines.kt`).
///
/// The key of a line is the whole line, or the prefix before its first tab. Leading lines
/// starting with `#` are skipped. Keys are ASCII sorted in unsigned byte order.
#[derive(Debug, Clone, Default)]
pub struct SortedLines {
    text: Vec<u8>,
    start: usize,
}

impl SortedLines {
    /// An empty table.
    pub fn empty() -> Self {
        Self {
            text: Vec::new(),
            start: 0,
        }
    }

    /// Parses `content`, skipping leading `#` comment lines (`SortedLines.of`).
    pub fn from_text(content: &str) -> Self {
        let bytes = content.as_bytes();
        let mut start = 0usize;
        while start < bytes.len() && bytes[start] == b'#' {
            while start < bytes.len() && bytes[start] != b'\n' {
                start += 1;
            }
            if start < bytes.len() {
                start += 1;
            }
        }
        if start >= bytes.len() {
            Self::empty()
        } else {
            Self {
                text: bytes.to_vec(),
                start,
            }
        }
    }

    /// Returns `true` when there are no searchable lines.
    pub fn is_empty(&self) -> bool {
        self.start >= self.text.len()
    }

    /// Returns `true` when a line has key `key`.
    pub fn contains(&self, key: &str) -> bool {
        self.line_of(key).is_some()
    }

    /// Returns the slice after the tab in the line of `key`, or `None` when absent.
    pub fn value_of(&self, key: &str) -> Option<&str> {
        let line = self.line_of(key)?;
        // Kotlin computes `from = line + key.length + 1` in UTF-16 code units.
        let key_len = key.encode_utf16().count();
        let sep = line.checked_add(key_len)?;
        if sep >= self.text.len() || self.text[sep] != b'\t' {
            return None;
        }
        let from = sep + 1;
        let end = self.end_of(from);
        std::str::from_utf8(&self.text[from..end]).ok()
    }

    fn end_of(&self, mut pos: usize) -> usize {
        while pos < self.text.len() && self.text[pos] != b'\n' {
            pos += 1;
        }
        pos
    }

    fn line_of(&self, key: &str) -> Option<usize> {
        let mut low = self.start;
        let mut high = self.text.len();
        while low < high {
            let mut line = low + ((high - low) >> 1);
            while line > low && self.text[line - 1] != b'\n' {
                line -= 1;
            }
            let order = self.compare(line, key);
            if order == 0 {
                return Some(line);
            }
            if order < 0 {
                let end = self.end_of(line);
                low = end.saturating_add(1).min(self.text.len());
            } else {
                high = line;
            }
        }
        None
    }

    fn compare(&self, line: usize, key: &str) -> i32 {
        if key.is_ascii() {
            let kb = key.as_bytes();
            for (i, &kc) in kb.iter().enumerate() {
                let at = line + i;
                if at >= self.text.len() || self.text[at] == b'\n' || self.text[at] == b'\t' {
                    return -1;
                }
                // Matches Kotlin signed Byte - Char.code (`text[at] - key[i].code`).
                let diff = i32::from(self.text[at] as i8) - i32::from(kc);
                if diff != 0 {
                    return diff;
                }
            }
            let at = line + kb.len();
            if at >= self.text.len() || self.text[at] == b'\n' || self.text[at] == b'\t' {
                0
            } else {
                1
            }
        } else {
            let mut i = 0usize;
            for unit in key.encode_utf16() {
                let at = line + i;
                if at >= self.text.len() || self.text[at] == b'\n' || self.text[at] == b'\t' {
                    return -1;
                }
                let diff = i32::from(self.text[at] as i8) - i32::from(unit);
                if diff != 0 {
                    return diff;
                }
                i += 1;
            }
            let at = line + i;
            if at >= self.text.len() || self.text[at] == b'\n' || self.text[at] == b'\t' {
                0
            } else {
                1
            }
        }
    }
}

/// Parses a `LexiconAliasKind` label from the third column of `akshar_ne_aliases_v1.tsv`.
pub fn alias_kind_of_label(label: &str) -> LexiconAliasKind {
    match label.trim().to_ascii_lowercase().as_str() {
        "misspelling" => LexiconAliasKind::Misspelling,
        "joiner" => LexiconAliasKind::Joiner,
        "conjunct-order" => LexiconAliasKind::ConjunctOrder,
        "eyelash" => LexiconAliasKind::Eyelash,
        "variant" => LexiconAliasKind::Variant,
        _ => LexiconAliasKind::Other,
    }
}

/// Correction alias table (`akshar_ne_aliases_v1.tsv`) and irregular Roman spelling table
/// (`akshar_ne_roman_v1.tsv`), mirrored from `LexiconAliasTable`.
#[derive(Debug, Clone, Default)]
pub struct LexiconAliasTable {
    inputs: Vec<String>,
    preferred: Vec<String>,
    kinds: Vec<LexiconAliasKind>,
    /// Number of rows read from the file before normalized-input duplicates were added.
    row_count: usize,
    roman: SortedLines,
}

impl LexiconAliasTable {
    /// An empty alias table with no rows and no Roman spellings.
    pub fn empty() -> Self {
        Self::default()
    }

    /// Parses `akshar_ne_aliases_v1.tsv` text (`LexiconAliasTable.parse`).
    /// Never fails on malformed lines.
    pub fn parse(content: &str) -> Self {
        let mut rows: HashMap<String, (String, LexiconAliasKind)> = HashMap::new();
        let mut count = 0usize;
        let mut first = true;

        for raw_line in kotlin_lines(content) {
            let mut line = raw_line;
            if first {
                line = line.strip_prefix('\u{FEFF}').unwrap_or(line);
                first = false;
            }
            line = line.trim_end_matches(['\r', '\n']);
            let trimmed_start = line.trim_start();
            if trimmed_start.is_empty() || trimmed_start.starts_with('#') {
                continue;
            }
            let mut cols = line.split('\t');
            let col0 = match cols.next() {
                Some(c) => c,
                None => continue,
            };
            let col1 = match cols.next() {
                Some(c) => c,
                None => continue,
            };
            let col2 = cols.next().unwrap_or("");
            let input = col0.trim_matches(' ');
            let target = canonical_word(col1.trim_matches(' '));
            if input.is_empty() || target.is_empty() || input == target.as_ref() {
                continue;
            }
            let kind = alias_kind_of_label(col2);
            if rows.contains_key(input) {
                continue;
            }
            let target_owned = target.into_owned();
            rows.insert(input.to_owned(), (target_owned.clone(), kind));
            count += 1;

            let canonical = normalize_devanagari(input);
            if canonical.as_ref() != input
                && canonical.as_ref() != target_owned.as_str()
                && !canonical.is_empty()
                && !rows.contains_key(canonical.as_ref())
            {
                rows.insert(canonical.into_owned(), (target_owned, kind));
            }
        }

        if rows.is_empty() {
            return Self::empty();
        }
        let mut entries: Vec<(String, String, LexiconAliasKind)> = rows
            .into_iter()
            .map(|(k, (pref, kind))| (k, pref, kind))
            .collect();
        entries.sort_by(|a, b| utf16_cmp(&a.0, &b.0));

        let n = entries.len();
        let mut inputs = Vec::with_capacity(n);
        let mut preferred = Vec::with_capacity(n);
        let mut kinds = Vec::with_capacity(n);
        for (inp, pref, kind) in entries {
            inputs.push(inp);
            preferred.push(pref);
            kinds.push(kind);
        }

        Self {
            inputs,
            preferred,
            kinds,
            row_count: count,
            roman: SortedLines::empty(),
        }
    }

    /// Attaches `akshar_ne_roman_v1.tsv` content (`LexiconAliasTable.withRomanSpellings`).
    pub fn with_roman_spellings(mut self, content: &str) -> Self {
        self.roman = SortedLines::from_text(content);
        self
    }

    /// Number of raw rows read from the alias file (`LexiconAliasTable.size`).
    pub fn size(&self) -> usize {
        self.row_count
    }

    /// `true` when neither aliases nor Roman spellings are loaded.
    pub fn is_empty(&self) -> bool {
        self.inputs.is_empty() && self.roman.is_empty()
    }

    /// Words listed for lowercase Roman spelling `lower`, in listed order (`wordsSpelled`).
    pub fn words_spelled(&self, lower: &str) -> Vec<String> {
        match self.roman.value_of(lower) {
            Some(v) => v.split(' ').map(str::to_owned).collect(),
            None => Vec::new(),
        }
    }

    /// Alias whose input equals `text`, directly or after Devanagari normalization (`aliasOf`).
    pub fn alias_of(&self, text: &str) -> Option<LexiconAlias> {
        if self.inputs.is_empty() || text.is_empty() {
            return None;
        }
        if let Some(found) = self.find(text) {
            return Some(found);
        }
        let canonical = normalize_devanagari(text);
        if canonical.as_ref() == text {
            None
        } else {
            self.find(canonical.as_ref())
        }
    }

    /// Preferred form of `text` if listed as an alias (`preferredOf`).
    pub fn preferred_of(&self, text: &str) -> Option<String> {
        self.alias_of(text).map(|a| a.preferred)
    }

    fn find(&self, key: &str) -> Option<LexiconAlias> {
        let idx = self
            .inputs
            .binary_search_by(|probe| utf16_cmp(probe, key))
            .ok()?;
        Some(LexiconAlias {
            input: key.to_owned(),
            preferred: self.preferred[idx].clone(),
            kind: self.kinds[idx],
        })
    }
}
