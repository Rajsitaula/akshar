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

//! Stateless Devanagari Unicode composer and Preeti Half-Shift physical key mapper.
//!
//! Mirrors `DevanagariUnicodeComposer.kt` and `PreetiHalfShiftKeyMapper.kt`.

use crate::translit::unicode::{
    is_combining_mark, is_consonant, is_dependent_vowel, is_vowel_modifier, normalize_devanagari,
    NUKTA, VIRAMA, VOWEL_SIGN_I, ZWJ, ZWNJ,
};
use crate::types::ComposeAction;

/// Internal sentinel produced by physical unshifted `m` to trigger Preeti hook composition.
pub const PREETI_HOOK_CHAR: char = '\u{E000}';
pub const PREETI_HOOK_STR: &str = "\u{E000}";

/// Number of physical US-QWERTY keys covered by the Preeti Half-Shift layout.
pub const PREETI_KEY_COUNT: usize = 47;

/// Computes the atomic editor edit for a Devanagari / Preeti keystroke.
pub fn compose(
    preceding_text: &str,
    to_insert: &str,
    preeti_ikar_reorder: bool,
    preeti_full_mode: bool,
) -> ComposeAction {
    if to_insert.is_empty() {
        return ComposeAction {
            delete_utf16_before_cursor: 0,
            insert_text: String::new(),
        };
    }
    let effective_preeti_ikar = preeti_ikar_reorder || preeti_full_mode;

    // Never let the internal Preeti hook sentinel enter an editor outside preeti_full_mode.
    if to_insert == PREETI_HOOK_STR {
        return if preeti_full_mode {
            compose_preeti_hook(preceding_text)
        } else {
            ComposeAction {
                delete_utf16_before_cursor: 0,
                insert_text: String::new(),
            }
        };
    }

    if preeti_full_mode {
        if let Some(action) = compose_preeti_full(preceding_text, to_insert) {
            return action;
        }
    }

    let mut insert = to_insert;

    // Double-virama guard: never stack two viramas unless a ZWJ/ZWNJ separates them.
    if insert.starts_with(VIRAMA) && ends_with_virama(preceding_text, effective_preeti_ikar) {
        insert = &insert[VIRAMA.len_utf8()..];
        if insert.is_empty() {
            return ComposeAction {
                delete_utf16_before_cursor: 0,
                insert_text: String::new(),
            };
        }
    }

    if effective_preeti_ikar {
        if let Some(reordered) = compose_preeti(preceding_text, insert, preeti_full_mode) {
            return reordered;
        }
    }

    compose_canonical(preceding_text, insert)
}

fn ends_with_virama(text: &str, preeti: bool) -> bool {
    let mut rev = text.chars().rev();
    let Some(last) = rev.next() else {
        return false;
    };
    if last == VIRAMA {
        return true;
    }
    // Preeti pending state "C्ि": the virama is logically the last sign typed.
    preeti && last == VOWEL_SIGN_I && rev.next() == Some(VIRAMA)
}

fn compose_canonical(preceding_text: &str, insert: &str) -> ComposeAction {
    let first_insert = match insert.chars().next() {
        Some(c) => c,
        None => {
            return ComposeAction {
                delete_utf16_before_cursor: 0,
                insert_text: String::new(),
            }
        }
    };
    let tail_byte_start = if is_combining_mark(first_insert) {
        trailing_syllable_start_byte(preceding_text)
    } else {
        preceding_text.len()
    };
    let tail = &preceding_text[tail_byte_start..];
    if tail.is_empty() {
        return ComposeAction {
            delete_utf16_before_cursor: 0,
            insert_text: normalize_devanagari(insert).into_owned(),
        };
    }
    let mut combined = String::with_capacity(tail.len() + insert.len());
    combined.push_str(tail);
    combined.push_str(insert);

    let normalized = normalize_devanagari(&combined);
    if normalized.as_ref() == combined.as_str() {
        return ComposeAction {
            delete_utf16_before_cursor: 0,
            insert_text: insert.to_owned(),
        };
    }

    let mut matched_utf16: usize = 0;
    let mut matched_norm_bytes: usize = 0;
    let mut tail_chars = tail.chars();
    let mut norm_chars = normalized.chars();
    while let (Some(tc), Some(nc)) = (tail_chars.next(), norm_chars.next()) {
        if tc != nc {
            break;
        }
        matched_utf16 += tc.len_utf16();
        matched_norm_bytes += nc.len_utf8();
    }
    let tail_utf16: usize = tail.chars().map(char::len_utf16).sum();
    let delete_units = tail_utf16.saturating_sub(matched_utf16);
    ComposeAction {
        delete_utf16_before_cursor: u32::try_from(delete_units).unwrap_or(u32::MAX),
        insert_text: normalized[matched_norm_bytes..].to_owned(),
    }
}

