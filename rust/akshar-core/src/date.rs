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

//! Bikram Sambat calendar conversion, date suggestions, and suggestion-row placement.
//!
//! Pure safe Rust with zero system calls: the caller supplies `epoch_day` (days since
//! 1970-01-01 AD in the device's local time zone). Mirrors `BikramSambatCalendar.kt`,
//! `DateSuggestions.kt`, and `DateSuggestionRow.kt` verbatim.

use std::fmt;

use crate::text::{kotlin_lowercase, kotlin_trim, to_nepali_digits};
use crate::types::{Candidate, CandidateKind};

/// Minimum Bikram Sambat year in [`BS_MONTH_TABLE`].
pub const BS_MIN_YEAR: i32 = 1970;

/// Maximum Bikram Sambat year in [`BS_MONTH_TABLE`].
pub const BS_MAX_YEAR: i32 = 2100;

/// Nepali month names as used on Nepal's official calendar (Baisakh through Chaitra).
pub const BS_MONTH_NAMES_NEPALI: [&str; 12] = [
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

/// Common English spellings of the Bikram Sambat month names.
pub const BS_MONTH_NAMES_ENGLISH: [&str; 12] = [
    "Baisakh", "Jestha", "Asar", "Shrawan", "Bhadra", "Ashwin", "Kartik", "Mangsir", "Poush",
    "Magh", "Falgun", "Chaitra",
];

/// Nepali weekday names, Sunday first.
pub const WEEKDAY_NAMES_NEPALI: [&str; 7] = [
    "आइतबार",
    "सोमबार",
    "मंगलबार",
    "बुधबार",
    "बिहीबार",
    "शुक्रबार",
    "शनिबार",
];

/// English weekday names, Sunday first.
pub const WEEKDAY_NAMES_ENGLISH: [&str; 7] = [
    "Sunday",
    "Monday",
    "Tuesday",
    "Wednesday",
    "Thursday",
    "Friday",
    "Saturday",
];

/// Gregorian month names, January first.
const GREGORIAN_MONTHS: [&str; 12] = [
    "January",
    "February",
    "March",
    "April",
    "May",
    "June",
    "July",
    "August",
    "September",
    "October",
    "November",
    "December",
];

/// Month lengths per BS year from 1970..=2100: one digit per month, `value = days - 29`
/// (`'0'` = 29 .. `'3'` = 32), Baisakh first.
pub const BS_MONTH_TABLE: [&str; 131] = [
    "223222101011",
    "223231101011",
    "232321110012",
    "132321110102",
    "223222101011", // 1970-1974
    "223321101011",
    "232321110012",
    "132321110102",
    "223222101011",
    "223321101011", // 1975-1979
    "232321110012",
    "222322011011",
    "223222101011",
    "223321101011",
    "232321110012", // 1980-1984
    "222322011011",
    "223222101011",
    "232321101011",
    "232321110012",
    "222322011011", // 1985-1989
    "223222101011",
    "232321110011",
    "232321110102",
    "223222101011",
    "223222101011", // 1990-1994
    "232321110011",
    "232321110102",
    "223222101011",
    "223222101011",
    "232321110012", // 1995-1999
    "132321110102",
    "223222101011",
    "223321101011",
    "232321110012",
    "132321110102", // 2000-2004
    "223222101011",
    "223321101011",
    "232321110012",
    "222322011002",
    "223222101011", // 2005-2009
    "223321101011",
    "232321110012",
    "222322011011",
    "223222101011",
    "223321101011", // 2010-2014
    "232321110012",
    "222322011011",
    "223222101011",
    "232321101011",
    "232321110102", // 2015-2019
    "222322101011",
    "223222101011",
    "232321110011",
    "232321110102",
    "222322101011", // 2020-2024
    "223222101011",
    "232321110012",
    "132321110102",
    "223222101011",
    "223231101011", // 2025-2029
    "232321110012",
    "132321110102",
    "223222101011",
    "223321101011",
    "232321110012", // 2030-2034
    "132322011002",
    "223222101011",
    "223321101011",
    "232321110012",
    "222322011011", // 2035-2039
    "223222101011",
    "223321101011",
    "232321110012",
    "222322011011",
    "223222101011", // 2040-2044
    "232321101011",
    "232321110012",
    "222322101011",
    "223222101011",
    "232321110011", // 2045-2049
    "232321110102",
    "222322101011",
    "223222101011",
    "232321110011",
    "232321110102", // 2050-2054
    "223222101011",
    "223231101011",
    "232321110012",
    "132321110102",
    "223222101011", // 2055-2059
    "223321101011",
    "232321110012",
    "222322010102",
    "223222101011",
    "223321101011", // 2060-2064
    "232321110012",
    "222322011002",
    "223222101011",
    "223321101011",
    "232321110012", // 2065-2069
    "222322011011",
    "223222101011",
    "232321101011",
    "232321110012",
    "222322101011", // 2070-2074
    "223222101011",
    "232321110011",
    "232321110102",
    "222322101011",
    "223222101011", // 2075-2079
    "232321110011",
    "232321110102",
    "223222101011",
    "223222101011",
    "223221110111", // 2080-2084
    "232312110111",
    "132321110111",
    "223222110111",
    "123312110111",
    "132321110111", // 2085-2089
    "132321110111",
    "223222110111",
    "123321110111",
    "132321110111",
    "223221110111", // 2090-2094
    "223222101111",
    "123321101011",
    "232321110111",
    "223222010102",
    "223222100111", // 2095-2099
    "232312101011", // 2100
];

const YEAR_START: [i32; 132] = {
    let mut starts = [0i32; 132];
    let mut i = 0usize;
    while i < 131 {
        let bytes = BS_MONTH_TABLE[i].as_bytes();
        let mut total = 0i32;
        let mut m = 0usize;
        while m < 12 {
            total += 29 + (bytes[m] - b'0') as i32;
            m += 1;
        }
        starts[i + 1] = starts[i] + total;
        i += 1;
    }
    starts
};

/// A Bikram Sambat (BS) date: `month` in `1..=12` (1 = Baisakh), `day` in `1..=32`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct BsDate {
    pub year: i32,
    pub month: i32,
    pub day: i32,
}

