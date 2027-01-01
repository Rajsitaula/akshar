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

//! Minimal Nepali number helpers required by `autocorrect`, `predictor`, and `context`
//! so `intelligence` stays self-contained behind `traits.rs`.
//!
//! Mirrors the subset of `numbers/NepaliNumberWords.kt`, `numbers/NepaliDigits.kt`,
//! `numbers/NepaliNumberMarkers.kt`, and `numbers/NepaliNumberEngine.kt` used by Part 4.

use std::collections::{HashMap, HashSet};
use std::sync::OnceLock;

use crate::intelligence::helpers::{char_len, is_nepali_digit, kotlin_trim, DIGIT_ZERO};

const CARDINALS: &[&str] = &[
    "शून्य|सुन्ना|जिरो",
    "एक",
    "दुई",
    "तीन",
    "चार",
    "पाँच|पांच",
    "छ",
    "सात",
    "आठ",
    "नौ",
    "दश",
    "एघार|एघाह्र|एघार्ह",
    "बाह्र|बार्ह",
    "तेह्र|तेर्ह",
    "चौध",
    "पन्ध्र|पन्द्र",
    "सोह्र|सोर्ह",
    "सत्र|सत्ह्र|सत्र्ह",
    "अठार|अठाह्र|अठार्ह",
    "उन्नाइस",
    "बीस",
    "एक्काइस",
    "बाइस",
    "तेइस",
    "चौबीस",
    "पच्चीस",
    "छब्बीस",
    "सत्ताइस",
    "अट्ठाइस|अठाइस",
    "उनन्तीस|उनान्तीस",
    "तीस",
    "एकतीस|एकत्तीस",
    "बत्तीस",
    "तेत्तीस|तेतीस",
    "चौँतीस",
    "पैँतीस",
    "छत्तीस",
    "सैँतीस|सड्तीस",
    "अठतीस|अड्तीस|अठ्तीस|अठत्तीस",
    "उनन्चालीस|उनान्चालीस",
    "चालीस",
    "एकचालीस",
    "बयालीस|बैयालीस",
    "त्रिचालीस|तिरचालीस",
    "चवालीस|चौवालीस",
    "पैँतालीस",
    "छयालीस|छैयालीस",
    "सतचालीस|सड्चालीस",
    "अठचालीस|अड्चालीस",
    "उनन्चास|उनन्पचास|उनान्चास",
    "पचास",
    "एकाउन्न|एकाउन",
    "बाउन्न|बाउन",
    "त्रिपन्न|तिरपन्न|त्रिपन",
    "चवन्न|चौवन्न|चवन",
    "पचपन्न|पचपन",
    "छपन्न|छपन",
    "सन्ताउन्न|सन्ताउन",
    "अन्ठाउन्न|अन्ठाउन",
    "उनन्साठी|उनान्साठी",
    "साठी",
    "एकसट्ठी|एकसठी",
    "बैसट्ठी|बयसट्ठी|बैसठी|बासट्ठी",
    "त्रिसट्ठी|त्रिसठी|तिरसट्ठी",
    "चौसट्ठी|चौसठी",
    "पैँसट्ठी|पैँसठी",
    "छैसट्ठी|छयसट्ठी|छैसठी",
    "सतसट्ठी|सतसठी|सड्सट्ठी",
    "अठसट्ठी|अठसठी|अड्सट्ठी",
    "उनन्सत्तरी|उनान्सत्तरी",
    "सत्तरी",
    "एकहत्तर|एकत्तर",
    "बहत्तर",
    "त्रिहत्तर|तिरहत्तर",
    "चौहत्तर",
    "पचहत्तर",
    "छयहत्तर|छैहत्तर",
    "सतहत्तर",
    "अठहत्तर",
    "उनासी|उनान्असी",
    "असी|अस्सी",
    "एकासी",
    "बयासी",
    "त्रियासी",
    "चौरासी",
    "पचासी",
    "छयासी",
    "सतासी",
    "अठासी",
    "उनानब्बे|उनान्नब्बे",
    "नब्बे",
    "एकानब्बे|एकान्नब्बे",
    "बयानब्बे|बयान्नब्बे",
    "त्रियानब्बे|त्रियान्नब्बे",
    "चौरानब्बे|चौरान्नब्बे",
    "पन्चानब्बे|पञ्चानब्बे|पन्चान्नब्बे",
    "छयानब्बे|छयान्नब्बे|छ्यानब्बे",
    "सन्तानब्बे|सन्तान्नब्बे",
    "अन्ठानब्बे|अन्ठान्नब्बे",
    "उनान्सय|उनान्सै|उनन्सय",
];