/// Byte start index of the last base character plus its trailing combining marks.
fn trailing_syllable_start_byte(text: &str) -> usize {
    let mut iter = text.char_indices().rev().peekable();
    let mut byte_idx = text.len();
    while let Some(&(idx, c)) = iter.peek() {
        if is_combining_mark(c) {
            byte_idx = idx;
            iter.next();
        } else {
            break;
        }
    }
    if let Some((idx, _)) = iter.next() {
        byte_idx = idx;
    }
    byte_idx
}

fn compose_preeti(
    preceding_text: &str,
    insert: &str,
    pending_after_marks: bool,
) -> Option<ComposeAction> {
    let mut rev = preceding_text.chars().rev();
    let last = rev.next();

    // (1) A pending ikar is waiting and a consonant (cluster) arrives: move ि behind it.
    if last == Some(VOWEL_SIGN_I) && is_consonant_cluster(insert) {
        let before_ikar = rev.next();
        let before_before = rev.next();
        let attached = match before_ikar {
            None => false,
            Some(c) => is_attachable_pair(before_before, c),
        };
        if !attached {
            // ZWNJ + ि is our explicit pending marker unless the ZWNJ belongs to an explicit halanta.
            let remove_marker = before_ikar == Some(ZWNJ) && before_before != Some(VIRAMA);
            let mut out = String::with_capacity(insert.len() + VOWEL_SIGN_I.len_utf8());
            out.push_str(insert);
            out.push(VOWEL_SIGN_I);
            return Some(ComposeAction {
                delete_utf16_before_cursor: if remove_marker { 2 } else { 1 },
                insert_text: out,
            });
        }
        return None;
    }

    // (2) ि bound to a consonant and a virama arrives: keep ि behind the growing cluster.
    if last == Some(VOWEL_SIGN_I) && insert.starts_with(VIRAMA) {
        let before_ikar = rev.next();
        let before_before = rev.next();
        if let Some(c) = before_ikar {
            if is_attachable_pair(before_before, c) {
                let mut out = String::with_capacity(insert.len() + VOWEL_SIGN_I.len_utf8());
                out.push_str(insert);
                out.push(VOWEL_SIGN_I);
                return Some(ComposeAction {
                    delete_utf16_before_cursor: 1,
                    insert_text: out,
                });
            }
        }
    }

    // (3) ि pressed right after a consonant (or in full Preeti mode, also after a dependent
    // vowel / modifier): hold it as a visibly pending sign for the next consonant.
    if insert == "\u{093F}" {
        if let Some(l) = last {
            let before_last = rev.next();
            let hold_pending = is_attachable_pair(before_last, l)
                || (pending_after_marks && (is_dependent_vowel(l) || is_vowel_modifier(l)));
            if hold_pending {
                return Some(ComposeAction {
                    delete_utf16_before_cursor: 0,
                    insert_text: format!("{ZWNJ}{VOWEL_SIGN_I}"),
                });
            }
        }
    }

    None
}

