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

//! Self-contained unit tests for `akshar-core::translit` subsystems requiring no dictionary.

use akshar_core::traits::UnicodeProcessor;
use akshar_core::translit::composer::{
    preeti_accessible_key_description, preeti_map_ascii_key, preeti_type_sequence, PREETI_HOOK_STR,
};
use akshar_core::translit::input_guard::{
    has_inner_capital, is_bypassed_form, is_code_switch_word, previous_two_words,
};
use akshar_core::translit::lattice;
use akshar_core::translit::nikit::{
    chat_alt_roman, curated_romanized_aliases, devanagari_skeleton, direct_candidates,
    normalize_elongation, orthographic_key,
};
use akshar_core::translit::numbers::{
    self, CalendarKind, CurrencyForm, CurrencyUnit, DayPeriod, DigitSystem, LargeNumberForm,
    NumberExpression, NumberOptions, NumberStyle, PercentForm, PhoneKind, TimeForm,
};
use akshar_core::translit::phonetics::{
    chat_xh_as_chh, loose_key, loose_keys, phonetic_fidelity, romanize, single_vowel_roman,
    skeleton, unrequested_aspiration_count, PhoneticScratch,
};
use akshar_core::translit::transliterator::{previous_word_is_number, tokenize_sentence};
use akshar_core::translit::unicode::{
    drop_virama_after_matra, has_virama_after_matra, normalize_text, normalize_word,
    to_ascii_digits, to_nepali_digits,
};
use akshar_core::translit::DevanagariUnicodeProcessor;
use akshar_core::types::ComposeAction;

#[test]
fn unicode_normalization_fast_path_and_rewrites() {
    let u = DevanagariUnicodeProcessor;
    // Fast path borrows unchanged text
    assert!(matches!(
        u.normalize_devanagari("नमस्ते"),
        std::borrow::Cow::Borrowed("नमस्ते")
    ));
    assert!(matches!(
        u.normalize_devanagari("hello 123"),
        std::borrow::Cow::Borrowed("hello 123")
    ));
    // Reorders combining marks: nukta < matra/virama < anusvara < vedic
    assert_eq!(
        u.normalize_devanagari("\u{0915}\u{0902}\u{093E}\u{093C}"),
        "\u{0915}\u{093C}\u{093E}\u{0902}"
    );
    // Decomposes NFC exclusion U+0958..U+095F
    assert_eq!(u.normalize_devanagari("\u{0958}"), "\u{0915}\u{093C}");
    // Composes NNNA/RRA/LLLA
    assert_eq!(u.normalize_devanagari("\u{0928}\u{093C}"), "\u{0929}");
    assert_eq!(u.normalize_devanagari("\u{0930}\u{093C}"), "\u{0931}");
    assert_eq!(u.normalize_devanagari("\u{0933}\u{093C}"), "\u{0934}");
    // Preferred eyelash-ra
    assert_eq!(u.to_preferred_eyelash_ra("गऱ्यो"), "गर्‍यो");
    assert!(matches!(
        u.to_preferred_eyelash_ra("गर्‍यो"),
        std::borrow::Cow::Borrowed("गर्‍यो")
    ));
    // Text normalizer
    assert!(has_virama_after_matra("गरि्यो"));
    assert_eq!(normalize_word("गरि्यो"), "गर्यो");
    assert_eq!(drop_virama_after_matra("गरि्यो"), "गरियो");
    assert_eq!(normalize_word("गर्ि"), "गरि");
    assert_eq!(normalize_word("अा"), "आ");
    assert_eq!(normalize_word("आे"), "ओ");
    assert_eq!(
        normalize_text("  अा\u{00A0}\u{00A0}गऱ्यो \n  गरि्यो "),
        "आ गर्‍यो\nगर्यो"
    );
    assert_eq!(to_nepali_digits("2081-01-15"), "२०८१-०१-१५");
    assert_eq!(to_ascii_digits("२०८१-०१-१५"), "2081-01-15");
}

