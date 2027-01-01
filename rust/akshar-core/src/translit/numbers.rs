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

//! Shared Nepali numerical intelligence engine.
//!
//! Mirrors all 10 files under `core/nepali-linguistics/.../numbers/`:
//! `NepaliDigits.kt`, `NumberModel.kt`, `NepaliNumberWords.kt`, `NepaliNumberMarkers.kt`,
//! `NumberTokens.kt`, `NumberRunParser.kt`, `NumberExpressionParser.kt`,
//! `NepaliNumberFormatter.kt`, `NumberNormalizer.kt`, and `NepaliNumberEngine.kt`.

use std::collections::{HashMap, HashSet};
use std::sync::OnceLock;

// -----------------------------------------------------------------------------
// Bikram Sambat calendar validation subset (mirrors BikramSambatCalendar.kt)
// -----------------------------------------------------------------------------

const BS_MIN_YEAR: i32 = 1970;
const BS_MAX_YEAR: i32 = 2100;

const BS_MONTH_NAMES_NEPALI: [&str; 12] = [
    "बैशाख",
    "जेठ",
    "असार",
    "साउन",
    "भदौ",
    "असोज",
    "कात्तिक",
    "मंसिर",
    "पुस",
    "माघ",
    "फागुन",
    "चैत",
];

const BS_MONTH_TABLE: [&str; 131] = [
    "223222101011",
    "223231101011",
    "232321110012",
    "132321110102",
    "223222101011",
    "223321101011",
    "232321110012",
    "132321110102",
    "223222101011",
    "223321101011",
    "232321110012",
    "222322011011",
    "223222101011",
    "223321101011",
    "232321110012",
    "222322011011",
    "223222101011",
    "232321101011",
    "232321110012",
    "222322011011",
    "223222101011",
    "232321110011",
    "232321110102",
    "223222101011",
    "223222101011",
    "232321110011",
    "232321110102",
    "223222101011",
    "223222101011",
    "232321110012",
    "132321110102",
    "223222101011",
    "223321101011",
    "232321110012",
    "132321110102",
    "223222101011",
    "223321101011",
    "232321110012",
    "222322011002",
    "223222101011",
    "223321101011",
    "232321110012",
    "222322011011",
    "223222101011",
    "223321101011",
    "232321110012",
    "222322011011",
    "223222101011",
    "232321101011",
    "232321110102",
    "222322101011",
    "223222101011",
    "232321110011",
    "232321110102",
    "222322101011",
    "223222101011",
    "232321110012",
    "132321110102",
    "223222101011",
    "223231101011",
    "232321110012",
    "132321110102",
    "223222101011",
    "223321101011",
    "232321110012",
    "132322011002",
    "223222101011",
    "223321101011",
    "232321110012",
    "222322011011",
    "223222101011",
    "223321101011",
    "232321110012",
    "222322011011",
    "223222101011",
    "232321101011",
    "232321110012",
    "222322101011",
    "223222101011",
    "232321110011",
    "232321110102",
    "222322101011",
    "223222101011",
    "232321110011",
    "232321110102",
    "223222101011",
    "223231101011",
    "232321110012",
    "132321110102",
    "223222101011",
    "223321101011",
    "232321110012",
    "222322010102",
    "223222101011",
    "223321101011",
    "232321110012",
    "222322011002",
    "223222101011",
    "223321101011",
    "232321110012",
    "222322011011",
    "223222101011",
    "232321101011",
    "232321110012",
    "222322101011",
    "223222101011",
    "232321110011",
    "232321110102",
    "222322101011",
    "223222101011",
    "232321110011",
    "232321110102",
    "223222101011",
    "223222101011",
    "223221110111",
    "232312110111",
    "132321110111",
    "223222110111",
    "123312110111",
    "132321110111",
    "132321110111",
    "223222110111",
    "123321110111",
    "132321110111",
    "223221110111",
    "223222101111",
    "123321101011",
    "232321110111",
    "223222010102",
    "223222100111",
    "232312101011",
];

#[inline]
fn bs_is_supported_year(year: i32) -> bool {
    (BS_MIN_YEAR..=BS_MAX_YEAR).contains(&year)
}

#[inline]
fn bs_is_valid(year: i32, month: i32, day: i32) -> bool {
    if !bs_is_supported_year(year) || !(1..=12).contains(&month) {
        return false;
    }
    let row = BS_MONTH_TABLE[(year - BS_MIN_YEAR) as usize].as_bytes();
    let max_days = 29 + i32::from(row[(month - 1) as usize] - b'0');
    (1..=max_days).contains(&day)
}

#[inline]
fn is_gregorian_leap_year(year: i32) -> bool {
    (year % 4 == 0 && year % 100 != 0) || year % 400 == 0
}

#[inline]
fn days_in_gregorian_month(year: i32, month: i32) -> i32 {
    match month {
        2 => {
            if is_gregorian_leap_year(year) {
                29
            } else {
                28
            }
        }
        4 | 6 | 9 | 11 => 30,
        1..=12 => 31,
        _ => 0,
    }
}