/// Real-time Preeti Half-Shift contextual transforms (strictly O(syllable), zero regexes).
fn compose_preeti_full(preceding_text: &str, to_insert: &str) -> Option<ComposeAction> {
    let mut rev = preceding_text.chars().rev();
    let last = rev.next()?;

    // 1. Half-consonant completion & vowel/matra combinations triggered by `ा` (f key).
    if to_insert == "\u{093E}" {
        if last == VIRAMA {
            let b1 = rev.next();
            let b2 = rev.next();
            if let Some(c1) = b1 {
                if is_attachable_pair(b2, c1) {
                    return Some(ComposeAction {
                        delete_utf16_before_cursor: 1,
                        insert_text: String::new(),
                    });
                }
            }
        }
        if last == VOWEL_SIGN_I {
            let b1 = rev.next();
            let b2 = rev.next();
            let b3 = rev.next();
            if b1 == Some(VIRAMA) {
                if let Some(c2) = b2 {
                    if is_attachable_pair(b3, c2) {
                        return Some(ComposeAction {
                            delete_utf16_before_cursor: 2,
                            insert_text: VOWEL_SIGN_I.to_string(),
                        });
                    }
                }
            }
        }
        return match last {
            '\u{0905}' => Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: String::from("\u{0906}"),
            }),
            '\u{0947}' => Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: String::from("\u{094B}"),
            }),
            '\u{0948}' => Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: String::from("\u{094C}"),
            }),
            _ => None,
        };
    }

    // 2. Matra `े` (] key): आ+े -> ओ, ए+े -> ऐ, ा+े -> ो.
    if to_insert == "\u{0947}" {
        return match last {
            '\u{0906}' => Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: String::from("\u{0913}"),
            }),
            '\u{090F}' => Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: String::from("\u{0910}"),
            }),
            '\u{093E}' => Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: String::from("\u{094B}"),
            }),
            _ => None,
        };
    }

    // 3. Matra `ै` (} key): आ+ै -> औ, ा+ै -> ौ.
    if to_insert == "\u{0948}" {
        return match last {
            '\u{0906}' => Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: String::from("\u{0914}"),
            }),
            '\u{093E}' => Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: String::from("\u{094C}"),
            }),
            _ => None,
        };
    }

    // 4. Double danda: । + । -> ॥.
    if to_insert == "\u{0964}" && last == '\u{0964}' {
        return Some(ComposeAction {
            delete_utf16_before_cursor: 1,
            insert_text: String::from("\u{0965}"),
        });
    }

    // 5. Post-base reph `{` (`र्` = U+0930 U+094D).
    if to_insert == "\u{0930}\u{094D}" {
        if last == '\u{0907}' {
            return Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: String::from("\u{0908}"),
            });
        }
        let chars: Vec<(usize, char)> = preceding_text.char_indices().collect();
        let len = chars.len();
        let mut pos = len;
        while pos > 0 && is_combining_mark(chars[pos - 1].1) {
            // Do not jump backwards over a trailing bare virama.
            if chars[pos - 1].1 == VIRAMA && pos == len {
                return None;
            }
            pos -= 1;
        }
        if pos == 0 || !is_consonant(chars[pos - 1].1) {
            return None;
        }
        // Walk across preceding consonants joined by virama, stopping before an existing reph (र्).
        let mut cluster_start = pos - 1;
        while cluster_start >= 2 && chars[cluster_start - 1].1 == VIRAMA {
            let prev_idx = if chars[cluster_start - 2].1 == NUKTA && cluster_start >= 3 {
                cluster_start - 3
            } else {
                cluster_start - 2
            };
            if !is_consonant(chars[prev_idx].1) {
                break;
            }
            if chars[prev_idx].1 == '\u{0930}' && prev_idx == cluster_start - 2 {
                break;
            }
            cluster_start = prev_idx;
        }
        let syllable_byte_start = chars[cluster_start].0;
        let syllable = &preceding_text[syllable_byte_start..];
        let del_utf16: usize = syllable.chars().map(char::len_utf16).sum();
        return Some(ComposeAction {
            delete_utf16_before_cursor: u32::try_from(del_utf16).unwrap_or(u32::MAX),
            insert_text: format!("\u{0930}\u{094D}{syllable}"),
        });
    }

    None
}