#[test]
fn composer_preeti_and_logical_rules() {
    let u = DevanagariUnicodeProcessor;
    // Double virama guard
    assert_eq!(
        u.compose("क्", "्", false, false).unwrap(),
        ComposeAction {
            delete_utf16_before_cursor: 0,
            insert_text: String::new(),
        }
    );
    assert_eq!(
        u.compose("क्", "्र", false, false).unwrap(),
        ComposeAction {
            delete_utf16_before_cursor: 0,
            insert_text: String::from("र"),
        }
    );
    // Preeti ikar reorder
    assert_eq!(
        u.compose("ि", "स", true, false).unwrap(),
        ComposeAction {
            delete_utf16_before_cursor: 1,
            insert_text: String::from("सि"),
        }
    );
    assert_eq!(
        u.compose("व्य", "ि", true, false).unwrap(),
        ComposeAction {
            delete_utf16_before_cursor: 0,
            insert_text: String::from("\u{200C}ि"),
        }
    );
    assert_eq!(
        u.compose("व्य\u{200C}ि", "क", true, false).unwrap(),
        ComposeAction {
            delete_utf16_before_cursor: 2,
            insert_text: String::from("कि"),
        }
    );
    // Hook sentinel swallowed outside preeti_full_mode
    assert_eq!(
        u.compose("प", PREETI_HOOK_STR, false, false).unwrap(),
        ComposeAction {
            delete_utf16_before_cursor: 0,
            insert_text: String::new(),
        }
    );
    // Preeti Half-Shift sequences
    assert_eq!(preeti_type_sequence("g]kfn"), "नेपाल");
    assert_eq!(preeti_type_sequence("gd:t]"), "नमस्ते");
    assert_eq!(preeti_type_sequence("lIf"), "क्षि");
    assert_eq!(preeti_type_sequence("km"), "फ");
    assert_eq!(preeti_type_sequence("lkm"), "फि");
    assert_eq!(preeti_type_sequence("wd{"), "धर्म");
    assert_eq!(preeti_type_sequence("O{"), "ई");
    assert_eq!(preeti_type_sequence(".."), "॥");
    assert_eq!(preeti_map_ascii_key('s'), Some("क"));
    assert_eq!(
        preeti_accessible_key_description("क्"),
        Some(String::from("आधा क"))
    );
}

#[test]
fn deletion_and_akshara_boundaries_match_utf16_rules() {
    let u = DevanagariUnicodeProcessor;
    assert_eq!(
        u.chars_to_delete_before_cursor("")
            .unwrap()
            .delete_utf16_before_cursor,
        Some(0)
    );
    assert_eq!(
        u.chars_to_delete_before_cursor("क्\u{200D}")
            .unwrap()
            .delete_utf16_before_cursor,
        Some(2)
    );
    assert_eq!(
        u.chars_to_delete_before_cursor("व्य\u{200C}ि")
            .unwrap()
            .delete_utf16_before_cursor,
        Some(2)
    );
    assert_eq!(
        u.chars_to_delete_before_cursor("😀")
            .unwrap()
            .delete_utf16_before_cursor,
        None
    );
    // Akshara boundaries across conjuncts and surrogate pairs
    let s = "नमस्ते";
    assert_eq!(u.next_akshara_boundary(s, 0).unwrap(), 1); // न
    assert_eq!(u.next_akshara_boundary(s, 1).unwrap(), 2); // म
    assert_eq!(u.next_akshara_boundary(s, 2).unwrap(), 6); // स्ते (स+्+त+े)
    assert_eq!(u.previous_akshara_boundary(s, 6).unwrap(), 2);

    let emoji = "😀क"; // UTF-16 len = 3 (0..2 = 😀, 2..3 = क)
    assert_eq!(u.previous_akshara_boundary(emoji, 1).unwrap(), 0);
    assert_eq!(u.previous_akshara_boundary(emoji, 2).unwrap(), 0);
    assert_eq!(u.next_akshara_boundary(emoji, 0).unwrap(), 2);
    assert_eq!(u.next_akshara_boundary(emoji, 1).unwrap(), 2);
    assert_eq!(u.next_akshara_boundary(emoji, 2).unwrap(), 3);
}

#[test]
fn phonetics_and_lattice_basics() {
    assert_eq!(romanize("नमस्ते"), "namaste");
    assert_eq!(romanize("ज्ञान"), "gyaana");
    assert_eq!(chat_xh_as_chh("hunxha"), "hunchha");
    assert_eq!(chat_xh_as_chh("exhibition"), "exhibition");
    assert_eq!(loose_key("chha"), loose_key("cha"));
    assert_eq!(loose_keys("hunxa"), vec!["hunc", "hunks"]);
    assert_eq!(skeleton("namaste"), "nmst");
    assert_eq!(single_vowel_roman("kaathamaadaun"), "kathamadaun");

    let mut scratch = PhoneticScratch::with_capacity(32);
    assert!(
        phonetic_fidelity("garam", "गरम", None, true, None, None, None, &mut scratch)
            > phonetic_fidelity("garam", "घरमा", None, true, None, None, None, &mut scratch)
    );
    assert_eq!(
        unrequested_aspiration_count("garam", "gharama", None, None),
        1
    );

    let gen = lattice::generate("krishi", 8, true);
    assert!(gen.iter().any(|g| g.text == "कृषि"));
    let gen_haru = lattice::generate("sathiharuko", 8, true);
    assert!(gen_haru.iter().any(|g| g.text.contains("हरू")));
}

