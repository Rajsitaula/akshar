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

//! Mixed-case proper name index (`akshar_names_v1.txt`), mirrored from `MixedCaseNames.kt`.

use crate::dictionary::aliases::SortedLines;

/// Names written with an inner capital (`eSewa`, `YouTube`, `McDonald`).
#[derive(Debug, Clone, Default)]
pub struct MixedCaseNames {
    lines: SortedLines,
}

impl MixedCaseNames {
    /// Empty name set.
    pub fn empty() -> Self {
        Self {
            lines: SortedLines::empty(),
        }
    }

    /// Reads `akshar_names_v1.txt`: `#` comments, then one name per line in ASCII order.
    pub fn from_text(text: &str) -> Self {
        Self {
            lines: SortedLines::from_text(text),
        }
    }

    /// `true` when `token` is a listed mixed-case name (`MixedCaseNames.contains`).
    ///
    /// A sentence-initial capital followed by another capital is also checked with its first
    /// letter lowercased (`ESewa` -> `eSewa`).
    pub fn contains(&self, token: &str) -> bool {
        if !token.is_ascii() {
            return false;
        }
        let bytes = token.as_bytes();
        let mut has_inner = false;
        for (i, &b) in bytes.iter().enumerate() {
            if !b.is_ascii_alphabetic() {
                return false;
            }
            if i > 0 && b.is_ascii_uppercase() {
                has_inner = true;
            }
        }
        if !has_inner {
            return false;
        }
        if self.lines.contains(token) {
            return true;
        }
        if bytes.len() >= 2 && bytes[0].is_ascii_uppercase() && bytes[1].is_ascii_uppercase() {
            if bytes.len() <= 64 {
                let mut stack = [0u8; 64];
                stack[..bytes.len()].copy_from_slice(bytes);
                stack[0] = bytes[0].to_ascii_lowercase();
                if let Ok(s) = std::str::from_utf8(&stack[..bytes.len()]) {
                    return self.lines.contains(s);
                }
            } else {
                let mut heap = bytes.to_vec();
                heap[0] = bytes[0].to_ascii_lowercase();
                if let Ok(s) = std::str::from_utf8(&heap) {
                    return self.lines.contains(s);
                }
            }
        }
        false
    }
}