/// Preeti right-side hook modifier (`m` key = `\u{E000}`).
fn compose_preeti_hook(preceding_text: &str) -> ComposeAction {
    if preceding_text.is_empty() {
        return ComposeAction {
            delete_utf16_before_cursor: 0,
            insert_text: String::new(),
        };
    }

    // Peel optional trailing dependent vowel signs.
    let mut base_end_byte = preceding_text.len();
    for (idx, c) in preceding_text.char_indices().rev() {
        if is_dependent_vowel(c) {
            base_end_byte = idx;
        } else {
            break;
        }
    }
    let base_prefix = &preceding_text[..base_end_byte];
    let trailing_vowels = &preceding_text[base_end_byte..];
    if base_prefix.is_empty() {
        return ComposeAction {
            delete_utf16_before_cursor: 0,
            insert_text: String::new(),
        };
    }
    let trailing_utf16: usize = trailing_vowels.chars().map(char::len_utf16).sum();

    // 3-char bases: त्र -> क्र (qm), त्त -> क्त (Qm)
    if base_prefix.ends_with("\u{0924}\u{094D}\u{0930}") {
        return ComposeAction {
            delete_utf16_before_cursor: u32::try_from(3 + trailing_utf16).unwrap_or(u32::MAX),
            insert_text: format!("\u{0915}\u{094D}\u{0930}{trailing_vowels}"),
        };
    }
    if base_prefix.ends_with("\u{0924}\u{094D}\u{0924}") {
        return ComposeAction {
            delete_utf16_before_cursor: u32::try_from(3 + trailing_utf16).unwrap_or(u32::MAX),
            insert_text: format!("\u{0915}\u{094D}\u{0924}{trailing_vowels}"),
        };
    }

    // 2-char half bases: प् -> फ् (Km), भ् -> झ् (Em)
    if base_prefix.ends_with("\u{092A}\u{094D}") {
        return ComposeAction {
            delete_utf16_before_cursor: u32::try_from(2 + trailing_utf16).unwrap_or(u32::MAX),
            insert_text: format!("\u{092B}\u{094D}{trailing_vowels}"),
        };
    }
    if base_prefix.ends_with("\u{092D}\u{094D}") {
        return ComposeAction {
            delete_utf16_before_cursor: u32::try_from(2 + trailing_utf16).unwrap_or(u32::MAX),
            insert_text: format!("\u{091D}\u{094D}{trailing_vowels}"),
        };
    }

    // 1-char bases: प -> फ (km), भ -> झ (em), उ -> ऊ (pm)
    let replaced1 = match base_prefix.chars().next_back() {
        Some('\u{092A}') => Some("\u{092B}"),
        Some('\u{092D}') => Some("\u{091D}"),
        Some('\u{0909}') => Some("\u{090A}"),
        _ => None,
    };
    if let Some(rep) = replaced1 {
        return ComposeAction {
            delete_utf16_before_cursor: u32::try_from(1 + trailing_utf16).unwrap_or(u32::MAX),
            insert_text: format!("{rep}{trailing_vowels}"),
        };
    }

    ComposeAction {
        delete_utf16_before_cursor: 0,
        insert_text: String::new(),
    }
}

#[inline]
const fn is_attachable_pair(prev: Option<char>, c: char) -> bool {
    if is_consonant(c) {
        return true;
    }
    if c == NUKTA {
        if let Some(p) = prev {
            return is_consonant(p);
        }
    }
    false
}

/// Matches `C ़? (् (ZWJ|ZWNJ)? C ़?)* ्?` without heap allocation.
fn is_consonant_cluster(s: &str) -> bool {
    let mut chars = s.chars();
    let Some(first) = chars.next() else {
        return false;
    };
    if !is_consonant(first) {
        return false;
    }
    let mut prev_was_consonant = true;
    while let Some(c) = chars.next() {
        if c == NUKTA && prev_was_consonant {
            prev_was_consonant = false;
        } else if c == VIRAMA {
            let mut next = chars.next();
            if matches!(next, Some(ZWJ | ZWNJ)) {
                next = chars.next();
            }
            match next {
                None => return true,
                Some(nc) if is_consonant(nc) => prev_was_consonant = true,
                Some(_) => return false,
            }
        } else {
            return false;
        }
    }
    true
}

// -----------------------------------------------------------------------------
// PreetiHalfShiftKeyMapper (mirrors PreetiHalfShiftKeyMapper.kt)
// -----------------------------------------------------------------------------