const HUNDRED: i64 = 100;
const THOUSAND: i64 = 1_000;
const LAKH: i64 = 100_000;
const CRORE: i64 = 10_000_000;
const ARAB: i64 = 1_000_000_000;
const KHARAB: i64 = 100_000_000_000;
const NEEL: i64 = 10_000_000_000_000;
const PADMA: i64 = 1_000_000_000_000_000;
const SHANKHA: i64 = 100_000_000_000_000_000;

const SCALES: &[(i64, &str)] = &[
    (SHANKHA, "शङ्ख|शंख"),
    (PADMA, "पद्म"),
    (NEEL, "नील"),
    (KHARAB, "खर्ब|खरब"),
    (ARAB, "अर्ब|अरब"),
    (CRORE, "करोड|करोड़"),
    (LAKH, "लाख"),
    (THOUSAND, "हजार|हज़ार"),
    (HUNDRED, "सय|सै"),
];

const IRREGULAR_ORDINALS: &[(i64, &str)] = &[
    (1, "पहिलो|पहिली|पहिला|प्रथम"),
    (2, "दोस्रो|दोस्री|दोस्रा|दोश्रो|द्वितीय"),
    (3, "तेस्रो|तेस्री|तेस्रा|तेश्रो|तृतीय"),
    (4, "चौथो|चौथी|चौथा"),
    (6, "छैटौँ|छैठौँ|छैटौ"),
    (9, "नवौँ"),
];

const KIND_UNIT: u8 = 1;
const KIND_SCALE: u8 = 2;
const KIND_HALF_PREFIX: u8 = 3;
const KIND_FRACTION: u8 = 4;
const KIND_DENOMINATOR: u8 = 5;
const KIND_POINT: u8 = 6;
const KIND_NEGATIVE: u8 = 7;
const KIND_ORDINAL: u8 = 8;
const KIND_REPEAT: u8 = 9;
const KIND_PLURAL: u8 = 10;

const MAX_WORD_LENGTH: usize = 16;

const FOLLOWERS: &[&str] = &[
    "जना",
    "वटा",
    "रुपैयाँ",
    "प्रतिशत",
    "वर्ष",
    "दिन",
    "किलो",
    "महिना",
    "पटक",
    "घण्टा",
    "मिनेट",
    "हजार",
    "लाख",
    "करोड",
    "मिटर",
    "लिटर",
];
const CLASSIFIERS: &[&str] = &[
    "जना",
    "वटा",
    "थान",
    "जोर",
    "जोडी",
    "पटक",
    "चोटि",
    "थरी",
    "गुणा",
];
const YEAR_FOLLOWER: &str = "साल";
const HOUR_FOLLOWER: &str = "बजे";
const DAY_FOLLOWER: &str = "गते";
const PERCENT_FOLLOWER: &str = "प्रतिशत";

#[derive(Clone, Copy)]
struct NumberWord {
    kind: u8,
    value: i64,
}

struct NumberTables {
    words: HashMap<String, NumberWord>,
    follower_set: HashSet<&'static str>,
}

static NUMBER_TABLES: OnceLock<NumberTables> = OnceLock::new();