impl BsDate {
    pub const fn new(year: i32, month: i32, day: i32) -> Self {
        Self { year, month, day }
    }
}

impl fmt::Display for BsDate {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{}-{:02}-{:02}", self.year, self.month, self.day)
    }
}

/// A proleptic Gregorian (AD) date: `month` in `1..=12`, `day` in `1..=31`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct AdDate {
    pub year: i32,
    pub month: i32,
    pub day: i32,
}

impl AdDate {
    pub const fn new(year: i32, month: i32, day: i32) -> Self {
        Self { year, month, day }
    }
}

impl fmt::Display for AdDate {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{}-{:02}-{:02}", self.year, self.month, self.day)
    }
}

/// 1970-01-01 BS.
pub const EPOCH_BS: BsDate = BsDate::new(1970, 1, 1);

/// 1913-04-13 AD, the Gregorian date of [`EPOCH_BS`].
pub const EPOCH_AD: AdDate = AdDate::new(1913, 4, 13);

const fn epoch_day_unchecked(year: i32, month: i32, day: i32) -> i64 {
    let y = if month <= 2 { year - 1 } else { year } as i64;
    let era = if y >= 0 { y } else { y - 399 } / 400;
    let yoe = y - era * 400;
    let mp = ((month + 9) % 12) as i64;
    let doy = (153 * mp + 2) / 5 + (day as i64) - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

const EPOCH_AD_EPOCH_DAY: i64 = epoch_day_unchecked(1913, 4, 13);

/// Returns `true` when `year` is in the supported Bikram Sambat range (`1970..=2100`).
#[inline]
pub const fn bs_is_supported_year(year: i32) -> bool {
    year >= BS_MIN_YEAR && year <= BS_MAX_YEAR
}

/// Returns `true` when `(year, month, day)` is a valid Bikram Sambat date in `1970..=2100`.
#[inline]
pub const fn bs_is_valid(year: i32, month: i32, day: i32) -> bool {
    if !bs_is_supported_year(year) || month < 1 || month > 12 {
        return false;
    }
    let row = BS_MONTH_TABLE[(year - BS_MIN_YEAR) as usize].as_bytes();
    let max_days = 29 + (row[(month - 1) as usize] - b'0') as i32;
    day >= 1 && day <= max_days
}

/// Returns `true` when `year` is a proleptic Gregorian leap year.
#[inline]
pub const fn is_gregorian_leap_year(year: i32) -> bool {
    (year % 4 == 0 && year % 100 != 0) || year % 400 == 0
}

/// Number of days in Gregorian `month` (`1..=12`) of `year`, or `0` if invalid.
#[inline]
pub const fn days_in_gregorian_month(year: i32, month: i32) -> i32 {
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

/// Bikram Sambat <-> Gregorian conversion and Nepali date formatting (`BikramSambatCalendar.kt`).
pub struct BikramSambatCalendar;

impl BikramSambatCalendar {
    pub const fn is_supported_year(year: i32) -> bool {
        bs_is_supported_year(year)
    }

    pub const fn days_in_month(year: i32, month: i32) -> Option<i32> {
        if !bs_is_supported_year(year) || month < 1 || month > 12 {
            return None;
        }
        let row = BS_MONTH_TABLE[(year - BS_MIN_YEAR) as usize].as_bytes();
        Some(29 + (row[(month - 1) as usize] - b'0') as i32)
    }

    pub const fn days_in_year(year: i32) -> Option<i32> {
        if !bs_is_supported_year(year) {
            return None;
        }
        let i = (year - BS_MIN_YEAR) as usize;
        Some(YEAR_START[i + 1] - YEAR_START[i])
    }

    pub const fn is_valid(date: BsDate) -> bool {
        bs_is_valid(date.year, date.month, date.day)
    }

    /// Inclusive `(start, end)` Gregorian dates convertible to Bikram Sambat.
    pub const fn supported_ad_range() -> (AdDate, AdDate) {
        let last = Self::ad_from_epoch_day(EPOCH_AD_EPOCH_DAY + (YEAR_START[131] as i64) - 1);
        (EPOCH_AD, last)
    }

    /// Converts a valid BS date to Gregorian. Returns `None` outside `1970..=2100 BS`.
    pub const fn bs_to_ad(date: BsDate) -> Option<AdDate> {
        if !Self::is_valid(date) {
            return None;
        }
        let yi = (date.year - BS_MIN_YEAR) as usize;
        let mut days = YEAR_START[yi];
        let mut m = 1i32;
        while m < date.month {
            let row = BS_MONTH_TABLE[yi].as_bytes();
            days += 29 + (row[(m - 1) as usize] - b'0') as i32;
            m += 1;
        }
        days += date.day - 1;
        Some(Self::ad_from_epoch_day(EPOCH_AD_EPOCH_DAY + days as i64))
    }

    /// Converts a Gregorian date to Bikram Sambat. Returns `None` outside supported range.
    pub const fn ad_to_bs(date: AdDate) -> Option<BsDate> {
        let Some(epoch_day) = Self::epoch_day_of(date) else {
            return None;
        };
        let offset = epoch_day - EPOCH_AD_EPOCH_DAY;
        if offset < 0 || offset >= YEAR_START[131] as i64 {
            return None;
        }
        let offset = offset as i32;
        let mut lo = 0usize;
        let mut hi = BS_MONTH_TABLE.len() - 1;
        while lo < hi {
            let mid = (lo + hi + 1) >> 1;
            if YEAR_START[mid] <= offset {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        let year = BS_MIN_YEAR + lo as i32;
        let mut rest = offset - YEAR_START[lo];
        let row = BS_MONTH_TABLE[lo].as_bytes();
        let mut month = 1i32;
        while month <= 12 {
            let len = 29 + (row[(month - 1) as usize] - b'0') as i32;
            if rest < len {
                break;
            }
            rest -= len;
            month += 1;
        }
        Some(BsDate::new(year, month, rest + 1))
    }

    /// BS date of the given day count since 1970-01-01 AD.
    pub const fn bs_from_epoch_day(epoch_day: i64) -> Option<BsDate> {
        Self::ad_to_bs(Self::ad_from_epoch_day(epoch_day))
    }

    /// Days since 1970-01-01 AD (Howard Hinnant's `days_from_civil`).
    pub const fn epoch_day_of(date: AdDate) -> Option<i64> {
        let max_d = days_in_gregorian_month(date.year, date.month);
        if max_d == 0 || date.day < 1 || date.day > max_d {
            return None;
        }
        Some(epoch_day_unchecked(date.year, date.month, date.day))
    }

    /// Gregorian date of the given day count since 1970-01-01 AD (`civil_from_days`).
    pub const fn ad_from_epoch_day(epoch_day: i64) -> AdDate {
        let z = epoch_day.saturating_add(719_468);
        let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
        let doe = z - era * 146_097;
        let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146_096) / 365;
        let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        let mp = (5 * doy + 2) / 153;
        let day = (doy - (153 * mp + 2) / 5 + 1) as i32;
        let month = (if mp < 10 { mp + 3 } else { mp - 9 }) as i32;
        let year = (yoe + era * 400 + if month <= 2 { 1 } else { 0 }) as i32;
        AdDate::new(year, month, day)
    }

    /// Day of week of an AD date: `0` = Sunday .. `6` = Saturday.
    pub const fn day_of_week_ad(date: AdDate) -> Option<usize> {
        let Some(ed) = Self::epoch_day_of(date) else {
            return None;
        };
        Some(((ed + 4).rem_euclid(7)) as usize)
    }

    /// Day of week of a BS date: `0` = Sunday .. `6` = Saturday.
    pub const fn day_of_week_bs(date: BsDate) -> Option<usize> {
        let Some(ad) = Self::bs_to_ad(date) else {
            return None;
        };
        Self::day_of_week_ad(ad)
    }

    pub const fn weekday_nepali(date: BsDate) -> Option<&'static str> {
        let Some(dow) = Self::day_of_week_bs(date) else {
            return None;
        };
        Some(WEEKDAY_NAMES_NEPALI[dow])
    }

    pub const fn weekday_english(date: BsDate) -> Option<&'static str> {
        let Some(dow) = Self::day_of_week_bs(date) else {
            return None;
        };
        Some(WEEKDAY_NAMES_ENGLISH[dow])
    }

    /// Formats e.g. `२०८३ पुस ४`.
    pub fn format_nepali(date: BsDate) -> String {
        let year_np = to_nepali_digits(&date.year.to_string());
        let month_np = BS_MONTH_NAMES_NEPALI[(date.month - 1) as usize];
        let day_np = to_nepali_digits(&date.day.to_string());
        format!("{year_np} {month_np} {day_np}")
    }

    /// Formats e.g. `२०८३/०९/०४`.
    pub fn format_nepali_numeric(date: BsDate) -> String {
        to_nepali_digits(&format!("{}/{:02}/{:02}", date.year, date.month, date.day))
    }

    /// Formats e.g. `2083 Poush 4`.
    pub fn format_english(date: BsDate) -> String {
        format!(
            "{} {} {}",
            date.year,
            BS_MONTH_NAMES_ENGLISH[(date.month - 1) as usize],
            date.day
        )
    }

    /// Formats e.g. `शनिबार, २०८३ पुस ४`.
    pub fn format_nepali_with_weekday(date: BsDate) -> String {
        let wd = Self::weekday_nepali(date).unwrap_or("");
        format!("{wd}, {}", Self::format_nepali(date))
    }
}

/// Today's date as suggestions for trigger words (`DateSuggestions.kt`).
///
/// Matches Android exactly:
/// - `today`, `date` -> Gregorian formats
/// - `मिति`, `आज`, `गते`, `miti`, `aaja`, `aja`, `gate`, `gatey`, and any spelling whose
///   transliterated top `reading` is one of them (`aaj`, `aj`, `mitee`) -> Bikram Sambat formats
/// - On an English layout (`english_only = true`), `gate` does not trigger Nepali dates.
pub struct DateSuggestions;

impl DateSuggestions {
    const fn is_gregorian_word(s: &str) -> bool {
        matches!(s.as_bytes(), b"today" | b"date")
    }

    fn is_nepali_word(s: &str) -> bool {
        matches!(
            s,
            "मिति" | "आज" | "गते" | "miti" | "aaja" | "aja" | "gate" | "gatey"
        )
    }

    /// Returns formatted date strings for `word` on Gregorian day `today`, best first.
    pub fn for_word(
        word: &str,
        today: AdDate,
        english_only: bool,
        reading: Option<&str>,
    ) -> Vec<String> {
        let typed = kotlin_lowercase(kotlin_trim(word));
        let key = if Self::is_gregorian_word(&typed) || Self::is_nepali_word(&typed) {
            typed.as_str()
        } else {
            reading.unwrap_or(typed.as_str())
        };

        if Self::is_gregorian_word(key) {
            return Self::gregorian(today);
        }
        if !Self::is_nepali_word(key) || (english_only && key == "gate") {
            return Vec::new();
        }
        let Some(bs) = BikramSambatCalendar::ad_to_bs(today) else {
            return Vec::new();
        };
        Self::bikram_sambat(bs)
    }

    /// Places `dates` right behind the first element of `row` (`DateSuggestions.insertInto`).
    pub fn insert_into<T>(row: Vec<T>, dates: Vec<T>) -> Vec<T> {
        if dates.is_empty() {
            return row;
        }
        let mut out = Vec::with_capacity(row.len() + dates.len());
        let mut iter = row.into_iter();
        if let Some(first) = iter.next() {
            out.push(first);
        }
        out.extend(dates);
        out.extend(iter);
        out
    }

    fn gregorian(date: AdDate) -> Vec<String> {
        let month_idx = (date.month - 1) as usize;
        if month_idx >= GREGORIAN_MONTHS.len() {
            return Vec::new();
        }
        let month = GREGORIAN_MONTHS[month_idx];
        let weekday =
            BikramSambatCalendar::day_of_week_ad(date).map_or("", |d| WEEKDAY_NAMES_ENGLISH[d]);
        let short_month = &month[..month.len().min(3)];
        let raw = [
            date.to_string(),
            format!("{} {month} {}", date.day, date.year),
            format!("{month} {}, {}", date.day, date.year),
            format!("{weekday}, {} {month} {}", date.day, date.year),
            format!("{:02}/{:02}/{}", date.day, date.month, date.year),
            format!("{} {short_month} {}", date.day, date.year),
        ];
        let mut out = Vec::with_capacity(raw.len());
        for s in raw {
            if !out.contains(&s) {
                out.push(s);
            }
        }
        out
    }

    fn bikram_sambat(date: BsDate) -> Vec<String> {
        let month = BS_MONTH_NAMES_NEPALI[(date.month - 1) as usize];
        let day = to_nepali_digits(&date.day.to_string());
        vec![
            BikramSambatCalendar::format_nepali(date),
            BikramSambatCalendar::format_nepali_numeric(date),
            format!("{month} {day} गते"),
            BikramSambatCalendar::format_nepali_with_weekday(date),
            date.to_string(),
            BikramSambatCalendar::format_english(date),
        ]
    }
}

/// Inserts date candidates behind the first word of a suggestion row, mirroring
/// `DateSuggestionRow.kt` and `NlpManager.kt`.
pub fn build_date_suggestion_row(
    typed: &str,
    mut words: Vec<Candidate>,
    epoch_day: i64,
    english_only: bool,
    is_transliterated: bool,
) -> Vec<Candidate> {
    let reading = if is_transliterated {
        words.first().map(|c| c.text.as_str())
    } else {
        None
    };
    let today = BikramSambatCalendar::ad_from_epoch_day(epoch_day);
    let date_strings = DateSuggestions::for_word(typed, today, english_only, reading);
    if date_strings.is_empty() {
        return words;
    }

    let first_idx = words
        .iter()
        .position(|c| is_transliterated || c.text == typed);
    let first = match first_idx {
        Some(idx) => words.remove(idx),
        None => Candidate {
            text: typed.to_owned(),
            secondary_text: None,
            raw_typed_text: None,
            confidence: 0.0,
            kind: CandidateKind::Word,
            is_auto_commit: false,
            is_verbatim: false,
            is_eligible_for_user_removal: false,
        },
    };

    let dates: Vec<Candidate> = date_strings
        .into_iter()
        .map(|text| Candidate {
            text,
            secondary_text: None,
            raw_typed_text: None,
            confidence: 0.0,
            kind: CandidateKind::Date,
            is_auto_commit: false,
            is_verbatim: false,
            is_eligible_for_user_removal: false,
        })
        .collect();

    let mut ordered = Vec::with_capacity(words.len() + 1);
    ordered.push(first);
    ordered.extend(words);
    DateSuggestions::insert_into(ordered, dates)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn assert_pair(bs: BsDate, ad: AdDate) {
        assert_eq!(
            BikramSambatCalendar::bs_to_ad(bs),
            Some(ad),
            "BS {bs} -> AD"
        );
        assert_eq!(
            BikramSambatCalendar::ad_to_bs(ad),
            Some(bs),
            "AD {ad} -> BS"
        );
    }

    #[test]
    fn verified_anchor_dates_and_weekdays() {
        assert_pair(BsDate::new(1970, 1, 1), AdDate::new(1913, 4, 13));
        assert_pair(BsDate::new(2000, 1, 1), AdDate::new(1943, 4, 14));
        assert_pair(BsDate::new(2050, 1, 1), AdDate::new(1993, 4, 13));
        assert_pair(BsDate::new(2072, 1, 12), AdDate::new(2015, 4, 25));
        assert_pair(BsDate::new(2080, 1, 1), AdDate::new(2023, 4, 14));
        assert_pair(BsDate::new(2081, 1, 1), AdDate::new(2024, 4, 13));
        assert_pair(BsDate::new(2082, 1, 1), AdDate::new(2025, 4, 14));
        assert_pair(BsDate::new(2083, 1, 1), AdDate::new(2026, 4, 14));
        assert_pair(BsDate::new(2083, 9, 4), AdDate::new(2026, 12, 19));

        assert_eq!(
            BikramSambatCalendar::weekday_nepali(BsDate::new(2083, 9, 4)),
            Some("शनिबार")
        );
        assert_eq!(
            BikramSambatCalendar::weekday_english(BsDate::new(2083, 9, 4)),
            Some("Saturday")
        );
        assert_eq!(
            BikramSambatCalendar::day_of_week_bs(BsDate::new(2072, 1, 12)),
            Some(6)
        );
        assert_eq!(
            BikramSambatCalendar::day_of_week_bs(BsDate::new(2083, 1, 1)),
            Some(2)
        );
        assert_eq!(
            BikramSambatCalendar::day_of_week_bs(BsDate::new(1970, 1, 1)),
            Some(0)
        );
        assert_eq!(
            BikramSambatCalendar::day_of_week_ad(AdDate::new(1970, 1, 1)),
            Some(4)
        );
    }

    #[test]
    fn formatting_and_supported_range() {
        let today = BsDate::new(2083, 9, 4);
        assert_eq!(BikramSambatCalendar::format_nepali(today), "२०८३ पुस ४");
        assert_eq!(
            BikramSambatCalendar::format_nepali_numeric(today),
            "२०८३/०९/०४"
        );
        assert_eq!(BikramSambatCalendar::format_english(today), "2083 Poush 4");
        assert_eq!(
            BikramSambatCalendar::format_nepali_with_weekday(today),
            "शनिबार, २०८३ पुस ४"
        );
        assert_eq!(today.to_string(), "2083-09-04");

        let (start, end) = BikramSambatCalendar::supported_ad_range();
        assert_eq!(start, AdDate::new(1913, 4, 13));
        let last_bs = BsDate::new(
            2100,
            12,
            BikramSambatCalendar::days_in_month(2100, 12).unwrap(),
        );
        assert_eq!(BikramSambatCalendar::bs_to_ad(last_bs), Some(end));
        assert!(!BikramSambatCalendar::is_valid(BsDate::new(1969, 12, 30)));
        assert!(!BikramSambatCalendar::is_valid(BsDate::new(2101, 1, 1)));
        assert!(BikramSambatCalendar::ad_to_bs(AdDate::new(1913, 4, 12)).is_none());
        assert!(BikramSambatCalendar::ad_to_bs(AdDate::new(2045, 1, 1)).is_none());
    }

    #[test]
    fn every_day_round_trips_and_is_consecutive() {
        let mut prev_ed = BikramSambatCalendar::epoch_day_of(EPOCH_AD).unwrap() - 1;
        let mut count = 0usize;
        for year in BS_MIN_YEAR..=BS_MAX_YEAR {
            for month in 1..=12 {
                let dim = BikramSambatCalendar::days_in_month(year, month).unwrap();
                for day in 1..=dim {
                    let bs = BsDate::new(year, month, day);
                    let ad = BikramSambatCalendar::bs_to_ad(bs).unwrap();
                    let ed = BikramSambatCalendar::epoch_day_of(ad).unwrap();
                    assert_eq!(prev_ed + 1, ed, "gap before {bs}");
                    prev_ed = ed;
                    assert_eq!(BikramSambatCalendar::ad_to_bs(ad), Some(bs));
                    assert_eq!(BikramSambatCalendar::bs_from_epoch_day(ed), Some(bs));
                    count += 1;
                }
            }
        }
        assert!(count > 47_000);
        assert_eq!(
            BikramSambatCalendar::epoch_day_of(AdDate::new(1970, 1, 1)),
            Some(0)
        );
        assert_eq!(
            BikramSambatCalendar::epoch_day_of(AdDate::new(2026, 12, 19)),
            Some(20_806)
        );
    }

    #[test]
    fn date_suggestions_match_kotlin_rules() {
        let today = AdDate::new(2026, 12, 30);
        let expected_en = vec![
            "2026-12-30",
            "30 December 2026",
            "December 30, 2026",
            "Wednesday, 30 December 2026",
            "30/12/2026",
            "30 Dec 2026",
        ];
        for word in ["today", "Today", "TODAY", "date", "Date"] {
            assert_eq!(
                DateSuggestions::for_word(word, today, false, None),
                expected_en
            );
        }
        assert_eq!(
            DateSuggestions::for_word("date", AdDate::new(2027, 3, 5), false, None)[4],
            "05/03/2027"
        );
        let may = DateSuggestions::for_word("today", AdDate::new(2027, 5, 9), false, None);
        assert_eq!(may.len(), 5);

        let expected_np = vec![
            "२०८३ पुस १५",
            "२०८३/०९/१५",
            "पुस १५ गते",
            "बुधबार, २०८३ पुस १५",
            "2083-09-15",
            "2083 Poush 15",
        ];
        for word in [
            "मिति",
            "आज",
            "गते",
            "miti",
            "aaja",
            "aja",
            "Aja",
            "gate",
            "gatey",
        ] {
            assert_eq!(
                DateSuggestions::for_word(word, today, false, None),
                expected_np
            );
        }
        assert_eq!(
            DateSuggestions::for_word("aaj", today, false, Some("आज"))[0],
            "२०८३ पुस १५"
        );
        assert!(DateSuggestions::for_word("aajako", today, false, Some("आजको")).is_empty());
        assert_eq!(
            DateSuggestions::for_word("date", today, false, Some("डेट"))[0],
            "2026-12-30"
        );
        assert!(DateSuggestions::for_word("gate", today, true, None).is_empty());
        assert_eq!(
            DateSuggestions::for_word("miti", today, true, None)[0],
            "२०८३ पुस १५"
        );
        assert!(DateSuggestions::for_word("आज", AdDate::new(1900, 1, 1), false, None).is_empty());
        assert_eq!(
            DateSuggestions::for_word("today", AdDate::new(1900, 1, 1), false, None)[0],
            "1900-01-01"
        );
    }

    #[test]
    fn date_suggestion_row_placement_matches_android() {
        let today = 20_817i64; // 2026-12-30, 2083-09-15 BS
        let mk = |t: &str| Candidate {
            text: t.to_owned(),
            secondary_text: None,
            raw_typed_text: None,
            confidence: 0.5,
            kind: CandidateKind::Word,
            is_auto_commit: false,
            is_verbatim: false,
            is_eligible_for_user_removal: true,
        };

        let en_row = build_date_suggestion_row(
            "Today",
            vec![mk("Today's"), mk("Today")],
            today,
            true,
            false,
        );
        let en_texts: Vec<&str> = en_row.iter().map(|c| c.text.as_str()).collect();
        assert_eq!(&en_texts[..3], &["Today", "2026-12-30", "30 December 2026"]);
        assert_eq!(*en_texts.last().unwrap(), "Today's");
        assert!(en_row[1..7].iter().all(|c| c.kind == CandidateKind::Date
            && !c.is_auto_commit
            && !c.is_eligible_for_user_removal));

        let np_row =
            build_date_suggestion_row("aaj", vec![mk("आज"), mk("aaj")], today, false, true);
        assert_eq!(np_row[0].text, "आज");
        assert_eq!(np_row[1].text, "२०८३ पुस १५");
        assert_eq!(np_row[1].kind, CandidateKind::Date);
        assert_eq!(np_row.last().unwrap().text, "aaj");

        let empty_row = build_date_suggestion_row("मिति", Vec::new(), today, false, false);
        assert_eq!(empty_row[0].text, "मिति");
        assert_eq!(empty_row[1].text, "२०८३ पुस १५");
    }
}