/// Maps a US-QWERTY ASCII keycap (normal or shifted) to its Preeti Half-Shift key output.
pub fn preeti_map_ascii_key(key: char) -> Option<&'static str> {
    match key {
        // Normal row
        '`' => Some("\u{091E}"),
        '1' => Some("\u{091C}\u{094D}\u{091E}"),
        '2' => Some("\u{0926}\u{094D}\u{0926}"),
        '3' => Some("\u{0918}"),
        '4' => Some("\u{0926}\u{094D}\u{0927}"),
        '5' => Some("\u{091B}"),
        '6' => Some("\u{091F}"),
        '7' => Some("\u{0920}"),
        '8' => Some("\u{0921}"),
        '9' => Some("\u{0922}"),
        '0' => Some("\u{0923}\u{094D}"),
        '-' => Some("("),
        '=' => Some("."),

        'q' => Some("\u{0924}\u{094D}\u{0930}"),
        'w' => Some("\u{0927}"),
        'e' => Some("\u{092D}"),
        'r' => Some("\u{091A}"),
        't' => Some("\u{0924}"),
        'y' => Some("\u{0925}"),
        'u' => Some("\u{0917}"),
        'i' => Some("\u{0937}\u{094D}"),
        'o' => Some("\u{092F}"),
        'p' => Some("\u{0909}"),
        '[' => Some("\u{0943}"),
        ']' => Some("\u{0947}"),
        '\\' => Some("\u{094D}"),

        'a' => Some("\u{092C}"),
        's' => Some("\u{0915}"),
        'd' => Some("\u{092E}"),
        'f' => Some("\u{093E}"),
        'g' => Some("\u{0928}"),
        'h' => Some("\u{091C}"),
        'j' => Some("\u{0935}"),
        'k' => Some("\u{092A}"),
        'l' => Some("\u{093F}"),
        ';' => Some("\u{0938}"),
        '\'' => Some("\u{0941}"),

        'z' => Some("\u{0936}"),
        'x' => Some("\u{0939}"),
        'c' => Some("\u{0905}"),
        'v' => Some("\u{0916}"),
        'b' => Some("\u{0926}"),
        'n' => Some("\u{0932}"),
        'm' => Some(PREETI_HOOK_STR),
        ',' => Some(","),
        '.' => Some("\u{0964}"),
        '/' => Some("\u{0930}"),

        // Shifted row
        '~' => Some("\u{091E}\u{094D}"),
        '!' => Some("\u{0967}"),
        '@' => Some("\u{0968}"),
        '#' => Some("\u{0969}"),
        '$' => Some("\u{096A}"),
        '%' => Some("\u{096B}"),
        '^' => Some("\u{096C}"),
        '&' => Some("\u{096D}"),
        '*' => Some("\u{096E}"),
        '(' => Some("\u{096F}"),
        ')' => Some("\u{0966}"),
        '_' => Some(")"),
        '+' => Some("\u{0902}"),

        'Q' => Some("\u{0924}\u{094D}\u{0924}"),
        'W' => Some("\u{0927}\u{094D}"),
        'E' => Some("\u{092D}\u{094D}"),
        'R' => Some("\u{091A}\u{094D}"),
        'T' => Some("\u{0924}\u{094D}"),
        'Y' => Some("\u{0925}\u{094D}"),
        'U' => Some("\u{0917}\u{094D}"),
        'I' => Some("\u{0915}\u{094D}\u{0937}\u{094D}"),
        'O' => Some("\u{0907}"),
        'P' => Some("\u{090F}"),
        '{' => Some("\u{0930}\u{094D}"),
        '}' => Some("\u{0948}"),
        '|' => Some("\u{094D}\u{0930}"),

        'A' => Some("\u{092C}\u{094D}"),
        'S' => Some("\u{0915}\u{094D}"),
        'D' => Some("\u{092E}\u{094D}"),
        'F' => Some("\u{0901}"),
        'G' => Some("\u{0928}\u{094D}"),
        'H' => Some("\u{091C}\u{094D}"),
        'J' => Some("\u{0935}\u{094D}"),
        'K' => Some("\u{092A}\u{094D}"),
        'L' => Some("\u{0940}"),
        ':' => Some("\u{0938}\u{094D}"),
        '"' => Some("\u{0942}"),

        'Z' => Some("\u{0936}\u{094D}"),
        'X' => Some("\u{0939}\u{094D}"),
        'C' => Some("\u{090B}"),
        'V' => Some("\u{0916}\u{094D}"),
        'B' => Some("\u{0926}\u{094D}\u{092F}"),
        'N' => Some("\u{0932}\u{094D}"),
        'M' => Some("\u{0903}"),
        '<' => Some("?"),
        '>' => Some("\u{0936}\u{094D}\u{0930}"),
        '?' => Some("\u{0930}\u{0941}"),

        _ => None,
    }
}