fn number_tables() -> &'static NumberTables {
    NUMBER_TABLES.get_or_init(|| {
        let mut words: HashMap<String, NumberWord> = HashMap::with_capacity(1024);
        let mut put = |spellings: &str, kind: u8, value: i64| {
            let entry = NumberWord { kind, value };
            for sp in spellings.split('|') {
                words.entry(fold_number_word(sp)).or_insert(entry);
            }
        };
        for (value, &spellings) in CARDINALS.iter().enumerate() {
            put(spellings, KIND_UNIT, value as i64);
        }
        put("दस", KIND_UNIT, 10);
        for &(value, spellings) in SCALES {
            put(spellings, KIND_SCALE, value);
        }
        put("साढे|साँढे", KIND_HALF_PREFIX, 2);
        put("सवा", KIND_HALF_PREFIX, 1);
        put("पौने", KIND_HALF_PREFIX, -1);
        put("आधा", KIND_FRACTION, 2);
        put("डेढ|डेढ़", KIND_FRACTION, 6);
        put("अढाई", KIND_FRACTION, 10);
        put("तिहाइ", KIND_DENOMINATOR, 3);
        put("चौथाइ", KIND_DENOMINATOR, 4);
        put("दशमलव|दसमलव|पोइन्ट", KIND_POINT, 0);
        put("माइनस|ऋणात्मक", KIND_NEGATIVE, 0);
        put("डबल", KIND_REPEAT, 2);
        put("ट्रिपल", KIND_REPEAT, 3);
        for &(rank, spellings) in IRREGULAR_ORDINALS {
            put(spellings, KIND_ORDINAL, rank);
        }
        for (value, &spellings) in CARDINALS.iter().enumerate().skip(1) {
            if value == 6 || value == 9 {
                continue;
            }
            for sp in spellings.split('|') {
                let key = fold_number_word(&ordinal_of(sp));
                words.entry(key).or_insert(NumberWord {
                    kind: KIND_ORDINAL,
                    value: value as i64,
                });
            }
        }
        words.insert(
            fold_number_word("दसौँ"),
            NumberWord {
                kind: KIND_ORDINAL,
                value: 10,
            },
        );
        for &(value, spellings) in SCALES {
            if value >= NEEL {
                continue;
            }
            for sp in spellings.split('|') {
                words.insert(
                    fold_number_word(&ordinal_of(sp)),
                    NumberWord {
                        kind: KIND_PLURAL,
                        value,
                    },
                );
            }
        }

        let mut follower_set = HashSet::new();
        for &w in FOLLOWERS {
            follower_set.insert(w);
        }
        for &w in CLASSIFIERS {
            follower_set.insert(w);
        }
        follower_set.insert(YEAR_FOLLOWER);
        follower_set.insert(HOUR_FOLLOWER);
        follower_set.insert(DAY_FOLLOWER);
        follower_set.insert(PERCENT_FOLLOWER);

        NumberTables {
            words,
            follower_set,
        }
    })
}

fn ordinal_of(cardinal: &str) -> String {
    let last = cardinal.chars().next_back().unwrap_or('\0');
    let consonant = ('\u{0915}'..='\u{0939}').contains(&last);
    if consonant {
        format!("{cardinal}\u{094C}\u{0901}")
    } else {
        format!("{cardinal}\u{0914}\u{0901}")
    }
}