#[test]
fn numbers_subsystem_all_categories() {
    assert_eq!(
        numbers::devanagari_digits("2081"),
        Some(String::from("२०८१"))
    );
    assert_eq!(
        numbers::devanagari_digits("12:30"),
        Some(String::from("१२:३०"))
    );
    assert_eq!(numbers::devanagari_digits("abc"), None);
    assert_eq!(
        numbers::digit_form("पचास", DigitSystem::Devanagari),
        Some(String::from("५०"))
    );
    assert_eq!(numbers::digit_form("नील", DigitSystem::Devanagari), None);
    assert!(numbers::is_protected("पच्चीस"));
    assert!(numbers::is_protected("१२३"));
    assert!(!numbers::is_protected("नमस्ते"));
    assert!(numbers::is_follower("जना"));
    assert!(numbers::is_follower("बजे"));
    assert_eq!(numbers::followers("2081", 3)[0], "साल");
    assert_eq!(numbers::followers("5", 3)[0], "बजे");
    assert_eq!(numbers::digit_letter_breaks("५औँ"), 0);
    assert_eq!(numbers::digit_letter_breaks("८सी"), 1);

    assert_eq!(
        numbers::parse_expression("एक सय पाँच"),
        Some(NumberExpression::Plain {
            value: 105,
            negative: false
        })
    );
    assert_eq!(
        numbers::parse_expression("साढे पाँच बजे"),
        Some(NumberExpression::Time {
            hour: 5,
            minute: 30,
            period: None
        })
    );
    assert_eq!(
        numbers::parse_expression("बिहान पाँच बजेर तीस मिनेट"),
        Some(NumberExpression::Time {
            hour: 5,
            minute: 30,
            period: Some(DayPeriod::Morning)
        })
    );
    assert_eq!(
        numbers::parse_expression("पाँच रुपैयाँ पचास पैसा"),
        Some(NumberExpression::Currency {
            amount: numbers::NepaliDecimal {
                whole: 5,
                fraction: String::from("50"),
                negative: false
            },
            unit: CurrencyUnit::Npr
        })
    );
    assert_eq!(
        numbers::parse_expression("+977-9841234567"),
        Some(NumberExpression::Phone {
            digits: String::from("9841234567"),
            kind: PhoneKind::Mobile
        })
    );
    assert_eq!(
        numbers::parse_expression("२०८१ साल बैशाख १५ गते"),
        Some(NumberExpression::Date {
            calendar: CalendarKind::BikramSambat,
            year: Some(2081),
            month: Some(1),
            day: Some(15)
        })
    );

    assert_eq!(
        numbers::normalize("मसँग पाँच सय रुपैयाँ छ।", NumberOptions::DEFAULT),
        "मसँग ५०० रुपैयाँ छ।"
    );
    assert_eq!(
        numbers::normalize(
            "पचास प्रतिशत र पाँच सय रुपैयाँ",
            NumberOptions {
                currency: CurrencyForm::Symbol,
                percent: PercentForm::Symbol,
                time: TimeForm::Clock,
                large: LargeNumberForm::Digits,
                style: NumberStyle::DigitsWhereNumeric,
                ..NumberOptions::DEFAULT
            }
        ),
        "५०% र रु. ५००"
    );
    assert!(previous_word_is_number("५"));
    assert!(previous_word_is_number("पाँच"));
    assert!(previous_word_is_number("धेरै"));
    assert!(!previous_word_is_number("छ"));
}

#[test]
fn nikit_guard_and_sentence_tokenizer_basics() {
    assert_eq!(normalize_elongation("ramroooo"), "ramro");
    assert_eq!(normalize_elongation("paraaaaa"), "paraa");
    assert_eq!(chat_alt_roman("testo"), "tyasto");
    assert_eq!(chat_alt_roman("vayo"), "bhayo");
    assert_eq!(chat_alt_roman("garirakheko"), "gariraheko");
    assert_eq!(orthographic_key("रुपरेखा"), orthographic_key("रूपरेखा"));
    assert_eq!(devanagari_skeleton("रुपरेखा"), devanagari_skeleton("रूपरेखा"));
    assert!(curated_romanized_aliases().len() > 400);
    assert_eq!(
        direct_candidates("rajniti"),
        Some(vec![String::from("राजनीति")])
    );

    assert!(has_inner_capital("getText"));
    assert!(!has_inner_capital("Namaste"));
    assert!(is_bypassed_form("https://akshar.org"));
    assert!(!is_bypassed_form("Namaste"));
    assert!(is_code_switch_word("office"));
    assert!(!is_code_switch_word("namaste"));

    assert_eq!(
        previous_two_words("मेरो नाम ram", "ram"),
        (Some(String::from("नाम")), Some(String::from("मेरो")))
    );
    assert_eq!(
        previous_two_words("आज। भोलि ", ""),
        (Some(String::from("भोलि")), None)
    );

    let toks = tokenize_sentence("check https://akshar.org/a, a@b.com @hi v1.2.3 12:30!");
    let raw: Vec<&str> = toks.iter().map(|(s, _)| *s).collect();
    assert_eq!(
        raw,
        vec![
            "check",
            " ",
            "https://akshar.org/a",
            ",",
            " ",
            "a@b.com",
            " ",
            "@hi",
            " ",
            "v1.2.3",
            " ",
            "12:30",
            "!"
        ]
    );
}