/// Simulates typing a Preeti Half-Shift physical key sequence through [`compose`].
pub fn preeti_type_sequence(keys: &str) -> String {
    let mut out = String::with_capacity(keys.len() * 2);
    let mut buf = [0u8; 4];
    for key in keys.chars() {
        let piece: &str = match preeti_map_ascii_key(key) {
            Some(s) => s,
            None => key.encode_utf8(&mut buf),
        };
        let action = compose(&out, piece, true, true);
        apply_compose_action(&mut out, &action);
    }
    out
}

/// Simulates typing a sequence of discrete virtual key outputs through Preeti Half-Shift.
pub fn preeti_type_key_outputs<S: AsRef<str>>(outputs: &[S]) -> String {
    let mut out = String::with_capacity(outputs.len() * 4);
    for output in outputs {
        let action = compose(&out, output.as_ref(), true, true);
        apply_compose_action(&mut out, &action);
    }
    out
}

/// Applies a [`ComposeAction`] to `buf` in place, deleting `delete_utf16_before_cursor` UTF-16
/// code units from the end and appending `insert_text`.
pub fn apply_compose_action(buf: &mut String, action: &ComposeAction) {
    if action.delete_utf16_before_cursor > 0 {
        let mut to_remove = action.delete_utf16_before_cursor as usize;
        while to_remove > 0 {
            let Some(c) = buf.pop() else {
                break;
            };
            let u16_len = c.len_utf16();
            to_remove = to_remove.saturating_sub(u16_len);
        }
    }
    buf.push_str(&action.insert_text);
}

/// Spoken accessibility description for Devanagari half-consonants, reph, paden, halant, and
/// standalone matras.
pub fn preeti_accessible_key_description(raw_label: &str) -> Option<String> {
    let label = raw_label.replace('\u{25CC}', "");
    if label.is_empty() {
        return None;
    }
    match label.as_str() {
        "\u{0930}\u{094D}" => Some(String::from("रेफ (र्)")),
        "\u{0930}\u{094D}\u{200D}" => Some(String::from("आधा र (र्‍)")),
        "\u{094D}\u{0930}" => Some(String::from("पदेन र (्र)")),
        "\u{094D}" => Some(String::from("हलन्त (्)")),
        "\u{093E}" => Some(String::from("आकार (ा)")),
        "\u{093F}" => Some(String::from("ह्रस्व इकार (ि)")),
        "\u{0940}" => Some(String::from("दीर्घ ईकार (ी)")),
        "\u{0941}" => Some(String::from("ह्रस्व उकार (ु)")),
        "\u{0942}" => Some(String::from("दीर्घ ऊकार (ू)")),
        "\u{0943}" => Some(String::from("ऋकार (ृ)")),
        "\u{0947}" => Some(String::from("एकार (े)")),
        "\u{0948}" => Some(String::from("ऐकार (ै)")),
        "\u{094B}" => Some(String::from("ओकार (ो)")),
        "\u{094C}" => Some(String::from("औकार (ौ)")),
        "\u{0901}" => Some(String::from("चन्द्रबिन्दु (ँ)")),
        "\u{0902}" => Some(String::from("अनुस्वार (ं)")),
        "\u{0903}" => Some(String::from("विसर्ग (ः)")),
        "\u{0964}" => Some(String::from("पूर्णविराम (।)")),
        "\u{0965}" => Some(String::from("दोहोरो पूर्णविराम (॥)")),
        _ => {
            let mut chars = label.chars();
            let first = chars.next()?;
            if label.chars().count() >= 2 && label.ends_with(VIRAMA) && is_consonant(first) {
                let base = &label[..label.len() - VIRAMA.len_utf8()];
                Some(format!("आधा {base}"))
            } else {
                None
            }
        }
    }
}