fn fold_number_word(word: &str) -> String {
    let chars: Vec<char> = word.chars().collect();
    let n = chars.len();
    let mut out = String::with_capacity(word.len());
    let mut i = 0;
    while i < n {
        let c = chars[i];
        match c {
            '\u{0940}' => out.push('\u{093F}'),
            '\u{0942}' => out.push('\u{0941}'),
            '\u{0908}' => out.push('\u{0907}'),
            '\u{090A}' => out.push('\u{0909}'),
            '\u{0901}' | '\u{0903}' | '\u{200D}' | '\u{200C}' | '\u{093C}' => {}
            '\u{0902}' => {
                let before = if i > 0 { chars[i - 1] } else { ' ' };
                let upper = before == '\u{093F}'
                    || before == '\u{0940}'
                    || ('\u{0947}'..='\u{094C}').contains(&before);
                if !(upper || i + 1 >= n) {
                    out.push('\u{0928}');
                    out.push('\u{094D}');
                }
            }
            '\u{091E}' | '\u{0919}' | '\u{0923}' => {
                if i + 1 < n && chars[i + 1] == '\u{094D}' {
                    out.push('\u{0928}');
                } else {
                    out.push(c);
                }
            }
            '\u{0935}' => out.push('\u{092C}'),
            '\u{0936}' => out.push('\u{0938}'),
            '\u{0920}' => {
                if i + 2 < n && chars[i + 1] == '\u{094D}' && chars[i + 2] == '\u{0920}' {
                    out.push('\u{091F}');
                    out.push('\u{094D}');
                    out.push('\u{0920}');
                    i += 2;
                } else {
                    out.push(c);
                }
            }
            _ => out.push(c),
        }
        i += 1;
    }
    out
}

#[inline]
pub const fn is_any_digit(c: char) -> bool {
    c.is_ascii_digit() || is_nepali_digit(c)
}

#[inline]
const fn digit_value(c: char) -> Option<i64> {
    if c.is_ascii_digit() {
        Some((c as u32 - '0' as u32) as i64)
    } else if is_nepali_digit(c) {
        Some((c as u32 - DIGIT_ZERO as u32) as i64)
    } else {
        None
    }
}

fn lookup_word(word: &str) -> Option<NumberWord> {
    let len = char_len(word);
    if len == 0 || len > MAX_WORD_LENGTH {
        return None;
    }
    number_tables().words.get(&fold_number_word(word)).copied()
}

/// Exact match to `NepaliNumberEngine.isProtected(token)`.
pub fn is_protected_number(token: &str) -> bool {
    if token.chars().any(is_any_digit) {
        return true;
    }
    lookup_word(token).is_some()
}

/// Exact match to `NepaliNumberEngine.isFollower(word)`.
pub fn is_number_follower(word: &str) -> bool {
    number_tables().follower_set.contains(word)
}

/// Exact match to `NepaliNumberEngine.valueOf(word)` for a single Devanagari token or digit string.
pub fn value_of_number_token(text: &str) -> Option<i64> {
    match parse_plain_or_decimal(text)? {
        ParsedNum::Plain { value, negative } => Some(if negative { -value } else { value }),
        ParsedNum::Decimal => None,
    }
}

/// Exact match to `NepaliNumberEngine.followers(previous, limit)`.
pub fn number_followers(previous: &str, limit: usize) -> Vec<String> {
    if limit == 0 {
        return Vec::new();
    }
    let value = match parse_plain_or_decimal(previous) {
        Some(ParsedNum::Plain { value, negative }) => {
            if negative {
                return Vec::new();
            }
            value
        }
        Some(ParsedNum::Decimal) => -1,
        None => return Vec::new(),
    };
    let mut out = Vec::with_capacity(limit.min(FOLLOWERS.len() + 4));
    let mut offer = |word: &str| {
        if out.len() < limit && !out.iter().any(|w| w == word) {
            out.push(word.to_owned());
        }
    };
    if (1900..=2200).contains(&value) {
        offer(YEAR_FOLLOWER);
    }
    if (1..=12).contains(&value) {
        offer(HOUR_FOLLOWER);
    }
    if (1..=32).contains(&value) {
        offer(DAY_FOLLOWER);
    }
    if (1..=100).contains(&value) {
        offer(PERCENT_FOLLOWER);
    }
    for &word in FOLLOWERS {
        offer(word);
    }
    out
}