// -----------------------------------------------------------------------------
// Model types (mirrors NumberModel.kt)
// -----------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum NumberStyle {
    KeepWords,
    DigitsWhereNumeric,
    AlwaysDigits,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum DigitSystem {
    Devanagari,
    International,
    FollowText,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum CurrencyForm {
    Word,
    Symbol,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum PercentForm {
    Word,
    Symbol,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum TimeForm {
    Words,
    Clock,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum LargeNumberForm {
    Digits,
    ScaleWord,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct NumberOptions {
    pub style: NumberStyle,
    pub digits: DigitSystem,
    pub grouping: bool,
    pub currency: CurrencyForm,
    pub percent: PercentForm,
    pub time: TimeForm,
    pub large: LargeNumberForm,
    pub convert_existing_digits: bool,
}

impl Default for NumberOptions {
    fn default() -> Self {
        Self {
            style: NumberStyle::DigitsWhereNumeric,
            digits: DigitSystem::FollowText,
            grouping: true,
            currency: CurrencyForm::Word,
            percent: PercentForm::Word,
            time: TimeForm::Words,
            large: LargeNumberForm::ScaleWord,
            convert_existing_digits: false,
        }
    }
}

impl NumberOptions {
    pub const DEFAULT: Self = Self {
        style: NumberStyle::DigitsWhereNumeric,
        digits: DigitSystem::FollowText,
        grouping: true,
        currency: CurrencyForm::Word,
        percent: PercentForm::Word,
        time: TimeForm::Words,
        large: LargeNumberForm::ScaleWord,
        convert_existing_digits: false,
    };

    pub const KEEP_WORDS: Self = Self {
        style: NumberStyle::KeepWords,
        ..Self::DEFAULT
    };

    pub const ALWAYS_DIGITS: Self = Self {
        style: NumberStyle::AlwaysDigits,
        ..Self::DEFAULT
    };
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum NumberCategory {
    Plain,
    Decimal,
    Fraction,
    Ordinal,
    Percentage,
    Currency,
    Date,
    Time,
    Phone,
    Measurement,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum NumberRule {
    CompoundNumber,
    CurrencyAmount,
    Percentage,
    Measurement,
    ClockTime,
    Date,
    Decimal,
    NegativeNumber,
    PhoneNumber,
    DigitSequence,
    AlwaysDigitsStyle,
    DigitSystem,
    KeepWordsStyle,
    SingleWordNumber,
    EkIndefinite,
    FixedExpression,
    ApproximatePair,
    ApproximatePlural,
    OrdinalInProse,
    NameOrTitle,
    ChaCopula,
    FractionWord,
    WrittenWithDigits,
    Unsure,
}

impl NumberRule {
    pub const fn converts(self) -> bool {
        matches!(
            self,
            Self::CompoundNumber
                | Self::CurrencyAmount
                | Self::Percentage
                | Self::Measurement
                | Self::ClockTime
                | Self::Date
                | Self::Decimal
                | Self::NegativeNumber
                | Self::PhoneNumber
                | Self::DigitSequence
                | Self::AlwaysDigitsStyle
                | Self::DigitSystem
        )
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NumberDecision {
    pub start_utf16: usize,
    pub end_utf16: usize,
    pub category: NumberCategory,
    pub rule: NumberRule,
    pub replacement: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NumberNormalization {
    pub text: String,
    pub decisions: Vec<NumberDecision>,
}

impl NumberNormalization {
    pub fn changed(&self) -> bool {
        self.decisions.iter().any(|d| d.replacement.is_some())
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NepaliDecimal {
    pub whole: i64,
    pub fraction: String,
    pub negative: bool,
}

impl NepaliDecimal {
    pub fn whole_only(whole: i64) -> Self {
        Self {
            whole,
            fraction: String::new(),
            negative: false,
        }
    }

    pub fn is_whole(&self) -> bool {
        self.fraction.is_empty()
    }

    pub fn to_plain_string(&self) -> String {
        let mut out = String::new();
        if self.negative {
            out.push('-');
        }
        out.push_str(&self.whole.to_string());
        if !self.fraction.is_empty() {
            out.push('.');
            out.push_str(&self.fraction);
        }
        out
    }

    pub fn same_value(&self, other: &Self) -> bool {
        let f1 = self.fraction.trim_end_matches('0');
        let f2 = other.fraction.trim_end_matches('0');
        self.whole == other.whole
            && f1 == f2
            && (self.negative == other.negative || (self.whole == 0 && f1.is_empty()))
    }

    pub fn of_quarters(quarters: i64) -> Self {
        let frac = match quarters % 4 {
            1 => "25",
            2 => "5",
            3 => "75",
            _ => "",
        };
        Self {
            whole: quarters / 4,
            fraction: frac.to_owned(),
            negative: false,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum CurrencyUnit {
    Npr,
    Inr,
    Usd,
    Eur,
    Gbp,
}

impl CurrencyUnit {
    pub const fn word(self) -> &'static str {
        match self {
            Self::Npr => "रुपैयाँ",
            Self::Inr => "भारु",
            Self::Usd => "डलर",
            Self::Eur => "युरो",
            Self::Gbp => "पाउन्ड",
        }
    }

    pub const fn symbol(self) -> &'static str {
        match self {
            Self::Npr => "रु.",
            Self::Inr => "भारु",
            Self::Usd => "$",
            Self::Eur => "€",
            Self::Gbp => "£",
        }
    }

    pub const fn minor_word(self) -> Option<&'static str> {
        match self {
            Self::Npr | Self::Inr => Some("पैसा"),
            Self::Usd => Some("सेन्ट"),
            Self::Eur | Self::Gbp => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum CalendarKind {
    BikramSambat,
    Gregorian,
    Unknown,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum DayPeriod {
    Morning = 0,
    Day = 1,
    Evening = 2,
    Night = 3,
}

impl DayPeriod {
    pub const fn word(self) -> &'static str {
        match self {
            Self::Morning => "बिहान",
            Self::Day => "दिउँसो",
            Self::Evening => "बेलुका",
            Self::Night => "राति",
        }
    }

    const fn from_index(idx: usize) -> Self {
        match idx {
            0 => Self::Morning,
            1 => Self::Day,
            2 => Self::Evening,
            _ => Self::Night,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum PhoneKind {
    Mobile,
    Landline,
    Unknown,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum MeasureKind {
    Weight,
    Length,
    Area,
    Volume,
    Duration,
    Temperature,
    Power,
    Data,
    Count,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MeasureUnit {
    pub word: String,
    pub kind: MeasureKind,
    pub traditional: bool,
    pub soft: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum NumberExpression {
    Plain {
        value: i64,
        negative: bool,
    },
    Decimal(NepaliDecimal),
    Fraction {
        numerator: i64,
        denominator: i64,
    },
    Ordinal {
        rank: i64,
    },
    Percentage(NepaliDecimal),
    Currency {
        amount: NepaliDecimal,
        unit: CurrencyUnit,
    },
    Date {
        calendar: CalendarKind,
        year: Option<i32>,
        month: Option<i32>,
        day: Option<i32>,
    },
    Time {
        hour: i32,
        minute: i32,
        period: Option<DayPeriod>,
    },
    Phone {
        digits: String,
        kind: PhoneKind,
    },
    Measurement {
        amount: NepaliDecimal,
        unit: MeasureUnit,
    },
}

impl NumberExpression {
    pub const fn category(&self) -> NumberCategory {
        match self {
            Self::Plain { .. } => NumberCategory::Plain,
            Self::Decimal(_) => NumberCategory::Decimal,
            Self::Fraction { .. } => NumberCategory::Fraction,
            Self::Ordinal { .. } => NumberCategory::Ordinal,
            Self::Percentage(_) => NumberCategory::Percentage,
            Self::Currency { .. } => NumberCategory::Currency,
            Self::Date { .. } => NumberCategory::Date,
            Self::Time { .. } => NumberCategory::Time,
            Self::Phone { .. } => NumberCategory::Phone,
            Self::Measurement { .. } => NumberCategory::Measurement,
        }
    }

    pub fn fraction_to_decimal(numerator: i64, denominator: i64) -> Option<NepaliDecimal> {
        match denominator {
            1 => Some(NepaliDecimal::whole_only(numerator)),
            2 => Some(NepaliDecimal::of_quarters(numerator * 2)),
            4 => Some(NepaliDecimal::of_quarters(numerator)),
            _ => None,
        }
    }
}

// -----------------------------------------------------------------------------
// Digits (mirrors NepaliDigits.kt)
// -----------------------------------------------------------------------------

const DEVANAGARI_ZERO: char = '\u{0966}';
const GROUPING_MIN_DIGITS: usize = 5;

#[inline]
pub const fn is_devanagari_digit(c: char) -> bool {
    matches!(c, '\u{0966}'..='\u{096F}')
}

#[inline]
pub const fn is_international_digit(c: char) -> bool {
    c.is_ascii_digit()
}

#[inline]
pub const fn is_digit(c: char) -> bool {
    is_international_digit(c) || is_devanagari_digit(c)
}

#[inline]
pub const fn digit_value(c: char) -> i32 {
    if is_international_digit(c) {
        (c as i32) - ('0' as i32)
    } else if is_devanagari_digit(c) {
        (c as i32) - (DEVANAGARI_ZERO as i32)
    } else {
        -1
    }
}

#[inline]
fn digit_char(value: i32, system: DigitSystem) -> char {
    if system == DigitSystem::International {
        (b'0' + (value as u8)) as char
    } else {
        char::from_u32((DEVANAGARI_ZERO as u32) + (value as u32)).unwrap_or(DEVANAGARI_ZERO)
    }
}

#[inline]
fn resolved_system(system: DigitSystem) -> DigitSystem {
    if system == DigitSystem::FollowText {
        DigitSystem::Devanagari
    } else {
        system
    }
}

pub fn convert_digits(text: &str, system: DigitSystem) -> String {
    if system == DigitSystem::FollowText {
        return text.to_owned();
    }
    let mut out: Option<String> = None;
    for (byte_idx, c) in text.char_indices() {
        let wrong = if system == DigitSystem::Devanagari {
            is_international_digit(c)
        } else {
            is_devanagari_digit(c)
        };
        if wrong {
            let buf = out.get_or_insert_with(|| {
                let mut s = String::with_capacity(text.len());
                s.push_str(&text[..byte_idx]);
                s
            });
            buf.push(digit_char(digit_value(c), system));
        } else if let Some(buf) = out.as_mut() {
            buf.push(c);
        }
    }
    out.unwrap_or_else(|| text.to_owned())
}

pub fn digit_system_of(text: &str) -> Option<DigitSystem> {
    for c in text.chars() {
        if is_devanagari_digit(c) {
            return Some(DigitSystem::Devanagari);
        }
        if is_international_digit(c) {
            return Some(DigitSystem::International);
        }
    }
    None
}

pub fn format_whole(value: i64, system: DigitSystem, grouping: bool) -> String {
    let plain = value.to_string();
    let grouped = if grouping && plain.len() >= GROUPING_MIN_DIGITS {
        group_digits(&plain)
    } else {
        plain
    };
    convert_digits(&grouped, resolved_system(system))
}

pub fn format_decimal(value: &NepaliDecimal, system: DigitSystem, grouping: bool) -> String {
    let whole = format_whole(value.whole, system, grouping);
    let sign = if value.negative { "-" } else { "" };
    if value.is_whole() {
        return format!("{sign}{whole}");
    }
    let frac = convert_digits(&value.fraction, resolved_system(system));
    format!("{sign}{whole}.{frac}")
}

pub fn format_sequence(digits: &str, system: DigitSystem) -> String {
    convert_digits(digits, resolved_system(system))
}

fn group_digits(digits: &str) -> String {
    if digits.len() <= 3 {
        return digits.to_owned();
    }
    let mut out = String::with_capacity(digits.len() + digits.len() / 2);
    let head = digits.len() - 3;
    let first = if head.is_multiple_of(2) { 2 } else { 1 };
    out.push_str(&digits[..first]);
    let mut i = first;
    while i < head {
        out.push(',');
        out.push_str(&digits[i..i + 2]);
        i += 2;
    }
    out.push(',');
    out.push_str(&digits[head..]);
    out
}

pub fn parse_digits(text: &str) -> Option<NepaliDecimal> {
    let chars: Vec<char> = text.chars().collect();
    let end = chars.len();
    let mut i = 0;
    let mut negative = false;
    if i < end && (chars[i] == '-' || chars[i] == '\u{2212}') {
        negative = true;
        i += 1;
    }
    let mut whole: i64 = 0;
    let mut whole_digits = 0usize;
    let mut fraction: Option<String> = None;
    let mut devanagari = false;
    let mut international = false;
    let mut previous_digit = false;
    while i < end {
        let c = chars[i];
        let val = digit_value(c);
        if val >= 0 {
            if is_devanagari_digit(c) {
                devanagari = true;
            } else {
                international = true;
            }
            if let Some(frac) = fraction.as_mut() {
                frac.push((b'0' + (val as u8)) as char);
            } else {
                let v64 = i64::from(val);
                if whole > (i64::MAX - v64) / 10 {
                    return None;
                }
                whole = whole * 10 + v64;
                whole_digits += 1;
            }
            previous_digit = true;
        } else if c == ','
            && previous_digit
            && fraction.is_none()
            && i + 1 < end
            && is_digit(chars[i + 1])
        {
            previous_digit = false;
        } else if c == '.'
            && previous_digit
            && fraction.is_none()
            && i + 1 < end
            && is_digit(chars[i + 1])
        {
            fraction = Some(String::new());
            previous_digit = false;
        } else {
            return None;
        }
        i += 1;
    }
    if whole_digits == 0 || (devanagari && international) {
        return None;
    }
    Some(NepaliDecimal {
        whole,
        fraction: fraction.unwrap_or_default(),
        negative,
    })
}

pub fn digits_only(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for c in text.chars() {
        let v = digit_value(c);
        if v >= 0 {
            out.push((b'0' + (v as u8)) as char);
        }
    }
    out
}

pub fn phone_kind(digits: &str) -> Option<PhoneKind> {
    let b = digits.as_bytes();
    if b.len() == 10 && b[0] == b'9' && matches!(b[1], b'6'..=b'8') {
        Some(PhoneKind::Mobile)
    } else if b.len() == 9 && b[0] == b'0' && b[1] != b'0' {
        Some(PhoneKind::Landline)
    } else {
        None
    }
}

// -----------------------------------------------------------------------------
// Static immutable tables (mirrors NepaliNumberWords.kt & NepaliNumberMarkers.kt)
// -----------------------------------------------------------------------------

const HUNDRED: i64 = 100;
const THOUSAND: i64 = 1_000;
const LAKH: i64 = 100_000;
const CRORE: i64 = 10_000_000;
const ARAB: i64 = 1_000_000_000;
const KHARAB: i64 = 100_000_000_000;
const NEEL: i64 = 10_000_000_000_000;
const PADMA: i64 = 1_000_000_000_000_000;
const SHANKHA: i64 = 100_000_000_000_000_000;

const CARDINALS: [&str; 100] = [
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

struct ScaleDef {
    value: i64,
    word: &'static str,
    spellings: &'static str,
}

impl ScaleDef {
    const fn rare(&self) -> bool {
        self.value >= NEEL
    }
}

const SCALES: [ScaleDef; 9] = [
    ScaleDef {
        value: SHANKHA,
        word: "शङ्ख",
        spellings: "शङ्ख|शंख",
    },
    ScaleDef {
        value: PADMA,
        word: "पद्म",
        spellings: "पद्म",
    },
    ScaleDef {
        value: NEEL,
        word: "नील",
        spellings: "नील",
    },
    ScaleDef {
        value: KHARAB,
        word: "खर्ब",
        spellings: "खर्ब|खरब",
    },
    ScaleDef {
        value: ARAB,
        word: "अर्ब",
        spellings: "अर्ब|अरब",
    },
    ScaleDef {
        value: CRORE,
        word: "करोड",
        spellings: "करोड|करोड़",
    },
    ScaleDef {
        value: LAKH,
        word: "लाख",
        spellings: "लाख",
    },
    ScaleDef {
        value: THOUSAND,
        word: "हजार",
        spellings: "हजार|हज़ार",
    },
    ScaleDef {
        value: HUNDRED,
        word: "सय",
        spellings: "सय|सै",
    },
];

const IRREGULAR_ORDINALS: [(i64, &str); 6] = [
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

const MK_CURRENCY: u8 = 1;
const MK_CURRENCY_MINOR: u8 = 2;
const MK_PERCENT: u8 = 3;
const MK_UNIT: u8 = 4;
const MK_CLOCK: u8 = 5;
const MK_CLOCK_PAST: u8 = 6;
const MK_MINUTE: u8 = 7;
const MK_DAY_OF_MONTH: u8 = 8;
const MK_MONTH_BS: u8 = 9;
const MK_MONTH_AD: u8 = 10;
const MK_YEAR_WORD: u8 = 11;
const MK_ERA: u8 = 12;
const MK_PERIOD: u8 = 13;
const MK_CLASSIFIER: u8 = 14;
const MK_UNIT_PREFIX: u8 = 15;

#[derive(Debug, Clone)]
struct NumberWordEntry {
    kind: u8,
    value: i64,
    canonical: String,
}

#[derive(Debug, Clone)]
struct MarkerEntry {
    kind: u8,
    canonical: String,
    index: i32,
    unit: Option<MeasureUnit>,
    currency: Option<CurrencyUnit>,
    gregorian: bool,
    ambiguous: bool,
}

const BS_MONTH_SPELLINGS: [&str; 12] = [
    "वैशाख|बैसाख",
    "जेठ|जेष्ठ|ज्येष्ठ",
    "असार|आषाढ|असाढ",
    "साउन|श्रावण|सावन",
    "भदौ|भाद्र",
    "असोज|आश्विन|असौज",
    "कात्तिक|कार्तिक|कार्त्तिक",
    "मंसिर|मङ्सिर|मङ्गसिर",
    "पुस|पौष|पुष",
    "माघ",
    "फागुन|फाल्गुन|फाल्गुण",
    "चैत|चैत्र",
];

const GREGORIAN_MONTHS: [&str; 12] = [
    "जनवरी",
    "फेब्रुअरी",
    "मार्च",
    "अप्रिल",
    "मे",
    "जुन",
    "जुलाई",
    "अगस्ट",
    "सेप्टेम्बर",
    "अक्टोबर",
    "नोभेम्बर",
    "डिसेम्बर",
];

const GREGORIAN_MONTH_SPELLINGS: [&str; 12] = [
    "",
    "फेब्रुवरी|फेब्रुअरि",
    "",
    "एप्रिल",
    "",
    "जून",
    "जुलाइ",
    "अगस्त|अगष्ट",
    "सेप्टेम्वर|सेप्टेम्बेर",
    "अक्टुबर|अक्टोवर",
    "नोभेम्वर|नवम्बर",
    "डिसेम्वर|दिसम्बर",
];

const SUFFIXES: [&str; 25] = [
    "सम्मको",
    "सम्ममा",
    "भन्दा",
    "देखि",
    "सम्म",
    "लाई",
    "बाट",
    "तिर",
    "भित्र",
    "सँग",
    "पछि",
    "अघि",
    "जति",
    "मात्र",
    "समेत",
    "सहित",
    "भरि",
    "पनि",
    "कै",
    "को",
    "का",
    "की",
    "मा",
    "ले",
    "नै",
];

const CLASSIFIERS: [&str; 9] = [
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

const FOLLOWERS: [&str; 16] = [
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

const YEAR_FOLLOWER: &str = "साल";
const HOUR_FOLLOWER: &str = "बजे";
const DAY_FOLLOWER: &str = "गते";
const PERCENT_FOLLOWER: &str = "प्रतिशत";

struct NumberTables {
    words: HashMap<String, NumberWordEntry>,
    markers: HashMap<String, MarkerEntry>,
    fixed_expressions: HashSet<String>,
    names: HashSet<String>,
    follower_set: HashSet<&'static str>,
}

fn tables() -> &'static NumberTables {
    static TABLES: OnceLock<NumberTables> = OnceLock::new();
    TABLES.get_or_init(build_tables)
}

fn build_tables() -> NumberTables {
    let mut words: HashMap<String, NumberWordEntry> = HashMap::with_capacity(1024);
    let mut put_word = |spellings: &str, kind: u8, value: i64| {
        let canonical = spellings.split('|').next().unwrap_or(spellings).to_owned();
        let entry = NumberWordEntry {
            kind,
            value,
            canonical,
        };
        for sp in spellings.split('|') {
            let key = fold_number_word(sp, true);
            words.entry(key).or_insert_with(|| entry.clone());
        }
    };

    for (v, &row) in CARDINALS.iter().enumerate() {
        put_word(row, KIND_UNIT, v as i64);
    }
    put_word("दस", KIND_UNIT, 10);
    for scale in &SCALES {
        put_word(scale.spellings, KIND_SCALE, scale.value);
    }
    put_word("साढे|साँढे", KIND_HALF_PREFIX, 2);
    put_word("सवा", KIND_HALF_PREFIX, 1);
    put_word("पौने", KIND_HALF_PREFIX, -1);
    put_word("आधा", KIND_FRACTION, 2);
    put_word("डेढ|डेढ़", KIND_FRACTION, 6);
    put_word("अढाई", KIND_FRACTION, 10);
    put_word("तिहाइ", KIND_DENOMINATOR, 3);
    put_word("चौथाइ", KIND_DENOMINATOR, 4);
    put_word("दशमलव|दसमलव|पोइन्ट", KIND_POINT, 0);
    put_word("माइनस|ऋणात्मक", KIND_NEGATIVE, 0);
    put_word("डबल", KIND_REPEAT, 2);
    put_word("ट्रिपल", KIND_REPEAT, 3);
    for &(rank, spellings) in &IRREGULAR_ORDINALS {
        put_word(spellings, KIND_ORDINAL, rank);
    }
    for (value, &row) in CARDINALS.iter().enumerate().skip(1) {
        if value == 6 || value == 9 {
            continue;
        }
        let canon_ord = ordinal_of(cardinal_str(value));
        for sp in row.split('|') {
            let key = fold_number_word(&ordinal_of(sp), true);
            words.entry(key).or_insert_with(|| NumberWordEntry {
                kind: KIND_ORDINAL,
                value: value as i64,
                canonical: canon_ord.clone(),
            });
        }
    }
    words.insert(
        fold_number_word("दसौँ", true),
        NumberWordEntry {
            kind: KIND_ORDINAL,
            value: 10,
            canonical: ordinal_of(cardinal_str(10)),
        },
    );
    for scale in &SCALES {
        if scale.rare() {
            continue;
        }
        let canon_ord = ordinal_of(scale.word);
        for sp in scale.spellings.split('|') {
            words.insert(
                fold_number_word(&ordinal_of(sp), true),
                NumberWordEntry {
                    kind: KIND_PLURAL,
                    value: scale.value,
                    canonical: canon_ord.clone(),
                },
            );
        }
    }

    let mut markers: HashMap<String, MarkerEntry> = HashMap::with_capacity(512);
    fn put_marker(markers: &mut HashMap<String, MarkerEntry>, spellings: &str, m: MarkerEntry) {
        for sp in spellings.split('|') {
            markers.insert(fold_marker_word(sp), m.clone());
        }
    }
    fn add_unit(
        markers: &mut HashMap<String, MarkerEntry>,
        spellings: &str,
        kind: MeasureKind,
        traditional: bool,
        soft: bool,
    ) {
        let canonical = spellings.split('|').next().unwrap_or(spellings).to_owned();
        let unit = MeasureUnit {
            word: canonical.clone(),
            kind,
            traditional,
            soft,
        };
        let m = MarkerEntry {
            kind: MK_UNIT,
            canonical,
            index: 0,
            unit: Some(unit),
            currency: None,
            gregorian: false,
            ambiguous: false,
        };
        put_marker(markers, spellings, m);
    }

    put_marker(
        &mut markers,
        "रुपैयाँ|रुपियाँ|रुपया|रुपये|रुपैया",
        MarkerEntry {
            kind: MK_CURRENCY,
            canonical: String::from("रुपैयाँ"),
            index: 0,
            unit: None,
            currency: Some(CurrencyUnit::Npr),
            gregorian: false,
            ambiguous: false,
        },
    );
    put_marker(
        &mut markers,
        "रु|रू|rs|npr|नेरु",
        MarkerEntry {
            kind: MK_CURRENCY,
            canonical: String::from("रु."),
            index: 0,
            unit: None,
            currency: Some(CurrencyUnit::Npr),
            gregorian: false,
            ambiguous: false,
        },
    );
    put_marker(
        &mut markers,
        "भारु|inr",
        MarkerEntry {
            kind: MK_CURRENCY,
            canonical: String::from("भारु"),
            index: 0,
            unit: None,
            currency: Some(CurrencyUnit::Inr),
            gregorian: false,
            ambiguous: false,
        },
    );
    put_marker(
        &mut markers,
        "डलर|usd",
        MarkerEntry {
            kind: MK_CURRENCY,
            canonical: String::from("डलर"),
            index: 0,
            unit: None,
            currency: Some(CurrencyUnit::Usd),
            gregorian: false,
            ambiguous: false,
        },
    );
    put_marker(
        &mut markers,
        "युरो|eur",
        MarkerEntry {
            kind: MK_CURRENCY,
            canonical: String::from("युरो"),
            index: 0,
            unit: None,
            currency: Some(CurrencyUnit::Eur),
            gregorian: false,
            ambiguous: false,
        },
    );
    put_marker(
        &mut markers,
        "पाउन्ड|gbp",
        MarkerEntry {
            kind: MK_CURRENCY,
            canonical: String::from("पाउन्ड"),
            index: 0,
            unit: None,
            currency: Some(CurrencyUnit::Gbp),
            gregorian: false,
            ambiguous: false,
        },
    );
    put_marker(
        &mut markers,
        "पैसा",
        MarkerEntry {
            kind: MK_CURRENCY_MINOR,
            canonical: String::from("पैसा"),
            index: 0,
            unit: None,
            currency: Some(CurrencyUnit::Npr),
            gregorian: false,
            ambiguous: false,
        },
    );
    put_marker(
        &mut markers,
        "सेन्ट",
        MarkerEntry {
            kind: MK_CURRENCY_MINOR,
            canonical: String::from("सेन्ट"),
            index: 0,
            unit: None,
            currency: Some(CurrencyUnit::Usd),
            gregorian: false,
            ambiguous: false,
        },
    );
    put_marker(
        &mut markers,
        "प्रतिशत|प्रतिसत|परसेन्ट|पर्सेन्ट",
        MarkerEntry {
            kind: MK_PERCENT,
            canonical: String::from("प्रतिशत"),
            index: 0,
            unit: None,
            currency: None,
            gregorian: false,
            ambiguous: false,
        },
    );

    add_unit(
        &mut markers,
        "किलो|किलोग्राम|केजी",
        MeasureKind::Weight,
        false,
        false,
    );
    add_unit(&mut markers, "ग्राम", MeasureKind::Weight, false, false);
    add_unit(&mut markers, "मिलिग्राम", MeasureKind::Weight, false, false);
    add_unit(&mut markers, "क्विन्टल", MeasureKind::Weight, false, false);
    add_unit(&mut markers, "टन", MeasureKind::Weight, false, false);
    add_unit(&mut markers, "तोला", MeasureKind::Weight, true, false);
    add_unit(&mut markers, "धार्नी", MeasureKind::Weight, true, false);
    add_unit(&mut markers, "मिटर", MeasureKind::Length, false, false);
    add_unit(&mut markers, "किलोमिटर", MeasureKind::Length, false, false);
    add_unit(&mut markers, "सेन्टिमिटर", MeasureKind::Length, false, false);
    add_unit(&mut markers, "मिलिमिटर", MeasureKind::Length, false, false);
    add_unit(&mut markers, "फिट|फुट", MeasureKind::Length, false, false);
    add_unit(&mut markers, "इन्च|इन्ची", MeasureKind::Length, false, false);
    add_unit(&mut markers, "माइल", MeasureKind::Length, false, false);
    add_unit(&mut markers, "कोस", MeasureKind::Length, true, false);
    add_unit(&mut markers, "रोपनी", MeasureKind::Area, true, false);
    add_unit(&mut markers, "आना", MeasureKind::Area, true, false);
    add_unit(&mut markers, "बिघा", MeasureKind::Area, true, false);
    add_unit(&mut markers, "कट्ठा", MeasureKind::Area, true, false);
    add_unit(&mut markers, "धुर", MeasureKind::Area, true, false);
    add_unit(&mut markers, "हेक्टर", MeasureKind::Area, false, false);
    add_unit(&mut markers, "लिटर", MeasureKind::Volume, false, false);
    add_unit(&mut markers, "मिलिलिटर", MeasureKind::Volume, false, false);
    add_unit(&mut markers, "पाथी", MeasureKind::Volume, true, false);
    add_unit(&mut markers, "माना", MeasureKind::Volume, true, false);
    add_unit(&mut markers, "मुरी", MeasureKind::Volume, true, false);
    add_unit(
        &mut markers,
        "डिग्री",
        MeasureKind::Temperature,
        false,
        false,
    );
    add_unit(&mut markers, "वाट", MeasureKind::Power, false, false);
    add_unit(&mut markers, "किलोवाट", MeasureKind::Power, false, false);
    add_unit(&mut markers, "मेगावाट", MeasureKind::Power, false, false);
    add_unit(&mut markers, "युनिट", MeasureKind::Power, false, false);
    add_unit(&mut markers, "एमबी", MeasureKind::Data, false, false);
    add_unit(&mut markers, "जीबी", MeasureKind::Data, false, false);
    add_unit(
        &mut markers,
        "घण्टा|घन्टा",
        MeasureKind::Duration,
        false,
        true,
    );
    add_unit(&mut markers, "मिनेट", MeasureKind::Duration, false, true);
    add_unit(&mut markers, "सेकेन्ड", MeasureKind::Duration, false, true);
    add_unit(&mut markers, "दिन", MeasureKind::Duration, false, true);
    add_unit(
        &mut markers,
        "हप्ता|साता",
        MeasureKind::Duration,
        false,
        true,
    );
    add_unit(&mut markers, "महिना", MeasureKind::Duration, false, true);
    add_unit(&mut markers, "वर्ष", MeasureKind::Duration, false, true);
    add_unit(&mut markers, "दर्जन", MeasureKind::Count, false, true);

    let minute_unit = markers
        .get(&fold_marker_word("मिनेट"))
        .and_then(|m| m.unit.clone());

    let mut put_m = |spellings: &str, m: MarkerEntry| {
        put_marker(&mut markers, spellings, m);
    };
    put_m(
        "वर्ग|घन",
        MarkerEntry {
            kind: MK_UNIT_PREFIX,
            canonical: String::from("वर्ग"),
            index: 0,
            unit: None,
            currency: None,
            gregorian: false,
            ambiguous: false,
        },
    );
    put_m(
        "बजे|बज्यो|बज्न|बजेको|बजी",
        MarkerEntry {
            kind: MK_CLOCK,
            canonical: String::from("बजे"),
            index: 0,
            unit: None,
            currency: None,
            gregorian: false,
            ambiguous: false,
        },
    );
    put_m(
        "बजेर",
        MarkerEntry {
            kind: MK_CLOCK_PAST,
            canonical: String::from("बजेर"),
            index: 0,
            unit: None,
            currency: None,
            gregorian: false,
            ambiguous: false,
        },
    );
    put_m(
        "मिनेट",
        MarkerEntry {
            kind: MK_MINUTE,
            canonical: String::from("मिनेट"),
            index: 0,
            unit: minute_unit,
            currency: None,
            gregorian: false,
            ambiguous: false,
        },
    );
    put_m(
        "गते",
        MarkerEntry {
            kind: MK_DAY_OF_MONTH,
            canonical: String::from("गते"),
            index: 0,
            unit: None,
            currency: None,
            gregorian: false,
            ambiguous: false,
        },
    );
    put_m(
        "तारिख|तारीख",
        MarkerEntry {
            kind: MK_DAY_OF_MONTH,
            canonical: String::from("तारिख"),
            index: 0,
            unit: None,
            currency: None,
            gregorian: true,
            ambiguous: false,
        },
    );
    put_m(
        "साल",
        MarkerEntry {
            kind: MK_YEAR_WORD,
            canonical: String::from("साल"),
            index: 0,
            unit: None,
            currency: None,
            gregorian: false,
            ambiguous: false,
        },
    );
    put_m(
        "सन्|सन|ईस्वी|इस्वी",
        MarkerEntry {
            kind: MK_ERA,
            canonical: String::from("सन्"),
            index: 0,
            unit: None,
            currency: None,
            gregorian: true,
            ambiguous: false,
        },
    );
    put_m(
        "संवत्|संवत|सम्वत्|सम्वत|विसं|बिसं",
        MarkerEntry {
            kind: MK_ERA,
            canonical: String::from("वि.सं."),
            index: 0,
            unit: None,
            currency: None,
            gregorian: false,
            ambiguous: false,
        },
    );
    for month in 1..=12usize {
        let written = BS_MONTH_NAMES_NEPALI[month - 1];
        let bs_all = format!("{written}|{}", BS_MONTH_SPELLINGS[month - 1]);
        put_m(
            &bs_all,
            MarkerEntry {
                kind: MK_MONTH_BS,
                canonical: written.to_owned(),
                index: month as i32,
                unit: None,
                currency: None,
                gregorian: false,
                ambiguous: false,
            },
        );
        let greg = GREGORIAN_MONTHS[month - 1];
        let more = GREGORIAN_MONTH_SPELLINGS[month - 1];
        let ad_all = if more.is_empty() {
            greg.to_owned()
        } else {
            format!("{greg}|{more}")
        };
        put_m(
            &ad_all,
            MarkerEntry {
                kind: MK_MONTH_AD,
                canonical: greg.to_owned(),
                index: month as i32,
                unit: None,
                currency: None,
                gregorian: true,
                ambiguous: month == 6,
            },
        );
    }
    put_m(
        "बिहान|बिहानको|बिहानी",
        MarkerEntry {
            kind: MK_PERIOD,
            canonical: String::from("बिहान"),
            index: DayPeriod::Morning as i32,
            unit: None,
            currency: None,
            gregorian: false,
            ambiguous: false,
        },
    );
    put_m(
        "दिउँसो|दिउँसोको|मध्याह्न",
        MarkerEntry {
            kind: MK_PERIOD,
            canonical: String::from("दिउँसो"),
            index: DayPeriod::Day as i32,
            unit: None,
            currency: None,
            gregorian: false,
            ambiguous: false,
        },
    );
    put_m(
        "बेलुका|बेलुकी|बेलुकाको|साँझ|साँझको",
        MarkerEntry {
            kind: MK_PERIOD,
            canonical: String::from("बेलुका"),
            index: DayPeriod::Evening as i32,
            unit: None,
            currency: None,
            gregorian: false,
            ambiguous: false,
        },
    );
    put_m(
        "राति|रातिको|मध्यरात",
        MarkerEntry {
            kind: MK_PERIOD,
            canonical: String::from("राति"),
            index: DayPeriod::Night as i32,
            unit: None,
            currency: None,
            gregorian: false,
            ambiguous: false,
        },
    );
    for &cl in &CLASSIFIERS {
        put_m(
            cl,
            MarkerEntry {
                kind: MK_CLASSIFIER,
                canonical: cl.to_owned(),
                index: 0,
                unit: None,
                currency: None,
                gregorian: false,
                ambiguous: false,
            },
        );
    }
    put_m(
        "ओटा|गोटा|वटै",
        MarkerEntry {
            kind: MK_CLASSIFIER,
            canonical: String::from("वटा"),
            index: 0,
            unit: None,
            currency: None,
            gregorian: false,
            ambiguous: false,
        },
    );

    let fixed_pairs =
        "एक आपस|एक अर्का|एक अर्को|एक से|एक न|एक मात्र|एक साथ|एक ठाउँ|एक किसिम|एक प्रकार|एक हिसाब|\
        एक समय|एक बेला|एक मन|एक छिन|एक दम|एक नास|एक चित्त|एक स्वर|एक मुख|एक मत|एक ढिक्का|एक जुट|\
        दुई चार|दुई जिब्रे|दुई मन|तीन लोक|तीन तेह्र|चार दिशा|चार धाम|चार वेद|चार आँखा|चार किल्ला|\
        पाँच तत्व|पञ्च तत्व|सात समुद्र|सात जन्म|सात पुस्ता|सात सुर|सात रङ|सात फेरा|आठ प्रहर|\
        नौ डाँडा|नौ रत्न|नौ दुई|नौ ग्रह|दश दिशा|दश धारा|बाह्र बज|चौध भुवन|सोह्र शृङ्गार|सोह्र श्राद्ध|\
        अठार पुराण|बत्तीस लक्षण|छत्तीस जात|चौरासी व्यञ्जन|सय थुङ्गा|लाख कोसिस|लाख बत्ती|लाख धन्यवाद|\
        हजार जुनी|करोड धन्यवाद";
    let fixed_expressions: HashSet<String> = fixed_pairs.split('|').map(fold_marker_word).collect();

    let name_pairs = "सात दोबाटो|तीन धारा|तीन कुने|चार कोसे|चार खाल|पाँच खाल|पाँच पोखरी|पाँच थर|नौ बिसे|\
        बाह्र बिसे|नौ तले|सात तले|पचपन्न झ्याले|बाइसे चौबिसे|बाइस धारा|एक सय आठ|चार भन्ज्याङ";
    let names: HashSet<String> = name_pairs.split('|').map(fold_marker_word).collect();

    let mut follower_set: HashSet<&'static str> = HashSet::new();
    for &w in &FOLLOWERS {
        follower_set.insert(w);
    }
    for &w in &CLASSIFIERS {
        follower_set.insert(w);
    }
    follower_set.insert(YEAR_FOLLOWER);
    follower_set.insert(HOUR_FOLLOWER);
    follower_set.insert(DAY_FOLLOWER);
    follower_set.insert(PERCENT_FOLLOWER);

    NumberTables {
        words,
        markers,
        fixed_expressions,
        names,
        follower_set,
    }
}

#[inline]
fn cardinal_str(value: usize) -> &'static str {
    CARDINALS
        .get(value)
        .and_then(|s| s.split('|').next())
        .unwrap_or("")
}

fn ordinal_of(cardinal: &str) -> String {
    let consonant = cardinal
        .chars()
        .next_back()
        .is_some_and(|c| ('\u{0915}'..='\u{0939}').contains(&c));
    if consonant {
        format!("{cardinal}\u{094C}\u{0901}")
    } else {
        format!("{cardinal}\u{0914}\u{0901}")
    }
}

pub fn fold_number_word(word: &str, merge_ba_va: bool) -> String {
    let chars: Vec<char> = word.chars().collect();
    let n = chars.len();
    let mut out: Option<String> = None;
    let mut i = 0;
    while i < n {
        let c = chars[i];
        let mut replacement: Option<&'static str> = None;
        let mut skip = 0usize;
        match c {
            '\u{0940}' => replacement = Some("\u{093F}"),
            '\u{0942}' => replacement = Some("\u{0941}"),
            '\u{0908}' => replacement = Some("\u{0907}"),
            '\u{090A}' => replacement = Some("\u{0909}"),
            '\u{0901}' | '\u{0903}' | '\u{200D}' | '\u{200C}' | '\u{093C}' => {
                replacement = Some("");
            }
            '\u{0902}' => {
                let before = if i > 0 { chars[i - 1] } else { ' ' };
                let upper = before == '\u{093F}'
                    || before == '\u{0940}'
                    || ('\u{0947}'..='\u{094C}').contains(&before);
                replacement = if upper || i + 1 >= n {
                    Some("")
                } else {
                    Some("\u{0928}\u{094D}")
                };
            }
            '\u{091E}' | '\u{0919}' | '\u{0923}' => {
                if i + 1 < n && chars[i + 1] == '\u{094D}' {
                    replacement = Some("\u{0928}");
                }
            }
            '\u{0935}' => {
                if merge_ba_va {
                    replacement = Some("\u{092C}");
                }
            }
            '\u{0936}' => replacement = Some("\u{0938}"),
            '\u{0920}' if i + 2 < n && chars[i + 1] == '\u{094D}' && chars[i + 2] == '\u{0920}' => {
                replacement = Some("\u{091F}\u{094D}\u{0920}");
                skip = 2;
            }
            _ => {}
        }
        if let Some(rep) = replacement {
            let buf = out.get_or_insert_with(|| {
                let mut s = String::with_capacity(word.len());
                for &prev in &chars[..i] {
                    s.push(prev);
                }
                s
            });
            buf.push_str(rep);
            i += skip;
        } else if let Some(buf) = out.as_mut() {
            buf.push(c);
        }
        i += 1;
    }
    out.unwrap_or_else(|| word.to_owned())
}

#[inline]
fn fold_marker_word(word: &str) -> String {
    fold_number_word(word, false)
}

const MAX_WORD_LEN_UTF16: usize = 16;

fn lookup_word(word: &str) -> Option<&'static NumberWordEntry> {
    if word.is_empty() || word.encode_utf16().count() > MAX_WORD_LEN_UTF16 {
        return None;
    }
    tables().words.get(&fold_number_word(word, true))
}

fn lookup_marker(word: &str) -> Option<&'static MarkerEntry> {
    if word.is_empty() || word.encode_utf16().count() > MAX_WORD_LEN_UTF16 {
        return None;
    }
    let t = tables();
    t.markers
        .get(&fold_marker_word(word))
        .or_else(|| t.markers.get(&word.to_lowercase()))
}

pub fn cardinal_words(value: i64) -> String {
    if value < 0 {
        return String::new();
    }
    if value < 100 {
        return cardinal_str(value as usize).to_owned();
    }
    let mut out = String::new();
    let mut rest = value;
    for scale in &SCALES {
        let count = rest / scale.value;
        if count == 0 {
            continue;
        }
        rest %= scale.value;
        if !out.is_empty() {
            out.push(' ');
        }
        out.push_str(cardinal_str(count as usize));
        out.push(' ');
        out.push_str(scale.word);
    }
    if rest > 0 {
        out.push(' ');
        out.push_str(cardinal_str(rest as usize));
    }
    out
}

pub fn ordinal_words(rank: i64) -> String {
    if rank < 1 {
        return String::new();
    }
    for &(irr, spellings) in &IRREGULAR_ORDINALS {
        if irr == rank {
            return spellings.split('|').next().unwrap_or("").to_owned();
        }
    }
    let card = cardinal_words(rank);
    let cut = card.rfind(' ').map_or(0, |idx| idx + 1);
    let last = &card[cut..];
    let last_rank = rank % 100;
    let ordinal_last = if last_rank == 6 || last_rank == 9 {
        ordinal_words(last_rank)
    } else {
        ordinal_of(last)
    };
    format!("{}{ordinal_last}", &card[..cut])
}

// -----------------------------------------------------------------------------
// NumberTokens (mirrors NumberTokens.kt)
// -----------------------------------------------------------------------------

const TYPE_WORD: u8 = 1;
const TYPE_LITERAL: u8 = 2;
const TYPE_LATIN: u8 = 3;
const TYPE_SIGN: u8 = 4;

const GAP_NONE: u8 = 0;
const GAP_SPACE: u8 = 1;
const GAP_OTHER: u8 = 2;
const GAP_DOT: u8 = 3;

struct NumberTokens<'a> {
    text: &'a str,
    starts: Vec<usize>,
    ends: Vec<usize>,
    types: Vec<u8>,
    gaps: Vec<u8>,
    words: Vec<Option<&'static NumberWordEntry>>,
    markers: Vec<Option<&'static MarkerEntry>>,
    stem_ends: Vec<usize>,
    marker_stem_ends: Vec<usize>,
    looked: Vec<bool>,
}

impl<'a> NumberTokens<'a> {
    fn new(text: &'a str) -> Self {
        let mut starts = Vec::with_capacity(16);
        let mut ends = Vec::with_capacity(16);
        let mut types = Vec::with_capacity(16);
        let mut gaps = Vec::with_capacity(16);

        let chars: Vec<(usize, char)> = text.char_indices().collect();
        let n = chars.len();
        let mut i = 0usize;
        let mut gap = GAP_OTHER;
        while i < n {
            let (start_byte, c) = chars[i];
            if is_token_word_char(c) {
                i += 1;
                while i < n
                    && (is_token_word_char(chars[i].1)
                        || chars[i].1 == '\u{200D}'
                        || chars[i].1 == '\u{200C}')
                {
                    i += 1;
                }
                let end_byte = if i < n { chars[i].0 } else { text.len() };
                starts.push(start_byte);
                ends.push(end_byte);
                types.push(TYPE_WORD);
                gaps.push(gap);
            } else if is_digit(c) {
                i += 1;
                while i < n {
                    let d = chars[i].1;
                    if is_digit(d) {
                        i += 1;
                    } else if is_literal_joiner(d) && i + 1 < n && is_digit(chars[i + 1].1) {
                        i += 2;
                    } else {
                        break;
                    }
                }
                let end_byte = if i < n { chars[i].0 } else { text.len() };
                starts.push(start_byte);
                ends.push(end_byte);
                types.push(TYPE_LITERAL);
                gaps.push(gap);
            } else if c.is_ascii_alphabetic() {
                i += 1;
                while i < n && chars[i].1.is_ascii_alphabetic() {
                    i += 1;
                }
                let end_byte = if i < n { chars[i].0 } else { text.len() };
                starts.push(start_byte);
                ends.push(end_byte);
                types.push(TYPE_LATIN);
                gaps.push(gap);
            } else if matches!(c, '%' | '$' | '+' | '\u{20AC}' | '\u{00A3}' | '\u{2212}') {
                i += 1;
                let end_byte = if i < n { chars[i].0 } else { text.len() };
                starts.push(start_byte);
                ends.push(end_byte);
                types.push(TYPE_SIGN);
                gaps.push(gap);
            } else {
                let space = matches!(c, ' ' | '\u{00A0}' | '\t');
                gap = match gap {
                    GAP_NONE => {
                        if space {
                            GAP_SPACE
                        } else if c == '.' {
                            GAP_DOT
                        } else {
                            GAP_OTHER
                        }
                    }
                    GAP_SPACE => {
                        if space {
                            GAP_SPACE
                        } else {
                            GAP_OTHER
                        }
                    }
                    GAP_DOT => {
                        if space {
                            GAP_DOT
                        } else {
                            GAP_OTHER
                        }
                    }
                    _ => GAP_OTHER,
                };
                i += 1;
                continue;
            }
            gap = GAP_NONE;
        }

        let count = starts.len();
        Self {
            text,
            starts,
            ends,
            types,
            gaps,
            words: vec![None; count],
            markers: vec![None; count],
            stem_ends: vec![0; count],
            marker_stem_ends: vec![0; count],
            looked: vec![false; count],
        }
    }

    #[inline]
    fn count(&self) -> usize {
        self.starts.len()
    }

    #[inline]
    fn start(&self, i: usize) -> usize {
        self.starts[i]
    }

    #[inline]
    fn end(&self, i: usize) -> usize {
        self.ends[i]
    }

    #[inline]
    fn kind(&self, i: usize) -> u8 {
        self.types[i]
    }

    #[inline]
    fn gap(&self, i: usize) -> u8 {
        self.gaps[i]
    }

    #[inline]
    fn slice(&self, i: usize) -> &'a str {
        &self.text[self.starts[i]..self.ends[i]]
    }

    #[inline]
    fn joined(&self, i: usize) -> bool {
        i >= 1 && i < self.count() && self.gaps[i] == GAP_SPACE
    }

    fn word(&mut self, i: usize) -> Option<&'static NumberWordEntry> {
        if i >= self.count() {
            return None;
        }
        self.look_up(i);
        self.words[i]
    }

    fn marker(&mut self, i: usize) -> Option<&'static MarkerEntry> {
        if i >= self.count() {
            return None;
        }
        self.look_up(i);
        self.markers[i]
    }

    #[inline]
    fn stem_end(&self, i: usize) -> usize {
        self.stem_ends[i]
    }

    #[inline]
    fn marker_stem_end(&self, i: usize) -> usize {
        self.marker_stem_ends[i]
    }

    #[inline]
    fn has_suffix(&self, i: usize) -> bool {
        self.stem_ends[i] < self.ends[i]
    }

    fn look_up(&mut self, i: usize) {
        if self.looked[i] {
            return;
        }
        self.looked[i] = true;
        self.stem_ends[i] = self.ends[i];
        self.marker_stem_ends[i] = self.ends[i];
        let ty = self.types[i];
        if ty == TYPE_LATIN {
            self.markers[i] = lookup_marker(self.slice(i));
            return;
        }
        if ty != TYPE_WORD {
            return;
        }
        let token = self.slice(i);
        self.words[i] = lookup_word(token);
        self.markers[i] = lookup_marker(token);
        if self.words[i].is_some() && self.markers[i].is_some() {
            return;
        }
        if token == "नौका" {
            return;
        }
        for &suffix in &SUFFIXES {
            if token.len() <= suffix.len() || !token.ends_with(suffix) {
                continue;
            }
            let stem = &token[..token.len() - suffix.len()];
            if self.words[i].is_none() {
                if let Some(w) = lookup_word(stem) {
                    self.words[i] = Some(w);
                    self.stem_ends[i] = self.ends[i] - suffix.len();
                }
            }
            if self.markers[i].is_none() {
                if let Some(m) = lookup_marker(stem) {
                    self.markers[i] = Some(m);
                    self.marker_stem_ends[i] = self.ends[i] - suffix.len();
                }
            }
            if self.words[i].is_some() || self.markers[i].is_some() {
                return;
            }
        }
    }
}

#[inline]
fn is_token_word_char(c: char) -> bool {
    ('\u{0900}'..='\u{097F}').contains(&c)
        && c != '\u{0964}'
        && c != '\u{0965}'
        && !('\u{0966}'..='\u{0970}').contains(&c)
}

#[inline]
fn is_literal_joiner(c: char) -> bool {
    matches!(c, ',' | '.' | ':' | '/' | '-')
}

// -----------------------------------------------------------------------------
// NumberRunParser (mirrors NumberRunParser.kt)
// -----------------------------------------------------------------------------

const RUN_NONE: u8 = 0;
const RUN_CARDINAL: u8 = 1;
const RUN_DECIMAL: u8 = 2;
const RUN_QUARTERS: u8 = 3;
const RUN_FRACTION: u8 = 4;
const RUN_SEQUENCE: u8 = 5;
const RUN_ORDINAL: u8 = 6;

const RAISE_LIMIT: i64 = 100_000;

#[derive(Default)]
struct NumberRun {
    kind: u8,
    value: i64,
    digits: String,
    numerator: i64,
    denominator: i64,
    negative: bool,
    via_fraction: bool,
    last_scale: i64,
    side_by_side: bool,
}

impl NumberRun {
    fn new() -> Self {
        Self {
            denominator: 1,
            ..Self::default()
        }
    }

    fn decimal(&self) -> Option<NepaliDecimal> {
        match self.kind {
            RUN_CARDINAL => Some(NepaliDecimal {
                whole: self.value,
                fraction: String::new(),
                negative: self.negative,
            }),
            RUN_DECIMAL => Some(NepaliDecimal {
                whole: self.value,
                fraction: self.digits.clone(),
                negative: self.negative,
            }),
            RUN_QUARTERS => {
                let mut d = NepaliDecimal::of_quarters(self.numerator);
                d.negative = self.negative;
                Some(d)
            }
            _ => None,
        }
    }
}

fn parse_run(tokens: &mut NumberTokens<'_>, from: usize, to: usize, strict: bool) -> NumberRun {
    let mut run = NumberRun::new();
    let mut k = from;
    if k >= to {
        return run;
    }
    if tokens.word(k).is_some_and(|w| w.kind == KIND_NEGATIVE) {
        run.negative = true;
        k += 1;
        if k >= to {
            return run;
        }
    }
    let Some(first) = tokens.word(k) else {
        return run;
    };
    match first.kind {
        KIND_HALF_PREFIX => {
            if k + 1 >= to {
                return run;
            }
            let Some(unit) = tokens.word(k + 1) else {
                return run;
            };
            if unit.kind == KIND_SCALE && first.value != 2 {
                parse_quarters(&mut run, 4 + first.value, tokens, k + 1, to, strict);
            } else if unit.kind == KIND_UNIT && unit.value != 0 {
                parse_quarters(
                    &mut run,
                    unit.value * 4 + first.value,
                    tokens,
                    k + 2,
                    to,
                    strict,
                );
            }
        }
        KIND_FRACTION => parse_quarters(&mut run, first.value, tokens, k + 1, to, strict),
        KIND_DENOMINATOR => {
            if k + 1 == to {
                set_fraction(&mut run, 1, first.value);
            }
        }
        KIND_ORDINAL => {
            if k + 1 == to {
                run.kind = RUN_ORDINAL;
                run.value = first.value;
            }
        }
        KIND_UNIT | KIND_SCALE | KIND_REPEAT if !parse_sequence(&mut run, tokens, k, to) => {
            parse_cardinal(&mut run, tokens, k, to, strict);
        }
        _ => {}
    }
    run
}

fn parse_quarters(
    run: &mut NumberRun,
    quarters: i64,
    tokens: &mut NumberTokens<'_>,
    at: usize,
    to: usize,
    strict: bool,
) {
    run.via_fraction = true;
    if at == to {
        if quarters % 4 == 0 {
            run.kind = RUN_CARDINAL;
            run.value = quarters / 4;
        } else {
            run.kind = RUN_QUARTERS;
            run.numerator = quarters;
        }
        return;
    }
    let scale = tokens.word(at);
    if at + 1 != to {
        return;
    }
    let Some(scale) = scale else {
        return;
    };
    if scale.kind != KIND_SCALE {
        return;
    }
    if !strict && scale.value >= NEEL {
        return;
    }
    if quarters > i64::MAX / scale.value {
        return;
    }
    run.kind = RUN_CARDINAL;
    run.value = quarters * (scale.value / 4);
    run.last_scale = scale.value;
}

fn set_fraction(run: &mut NumberRun, numerator: i64, denominator: i64) {
    if denominator <= 0 || numerator <= 0 {
        return;
    }
    let d = gcd(numerator, denominator);
    run.kind = RUN_FRACTION;
    run.numerator = numerator / d;
    run.denominator = denominator / d;
}

fn gcd(a: i64, b: i64) -> i64 {
    let mut x = a;
    let mut y = b;
    while y != 0 {
        let r = x % y;
        x = y;
        y = r;
    }
    if x == 0 {
        1
    } else {
        x
    }
}

fn parse_sequence(
    run: &mut NumberRun,
    tokens: &mut NumberTokens<'_>,
    from: usize,
    to: usize,
) -> bool {
    if to - from < 2 {
        return false;
    }
    let mut out = String::with_capacity(to - from);
    let mut k = from;
    while k < to {
        let Some(word) = tokens.word(k) else {
            return false;
        };
        if word.kind == KIND_REPEAT {
            if k + 1 >= to {
                return false;
            }
            let Some(next) = tokens.word(k + 1) else {
                return false;
            };
            if next.kind != KIND_UNIT || next.value > 9 {
                return false;
            }
            let ch = (b'0' + (next.value as u8)) as char;
            for _ in 0..word.value {
                out.push(ch);
            }
            k += 2;
        } else if word.kind == KIND_UNIT && word.value <= 9 {
            out.push((b'0' + (word.value as u8)) as char);
            k += 1;
        } else {
            return false;
        }
    }
    run.kind = RUN_SEQUENCE;
    run.digits = out;
    true
}

fn parse_cardinal(
    run: &mut NumberRun,
    tokens: &mut NumberTokens<'_>,
    from: usize,
    to: usize,
    strict: bool,
) {
    let mut total = 0i64;
    let mut current = 0i64;
    let mut lowest_big = i64::MAX;
    let mut has_unit = false;
    let mut hundred_used = false;
    let mut raised = false;
    let mut zero = false;
    let mut after_big = false;
    let mut ordinal = false;
    let mut bare = false;
    let mut last_scale = 0i64;
    let mut k = from;
    while k < to {
        let Some(word) = tokens.word(k) else {
            break;
        };
        let is_last = k + 1 == to;
        let regular_ordinal = word.kind == KIND_ORDINAL && is_last && k > from;
        let scale_ordinal = word.kind == KIND_PLURAL && is_last && k > from && has_unit;
        if word.kind == KIND_UNIT || regular_ordinal {
            if has_unit || zero {
                run.side_by_side = word.kind == KIND_UNIT;
                break;
            }
            if word.value == 0 {
                if k > from {
                    break;
                }
                zero = true;
            }
            current += word.value;
            has_unit = true;
            after_big = false;
            last_scale = 0;
            ordinal = regular_ordinal;
        } else if word.kind == KIND_SCALE || scale_ordinal {
            let scale = word.value;
            if zero || (!strict && scale >= NEEL) {
                break;
            }
            if bare && (current == 100 || current == 0) && k == from + 1 {
                break;
            }
            ordinal = scale_ordinal;
            if scale == HUNDRED {
                if hundred_used {
                    break;
                }
                if !has_unit {
                    if k > from {
                        break;
                    }
                    current = 100;
                    bare = true;
                } else {
                    current *= 100;
                }
                has_unit = false;
                hundred_used = true;
                after_big = false;
            } else {
                if current == 0 {
                    if k == from {
                        current = 1;
                        bare = true;
                    } else if after_big
                        && scale > lowest_big
                        && !raised
                        && total <= RAISE_LIMIT
                        && total <= i64::MAX / scale
                    {
                        total *= scale;
                        raised = true;
                        lowest_big = scale;
                        last_scale = scale;
                        k += 1;
                        continue;
                    } else {
                        break;
                    }
                }
                if scale < lowest_big {
                    if current > i64::MAX / scale {
                        break;
                    }
                    let group = current * scale;
                    if total > i64::MAX - group {
                        break;
                    }
                    total += group;
                } else if !raised
                    && total + current <= RAISE_LIMIT
                    && total + current <= i64::MAX / scale
                {
                    total = (total + current) * scale;
                    raised = true;
                } else {
                    break;
                }
                lowest_big = scale;
                current = 0;
                has_unit = false;
                hundred_used = false;
                after_big = true;
            }
            last_scale = scale;
        } else {
            break;
        }
        k += 1;
    }

    if k == from || total > i64::MAX - current {
        return;
    }
    let value = total + current;
    if k == to {
        run.kind = if ordinal { RUN_ORDINAL } else { RUN_CARDINAL };
        run.value = value;
        run.last_scale = last_scale;
        return;
    }
    let Some(next) = tokens.word(k) else {
        return;
    };
    if ordinal {
        return;
    }
    match next.kind {
        KIND_POINT => parse_decimal_part(run, value, tokens, k + 1, to),
        KIND_DENOMINATOR if k + 1 == to => {
            set_fraction(run, value, next.value);
        }
        _ => {}
    }
    if run.kind != RUN_NONE {
        run.side_by_side = false;
    }
}

fn parse_decimal_part(
    run: &mut NumberRun,
    whole: i64,
    tokens: &mut NumberTokens<'_>,
    from: usize,
    to: usize,
) {
    if from >= to {
        return;
    }
    let mut out = String::with_capacity(to - from);
    for k in from..to {
        let Some(word) = tokens.word(k) else {
            return;
        };
        if word.kind != KIND_UNIT {
            return;
        }
        if word.value > 9 {
            if to - from != 1 {
                return;
            }
            out.push_str(&word.value.to_string());
        } else {
            out.push((b'0' + (word.value as u8)) as char);
        }
    }
    run.kind = RUN_DECIMAL;
    run.value = whole;
    run.digits = out;
}

// -----------------------------------------------------------------------------
// NumberExpressionParser (mirrors NumberExpressionParser.kt)
// -----------------------------------------------------------------------------

const EXPR_MAX_LEN_UTF16: usize = 200;
const MIN_SEQUENCE: usize = 6;

struct ExprItem {
    run: Option<NumberRun>,
    marker: Option<&'static MarkerEntry>,
    sign: char,
    clock: i32,
}

pub fn parse_expression(text: &str) -> Option<NumberExpression> {
    let trimmed = text.trim();
    if trimmed.is_empty() || trimmed.encode_utf16().count() > EXPR_MAX_LEN_UTF16 {
        return None;
    }
    let first_ch = trimmed.chars().next()?;
    if first_ch == '-' || first_ch == '\u{2212}' {
        return negate_expression(parse_expression(&trimmed[first_ch.len_utf8()..])?);
    }
    if let Some(phone) = phone_literal(trimmed) {
        return Some(phone);
    }
    if let Some(date) = numeric_date(trimmed) {
        return Some(date);
    }
    let mut tokens = NumberTokens::new(trimmed);
    if tokens.count() == 0 || tokens.start(0) != 0 {
        return None;
    }
    let tail = &trimmed[tokens.end(tokens.count() - 1)..];
    if !tail.is_empty() && tail != "." {
        return None;
    }
    let items = build_items(&mut tokens)?;
    match_items(&items)
}

fn negate_expression(expr: NumberExpression) -> Option<NumberExpression> {
    match expr {
        NumberExpression::Plain { value, negative } => {
            if negative {
                None
            } else {
                Some(NumberExpression::Plain {
                    value,
                    negative: true,
                })
            }
        }
        NumberExpression::Decimal(d) => negate_decimal(d).map(NumberExpression::Decimal),
        NumberExpression::Percentage(d) => negate_decimal(d).map(NumberExpression::Percentage),
        NumberExpression::Currency { amount, unit } => {
            negate_decimal(amount).map(|a| NumberExpression::Currency { amount: a, unit })
        }
        NumberExpression::Measurement { amount, unit } => {
            negate_decimal(amount).map(|a| NumberExpression::Measurement { amount: a, unit })
        }
        _ => None,
    }
}

fn negate_decimal(mut d: NepaliDecimal) -> Option<NepaliDecimal> {
    if d.negative {
        None
    } else {
        d.negative = true;
        Some(d)
    }
}

fn build_items(tokens: &mut NumberTokens<'_>) -> Option<Vec<ExprItem>> {
    let mut items = Vec::with_capacity(8);
    let mut i = 0usize;
    let mut era_start = ' ';
    let mut negate_next = false;
    while i < tokens.count() {
        if i > 0 && tokens.gap(i) == GAP_OTHER {
            return None;
        }
        match tokens.kind(i) {
            TYPE_LITERAL => {
                let token = tokens.slice(i);
                let clock = clock_literal(token);
                let mut run = NumberRun::new();
                if clock >= 0 {
                    items.push(ExprItem {
                        run: None,
                        marker: None,
                        sign: ' ',
                        clock,
                    });
                    i += 1;
                } else if fraction_literal(token, &mut run) {
                    items.push(ExprItem {
                        run: Some(run),
                        marker: None,
                        sign: ' ',
                        clock: -1,
                    });
                    i += 1;
                } else {
                    let next_i = mixed_amount(tokens, i, &mut run)?;
                    i = next_i;
                    if negate_next {
                        run.negative = true;
                    }
                    negate_next = false;
                    if i < tokens.count()
                        && tokens.gap(i) == GAP_NONE
                        && is_ordinal_suffix(tokens.slice(i))
                    {
                        if run.kind != RUN_CARDINAL || run.negative || run.value < 1 {
                            return None;
                        }
                        run.kind = RUN_ORDINAL;
                        i += 1;
                    }
                    items.push(ExprItem {
                        run: Some(run),
                        marker: None,
                        sign: ' ',
                        clock: -1,
                    });
                }
                continue;
            }
            TYPE_SIGN => {
                let sign = tokens.slice(i).chars().next().unwrap_or(' ');
                items.push(ExprItem {
                    run: None,
                    marker: None,
                    sign,
                    clock: -1,
                });
            }
            TYPE_LATIN => {
                let m = tokens.marker(i)?;
                items.push(ExprItem {
                    run: None,
                    marker: Some(m),
                    sign: ' ',
                    clock: -1,
                });
            }
            _ => {
                let word = tokens.word(i);
                let marker = tokens.marker(i);
                let token = tokens.slice(i);
                if word.is_some_and(|w| w.kind == KIND_NEGATIVE)
                    && i + 1 < tokens.count()
                    && tokens.kind(i + 1) == TYPE_LITERAL
                    && tokens.joined(i + 1)
                {
                    negate_next = true;
                } else if word.is_some() {
                    let mut j = i + 1;
                    while j < tokens.count()
                        && tokens.joined(j)
                        && tokens.kind(j) == TYPE_WORD
                        && tokens.word(j).is_some()
                        && !tokens.has_suffix(j - 1)
                    {
                        j += 1;
                    }
                    let run = parse_run(tokens, i, j, true);
                    if run.kind == RUN_NONE || tokens.has_suffix(j - 1) {
                        return None;
                    }
                    items.push(ExprItem {
                        run: Some(run),
                        marker: None,
                        sign: ' ',
                        clock: -1,
                    });
                    i = j;
                    continue;
                } else if let Some(m) = marker {
                    if tokens.marker_stem_end(i) != tokens.end(i) {
                        return None;
                    }
                    items.push(ExprItem {
                        run: None,
                        marker: Some(m),
                        sign: ' ',
                        clock: -1,
                    });
                } else if matches!(token, "वि" | "बि" | "ई") {
                    era_start = token.chars().next().unwrap_or(' ');
                } else if token == "सं" && era_start != ' ' {
                    let era = lookup_marker(if era_start == 'ई' {
                        "सन्"
                    } else {
                        "संवत्"
                    });
                    items.push(ExprItem {
                        run: None,
                        marker: era,
                        sign: ' ',
                        clock: -1,
                    });
                    era_start = ' ';
                } else {
                    return None;
                }
            }
        }
        i += 1;
    }
    if negate_next || era_start != ' ' {
        None
    } else {
        Some(items)
    }
}

#[inline]
fn is_ordinal_suffix(token: &str) -> bool {
    token == "औँ" || token == "औं"
}

fn fraction_literal(token: &str, run: &mut NumberRun) -> bool {
    let Some(slash) = token.find('/') else {
        return false;
    };
    if slash == 0 || Some(slash) != token.rfind('/') || slash == token.len() - 1 {
        return false;
    }
    let Some(num) = parse_digits(&token[..slash]) else {
        return false;
    };
    let Some(den) = parse_digits(&token[slash + 1..]) else {
        return false;
    };
    if !num.is_whole() || !den.is_whole() || den.whole == 0 || num.whole == 0 {
        return false;
    }
    let d = gcd(num.whole, den.whole);
    run.kind = RUN_FRACTION;
    run.numerator = num.whole / d;
    run.denominator = den.whole / d;
    true
}

fn mixed_amount(tokens: &mut NumberTokens<'_>, from: usize, run: &mut NumberRun) -> Option<usize> {
    let first = parse_digits(tokens.slice(from))?;
    let mut i = from + 1;
    if i >= tokens.count()
        || !tokens.joined(i)
        || tokens.word(i).is_none_or(|w| w.kind != KIND_SCALE)
    {
        run.kind = if first.is_whole() {
            RUN_CARDINAL
        } else {
            RUN_DECIMAL
        };
        run.value = first.whole;
        run.digits = first.fraction;
        run.negative = first.negative;
        return Some(i);
    }
    let mut total = 0i64;
    let mut group: Option<NepaliDecimal> = Some(first.clone());
    let mut lowest = i64::MAX;
    while let Some(g) = group {
        let scale = if i < tokens.count() && tokens.joined(i) {
            tokens.word(i).filter(|w| w.kind == KIND_SCALE)
        } else {
            None
        };
        let Some(scale) = scale else {
            if !g.is_whole() || g.whole >= lowest {
                return None;
            }
            total += g.whole;
            break;
        };
        if scale.value >= lowest {
            return None;
        }
        let scaled = scale_up(&g, scale.value)?;
        if total > i64::MAX - scaled {
            return None;
        }
        total += scaled;
        lowest = scale.value;
        i += 1;
        group = if i < tokens.count() && tokens.joined(i) && tokens.kind(i) == TYPE_LITERAL {
            if let Some(parsed) = parse_digits(tokens.slice(i)) {
                i += 1;
                Some(parsed)
            } else {
                None
            }
        } else {
            None
        };
    }
    run.kind = RUN_CARDINAL;
    run.value = total;
    run.negative = first.negative;
    Some(i)
}

fn scale_up(value: &NepaliDecimal, scale: i64) -> Option<i64> {
    if value.whole > i64::MAX / scale {
        return None;
    }
    let mut result = value.whole * scale;
    let mut unit = scale;
    for b in value.fraction.bytes() {
        let digit = i64::from(b - b'0');
        if unit % 10 != 0 {
            if digit != 0 {
                return None;
            }
            continue;
        }
        unit /= 10;
        result += digit * unit;
    }
    Some(result)
}

fn match_items(items: &[ExprItem]) -> Option<NumberExpression> {
    let n = items.len();
    if n == 0 {
        return None;
    }
    let first = &items[0];
    let last = &items[n - 1];
    if n == 1 {
        return if let Some(ref r) = first.run {
            plain_expression(r, false)
        } else {
            clock_only(first, None)
        };
    }
    if items.iter().any(|it| is_date_marker(it.marker)) {
        return date_expression(items);
    }
    let first_kind = first.marker.map_or(0, |m| m.kind);
    let last_kind = last.marker.map_or(0, |m| m.kind);
    let mut from = 0usize;
    let mut period: Option<DayPeriod> = None;
    if first_kind == MK_PERIOD {
        period = Some(DayPeriod::from_index(first.marker?.index as usize));
        from = 1;
    }
    if last_kind == MK_CLOCK || items[from].clock >= 0 {
        return time_expression(items, from, period);
    }
    if last_kind == MK_MINUTE && n - from == 4 {
        return time_expression(items, from, period);
    }
    if period.is_some() {
        return None;
    }
    let amount = first.run.as_ref().and_then(NumberRun::decimal);
    if n == 2 {
        if let Some(amt) = amount.clone() {
            if last_kind == MK_PERCENT || last.sign == '%' {
                return Some(NumberExpression::Percentage(amt));
            }
            if last_kind == MK_CURRENCY {
                return Some(NumberExpression::Currency {
                    amount: amt,
                    unit: last.marker?.currency?,
                });
            }
            if last_kind == MK_CURRENCY_MINOR {
                return minor_only(amt, last.marker?);
            }
            if let Some(unit) = last.marker.and_then(|m| m.unit.clone()) {
                return Some(NumberExpression::Measurement { amount: amt, unit });
            }
        }
        if let Some(ref r) = last.run {
            let value = r.decimal()?;
            if first_kind == MK_CURRENCY {
                return Some(NumberExpression::Currency {
                    amount: value,
                    unit: first.marker?.currency?,
                });
            }
            if first.sign == '$' {
                return Some(NumberExpression::Currency {
                    amount: value,
                    unit: CurrencyUnit::Usd,
                });
            }
            if first.sign == '\u{20AC}' {
                return Some(NumberExpression::Currency {
                    amount: value,
                    unit: CurrencyUnit::Eur,
                });
            }
            if first.sign == '\u{00A3}' {
                return Some(NumberExpression::Currency {
                    amount: value,
                    unit: CurrencyUnit::Gbp,
                });
            }
            if (first.sign == '-' || first.sign == '\u{2212}') && !value.negative {
                return plain_expression(r, true);
            }
        }
    }
    if n == 3 {
        if let Some(amt) = amount.clone() {
            if items[1].marker.is_some_and(|m| m.kind == MK_UNIT_PREFIX) {
                let unit = last.marker?.unit.as_ref()?;
                let prefix = &items[1].marker?.canonical;
                let area = MeasureUnit {
                    word: format!("{prefix} {}", unit.word),
                    kind: MeasureKind::Area,
                    traditional: unit.traditional,
                    soft: false,
                };
                return Some(NumberExpression::Measurement {
                    amount: amt,
                    unit: area,
                });
            }
        }
    }
    if n == 4 {
        if let Some(amt) = amount {
            if items[1].marker.is_some_and(|m| m.kind == MK_CURRENCY)
                && last_kind == MK_CURRENCY_MINOR
            {
                let minor = items[2]
                    .run
                    .as_ref()
                    .filter(|r| r.kind == RUN_CARDINAL && (0..=99).contains(&r.value))?;
                if !amt.is_whole() {
                    return None;
                }
                let fraction = format!("{:02}", minor.value);
                return Some(NumberExpression::Currency {
                    amount: NepaliDecimal {
                        whole: amt.whole,
                        fraction,
                        negative: amt.negative,
                    },
                    unit: items[1].marker?.currency?,
                });
            }
        }
    }
    None
}

fn plain_expression(run: &NumberRun, negate: bool) -> Option<NumberExpression> {
    match run.kind {
        RUN_CARDINAL => Some(NumberExpression::Plain {
            value: run.value,
            negative: run.negative || negate,
        }),
        RUN_DECIMAL => Some(NumberExpression::Decimal(NepaliDecimal {
            whole: run.value,
            fraction: run.digits.clone(),
            negative: run.negative || negate,
        })),
        RUN_QUARTERS => {
            let even = run.numerator % 2 == 0;
            Some(NumberExpression::Fraction {
                numerator: if even {
                    run.numerator / 2
                } else {
                    run.numerator
                },
                denominator: if even { 2 } else { 4 },
            })
        }
        RUN_FRACTION => Some(NumberExpression::Fraction {
            numerator: run.numerator,
            denominator: run.denominator,
        }),
        RUN_ORDINAL => Some(NumberExpression::Ordinal { rank: run.value }),
        RUN_SEQUENCE => {
            if run.digits.len() >= MIN_SEQUENCE {
                Some(NumberExpression::Phone {
                    kind: phone_kind(&run.digits).unwrap_or(PhoneKind::Unknown),
                    digits: run.digits.clone(),
                })
            } else {
                None
            }
        }
        _ => None,
    }
}

fn minor_only(amount: NepaliDecimal, marker: &MarkerEntry) -> Option<NumberExpression> {
    if !amount.is_whole() || amount.whole > 99 {
        return None;
    }
    let fraction = format!("{:02}", amount.whole);
    Some(NumberExpression::Currency {
        amount: NepaliDecimal {
            whole: 0,
            fraction,
            negative: amount.negative,
        },
        unit: marker.currency?,
    })
}

fn clock_only(item: &ExprItem, period: Option<DayPeriod>) -> Option<NumberExpression> {
    if item.clock >= 0 {
        Some(NumberExpression::Time {
            hour: item.clock / 100,
            minute: item.clock % 100,
            period,
        })
    } else {
        None
    }
}

fn time_expression(
    items: &[ExprItem],
    from: usize,
    period: Option<DayPeriod>,
) -> Option<NumberExpression> {
    let n = items.len() - from;
    let head = &items[from];
    if head.clock >= 0 {
        let ok = n == 1 || (n == 2 && items[from + 1].marker.is_some_and(|m| m.kind == MK_CLOCK));
        return if ok { clock_only(head, period) } else { None };
    }
    let run = head.run.as_ref()?;
    if n == 2 && items[from + 1].marker.is_some_and(|m| m.kind == MK_CLOCK) {
        if run.kind == RUN_CARDINAL && !run.negative && (0..=24).contains(&run.value) {
            return Some(NumberExpression::Time {
                hour: run.value as i32,
                minute: 0,
                period,
            });
        }
        if run.kind == RUN_QUARTERS && (3..=99).contains(&run.numerator) {
            let hour = (run.numerator / 4) as i32;
            return Some(NumberExpression::Time {
                hour: if hour == 0 { 12 } else { hour },
                minute: (run.numerator % 4) as i32 * 15,
                period,
            });
        }
        return None;
    }
    if n == 4
        && items[from + 1]
            .marker
            .is_some_and(|m| m.kind == MK_CLOCK_PAST)
        && items[from + 3].marker.is_some_and(|m| m.kind == MK_MINUTE)
    {
        let minute = items[from + 2].run.as_ref()?;
        if run.kind != RUN_CARDINAL || minute.kind != RUN_CARDINAL {
            return None;
        }
        if !(0..=24).contains(&run.value) || !(0..=59).contains(&minute.value) {
            return None;
        }
        return Some(NumberExpression::Time {
            hour: run.value as i32,
            minute: minute.value as i32,
            period,
        });
    }
    None
}

fn is_date_marker(marker: Option<&MarkerEntry>) -> bool {
    matches!(
        marker.map(|m| m.kind),
        Some(MK_DAY_OF_MONTH | MK_MONTH_BS | MK_MONTH_AD | MK_YEAR_WORD | MK_ERA)
    )
}

fn date_expression(items: &[ExprItem]) -> Option<NumberExpression> {
    let mut calendar = CalendarKind::Unknown;
    let mut year: Option<i32> = None;
    let mut month: Option<i32> = None;
    let mut day: Option<i32> = None;
    let mut month_at: Option<usize> = None;
    for (index, item) in items.iter().enumerate() {
        let Some(marker) = item.marker else {
            continue;
        };
        match marker.kind {
            MK_MONTH_BS | MK_MONTH_AD => {
                if month.is_some() {
                    return None;
                }
                month = Some(marker.index);
                month_at = Some(index);
                calendar = if marker.kind == MK_MONTH_AD {
                    CalendarKind::Gregorian
                } else {
                    CalendarKind::BikramSambat
                };
            }
            MK_ERA | MK_DAY_OF_MONTH => {
                if calendar == CalendarKind::Unknown {
                    calendar = if marker.gregorian {
                        CalendarKind::Gregorian
                    } else {
                        CalendarKind::BikramSambat
                    };
                }
            }
            MK_YEAR_WORD => {}
            _ => return None,
        }
    }
    for (index, item) in items.iter().enumerate() {
        if item.marker.is_some() {
            continue;
        }
        let run = item.run.as_ref()?;
        if run.kind != RUN_CARDINAL || run.negative || !(1..=9999).contains(&run.value) {
            return None;
        }
        let value = run.value as i32;
        let before = index
            .checked_sub(1)
            .and_then(|idx| items[idx].marker)
            .map(|m| m.kind);
        let after = items
            .get(index + 1)
            .and_then(|it| it.marker)
            .map(|m| m.kind);
        let is_year = if before == Some(MK_ERA) {
            true
        } else if after == Some(MK_YEAR_WORD) {
            if value >= 1000 {
                true
            } else {
                return None;
            }
        } else if after == Some(MK_DAY_OF_MONTH) {
            false
        } else {
            let ma = month_at?;
            if calendar == CalendarKind::BikramSambat {
                index < ma && value > 32
            } else {
                value > 31 || day.is_some()
            }
        };
        if is_year {
            if year.is_some() {
                return None;
            }
            year = Some(value);
        } else {
            if day.is_some() || value > 32 {
                return None;
            }
            day = Some(value);
        }
    }
    if year.is_none() && month.is_none() && day.is_none() {
        return None;
    }
    if calendar == CalendarKind::BikramSambat {
        if let (Some(y), Some(m), Some(d)) = (year, month, day) {
            if bs_is_supported_year(y) && !bs_is_valid(y, m, d) {
                return None;
            }
        }
    }
    if calendar == CalendarKind::Gregorian {
        if let (Some(m), Some(d)) = (month, day) {
            if d > days_in_gregorian_month(year.unwrap_or(2024), m) {
                return None;
            }
        }
    }
    Some(NumberExpression::Date {
        calendar,
        year,
        month,
        day,
    })
}

fn numeric_date(text: &str) -> Option<NumberExpression> {
    let char_count = text.chars().count();
    if !(8..=10).contains(&char_count) {
        return None;
    }
    let mut parts = 0usize;
    let mut values = [0i32; 3];
    let mut digits = 0usize;
    let mut separator = ' ';
    for c in text.chars() {
        let v = digit_value(c);
        if v >= 0 {
            values[parts] = values[parts] * 10 + v;
            digits += 1;
        } else if matches!(c, '/' | '-' | '.')
            && digits > 0
            && parts < 2
            && (separator == ' ' || separator == c)
        {
            separator = c;
            parts += 1;
            digits = 0;
        } else {
            return None;
        }
    }
    if parts != 2
        || digits == 0
        || values[0] < 1000
        || !(1..=12).contains(&values[1])
        || !(1..=32).contains(&values[2])
    {
        return None;
    }
    Some(NumberExpression::Date {
        calendar: CalendarKind::Unknown,
        year: Some(values[0]),
        month: Some(values[1]),
        day: Some(values[2]),
    })
}

fn clock_literal(token: &str) -> i32 {
    let chars: Vec<char> = token.chars().collect();
    let Some(colon) = chars.iter().position(|&c| c == ':') else {
        return -1;
    };
    if !(1..=2).contains(&colon) || chars.len() - colon - 1 != 2 {
        return -1;
    }
    let mut hour = 0i32;
    let mut minute = 0i32;
    for (i, &c) in chars.iter().enumerate() {
        if i == colon {
            continue;
        }
        let v = digit_value(c);
        if v < 0 {
            return -1;
        }
        if i < colon {
            hour = hour * 10 + v;
        } else {
            minute = minute * 10 + v;
        }
    }
    if hour <= 24 && minute <= 59 {
        hour * 100 + minute
    } else {
        -1
    }
}

fn phone_literal(text: &str) -> Option<NumberExpression> {
    for c in text.chars() {
        if !is_digit(c) && !matches!(c, ' ' | '-' | '+' | '(' | ')') {
            return None;
        }
    }
    let mut digits = digits_only(text);
    if text.starts_with('+') {
        if !digits.starts_with("977") {
            return None;
        }
        digits = digits[3..].to_owned();
        if digits.len() == 8 && !digits.starts_with('9') {
            digits.insert(0, '0');
        }
    }
    let kind = phone_kind(&digits)?;
    Some(NumberExpression::Phone { digits, kind })
}

// -----------------------------------------------------------------------------
// Formatter (mirrors NepaliNumberFormatter.kt)
// -----------------------------------------------------------------------------

const MAX_SCALE_COUNT: i64 = 99_999;

pub fn format_words(expression: &NumberExpression) -> String {
    match expression {
        NumberExpression::Plain { value, negative } => {
            if *negative {
                format!("माइनस {}", cardinal_words(*value))
            } else {
                cardinal_words(*value)
            }
        }
        NumberExpression::Decimal(d) => amount_words(d),
        NumberExpression::Fraction {
            numerator,
            denominator,
        } => fraction_words(*numerator, *denominator),
        NumberExpression::Ordinal { rank } => ordinal_words(*rank),
        NumberExpression::Percentage(amt) => format!("{} प्रतिशत", amount_words(amt)),
        NumberExpression::Currency { amount, unit } => currency_words(amount, *unit),
        NumberExpression::Date {
            calendar,
            year,
            month,
            day,
        } => date_text(*calendar, *year, *month, *day, None),
        NumberExpression::Time {
            hour,
            minute,
            period,
        } => time_words(*hour, *minute, *period),
        NumberExpression::Phone { digits, .. } => digit_words(digits),
        NumberExpression::Measurement { amount, unit } => {
            format!("{} {}", amount_words(amount), unit.word)
        }
    }
}

pub fn format_digits(expression: &NumberExpression, options: NumberOptions) -> String {
    let system = options.digits;
    match expression {
        NumberExpression::Plain { value, negative } => format_decimal(
            &NepaliDecimal {
                whole: *value,
                fraction: String::new(),
                negative: *negative,
            },
            options.digits,
            options.grouping,
        ),
        NumberExpression::Decimal(d) => format_decimal(d, options.digits, options.grouping),
        NumberExpression::Fraction {
            numerator,
            denominator,
        } => {
            if let Some(d) = NumberExpression::fraction_to_decimal(*numerator, *denominator) {
                format_decimal(&d, options.digits, options.grouping)
            } else {
                format!(
                    "{}/{}",
                    format_whole(*numerator, system, false),
                    format_whole(*denominator, system, false)
                )
            }
        }
        NumberExpression::Ordinal { rank } => ordinal_digits(*rank, system),
        NumberExpression::Percentage(amt) => {
            let s = format_decimal(amt, options.digits, options.grouping);
            if options.percent == PercentForm::Symbol {
                format!("{s}%")
            } else {
                format!("{s} प्रतिशत")
            }
        }
        NumberExpression::Currency { amount, unit } => {
            let s = format_decimal(amount, options.digits, options.grouping);
            format_currency(&s, *unit, options)
        }
        NumberExpression::Date {
            calendar,
            year,
            month,
            day,
        } => date_text(*calendar, *year, *month, *day, Some(system)),
        NumberExpression::Time {
            hour,
            minute,
            period,
        } => time_digits(*hour, *minute, *period, options),
        NumberExpression::Phone { digits, .. } => format_sequence(digits, system),
        NumberExpression::Measurement { amount, unit } => {
            format!(
                "{} {}",
                format_decimal(amount, options.digits, options.grouping),
                unit.word
            )
        }
    }
}

pub fn ordinal_digits(rank: i64, system: DigitSystem) -> String {
    if (1..=4).contains(&rank) {
        ordinal_words(rank)
    } else {
        format!("{}औँ", format_whole(rank, system, false))
    }
}

fn format_currency(amount: &str, unit: CurrencyUnit, options: NumberOptions) -> String {
    if options.currency != CurrencyForm::Symbol {
        format!("{amount} {}", unit.word())
    } else if matches!(unit, CurrencyUnit::Npr | CurrencyUnit::Inr) {
        format!("{} {amount}", unit.symbol())
    } else {
        format!("{}{amount}", unit.symbol())
    }
}

fn scale_word_form(value: i64, via_fraction: bool, options: NumberOptions) -> Option<String> {
    if value < LAKH {
        return None;
    }
    for scale in &SCALES {
        if scale.rare() || scale.value > value {
            continue;
        }
        let count = if value % scale.value == 0 {
            NepaliDecimal::whole_only(value / scale.value)
        } else if via_fraction && value % (scale.value / 4) == 0 {
            NepaliDecimal::of_quarters(value / (scale.value / 4))
        } else {
            return None;
        };
        if count.whole > MAX_SCALE_COUNT {
            return None;
        }
        return Some(format!(
            "{} {}",
            format_decimal(&count, options.digits, false),
            scale.word
        ));
    }
    None
}

fn amount_words(value: &NepaliDecimal) -> String {
    let mut out = String::new();
    if value.negative {
        out.push_str("माइनस ");
    }
    out.push_str(&cardinal_words(value.whole));
    if !value.is_whole() {
        out.push_str(" दशमलव ");
        out.push_str(&digit_words(&value.fraction));
    }
    out
}

fn digit_words(digits: &str) -> String {
    let mut out = String::new();
    for c in digits.chars() {
        let v = digit_value(c);
        if v < 0 {
            continue;
        }
        if !out.is_empty() {
            out.push(' ');
        }
        out.push_str(cardinal_str(v as usize));
    }
    out
}

fn fraction_words(n: i64, den: i64) -> String {
    let whole = n / den;
    let rest = n % den;
    match den {
        1 => cardinal_words(n),
        2 => match n {
            1 => String::from("आधा"),
            3 => String::from("डेढ"),
            5 => String::from("अढाई"),
            _ => format!("साढे {}", cardinal_words(whole)),
        },
        4 => {
            if whole == 0 {
                format!("{} चौथाइ", cardinal_words(n))
            } else if rest == 1 {
                format!("सवा {}", cardinal_words(whole))
            } else {
                format!("पौने {}", cardinal_words(whole + 1))
            }
        }
        3 => format!("{} तिहाइ", cardinal_words(n)),
        _ => format!("{} भाग {}", cardinal_words(n), cardinal_words(den)),
    }
}

fn currency_words(amount: &NepaliDecimal, unit: CurrencyUnit) -> String {
    let sign = if amount.negative {
        "माइनस "
    } else {
        ""
    };
    let major = format!("{} {}", cardinal_words(amount.whole), unit.word());
    if amount.is_whole() {
        return format!("{sign}{major}");
    }
    let Some(minor_word) = unit.minor_word() else {
        return format!("{} {}", amount_words(amount), unit.word());
    };
    if amount.fraction.len() > 2 {
        return format!("{} {}", amount_words(amount), unit.word());
    }
    let mut padded = amount.fraction.clone();
    while padded.len() < 2 {
        padded.push('0');
    }
    let minor: usize = padded.parse().unwrap_or(0);
    let minor_text = format!("{} {minor_word}", cardinal_str(minor));
    if amount.whole == 0 {
        format!("{sign}{minor_text}")
    } else {
        format!("{sign}{major} {minor_text}")
    }
}

fn date_text(
    calendar: CalendarKind,
    year: Option<i32>,
    month: Option<i32>,
    day: Option<i32>,
    system: Option<DigitSystem>,
) -> String {
    let fmt_num = |value: i32| -> String {
        match system {
            None => cardinal_words(i64::from(value)),
            Some(sys) => format_whole(i64::from(value), sys, false),
        }
    };
    if calendar == CalendarKind::Unknown {
        if let (Some(m), Some(sys)) = (month, system) {
            let mut parts = Vec::with_capacity(3);
            if let Some(y) = year {
                parts.push(fmt_num(y));
            }
            parts.push(convert_digits(&format!("{m:02}"), resolved_system(sys)));
            if let Some(d) = day {
                parts.push(convert_digits(&format!("{d:02}"), resolved_system(sys)));
            }
            return parts.join("/");
        }
    }
    let gregorian = calendar == CalendarKind::Gregorian;
    let month_name = month.and_then(|m| {
        let idx = usize::try_from(m - 1).ok()?;
        if gregorian {
            GREGORIAN_MONTHS.get(idx).copied()
        } else {
            BS_MONTH_NAMES_NEPALI.get(idx).copied()
        }
    });
    let mut out = String::new();
    if gregorian {
        if let Some(y) = year {
            out.push_str("सन् ");
            out.push_str(&fmt_num(y));
        }
        if let Some(mn) = month_name {
            if !out.is_empty() {
                out.push(' ');
            }
            out.push_str(mn);
        }
        if let Some(d) = day {
            if !out.is_empty() {
                out.push(' ');
            }
            out.push_str(&fmt_num(d));
            out.push_str(" तारिख");
        }
    } else {
        if let Some(y) = year {
            out.push_str(&fmt_num(y));
            out.push_str(" साल");
        }
        if let Some(mn) = month_name {
            if !out.is_empty() {
                out.push(' ');
            }
            out.push_str(mn);
        }
        if let Some(d) = day {
            if !out.is_empty() {
                out.push(' ');
            }
            out.push_str(&fmt_num(d));
            out.push_str(" गते");
        }
    }
    out
}

fn time_words(hour: i32, minute: i32, period: Option<DayPeriod>) -> String {
    let mut out = String::new();
    if let Some(p) = period {
        out.push_str(p.word());
        out.push(' ');
    }
    let h = cardinal_str(hour as usize);
    match minute {
        0 => {
            out.push_str(h);
            out.push_str(" बजे");
        }
        15 => {
            out.push_str("सवा ");
            out.push_str(h);
            out.push_str(" बजे");
        }
        30 => {
            out.push_str("साढे ");
            out.push_str(h);
            out.push_str(" बजे");
        }
        45 => {
            let next_h = if hour == 12 { 1 } else { hour + 1 };
            out.push_str("पौने ");
            out.push_str(cardinal_str(next_h as usize));
            out.push_str(" बजे");
        }
        _ => {
            out.push_str(h);
            out.push_str(" बजेर ");
            out.push_str(cardinal_str(minute as usize));
            out.push_str(" मिनेट");
        }
    }
    out
}

fn time_digits(
    hour: i32,
    minute: i32,
    period: Option<DayPeriod>,
    options: NumberOptions,
) -> String {
    let mut out = String::new();
    if let Some(p) = period {
        out.push_str(p.word());
        out.push(' ');
    }
    if options.time == TimeForm::Clock {
        out.push_str(&format_clock(hour, minute, options.digits));
        out.push_str(" बजे");
    } else if minute == 0 {
        out.push_str(&format_whole(i64::from(hour), options.digits, false));
        out.push_str(" बजे");
    } else {
        out.push_str(&format_whole(i64::from(hour), options.digits, false));
        out.push_str(" बजेर ");
        out.push_str(&format_whole(i64::from(minute), options.digits, false));
        out.push_str(" मिनेट");
    }
    out
}

fn format_clock(hour: i32, minute: i32, system: DigitSystem) -> String {
    convert_digits(&format!("{hour}:{minute:02}"), resolved_system(system))
}

// -----------------------------------------------------------------------------
// NumberNormalizer (mirrors NumberNormalizer.kt)
// -----------------------------------------------------------------------------

struct Normalizer<'a> {
    text: &'a str,
    options: NumberOptions,
    tokens: NumberTokens<'a>,
    decisions: Vec<NumberDecision>,
    out: Option<String>,
    copied_byte: usize,
    last_system: Option<DigitSystem>,
    first_system_known: bool,
    first_system: Option<DigitSystem>,
}

impl<'a> Normalizer<'a> {
    fn new(text: &'a str, options: NumberOptions) -> Self {
        Self {
            text,
            options,
            tokens: NumberTokens::new(text),
            decisions: Vec::new(),
            out: None,
            copied_byte: 0,
            last_system: None,
            first_system_known: false,
            first_system: None,
        }
    }

    fn run(mut self) -> NumberNormalization {
        let mut i = 0usize;
        while i < self.tokens.count() {
            i = match self.tokens.kind(i) {
                TYPE_LITERAL => self.literal(i),
                TYPE_WORD => self.word(i),
                _ => i + 1,
            };
        }
        let result = match self.out {
            Some(mut buf) => {
                buf.push_str(&self.text[self.copied_byte..]);
                buf
            }
            None => self.text.to_owned(),
        };
        NumberNormalization {
            text: result,
            decisions: self.decisions,
        }
    }

    fn literal(&mut self, i: usize) -> usize {
        let start = self.tokens.start(i);
        let end = self.tokens.end(i);
        let slice = &self.text[start..end];
        let sys = digit_system_of(slice);
        let wanted = self.options.digits;
        if self.options.convert_existing_digits && wanted != DigitSystem::FollowText {
            let converted = convert_digits(slice, wanted);
            if converted != slice {
                self.replace(
                    start,
                    end,
                    converted,
                    NumberCategory::Plain,
                    NumberRule::DigitSystem,
                );
            }
            self.last_system = Some(wanted);
        } else {
            self.last_system = sys;
        }
        i + 1
    }

    fn word(&mut self, i: usize) -> usize {
        let Some(first) = self.tokens.word(i) else {
            return i + 1;
        };
        if first.kind == KIND_PLURAL {
            self.keep(
                i,
                i + 1,
                NumberCategory::Plain,
                NumberRule::ApproximatePlural,
            );
            return i + 1;
        }
        let end = self.run_end(i);
        if end == i {
            return i + 1;
        }
        self.decide(i, end)
    }

    fn run_end(&mut self, from: usize) -> usize {
        let mut j = from;
        let mut saw_point = false;
        while let Some(word) = self.tokens.word(j) {
            if self.is_cha(j) && !self.cha_is_number(from, j, saw_point) {
                break;
            }
            if word.kind == KIND_POINT {
                saw_point = true;
            }
            j += 1;
            if self.tokens.has_suffix(j - 1) || j >= self.tokens.count() || !self.tokens.joined(j) {
                break;
            }
            if self.tokens.kind(j) != TYPE_WORD
                || self.tokens.word(j).is_some_and(|w| w.kind == KIND_PLURAL)
            {
                break;
            }
        }
        j
    }

    #[inline]
    fn is_cha(&self, i: usize) -> bool {
        self.tokens.slice(i) == "छ"
    }

    fn cha_is_number(&mut self, from: usize, at: usize, saw_point: bool) -> bool {
        if saw_point {
            return true;
        }
        let next = at + 1;
        let joined_next = next < self.tokens.count() && self.tokens.joined(next);
        if joined_next && self.tokens.word(next).is_some_and(|w| w.kind == KIND_SCALE) {
            return true;
        }
        let mut digits_around = 1usize;
        let mut k = at;
        while k > from && self.is_digit_word(k - 1) {
            digits_around += 1;
            k -= 1;
        }
        let all_digits_before = k == from;
        let mut kf = next;
        while all_digits_before
            && kf < self.tokens.count()
            && self.tokens.joined(kf)
            && self.is_digit_word(kf)
            && digits_around < MIN_SEQUENCE
        {
            digits_around += 1;
            kf += 1;
        }
        if all_digits_before && digits_around >= MIN_SEQUENCE {
            return true;
        }
        if !joined_next || self.tokens.word(next).is_some() {
            return false;
        }
        !matches!(
            self.tokens.marker(next).map(|m| m.kind),
            None | Some(MK_MONTH_BS | MK_MONTH_AD | MK_ERA | MK_PERIOD)
        )
    }

    fn is_digit_word(&mut self, i: usize) -> bool {
        let Some(word) = self.tokens.word(i) else {
            return false;
        };
        if word.kind == KIND_REPEAT {
            return true;
        }
        word.kind == KIND_UNIT && word.value <= 9 && !self.tokens.has_suffix(i)
    }

    fn decide(&mut self, from: usize, to: usize) -> usize {
        let count = to - from;
        let suffixed = self.tokens.has_suffix(to - 1);
        let next = if !suffixed && to < self.tokens.count() && self.tokens.joined(to) {
            Some(to)
        } else {
            None
        };
        let marker = match next {
            Some(n_idx) if self.tokens.word(n_idx).is_none() => self.tokens.marker(n_idx),
            _ => None,
        };
        let category = category_of_marker(marker);
        if self.options.style == NumberStyle::KeepWords {
            return self.keep(from, to, category, NumberRule::KeepWordsStyle);
        }
        let after_literal = from > 0
            && self.tokens.kind(from - 1) == TYPE_LITERAL
            && self.tokens.gap(from) != GAP_OTHER;
        let before_literal = to < self.tokens.count()
            && self.tokens.kind(to) == TYPE_LITERAL
            && self.tokens.gap(to) != GAP_OTHER;
        if after_literal || before_literal {
            return self.keep(from, to, category, NumberRule::WrittenWithDigits);
        }

        let run = parse_run(&mut self.tokens, from, to, false);
        let always = self.options.style == NumberStyle::AlwaysDigits;
        match run.kind {
            RUN_NONE => {
                if always && count == 2 && run.side_by_side {
                    if let Some(res) = self.range(from, to) {
                        return res;
                    }
                }
                let rule = if run.side_by_side {
                    NumberRule::ApproximatePair
                } else {
                    NumberRule::Unsure
                };
                return self.keep(from, to, category, rule);
            }
            RUN_SEQUENCE => {
                if run.digits.len() >= MIN_SEQUENCE {
                    let is_phone = phone_kind(&run.digits).is_some();
                    let rule = if is_phone {
                        NumberRule::PhoneNumber
                    } else {
                        NumberRule::DigitSequence
                    };
                    let seq = format_sequence(&run.digits, self.system());
                    let start = self.tokens.start(from);
                    let end = self.tokens.stem_end(to - 1);
                    self.replace(start, end, seq, NumberCategory::Phone, rule);
                    return to;
                }
                if always && count == 2 {
                    if let Some(res) = self.range(from, to) {
                        return res;
                    }
                }
                return self.keep(from, to, category, NumberRule::ApproximatePair);
            }
            RUN_ORDINAL => {
                if always && run.value >= 5 && !suffixed {
                    let written = ordinal_digits(run.value, self.system());
                    let start = self.tokens.start(from);
                    let end = self.tokens.end(to - 1);
                    self.replace(
                        start,
                        end,
                        written,
                        NumberCategory::Ordinal,
                        NumberRule::AlwaysDigitsStyle,
                    );
                    return to;
                }
                return self.keep(
                    from,
                    to,
                    NumberCategory::Ordinal,
                    NumberRule::OrdinalInProse,
                );
            }
            RUN_FRACTION => {
                return self.keep(from, to, NumberCategory::Fraction, NumberRule::FractionWord);
            }
            _ => {}
        }

        if count == 1 {
            if let Some(n_idx) = next {
                if let Some(fixed) = self.fixed_rule(from, n_idx) {
                    return self.keep(from, to, category, fixed);
                }
            }
        }
        let month_before = self.month_before(from);
        if marker.is_some_and(|m| m.kind == MK_CLOCK) {
            if let Some(n_idx) = next {
                return self.clock(from, to, n_idx, &run);
            }
        }
        if marker.is_some_and(|m| m.kind == MK_CLOCK_PAST) {
            if let Some(n_idx) = next {
                return self.clock_past(from, to, n_idx, &run);
            }
        }
        self.amount(from, to, next, marker, month_before, &run)
    }

    fn month_before(&mut self, from: usize) -> Option<&'static MarkerEntry> {
        if from == 0 || !self.tokens.joined(from) || self.tokens.word(from - 1).is_some() {
            return None;
        }
        let marker = self.tokens.marker(from - 1)?;
        let is_month = marker.kind == MK_MONTH_BS || marker.kind == MK_MONTH_AD;
        let bare = self.tokens.marker_stem_end(from - 1) == self.tokens.end(from - 1);
        if is_month && !marker.ambiguous && bare {
            Some(marker)
        } else {
            None
        }
    }

    fn fixed_rule(&mut self, at: usize, next: usize) -> Option<NumberRule> {
        if self.tokens.kind(next) != TYPE_WORD {
            return None;
        }
        let canonical = &self.tokens.word(at)?.canonical;
        let following = self.tokens.slice(next);
        let t = tables();
        let key = fold_marker_word(&format!("{canonical} {following}"));
        if t.fixed_expressions.contains(&key) {
            return Some(NumberRule::FixedExpression);
        }
        if t.names.contains(&key) {
            return Some(NumberRule::NameOrTitle);
        }
        for &suffix in &SUFFIXES {
            if following.len() <= suffix.len() || !following.ends_with(suffix) {
                continue;
            }
            let stem = &following[..following.len() - suffix.len()];
            let k2 = fold_marker_word(&format!("{canonical} {stem}"));
            if t.fixed_expressions.contains(&k2) {
                return Some(NumberRule::FixedExpression);
            }
            if t.names.contains(&k2) {
                return Some(NumberRule::NameOrTitle);
            }
        }
        None
    }

    fn amount(
        &mut self,
        from: usize,
        to: usize,
        next: Option<usize>,
        marker: Option<&'static MarkerEntry>,
        month_before: Option<&'static MarkerEntry>,
        run: &NumberRun,
    ) -> usize {
        let count = to - from;
        let always = self.options.style == NumberStyle::AlwaysDigits;
        let mut category = category_of_marker(marker);
        let mut rule: Option<NumberRule> = None;
        let whole = run.kind == RUN_CARDINAL && !run.negative;
        if let Some(m) = marker {
            match m.kind {
                MK_CURRENCY | MK_CURRENCY_MINOR => rule = Some(NumberRule::CurrencyAmount),
                MK_PERCENT => rule = Some(NumberRule::Percentage),
                MK_UNIT => {
                    if m.unit.as_ref().is_some_and(|u| !u.soft) {
                        rule = Some(NumberRule::Measurement);
                    }
                }
                MK_UNIT_PREFIX => {
                    if let Some(n_idx) = next {
                        if self.tokens.joined(n_idx + 1)
                            && self
                                .tokens
                                .marker(n_idx + 1)
                                .and_then(|mk| mk.unit.as_ref())
                                .is_some()
                        {
                            rule = Some(NumberRule::Measurement);
                        }
                    }
                }
                MK_DAY_OF_MONTH => {
                    if whole && (1..=32).contains(&run.value) {
                        rule = Some(NumberRule::Date);
                    }
                }
                MK_MONTH_AD if whole && (1..=31).contains(&run.value) && !m.ambiguous => {
                    rule = Some(NumberRule::Date);
                }
                _ => {}
            }
        }
        let plain_after = marker.is_none()
            || marker.is_some_and(|m| m.kind == MK_DAY_OF_MONTH || m.kind == MK_YEAR_WORD);
        if rule.is_none()
            && month_before.is_some()
            && whole
            && count == 1
            && (1..=32).contains(&run.value)
            && plain_after
        {
            rule = Some(NumberRule::Date);
            category = NumberCategory::Date;
        }
        if run.kind == RUN_DECIMAL && category == NumberCategory::Plain {
            category = NumberCategory::Decimal;
        }
        if run.kind == RUN_QUARTERS {
            if category == NumberCategory::Plain {
                category = NumberCategory::Fraction;
            }
            let half = run.numerator == 2 && count == 1;
            if half || (rule.is_none() && !always) {
                return self.keep(from, to, category, NumberRule::FractionWord);
            }
            if rule.is_none() {
                rule = Some(NumberRule::AlwaysDigitsStyle);
            }
        }
        if rule.is_none() {
            rule = if run.kind == RUN_DECIMAL {
                Some(NumberRule::Decimal)
            } else if run.negative {
                Some(NumberRule::NegativeNumber)
            } else if count >= 2 {
                Some(NumberRule::CompoundNumber)
            } else {
                None
            };
        }
        let final_rule = match rule {
            Some(r) => r,
            None => {
                let one =
                    run.value == 1 && self.tokens.word(from).is_some_and(|w| w.kind == KIND_UNIT);
                let kept = if self.tokens.has_suffix(from) {
                    Some(NumberRule::SingleWordNumber)
                } else if one {
                    Some(NumberRule::EkIndefinite)
                } else if !always {
                    Some(NumberRule::SingleWordNumber)
                } else {
                    None
                };
                if let Some(k) = kept {
                    return self.keep(from, to, category, k);
                }
                NumberRule::AlwaysDigitsStyle
            }
        };

        let sys = self.system();
        let Some(value) = run.decimal() else {
            return self.keep(from, to, category, NumberRule::Unsure);
        };
        let grouped = self.options.grouping && category != NumberCategory::Date;
        let mut written = format_decimal(&value, sys, grouped);
        if run.kind == RUN_CARDINAL
            && !run.negative
            && self.options.large == LargeNumberForm::ScaleWord
            && category != NumberCategory::Date
        {
            let mut opts_sys = self.options;
            opts_sys.digits = sys;
            if let Some(sw) = scale_word_form(run.value, run.via_fraction, opts_sys) {
                written = sw;
            }
        }
        let start = self.tokens.start(from);
        if let Some(n_idx) = next {
            if marker.is_some_and(|m| m.kind == MK_PERCENT)
                && self.options.percent == PercentForm::Symbol
            {
                let end = self.tokens.marker_stem_end(n_idx);
                self.replace(start, end, format!("{written}%"), category, final_rule);
                return n_idx + 1;
            }
            if let Some(m) = marker.filter(|m| m.kind == MK_CURRENCY) {
                if self.options.currency == CurrencyForm::Symbol {
                    return self.currency_symbol(from, n_idx, m, &value, &written, sys);
                }
            }
        }
        let end = self.tokens.stem_end(to - 1);
        self.replace(start, end, written, category, final_rule);
        to
    }

    fn currency_symbol(
        &mut self,
        from: usize,
        at: usize,
        marker: &MarkerEntry,
        value: &NepaliDecimal,
        written: &str,
        sys: DigitSystem,
    ) -> usize {
        let Some(unit) = marker.currency else {
            return at + 1;
        };
        let mut amount = written.to_owned();
        let mut end_token = at;
        let minor_from = at + 1;
        if value.is_whole()
            && self.tokens.marker_stem_end(at) == self.tokens.end(at)
            && minor_from < self.tokens.count()
            && self.tokens.joined(minor_from)
            && self.tokens.word(minor_from).is_some()
        {
            let minor_to = self.run_end(minor_from);
            let minor_marker = if minor_to < self.tokens.count() && self.tokens.joined(minor_to) {
                self.tokens.marker(minor_to)
            } else {
                None
            };
            if minor_to > minor_from
                && minor_marker.is_some_and(|m| m.kind == MK_CURRENCY_MINOR)
                && !self.tokens.has_suffix(minor_to - 1)
            {
                let minor = parse_run(&mut self.tokens, minor_from, minor_to, false);
                if minor.kind == RUN_CARDINAL && !minor.negative && (0..=99).contains(&minor.value)
                {
                    let dec = NepaliDecimal {
                        whole: value.whole,
                        fraction: format!("{:02}", minor.value),
                        negative: value.negative,
                    };
                    amount = format_decimal(&dec, sys, self.options.grouping);
                    end_token = minor_to;
                }
            }
        }
        let rep = format_currency(&amount, unit, self.options);
        let start = self.tokens.start(from);
        let end = self.tokens.marker_stem_end(end_token);
        self.replace(
            start,
            end,
            rep,
            NumberCategory::Currency,
            NumberRule::CurrencyAmount,
        );
        end_token + 1
    }

    fn clock(&mut self, from: usize, to: usize, next: usize, run: &NumberRun) -> usize {
        let sys = self.system();
        let start = self.tokens.start(from);
        if run.kind == RUN_CARDINAL && !run.negative && (0..=24).contains(&run.value) {
            let end = self.tokens.stem_end(to - 1);
            self.replace(
                start,
                end,
                format_whole(run.value, sys, false),
                NumberCategory::Time,
                NumberRule::ClockTime,
            );
            return next;
        }
        if run.kind != RUN_QUARTERS || run.negative || !(3..=51).contains(&run.numerator) {
            return self.keep(from, to, NumberCategory::Time, NumberRule::Unsure);
        }
        let hour = (run.numerator / 4) as i32;
        let minute = (run.numerator % 4) as i32 * 15;
        if self.options.time == TimeForm::Clock {
            let written = format_clock(if hour == 0 { 12 } else { hour }, minute, sys);
            let end = self.tokens.stem_end(to - 1);
            self.replace(
                start,
                end,
                written,
                NumberCategory::Time,
                NumberRule::ClockTime,
            );
            return next;
        }
        let prefixed = to - from == 2
            && self
                .tokens
                .word(from)
                .is_some_and(|w| w.kind == KIND_HALF_PREFIX);
        if !prefixed {
            return self.keep(from, to, NumberCategory::Time, NumberRule::FractionWord);
        }
        if let Some(unit_w) = self.tokens.word(from + 1) {
            let unit_val = unit_w.value;
            let s = self.tokens.start(from + 1);
            let e = self.tokens.stem_end(from + 1);
            self.replace(
                s,
                e,
                format_whole(unit_val, sys, false),
                NumberCategory::Time,
                NumberRule::ClockTime,
            );
        }
        next
    }

    fn clock_past(&mut self, from: usize, to: usize, next: usize, run: &NumberRun) -> usize {
        if run.kind != RUN_CARDINAL || run.negative || !(0..=24).contains(&run.value) {
            return self.keep(from, to, NumberCategory::Time, NumberRule::Unsure);
        }
        let sys = self.system();
        let hour = format_whole(run.value, sys, false);
        let minute_from = next + 1;
        let mut minute_to = 0usize;
        let mut minute_run: Option<NumberRun> = None;
        if self.tokens.marker_stem_end(next) == self.tokens.end(next)
            && minute_from < self.tokens.count()
            && self.tokens.joined(minute_from)
            && self.tokens.kind(minute_from) == TYPE_WORD
            && self.tokens.word(minute_from).is_some()
        {
            minute_to = self.run_end(minute_from);
            let after = if minute_to < self.tokens.count() && self.tokens.joined(minute_to) {
                self.tokens.marker(minute_to)
            } else {
                None
            };
            if minute_to > minute_from
                && after.is_some_and(|m| m.kind == MK_MINUTE)
                && !self.tokens.has_suffix(minute_to - 1)
            {
                let parsed = parse_run(&mut self.tokens, minute_from, minute_to, false);
                if parsed.kind == RUN_CARDINAL
                    && !parsed.negative
                    && (0..=59).contains(&parsed.value)
                {
                    minute_run = Some(parsed);
                }
            }
        }
        let Some(minute) = minute_run else {
            let s = self.tokens.start(from);
            let e = self.tokens.stem_end(to - 1);
            self.replace(s, e, hour, NumberCategory::Time, NumberRule::ClockTime);
            return next + 1;
        };
        if self.options.time == TimeForm::Clock {
            let written = format_clock(run.value as i32, minute.value as i32, sys);
            let s = self.tokens.start(from);
            let e = self.tokens.marker_stem_end(minute_to);
            self.replace(s, e, written, NumberCategory::Time, NumberRule::ClockTime);
        } else {
            let s1 = self.tokens.start(from);
            let e1 = self.tokens.stem_end(to - 1);
            self.replace(s1, e1, hour, NumberCategory::Time, NumberRule::ClockTime);
            let minutes = format_whole(minute.value, sys, false);
            let s2 = self.tokens.start(minute_from);
            let e2 = self.tokens.stem_end(minute_to - 1);
            self.replace(s2, e2, minutes, NumberCategory::Time, NumberRule::ClockTime);
        }
        minute_to + 1
    }

    fn range(&mut self, from: usize, to: usize) -> Option<usize> {
        let a = self.tokens.word(from)?;
        let b = self.tokens.word(from + 1)?;
        if a.kind != KIND_UNIT || b.kind != KIND_UNIT || a.value >= b.value || a.value == 0 {
            return None;
        }
        if self.tokens.has_suffix(from) {
            return None;
        }
        let pair = fold_marker_word(&format!("{} {}", a.canonical, b.canonical));
        if tables().fixed_expressions.contains(&pair) {
            return None;
        }
        let sys = self.system();
        let written = format!(
            "{}-{}",
            format_whole(a.value, sys, false),
            format_whole(b.value, sys, false)
        );
        let start = self.tokens.start(from);
        let end = self.tokens.stem_end(to - 1);
        self.replace(
            start,
            end,
            written,
            NumberCategory::Plain,
            NumberRule::AlwaysDigitsStyle,
        );
        Some(to)
    }

    fn system(&mut self) -> DigitSystem {
        if self.options.digits != DigitSystem::FollowText {
            return self.options.digits;
        }
        if let Some(last) = self.last_system {
            return last;
        }
        if !self.first_system_known {
            self.first_system = digit_system_of(self.text);
            self.first_system_known = true;
        }
        self.first_system.unwrap_or(DigitSystem::Devanagari)
    }

    fn keep(
        &mut self,
        from: usize,
        to: usize,
        category: NumberCategory,
        rule: NumberRule,
    ) -> usize {
        let start_byte = self.tokens.start(from);
        let end_byte = self.tokens.end(to - 1);
        self.decisions.push(NumberDecision {
            start_utf16: byte_to_utf16(self.text, start_byte),
            end_utf16: byte_to_utf16(self.text, end_byte),
            category,
            rule,
            replacement: None,
        });
        to
    }

    fn replace(
        &mut self,
        start_byte: usize,
        end_byte: usize,
        replacement: String,
        category: NumberCategory,
        rule: NumberRule,
    ) {
        let builder = self
            .out
            .get_or_insert_with(|| String::with_capacity(self.text.len() + 16));
        builder.push_str(&self.text[self.copied_byte..start_byte]);
        builder.push_str(&replacement);
        self.copied_byte = end_byte;
        self.decisions.push(NumberDecision {
            start_utf16: byte_to_utf16(self.text, start_byte),
            end_utf16: byte_to_utf16(self.text, end_byte),
            category,
            rule,
            replacement: Some(replacement),
        });
    }
}

#[inline]
fn byte_to_utf16(s: &str, byte_idx: usize) -> usize {
    s[..byte_idx].chars().map(char::len_utf16).sum()
}

fn category_of_marker(marker: Option<&MarkerEntry>) -> NumberCategory {
    match marker.map(|m| m.kind) {
        Some(MK_CURRENCY | MK_CURRENCY_MINOR) => NumberCategory::Currency,
        Some(MK_PERCENT) => NumberCategory::Percentage,
        Some(MK_UNIT | MK_UNIT_PREFIX | MK_MINUTE) => NumberCategory::Measurement,
        Some(MK_CLOCK | MK_CLOCK_PAST) => NumberCategory::Time,
        Some(MK_DAY_OF_MONTH | MK_YEAR_WORD | MK_MONTH_AD) => NumberCategory::Date,
        _ => NumberCategory::Plain,
    }
}

// -----------------------------------------------------------------------------
// Public NepaliNumberEngine API (mirrors NepaliNumberEngine.kt)
// -----------------------------------------------------------------------------

pub fn normalize(text: &str, options: NumberOptions) -> String {
    analyze(text, options).text
}

pub fn analyze(text: &str, options: NumberOptions) -> NumberNormalization {
    if !may_hold_number(text) {
        return NumberNormalization {
            text: text.to_owned(),
            decisions: Vec::new(),
        };
    }
    Normalizer::new(text, options).run()
}

pub fn value_of(text: &str) -> Option<i64> {
    match parse_expression(text)? {
        NumberExpression::Plain { value, negative } => Some(if negative { -value } else { value }),
        _ => None,
    }
}

pub fn is_number_word(word: &str) -> bool {
    lookup_word(word).is_some()
}

/// Returns `true` for a token that must never be autocorrected: a number word or anything with a
/// digit of either system.
pub fn is_protected(token: &str) -> bool {
    if token.chars().any(is_digit) {
        return true;
    }
    is_number_word(token)
}

/// Returns the digit form of a single cardinal word (`पचास` -> `५०`, `सय` -> `१००`), or `None`.
pub fn digit_form(word: &str, system: DigitSystem) -> Option<String> {
    let entry = lookup_word(word)?;
    if entry.kind == KIND_SCALE && entry.value >= NEEL {
        return None;
    }
    if entry.kind == KIND_UNIT || entry.kind == KIND_SCALE {
        Some(format_whole(entry.value, system, false))
    } else {
        None
    }
}

/// Converts an ASCII digit string (with optional `,.:/-+%` marks) to Devanagari digits.
pub fn devanagari_digits(typed: &str) -> Option<String> {
    let mut digits = 0usize;
    for c in typed.chars() {
        if c.is_ascii_digit() {
            digits += 1;
        } else if !matches!(c, ',' | '.' | ':' | '/' | '-' | '+' | '%') {
            return None;
        }
    }
    if digits == 0 {
        None
    } else {
        Some(convert_digits(typed, DigitSystem::Devanagari))
    }
}

/// Number of places in `word` where a digit and a Devanagari letter meet abnormally.
pub fn digit_letter_breaks(word: &str) -> usize {
    let chars: Vec<(usize, char)> = word.char_indices().collect();
    let mut breaks = 0usize;
    for i in 1..chars.len() {
        let cur = chars[i].1;
        let prev = chars[i - 1].1;
        let d = is_digit(cur);
        let d_before = is_digit(prev);
        if (d && !d_before && is_devanagari_letter(prev))
            || (!d
                && d_before
                && is_devanagari_letter(cur)
                && !is_number_ending(&word[chars[i].0..]))
        {
            breaks += 1;
        }
    }
    breaks
}

#[inline]
fn is_devanagari_letter(c: char) -> bool {
    ('\u{0900}'..='\u{097F}').contains(&c) && !is_digit(c)
}

fn is_number_ending(tail: &str) -> bool {
    if is_bare_number_ending(tail) {
        return true;
    }
    for &suffix in &SUFFIXES {
        if tail == suffix {
            return true;
        }
        if tail.len() > suffix.len()
            && tail.ends_with(suffix)
            && is_bare_number_ending(&tail[..tail.len() - suffix.len()])
        {
            return true;
        }
    }
    false
}

fn is_bare_number_ending(tail: &str) -> bool {
    matches!(tail, "औँ" | "औं" | "ौँ" | "ौं")
        || CLASSIFIERS.contains(&tail)
        || lookup_marker(tail).is_some()
}

/// Classifiers and units that Nepali puts after a number, most likely first.
pub fn followers(previous: &str, limit: usize) -> Vec<String> {
    let value = match parse_expression(previous) {
        Some(NumberExpression::Plain { value, negative }) => {
            if negative {
                return Vec::new();
            }
            value
        }
        Some(NumberExpression::Decimal(_)) => -1,
        _ => return Vec::new(),
    };
    let mut out = Vec::with_capacity(limit);
    let mut offer = |word: &str| {
        if out.len() < limit && !out.iter().any(|w: &String| w == word) {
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
    for &word in &FOLLOWERS {
        offer(word);
    }
    out
}

pub fn is_follower(word: &str) -> bool {
    tables().follower_set.contains(word)
}

pub fn follower_words() -> Vec<String> {
    let mut v: Vec<String> = tables()
        .follower_set
        .iter()
        .map(|&s| s.to_owned())
        .collect();
    v.sort();
    v
}

#[inline]
fn may_hold_number(text: &str) -> bool {
    text.chars()
        .any(|c| ('\u{0900}'..='\u{097F}').contains(&c) || c.is_ascii_digit())
}