enum ParsedNum {
    Plain { value: i64, negative: bool },
    Decimal,
}

fn is_phone_literal(text: &str) -> bool {
    if !text
        .chars()
        .all(|c| is_any_digit(c) || matches!(c, ' ' | '-' | '+' | '(' | ')'))
    {
        return false;
    }
    let mut digits = String::new();
    for c in text.chars() {
        if let Some(d) = digit_value(c) {
            digits.push((b'0' + d as u8) as char);
        }
    }
    if text.starts_with('+') {
        let Some(rest) = digits.strip_prefix("977") else {
            return false;
        };
        if rest.len() == 8 && !rest.starts_with('9') {
            digits = format!("0{rest}");
        } else {
            digits = rest.to_owned();
        }
    }
    let bytes = digits.as_bytes();
    (bytes.len() == 10 && bytes[0] == b'9' && matches!(bytes[1], b'6'..=b'8'))
        || (bytes.len() == 9 && bytes[0] == b'0' && bytes[1] != b'0')
}

fn is_numeric_date(text: &str) -> bool {
    let len = char_len(text);
    if !(8..=10).contains(&len) {
        return false;
    }
    let mut parts = 0usize;
    let mut values = [0i64; 3];
    let mut digits = 0usize;
    let mut sep = ' ';
    for c in text.chars() {
        if let Some(v) = digit_value(c) {
            values[parts] = values[parts] * 10 + v;
            digits += 1;
        } else if matches!(c, '/' | '-' | '.')
            && digits > 0
            && parts < 2
            && (sep == ' ' || sep == c)
        {
            sep = c;
            parts += 1;
            digits = 0;
        } else {
            return false;
        }
    }
    parts == 2
        && digits > 0
        && values[0] >= 1000
        && (1..=12).contains(&values[1])
        && (1..=32).contains(&values[2])
}

fn parse_digit_literal(text: &str) -> Option<ParsedNum> {
    let mut chars = text.chars().peekable();
    let mut negative = false;
    if matches!(chars.peek(), Some(&'-' | &'\u{2212}')) {
        negative = true;
        chars.next();
    }
    let mut whole = 0i64;
    let mut whole_digits = 0usize;
    let mut in_fraction = false;
    let mut devanagari = false;
    let mut international = false;
    let mut prev_digit = false;
    while let Some(c) = chars.next() {
        if let Some(v) = digit_value(c) {
            if is_nepali_digit(c) {
                devanagari = true;
            } else {
                international = true;
            }
            if !in_fraction {
                if whole > (i64::MAX - v) / 10 {
                    return None;
                }
                whole = whole * 10 + v;
                whole_digits += 1;
            }
            prev_digit = true;
        } else if c == ','
            && prev_digit
            && !in_fraction
            && chars.peek().copied().is_some_and(is_any_digit)
        {
            prev_digit = false;
        } else if c == '.'
            && prev_digit
            && !in_fraction
            && chars.peek().copied().is_some_and(is_any_digit)
        {
            in_fraction = true;
            prev_digit = false;
        } else {
            return None;
        }
    }
    if whole_digits == 0 || (devanagari && international) {
        return None;
    }
    if in_fraction {
        Some(ParsedNum::Decimal)
    } else {
        Some(ParsedNum::Plain {
            value: whole,
            negative,
        })
    }
}

fn parse_plain_or_decimal(text: &str) -> Option<ParsedNum> {
    let trimmed = kotlin_trim(text);
    if trimmed.is_empty() || char_len(trimmed) > 200 {
        return None;
    }
    if let Some(rest) = trimmed
        .strip_prefix('-')
        .or_else(|| trimmed.strip_prefix('\u{2212}'))
    {
        return match parse_plain_or_decimal(rest)? {
            ParsedNum::Plain { value, negative } if !negative => Some(ParsedNum::Plain {
                value,
                negative: true,
            }),
            ParsedNum::Decimal => Some(ParsedNum::Decimal),
            _ => None,
        };
    }
    if is_phone_literal(trimmed) || is_numeric_date(trimmed) {
        return None;
    }
    // Single-token fast path (covers 99.9% of previousWord calls in predictor & context).
    if !trimmed
        .chars()
        .any(|c| c == ' ' || c == '\u{00A0}' || c == '\t')
    {
        if let Some(num) = parse_digit_literal(trimmed) {
            return Some(num);
        }
        if let Some(w) = lookup_word(trimmed) {
            return match w.kind {
                KIND_UNIT | KIND_SCALE => Some(ParsedNum::Plain {
                    value: w.value,
                    negative: false,
                }),
                _ => None,
            };
        }
        return None;
    }
    // Multi-word cardinal / scale expression fallback (e.g. `दुई लाख`, `एक सय पाँच`).
    let parts: Vec<&str> = trimmed
        .split([' ', '\u{00A0}', '\t'])
        .filter(|s| !s.is_empty())
        .collect();
    if parts.is_empty() {
        return None;
    }
    // Check `माइनस <num>`
    let (neg, start) = if lookup_word(parts[0]).is_some_and(|w| w.kind == KIND_NEGATIVE) {
        (true, 1)
    } else {
        (false, 0)
    };
    if start >= parts.len() {
        return None;
    }
    // Mixed digit + scale (`२ लाख`, `२.५ करोड`)
    if let Some(first_num) = parse_digit_literal(parts[start]) {
        if parts.len() == start + 1 {
            return match first_num {
                ParsedNum::Plain { value, negative } => Some(ParsedNum::Plain {
                    value,
                    negative: negative || neg,
                }),
                ParsedNum::Decimal => Some(ParsedNum::Decimal),
            };
        }
        if parts.len() == start + 2 {
            if let (ParsedNum::Plain { value, negative }, Some(scale)) =
                (first_num, lookup_word(parts[start + 1]))
            {
                if scale.kind == KIND_SCALE {
                    let total = value.checked_mul(scale.value)?;
                    return Some(ParsedNum::Plain {
                        value: total,
                        negative: negative || neg,
                    });
                }
            }
        }
        return None;
    }
    // Word run (`एक सय पाँच`, `पाँच सय`, etc.)
    let mut total = 0i64;
    let mut current = 0i64;
    let mut lowest_big = i64::MAX;
    let mut has_unit = false;
    let mut hundred_used = false;
    let mut zero = false;
    let mut bare = false;
    for (idx, &part) in parts[start..].iter().enumerate() {
        let w = lookup_word(part)?;
        if w.kind == KIND_UNIT {
            if has_unit || zero {
                return None;
            }
            if w.value == 0 {
                if idx > 0 {
                    return None;
                }
                zero = true;
            }
            current += w.value;
            has_unit = true;
        } else if w.kind == KIND_SCALE {
            let scale = w.value;
            if zero || (bare && (current == 100 || current == 0) && idx == 1) {
                return None;
            }
            if scale == HUNDRED {
                if hundred_used {
                    return None;
                }
                if !has_unit {
                    if idx > 0 {
                        return None;
                    }
                    current = 100;
                    bare = true;
                } else {
                    current = current.checked_mul(100)?;
                }
                has_unit = false;
                hundred_used = true;
            } else {
                if current == 0 {
                    if idx == 0 {
                        current = 1;
                        bare = true;
                    } else {
                        return None;
                    }
                }
                if scale >= lowest_big {
                    return None;
                }
                let group = current.checked_mul(scale)?;
                total = total.checked_add(group)?;
                lowest_big = scale;
                current = 0;
                has_unit = false;
                hundred_used = false;
            }
        } else {
            return None;
        }
    }
    let val = total.checked_add(current)?;
    Some(ParsedNum::Plain {
        value: val,
        negative: neg,
    })
}
